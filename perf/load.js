// Load test: a busy day shift at a 200-bed hospital.
// Each virtual user is one member of staff with their own login, opening the screens they use with a pause between pages.
import http from 'k6/http';
import { check, sleep, group } from 'k6';
import { Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'https://localhost';
const PASSWORD = __ENV.CP_PASSWORD;
const PEAK = Number(__ENV.PEAK || 150);
const pageTime = new Trend('page_time', true);

export const options = {
  scenarios: {
    shift: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '1m', target: PEAK },       // shift change: everyone logs in
        { duration: '4m', target: PEAK },       // normal busy hours
        { duration: '1m', target: PEAK * 2 },   // stress: twice the staff
        { duration: '2m', target: PEAK * 2 },
        { duration: '30s', target: 0 },
      ],
      gracefulRampDown: '20s',
    },
  },
  thresholds: {
    'http_req_failed{phase:normal}': ['rate<0.01'],
    'http_req_duration{phase:normal}': ['p(95)<500', 'p(99)<1500'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  insecureSkipTLSVerify: true, // the run's own CA is not in k6's trust store; HTTPS is checked separately
  noCookiesReset: true, // each virtual user stays signed in across rounds, like a person at a workstation
};

const ROLES = ['nurse', 'nurse', 'nurse', 'doctor', 'doctor', 'reception', 'finance', 'pharmacy', 'lab'];

function phase() {
  // first 5.5 minutes are the normal shift; after that is the stress stage
  return (Date.now() - Number(__ENV.START_MS || 0)) / 1000 < 330 ? 'normal' : 'stress';
}

function xsrf() {
  const jar = http.cookieJar();
  const c = jar.cookiesForURL(BASE + '/api/v1/auth/csrf');
  return (c['XSRF-TOKEN'] || [''])[0];
}

function login(user) {
  http.get(BASE + '/api/v1/auth/csrf', { tags: { name: 'csrf', phase: phase() } });
  const r = http.post(BASE + '/api/v1/auth/login', JSON.stringify({ username: user, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf() }, tags: { name: 'login', phase: phase() } });
  check(r, { 'logged in': (x) => x.status === 204 });
  return r.status === 204;
}

function get(path, name) {
  const r = http.get(BASE + path, { tags: { name, phase: phase() } });
  check(r, { [name + ' ok']: (x) => x.status === 200 });
  return r;
}

function post(path, body, name) {
  const r = http.post(BASE + path, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf() }, tags: { name, phase: phase() },
  });
  check(r, { [name + ' ok']: (x) => x.status === 200 || x.status === 201 });
  return r;
}

function page(fn) {
  const t = Date.now();
  fn();
  pageTime.add(Date.now() - t, { phase: phase() });
  sleep(4 + Math.random() * 8); // reading, typing, walking to the patient
}

let wards = null;
let inpatients = null;
let signedIn = false;

export default function () {
  const role = ROLES[(__VU - 1) % ROLES.length];
  if (!signedIn) {
    sleep(Math.random() * 20); // people don't all press "login" in the same second
    if (!login(role)) { sleep(10); return; }
    signedIn = true;
    get('/api/v1/me', 'me');
  }
  const seesBeds = ['nurse', 'doctor', 'reception', 'finance'].includes(role);
  if (!wards && seesBeds) {
    const w = get('/api/v1/wards', 'bed board');
    try { wards = w.json().map((x) => x.id); } catch (e) { wards = []; }
  }
  if (!inpatients) {
    const a = get('/api/v1/admissions?size=200', 'inpatients');
    try { inpatients = a.json().items.map((x) => x.id); } catch (e) { inpatients = []; }
  }
  const ward = wards ? wards[(__VU + __ITER) % Math.max(wards.length, 1)] : null;
  const adm = inpatients[(__VU * 7 + __ITER) % Math.max(inpatients.length, 1)];

  group(role, () => {
    if (role === 'nurse') {
      page(() => get(`/api/v1/wards/${ward}/mar`, 'nurses round'));
      page(() => { get(`/api/v1/admissions/${adm}/vitals`, 'vitals'); post(`/api/v1/admissions/${adm}/vitals`,
        { temperature: 37.1, pulse: 84, respRate: 18, bpSystolic: 122, bpDiastolic: 78, spo2: 97 }, 'save vitals'); });
      page(() => get('/api/v1/wards', 'bed board'));
    } else if (role === 'doctor') {
      page(() => { get(`/api/v1/admissions/${adm}`, 'patient'); get(`/api/v1/admissions/${adm}/prescriptions`, 'medicines');
        get(`/api/v1/admissions/${adm}/orders`, 'orders'); });
      page(() => get('/api/v1/operations', 'theatre'));
      page(() => get(`/api/v1/patients?q=${encodeURIComponent('محمد')}`, 'patient search'));
    } else if (role === 'reception') {
      page(() => get('/api/v1/wards', 'bed board'));
      page(() => get(`/api/v1/patients?q=010000${(__ITER % 90) + 10}`, 'patient search'));
      page(() => get('/api/v1/discharges', 'discharges'));
    } else if (role === 'finance') {
      page(() => get('/api/v1/accounts', 'accounts'));
      page(() => get(`/api/v1/admissions/${adm}/account`, 'patient bill'));
      page(() => get('/api/v1/cashier/day', 'cashier day'));
    } else if (role === 'pharmacy') {
      page(() => get('/api/v1/pharmacy/requests', 'pharmacy queue'));
      page(() => get('/api/v1/pharmacy/stock', 'stock'));
    } else {
      page(() => get('/api/v1/orders/queue?category=LAB', 'lab worklist'));
      page(() => get('/api/v1/orders/queue?category=RADIOLOGY', 'radiology worklist'));
    }
  });
}
