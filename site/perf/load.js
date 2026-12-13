// Real-day load test for CarePath Hospital.
//
// Every virtual user is one member of staff with their own account (lt-nurse-17, lt-doctor-4 ...), signed in once for the
// whole shift like a person at a workstation, working through their screens with a pause between pages. They do the real
// work of a ward, not just reading: patients are registered and admitted into free beds, doctors write round notes, order
// labs and prescribe, nurses give doses and take vitals and ask the pharmacy for medicines, the pharmacy dispenses, the lab
// receives samples, enters and approves results, reception takes payment and discharges, beds go back into use. Several
// people often reach for the same bed, request or result at once; the losers get a "someone already did this" answer
// (409/422), which is counted separately and is not an error. Sessions run past the 15-minute access token, so the
// silent token refresh is exercised too.
//
// MODE=day      (default) shift change, a normal busy day, then a surge with twice the staff. Pass/fail on speed.
// MODE=ceiling  more and more staff (STEPS, default 100,200,300,400,600,800) to find where it stops being fast.
// MODE=soak     STAFF people for SOAK_MIN minutes (default 60) to find slow leaks.
// MODE=smoke    25 people for two minutes: run this first to see that everything works.
//
// Needs the staff accounts from perf/seed.sql. Environment: BASE_URL, CP_PASSWORD, STAFF (default 100), OUT (report folder).
import http from 'k6/http';
import exec from 'k6/execution';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'https://localhost';
const PASSWORD = __ENV.CP_PASSWORD;
const MODE = __ENV.MODE || 'day';
const STAFF = Number(__ENV.STAFF || 100);
const OUT = __ENV.OUT || '/perf';
const THINK_MIN = Number(__ENV.THINK_MIN || 5);
const THINK_MAX = Number(__ENV.THINK_MAX || 15);

// ---------- schedule: [seconds, target staff, label] ----------
function schedule() {
  if (MODE === 'ceiling') {
    const out = [];
    for (const n of (__ENV.STEPS || '100,200,300,400,600,800').split(',').map(Number)) {
      out.push([60, n, 'ramp'], [180, n, String(n)]);
    }
    return [...out, [30, 0, 'end']];
  }
  if (MODE === 'smoke') { // a two-minute check that everything works before a long run
    return [[20, Math.min(STAFF, 25), 'login'], [90, Math.min(STAFF, 25), 'normal'], [10, 0, 'end']];
  }
  if (MODE === 'soak') {
    return [[120, STAFF, 'login'], [60 * Number(__ENV.SOAK_MIN || 60), STAFF, 'normal'], [30, 0, 'end']];
  }
  return [[120, STAFF, 'login'], [780, STAFF, 'normal'], [60, STAFF * 2, 'ramp'], [240, STAFF * 2, 'surge'], [30, 0, 'end']];
}
const PLAN = schedule();
const LABELS = [...new Set(PLAN.map((p) => p[2]).filter((l) => !['ramp', 'end'].includes(l)))];

function stageNow() {
  let t = (Date.now() - exec.scenario.startTime) / 1000;
  for (const [s, , label] of PLAN) {
    if (t < s) return label;
    t -= s;
  }
  return 'end';
}

// ---------- what is measured ----------
const pageTime = new Trend('page_time', true); // what a person waits for a page, busy retries included
const servedTime = new Trend('served_time', true); // requests the server worked on (not the instant "busy" answers)
const busyRetried = new Counter('busy_retried');
const busyGaveUp = new Counter('busy_gave_up');
const conflicts = new Counter('business_conflicts');
const refreshes = new Counter('session_refreshes');
const relogins = new Counter('session_lost');
const WORK = {
  admitted: 'work_admitted', discharged: 'work_discharged', registered: 'work_patients_registered', requested: 'work_admission_requests',
  doses: 'work_doses_given', vitals: 'work_vitals_saved', notes: 'work_notes_written', labOrders: 'work_lab_orders',
  prescribed: 'work_prescriptions', medRequests: 'work_medicine_requests', dispensed: 'work_dispensed', results: 'work_results_approved',
  payments: 'work_payments', bedsFreed: 'work_beds_cleaned',
};
const work = Object.fromEntries(Object.entries(WORK).map(([k, name]) => [k, new Counter(name)]));
const CONFLICT_NAMES = ['admit', 'give dose', 'request medicines', 'dispense', 'sample received', 'enter results', 'approve results',
  'acknowledge result', 'discharge', 'payment', 'discharge order', 'admission request', 'bed cleaned', 'round note', 'order lab', 'prescribe'];

function thresholds() {
  const t = { session_lost: ['count==0'] };
  for (const name of CONFLICT_NAMES) t[`business_conflicts{name:${name}}`] = ['count>=0'];
  for (const label of LABELS) {
    t[`http_reqs{stage:${label}}`] = ['count>=0'];
    t[`served_time{stage:${label}}`] = ['p(95)>=0'];
    t[`busy_retried{stage:${label}}`] = ['count>=0'];
    t[`busy_gave_up{stage:${label}}`] = ['count>=0'];
  }
  if (MODE === 'ceiling') {
    for (const label of LABELS) {
      t[`page_time{stage:${label}}`] = ['p(95)<2000'];
      t[`http_req_failed{stage:${label}}`] = ['rate<0.01'];
    }
    return t;
  }
  for (const label of LABELS) t[`page_time{stage:${label}}`] = ['p(95)>=0'];
  t.busy_gave_up = ['count==0'];
  Object.assign(t, {
    'http_req_duration{stage:login}': ['p(95)<2000'],
    'http_req_failed{stage:login}': ['rate<0.01'],
    'http_req_duration{stage:normal}': ['p(95)<500', 'p(99)<1500'],
    'http_req_failed{stage:normal}': ['rate<0.005'],
    'page_time{stage:normal}': ['p(95)<1500'],
    checks: ['rate>0.99'],
  });
  if (MODE === 'day') {
    t['http_req_duration{stage:surge}'] = ['p(95)<1500'];
    t['http_req_failed{stage:surge}'] = ['rate<0.01'];
  }
  return t;
}

export const options = {
  scenarios: {
    shift: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: PLAN.map(([s, target]) => ({ duration: `${s}s`, target })),
      gracefulRampDown: '30s',
    },
  },
  thresholds: thresholds(),
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  insecureSkipTLSVerify: true, // the hospital's own CA; HTTPS itself is checked by the deploy check
  noCookiesReset: true, // signed in for the whole shift
};

// ---------- who this virtual user is ----------
// 25 seats repeat: 11 nurses, 5 doctors, 2 reception, 1 outpatient clerk, 2 pharmacy, 2 lab, 2 finance.
const SEATS = ['nurse', 'doctor', 'nurse', 'reception', 'nurse', 'pharmacy', 'nurse', 'doctor', 'lab', 'nurse', 'finance', 'nurse', 'doctor',
  'outpatient', 'nurse', 'reception', 'nurse', 'doctor', 'pharmacy', 'nurse', 'lab', 'nurse', 'doctor', 'finance', 'nurse'];
function identity(vu) {
  const seat = (vu - 1) % SEATS.length;
  const role = SEATS[seat];
  const perRound = SEATS.filter((r) => r === role).length;
  const before = SEATS.slice(0, seat).filter((r) => r === role).length;
  return { role, user: `lt-${role}-${Math.floor((vu - 1) / SEATS.length) * perRound + before + 1}` };
}

// ---------- HTTP with the app's own rules (CSRF, silent refresh) ----------
const OK = [200, 201, 204];
let warned = 0;

function xsrf() {
  return (http.cookieJar().cookiesForURL(BASE + '/api/v1/auth/csrf')['XSRF-TOKEN'] || [''])[0];
}

function key() {
  return `${Date.now().toString(36)}-${__VU}-${__ITER}-${Math.random().toString(36).slice(2, 10)}`;
}

// Like the app: when the server answers "busy" (503 BUSY, sent before it does any work), wait about 1, 2 and 4 seconds
// and try again.
function busyRetry(attempt) {
  let r = attempt();
  for (let a = 0; a < 3 && r.status === 503 && String(r.body).includes('"BUSY"'); a++) {
    busyRetried.add(1, { stage: stageNow() });
    sleep(2 ** a + Math.random() * 0.5);
    r = attempt();
  }
  if (r.status === 503) busyGaveUp.add(1, { stage: stageNow() });
  else servedTime.add(r.timings.duration, { stage: stageNow() });
  return r;
}

function send(method, path, body, name, also, idem) {
  return busyRetry(() => sendOnce(method, path, body, name, also, idem));
}

function sendOnce(method, path, body, name, also, idem) {
  const headers = {};
  if (method !== 'GET') {
    headers['Content-Type'] = 'application/json';
    headers['X-XSRF-TOKEN'] = xsrf();
  }
  if (idem) headers['Idempotency-Key'] = idem;
  return http.request(method, BASE + path, body == null ? null : JSON.stringify(body), {
    headers,
    timeout: '20s',
    tags: { name, stage: stageNow() },
    // 401 is the normal "access token expired" answer: the app refreshes and retries, and so does this test.
    responseCallback: http.expectedStatuses(...OK, 401, 503, ...also), // 503 BUSY is retried and counted on its own
  });
}

function call(method, path, body, name, also = [], idem = null) {
  let r = send(method, path, body, name, also, idem);
  if (r.status === 401) {
    if (!refresh()) return r;
    r = send(method, path, body, name, also, idem);
  }
  const good = OK.includes(r.status) || also.includes(r.status);
  if (also.includes(r.status)) conflicts.add(1, { name });
  check(r, { [name]: () => good });
  if (!good && warned < 2) {
    warned++;
    console.warn(`${me.user} ${name} ${method} ${path} -> ${r.status} ${String(r.body || r.error).slice(0, 200)}`);
  }
  return r;
}

const get = (path, name) => call('GET', path, null, name);
const post = (path, body, name, also = [], idem = null) => call('POST', path, body, name, also, idem);

function j(r) {
  try {
    return r.status >= 200 && r.status < 300 && r.body ? r.json() : null;
  } catch (e) {
    return null;
  }
}

function login() {
  send('GET', '/api/v1/auth/csrf', null, 'csrf', []);
  const r = busyRetry(() => http.post(BASE + '/api/v1/auth/login', JSON.stringify({ username: me.user, password: PASSWORD }), {
    headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf() }, timeout: '30s', tags: { name: 'login', stage: stageNow() },
    responseCallback: http.expectedStatuses(204, 503),
  }));
  check(r, { login: (x) => x.status === 204 });
  if (r.status !== 204 && warned < 2) {
    warned++;
    console.warn(`${me.user} login -> ${r.status} ${String(r.body).slice(0, 200)}`);
  }
  return r.status === 204;
}

function refresh() {
  const r = busyRetry(() => http.post(BASE + '/api/v1/auth/refresh', null, {
    headers: { 'X-XSRF-TOKEN': xsrf() }, timeout: '20s', tags: { name: 'refresh', stage: stageNow() },
    responseCallback: http.expectedStatuses(200, 204, 503),
  }));
  refreshes.add(1);
  if (r.status >= 200 && r.status < 300) return true;
  relogins.add(1);
  return login();
}

// ---------- helpers ----------
const rand = (n) => Math.floor(Math.random() * n);
const pick = (a) => (a && a.length ? a[rand(a.length)] : null);
const chance = (p) => Math.random() < p;

function page(name, fn) {
  const t = Date.now();
  fn();
  pageTime.add(Date.now() - t, { page: name, stage: stageNow() });
  sleep(THINK_MIN + Math.random() * (THINK_MAX - THINK_MIN));
}

const FIRST = ['أحمد', 'محمد', 'سارة', 'منى', 'خالد', 'هبة', 'يوسف', 'نور', 'مريم', 'عمر', 'ياسمين', 'كريم'];
const LAST = ['حسن', 'علي', 'إبراهيم', 'محمود', 'سالم', 'فؤاد', 'عادل', 'رمضان', 'جرجس', 'شحاتة'];
function newPatient() {
  return {
    fullName: `${pick(FIRST)} ${pick(LAST)} ${pick(LAST)}`,
    gender: chance(0.5) ? 'MALE' : 'FEMALE',
    birthDate: `${1945 + rand(75)}-${String(1 + rand(12)).padStart(2, '0')}-${String(1 + rand(28)).padStart(2, '0')}`,
    phone: `01${pick(['0', '1', '2', '5'])}${String(rand(1e8)).padStart(8, '0')}`,
  };
}

// ---------- per-person state (module scope is per virtual user) ----------
const me = identity(__VU);
let signedIn = false;
let wards = [];
let myWard = null;
let wardPatients = [];
let inpatients = [];
let cbc = null;
let drugs = [];
let freeBeds = [];

function readWards() {
  const w = j(get('/api/v1/wards', 'bed board'));
  if (w) wards = w;
  return wards;
}

function startShift() {
  if (!login()) return false;
  get('/api/v1/me', 'me');
  if (['nurse', 'doctor', 'reception', 'finance'].includes(me.role)) readWards();
  if (me.role === 'nurse') {
    const withPatients = wards.filter((w) => w.beds.some((b) => b.status === 'OCCUPIED'));
    const list = withPatients.length ? withPatients : wards;
    myWard = list.length ? list[(__VU - 1) % list.length].id : null;
  }
  if (me.role === 'doctor') {
    const s = j(get('/api/v1/catalog/services?q=CBC', 'lab catalogue'));
    const c = s && s.find((x) => x.code === 'CBC');
    cbc = c ? c.id : null;
    const d = j(get('/api/v1/pharmacy/drugs', 'drug list'));
    drugs = d ? d.map((x) => x.id) : [];
  }
  return true;
}

// ---------- the work of each role ----------
function nurse() {
  page('nurses round', () => {
    const mar = j(get(`/api/v1/wards/${myWard}/mar`, 'nurses round'));
    const patients = mar ? mar.patients : [];
    wardPatients = patients.map((p) => p.admissionId);
    if (!patients.length && wards.length) myWard = pick(wards).id; // empty ward: help on another one
    const due = [];
    for (const p of patients) for (const d of p.doses) if (d.state === 'DUE' || d.state === 'OVERDUE') due.push(d);
    for (let i = 0; i < 2 && due.length; i++) {
      const d = due.splice(rand(due.length), 1)[0];
      const r = post(`/api/v1/prescriptions/${d.prescriptionId}/doses`, { scheduledAt: d.scheduledAt, status: 'GIVEN' }, 'give dose', [409]);
      if (r.status === 201) work.doses.add(1);
    }
  });
  const adm = pick(wardPatients);
  if (!adm) return;
  page('vitals', () => {
    get(`/api/v1/admissions/${adm}/vitals`, 'vitals');
    const r = post(`/api/v1/admissions/${adm}/vitals`, {
      temperature: 36.5 + rand(20) / 10, pulse: 60 + rand(50), respRate: 14 + rand(8), bpSystolic: 100 + rand(50),
      bpDiastolic: 60 + rand(30), spo2: 92 + rand(8),
    }, 'save vitals', [409, 422]);
    if (r.status === 201) work.vitals.add(1);
  });
  if (chance(0.5)) {
    page('nursing note', () => {
      const r = post(`/api/v1/admissions/${adm}/nursing-notes`, { note: 'المريض مستقر، أخد الأدوية في ميعادها ومفيش شكوى.' }, 'nursing note', [409, 422]);
      if (r.status === 201) work.notes.add(1);
    });
  }
  if (chance(0.3)) {
    page('fluids', () => {
      post(`/api/v1/admissions/${adm}/fluids`, { direction: chance(0.5) ? 'INTAKE' : 'OUTPUT', kind: chance(0.5) ? 'IV' : 'URINE',
        amountMl: 100 + rand(5) * 100 }, 'fluids', [409, 422]);
    });
  }
  if (chance(0.25)) {
    page('ask pharmacy', () => {
      // 409: the patient left while the nurse was on the round
      const p = j(call('GET', `/api/v1/admissions/${adm}/dispense-proposal`, null, 'dispense proposal', [409]));
      if (!p || p.open) return;
      const lines = (p.lines || []).filter((l) => l.suggested > 0).map((l) => ({ prescriptionId: l.prescriptionId, quantity: Math.min(l.suggested, 200) }));
      if (!lines.length) return;
      const r = post(`/api/v1/admissions/${adm}/dispense-requests`, { lines }, 'request medicines', [409, 422], key());
      if (r.status === 201) work.medRequests.add(1);
    });
  }
  if (chance(0.2)) page('bed board', () => readWards());
}

function doctor() {
  if (!inpatients.length || __ITER % 5 === 0) {
    const a = j(get(`/api/v1/admissions?size=100&page=${rand(2)}`, 'inpatients'));
    if (a && a.items.length) inpatients = a.items.map((x) => x.id);
  }
  const adm = pick(inpatients);
  if (!adm) {
    sleep(10);
    return;
  }
  page('patient chart', () => {
    get(`/api/v1/admissions/${adm}`, 'patient');
    get(`/api/v1/admissions/${adm}/rounds`, 'round notes');
    get(`/api/v1/admissions/${adm}/orders`, 'orders');
    get(`/api/v1/admissions/${adm}/prescriptions`, 'medicines');
    get(`/api/v1/admissions/${adm}/vitals`, 'vitals');
  });
  page('round note', () => {
    const r = post(`/api/v1/admissions/${adm}/rounds`, { note: 'المريض أحسن، الحرارة نزلت.', plan: 'استمرار العلاج ومتابعة التحاليل' },
      'round note', [409, 422]);
    if (r.status === 201) work.notes.add(1);
  });
  if (cbc && chance(0.3)) {
    page('order lab', () => {
      const r = post(`/api/v1/admissions/${adm}/orders`, { serviceIds: [cbc], priority: chance(0.2) ? 'URGENT' : 'ROUTINE' }, 'order lab', [409, 422]);
      if (r.status === 201) work.labOrders.add(1);
    });
  }
  if (drugs.length && chance(0.25)) {
    page('prescribe', () => {
      const r = post(`/api/v1/admissions/${adm}/prescriptions`, { drugId: pick(drugs), dose: '1 جم', route: 'IV',
        frequencyCode: pick(['Q8H', 'Q12H', 'Q24H']), durationDays: 5 }, 'prescribe', [409, 422]);
      if (r.status === 201) work.prescribed.add(1);
    });
  }
  page('new results', () => {
    const list = j(get('/api/v1/results/unacknowledged', 'new results')) || [];
    for (let i = 0; i < 3 && list.length; i++) {
      const o = list.splice(rand(list.length), 1)[0];
      post(`/api/v1/orders/${o.id}/acknowledge`, {}, 'acknowledge result', [409]);
    }
  });
  if (chance(Number(__ENV.DISCHARGE_RATE || 0.12))) {
    page('discharge order', () => {
      post(`/api/v1/admissions/${adm}/discharge-order`, { type: 'HOME', summary: 'تحسن، الحرارة طبيعية والتحاليل كويسة', followUp: 'عيادة بعد أسبوع' },
        'discharge order', [409, 422]);
    });
  }
}

function reception() {
  page('bed board', () => {
    readWards();
    const beds = wards.flatMap((w) => w.beds);
    // Housekeeping calls: cleaned beds go back into use.
    for (const b of beds.filter((x) => x.status === 'CLEANING').slice(0, 2)) {
      const r = call('PATCH', `/api/v1/beds/${b.id}/status`, { status: 'FREE' }, 'bed cleaned', [409, 422]);
      if (r.status === 200) {
        work.bedsFreed.add(1);
        b.status = 'FREE';
      }
    }
    freeBeds = beds.filter((x) => x.status === 'FREE').map((x) => x.id);
  });
  page('discharges', () => {
    const rows = (j(get('/api/v1/discharges', 'discharge list')) || []).filter((r) => r.orderWritten);
    const row = pick(rows);
    if (!row) return;
    const id = row.admission.id;
    let c = j(get(`/api/v1/admissions/${id}/discharge-checklist`, 'discharge checklist'));
    if (!c) return;
    const balance = Number(c.totals && c.totals.balance);
    const bill = c.items.find((i) => i.key === 'BALANCE');
    if (bill && !bill.done && balance > 0) {
      const r = post(`/api/v1/admissions/${id}/payments`, { type: 'PAYMENT', method: pick(['CASH', 'CARD', 'INSTAPAY']), amount: balance },
        'payment', [409, 422], key());
      if (r.status === 201) work.payments.add(1);
      c = j(get(`/api/v1/admissions/${id}/discharge-checklist`, 'discharge checklist'));
    }
    if (c && c.ready) {
      const r = post(`/api/v1/admissions/${id}/discharge`, {}, 'discharge', [409, 422]);
      if (r.status === 200) work.discharged.add(1);
    }
  });
  page('admit', () => {
    let patientId = null;
    let requestId = null;
    const waiting = j(get('/api/v1/admission-requests?size=20', 'admission requests'));
    if (waiting && waiting.items.length) {
      const q = pick(waiting.items);
      patientId = q.patient.id;
      requestId = q.id;
    } else {
      const p = j(post('/api/v1/patients', newPatient(), 'register patient', [422]));
      if (p) {
        work.registered.add(1);
        patientId = p.id;
      }
    }
    if (!patientId) return;
    for (let t = 0; t < 2 && freeBeds.length; t++) {
      const bed = freeBeds.splice(rand(freeBeds.length), 1)[0];
      const r = post('/api/v1/admissions', { patientId, bedId: bed, attendingDoctor: `د. ${pick(FIRST)} ${pick(LAST)}`,
        reason: 'حرارة وألم في البطن', payerType: 'CASH', requestId }, 'admit', [409, 422], key());
      if (r.status === 201) {
        work.admitted.add(1);
        return;
      }
    }
  });
  if (chance(0.3)) page('patient search', () => get(`/api/v1/patients?q=010${String(rand(1e5)).padStart(5, '0')}`, 'patient search'));
}

function outpatient() {
  let found = [];
  page('find patient', () => {
    const r = j(get(`/api/v1/patients?q=${encodeURIComponent(pick(FIRST))}&size=20`, 'patient search'));
    found = r ? r.items : [];
  });
  if (!chance(0.5)) return;
  page('admission request', () => {
    let p = pick(found);
    if (!p || chance(0.4)) {
      p = j(post('/api/v1/patients', newPatient(), 'register patient', [422]));
      if (p) work.registered.add(1);
    }
    if (!p) return;
    const r = post('/api/v1/admission-requests', { patientId: p.id, reason: 'محتاج يدخل القسم للمتابعة', requestingDoctor: `د. ${pick(FIRST)}` },
      'admission request', [409, 422]);
    if (r.status === 201) work.requested.add(1);
  });
}

function pharmacy() {
  page('pharmacy queue', () => {
    const open = (j(get('/api/v1/pharmacy/requests', 'pharmacy queue')) || []).filter((r) => r.status === 'NEW');
    const req = pick(open);
    if (!req) return;
    const d = j(get(`/api/v1/pharmacy/requests/${req.id}`, 'pharmacy request'));
    if (!d) return;
    const lines = d.lines.filter((l) => l.dispensed === 0).map((l) => ({ lineId: l.id, quantity: l.requested }));
    if (!lines.length) return;
    const r = post(`/api/v1/pharmacy/requests/${req.id}/dispense`, { lines }, 'dispense', [409, 422]);
    if (r.status === 200) work.dispensed.add(1);
  });
  if (chance(0.2)) page('stock', () => get('/api/v1/pharmacy/stock', 'stock'));
  if (chance(0.1)) page('returns', () => get('/api/v1/pharmacy/returns', 'returns'));
}

function lab() {
  const queue = (status) => {
    const q = j(get(`/api/v1/orders/queue?category=LAB&status=${status}&size=20`, `lab ${status.toLowerCase()}`));
    return q ? q.items : [];
  };
  page('receive samples', () => {
    const list = queue('ORDERED');
    for (let i = 0; i < 2 && list.length; i++) post(`/api/v1/orders/${list.splice(rand(list.length), 1)[0].id}/sample-received`, {}, 'sample received', [409]);
  });
  page('enter results', () => {
    const o = pick(queue('COLLECTED'));
    if (o) post(`/api/v1/orders/${o.id}/results`, { comment: 'طبيعي', critical: false }, 'enter results', [409, 422]);
  });
  page('approve results', () => {
    const o = pick(queue('RESULTED'));
    if (!o) return;
    const r = post(`/api/v1/orders/${o.id}/results/approve`, {}, 'approve results', [409]);
    if (r.status === 200) work.results.add(1);
  });
}

function finance() {
  let rows = [];
  page('accounts', () => {
    rows = j(get('/api/v1/accounts', 'accounts')) || [];
  });
  const row = pick(rows.filter((r) => r.status === 'ACTIVE'));
  if (row) page('patient bill', () => get(`/api/v1/admissions/${row.admissionId}/account`, 'patient bill'));
  if (row && chance(0.2)) {
    page('deposit', () => {
      const r = post(`/api/v1/admissions/${row.admissionId}/payments`, { type: 'DEPOSIT', method: pick(['CASH', 'CARD']), amount: 500 },
        'payment', [409, 422], key());
      if (r.status === 201) work.payments.add(1);
    });
  }
  if (chance(0.3)) page('cashier day', () => get('/api/v1/cashier/day', 'cashier day'));
}

const ROLES = { nurse, doctor, reception, outpatient, pharmacy, lab, finance };

export default function () {
  if (!signedIn) {
    sleep(Math.random() * 10); // people don't all press "login" in the same second
    signedIn = startShift();
    if (!signedIn) {
      sleep(15);
      return;
    }
  }
  ROLES[me.role]();
}

// ---------- report ----------
function v(data, metric, field) {
  const m = data.metrics[metric];
  return m && m.values[field] != null ? m.values[field] : null;
}

const ms = (x) => (x == null ? '-' : `${Math.round(x)} ms`);

export function handleSummary(data) {
  const lines = [`# CarePath load test: ${MODE}`, ''];
  const holdSeconds = {};
  for (const [s, target, label] of PLAN) if (LABELS.includes(label)) holdSeconds[label] = { s: (holdSeconds[label] ? holdSeconds[label].s : 0) + s, target };
  // Faster-than-human pauses put more work on the server per virtual user: show what that equals in real people.
  const pace = 10 / ((THINK_MIN + THINK_MAX) / 2);
  if (pace !== 1) {
    lines.push(`Each virtual user pauses ${THINK_MIN}-${THINK_MAX} s between pages instead of a person's 5-15 s, so it does the work of about `
      + `${pace.toFixed(1)} people. "Equals" is the number of real staff that load stands for.`, '');
  }
  lines.push('p95/p99: requests the server worked on. Busy: answered "busy" at once and retried, like the app does. Gave up: still busy',
    'after three tries. Page p95: what a person waits for a page, retries included.', '');
  lines.push('| Stage | Staff online | Equals | Requests/s | p95 | p99 | Errors | Busy | Gave up | Page p95 |',
    '|---|---|---|---|---|---|---|---|---|---|');
  let ceiling = null;
  for (const label of LABELS) {
    const count = v(data, `http_reqs{stage:${label}}`, 'count') || 0;
    const p95 = v(data, `served_time{stage:${label}}`, 'p(95)');
    const p99 = v(data, `served_time{stage:${label}}`, 'p(99)');
    const failed = v(data, `http_req_failed{stage:${label}}`, 'rate');
    const page95 = v(data, `page_time{stage:${label}}`, 'p(95)');
    const busy = v(data, `busy_retried{stage:${label}}`, 'count') || 0;
    const gaveUp = v(data, `busy_gave_up{stage:${label}}`, 'count') || 0;
    const pct = (x) => (count ? `${((x / count) * 100).toFixed(2)}%` : '-');
    lines.push(`| ${label} | ${holdSeconds[label].target} | ${Math.round(holdSeconds[label].target * pace)} | ${(count / holdSeconds[label].s).toFixed(1)} | ${ms(p95)} | ${ms(p99)} | `
      + `${failed == null ? '-' : (failed * 100).toFixed(2) + '%'} | ${pct(busy)} | ${pct(gaveUp)} | ${ms(page95)} |`);
    if (MODE === 'ceiling' && page95 != null && page95 < 2000 && (failed || 0) < 0.01 && gaveUp <= count * 0.01) {
      ceiling = Math.round(holdSeconds[label].target * pace);
    }
  }
  if (MODE === 'ceiling') {
    lines.push('', ceiling ? `**Stayed fast (95% of pages within 2 seconds, under 1% errors or give-ups) up to the load of ${ceiling} staff working at the same time.**`
      : '**Not fast even at the first step.**');
  }
  lines.push('', '## Work done', '', '| What | Count |', '|---|---|');
  for (const name of Object.values(WORK)) lines.push(`| ${name.replace('work_', '').replace(/_/g, ' ')} | ${v(data, name, 'count') || 0} |`);
  lines.push('', '## Someone else got there first (expected, not errors)', '', '| Action | Times |', '|---|---|');
  for (const name of CONFLICT_NAMES) {
    const n = v(data, `business_conflicts{name:${name}}`, 'count');
    if (n) lines.push(`| ${name} | ${n} |`);
  }
  lines.push('', `Sessions refreshed silently: ${v(data, 'session_refreshes', 'count') || 0}. Sessions lost: ${v(data, 'session_lost', 'count') || 0}.`);
  lines.push('', '## Pass marks', '');
  for (const [metric, m] of Object.entries(data.metrics)) {
    for (const [rule, res] of Object.entries(m.thresholds || {})) {
      if (/>=0$/.test(rule)) continue; // reporting-only entries
      lines.push(`- ${res.ok ? 'PASS' : 'FAIL'} ${metric} ${rule}`);
    }
  }
  const report = lines.join('\n') + '\n';
  return {
    stdout: report, // no outside libraries: the same script runs from a laptop with no internet at the hospital
    [`${OUT}/k6-summary.json`]: JSON.stringify(data, null, 1),
    [`${OUT}/report.md`]: report,
  };
}
