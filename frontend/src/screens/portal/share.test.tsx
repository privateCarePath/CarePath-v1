import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import type { Locale } from '../../i18n/I18n';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

// The page behind a doctor's code, on the patient's phone (D32).

const REFRESH = '/api/v1/portal/auth/refresh';
const LOGIN = '/api/v1/portal/auth/login';
const LOGOUT = '/api/v1/portal/auth/logout';
const ME = '/api/v1/portal/me';
const SHARES = '/api/v1/portal/record-shares';
const OPEN = `${SHARES}/open`;
const AGREE = `${SHARES}/agree`;
const REFUSE = `${SHARES}/refuse`;
const ADDRESS = '/portal/share#token=code-1';

const TITLE = 'Mona Adel, Nile Clinic, wants to see your record from your other clinics';
const INVALID = "This code doesn't work for this account. It may have expired. Ask the doctor for a new one.";
const UNKNOWN = "The connection dropped, and we don't know whether your answer was saved.";
const REFUSED = 'Fine. Nothing new was shared.';
const REFUSAL_UNKNOWN = "You didn't agree here, but we couldn't save your answer. To be sure, see who can see your record.";

const OFFER = {
  doctor_name: 'Mona Adel',
  doctor_specialty: 'Neurology',
  clinic: 'Nile Clinic',
  clinics: [
    { id: 5, name: 'Delta Clinic' },
    { id: 8, name: 'عيادة الجيزة' },
  ],
  consent: { version: 'draft-2', language: 'EN', text: 'I agree that Mona Adel may read.' },
  share_until: '2027-01-01T18:15:00Z',
  expires_at: '2026-12-31T18:20:00Z',
};
const SHARE = {
  id: 77,
  doctor_name: 'Mona Adel',
  doctor_specialty: 'Neurology',
  clinic: 'Nile Clinic',
  clinics: ['Delta Clinic', 'عيادة الجيزة'],
  agreed_at: '2026-12-31T18:15:00Z',
  until: '2027-01-01T18:15:00Z',
  open: true,
  openings: { total: 0, times: [] },
};
const PROFILE = { full_name: 'Sara', email: 'sara@x.test', identity_verified: true, clinics: [], record_sharing: true };

const refused = (status: number, code: string) => () => json(status, { status, error: 'x', message: 'x', code });
const offline = () => {
  throw new TypeError('offline');
};
const nobody = { [REFRESH]: refused(401, 'INVALID_REFRESH_TOKEN') };
const bodies = (mock: ReturnType<typeof backend>, path: string) =>
  requestsTo(mock, path).map((r) => JSON.parse(r.body as string) as Record<string, unknown>);

/** The patient is already signed in on this phone. */
function scan(handlers: Record<string, Handler> = {}, locale: Locale = 'en', address = ADDRESS) {
  const fetchMock = backend({
    [REFRESH]: () => json(200, { token: 'pt-1', expires_in: 900 }),
    [ME]: () => json(200, PROFILE),
    [OPEN]: () => json(200, OFFER),
    [AGREE]: () => json(201, SHARE),
    [REFUSE]: () => new Response(null, { status: 204 }),
    [SHARES]: () => json(200, [SHARE]),
    ...handlers,
  });
  return { fetchMock, view: renderAt(address, { live: true, locale }) };
}
const press = (name: string) => userEvent.click(screen.getByRole('button', { name }));
const offered = () => screen.findByRole('heading', { name: TITLE });

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
});
afterEach(() => vi.restoreAllMocks());

describe('reading who asks', () => {
  it('clears the address, keeps the code in memory, and says who, which clinics, what and until when', async () => {
    const { fetchMock, view } = scan();
    await offered();
    expect(view.hash()).toBe('');
    expect(view.path()).toBe('/portal/share');
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('code-1');
    expect(document.body.innerHTML).not.toContain('code-1');
    expect(bodies(fetchMock, OPEN)).toEqual([{ token: 'code-1', language: 'EN' }]);

    expect(screen.getByText('Neurology')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Delta Clinic' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'عيادة الجيزة' })).toBeChecked();
    expect(screen.getByText(/anything you reported about them/)).toBeInTheDocument();
    expect(screen.getByText(/Until 1 January 2027 at 20:15/)).toBeInTheDocument();
    expect(screen.getByText('Agree only if you are with this doctor now.')).toBeInTheDocument();
    expect(screen.getByText("If you say no, the doctor isn't told.")).toBeInTheDocument();
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(0);
  });

  it("shows the server's text, marked as temporary while it is a draft", async () => {
    scan();
    const consent = within(await screen.findByRole('group', { name: 'What you agree to' }));
    expect(consent.getByText('I agree that Mona Adel may read.')).toBeInTheDocument();
    expect(consent.getByText("Temporary text, waiting for the lawyer's wording")).toBeInTheDocument();
  });

  it('the mark goes with the draft', async () => {
    scan({ [OPEN]: () => json(200, { ...OFFER, consent: { ...OFFER.consent, version: '1' } }) });
    await offered();
    expect(screen.queryByText(/waiting for the lawyer/)).toBeNull();
  });

  it('a trial says so', async () => {
    scan({ [OPEN]: () => json(200, { ...OFFER, trial: true }) });
    expect(await screen.findByText('Trial. Made-up data only.')).toBeInTheDocument();
  });

  it('says what the patient already shares with this doctor, and that a yes takes its place', async () => {
    scan({ [OPEN]: () => json(200, { ...OFFER, shared_now: { clinics: ['Delta Clinic'], until: '2027-01-01T10:00:00Z' } }) });
    await offered();
    expect(screen.getByRole('note')).toHaveTextContent(
      'You already share your record from Delta Clinic with this doctor, until 1 January 2027 at 12:00. ' +
        'If you agree, the clinics ticked here replace that. If you say no, it stays as it is.',
    );
  });

  it('says nothing about an older share when there is none', async () => {
    scan();
    await offered();
    expect(screen.queryByRole('note')).toBeNull();
  });

  it('a change of language asks for the text in that language, and keeps the ticks', async () => {
    const { fetchMock } = scan();
    await offered();
    await userEvent.click(screen.getByRole('checkbox', { name: 'Delta Clinic' }));
    await press('عربي');
    expect(await screen.findByRole('button', { name: 'أوافق' })).toBeInTheDocument();
    expect(bodies(fetchMock, OPEN).map((b) => b.language)).toEqual(['EN', 'AR']);
    expect(screen.getByRole('checkbox', { name: 'Delta Clinic' })).not.toBeChecked();
  });

  it('without its code the page asks to scan again, and calls nothing', async () => {
    const { fetchMock } = scan({}, 'en', '/portal/share');
    expect(screen.getByText("This page opens only from the code on the doctor's screen. Scan it again.")).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('no other clinic is linked: nothing to share, and nothing to agree to', async () => {
    scan({ [OPEN]: () => json(200, { ...OFFER, clinics: [] }) });
    expect(await screen.findByText('You have no other clinics linked to your account, so there is nothing to share.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'I agree' })).toBeNull();
  });

  it('in Arabic', async () => {
    scan({ [OPEN]: () => json(200, { ...OFFER, doctor_name: 'منى عادل', clinic: 'عيادة النيل' }) }, 'ar');
    expect(await screen.findByRole('heading', { name: 'طلب من منى عادل، عيادة النيل: فتح ملفك من عياداتك التانية' })).toBeInTheDocument();
    expect(screen.getByText('نص مؤقت، مستني صياغة المحامي')).toBeInTheDocument();
    expect(screen.getByText('وافق بس لو إنت مع الدكتور ده دلوقتي.')).toBeInTheDocument();
    expect(screen.getByText('لو قلت لأ، الدكتور مش هيتبلّغ.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'لأ' })).toBeInTheDocument();
  });
});

describe('signing in on the way', () => {
  async function signIn() {
    await userEvent.type(await screen.findByLabelText('Email'), 'sara@x.test');
    await userEvent.type(screen.getByLabelText('Password'), 'Patient-Pass-42');
    await press('Sign in');
  }

  it('on the same page, naming nobody before it, and goes on with the same code', async () => {
    const { fetchMock, view } = scan({ ...nobody, [LOGIN]: () => json(200, { token: 'pt-1' }) });
    expect(await screen.findByRole('heading', { name: 'Sign in to answer the doctor' })).toBeInTheDocument();
    expect(screen.queryByText(/Mona Adel/)).toBeNull();
    expect(requestsTo(fetchMock, OPEN)).toHaveLength(0);
    await signIn();
    await offered();
    expect(view.path()).toBe('/portal/share');
    expect(bodies(fetchMock, OPEN)).toEqual([{ token: 'code-1', language: 'EN' }]);
  });

  it('a session that ends before the answer: sign in again, and nothing was agreed to', async () => {
    let over = true;
    const { fetchMock } = scan({
      [LOGIN]: () => {
        over = false;
        return json(200, { token: 'pt-2' });
      },
      [AGREE]: () => (over ? refused(401, 'UNAUTHORIZED')() : json(201, SHARE)),
      [REFRESH]: (() => {
        let first = true;
        return () => {
          if (!first) return refused(401, 'INVALID_REFRESH_TOKEN')();
          first = false;
          return json(200, { token: 'pt-1' });
        };
      })(),
    });
    await offered();
    await userEvent.click(screen.getByRole('checkbox', { name: 'Delta Clinic' }));
    await press('I agree');
    await signIn();
    await offered();
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(1);
    // What they left out stays out.
    expect(screen.getByRole('checkbox', { name: 'Delta Clinic' })).not.toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'عيادة الجيزة' })).toBeChecked();
  });

  it('someone else is signed in on this phone: one general message, and a way to change account', async () => {
    let who = 'other';
    const { view } = scan({
      [OPEN]: () => (who === 'other' ? refused(400, 'RECORD_SHARE_REQUEST_INVALID')() : json(200, OFFER)),
      [LOGOUT]: () => new Response(null, { status: 204 }),
      [LOGIN]: () => {
        who = 'sara';
        return json(200, { token: 'pt-2' });
      },
    });
    expect(await screen.findByText(INVALID)).toBeInTheDocument();
    expect(screen.queryByText(/Mona Adel|Nile Clinic/)).toBeNull();
    await press('Sign in with another account');
    await signIn();
    await offered();
    expect(view.path()).toBe('/portal/share');
  });
});

describe('answering', () => {
  it('"I agree" sends exactly the clinics that are ticked, with the text that was shown', async () => {
    const { fetchMock } = scan();
    await offered();
    await userEvent.click(screen.getByRole('checkbox', { name: 'عيادة الجيزة' }));
    await press('I agree');
    await screen.findByText(/^Done\./);
    expect(screen.getByRole('status')).toHaveTextContent('Done. Mona Adel can read your record until 1 January 2027 at 20:15.');
    expect(bodies(fetchMock, AGREE)).toEqual([{ token: 'code-1', clinic_ids: [5], consent_version: 'draft-2', language: 'EN' }]);
    expect(screen.queryByRole('button', { name: 'I agree' })).toBeNull();
    expect(screen.getByRole('link', { name: 'See who can see your record' })).toHaveAttribute('href', '/portal/sharing');
    // It may be someone else's phone.
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
  });

  it('at least one clinic', async () => {
    const { fetchMock } = scan();
    await offered();
    await userEvent.click(screen.getByRole('checkbox', { name: 'Delta Clinic' }));
    await userEvent.click(screen.getByRole('checkbox', { name: 'عيادة الجيزة' }));
    expect(screen.getByRole('button', { name: 'I agree' })).toBeDisabled();
    expect(screen.getByText('Choose at least one clinic.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(0);
  });

  it('two presses agree once', async () => {
    let answer: (r: Response) => void = () => {};
    const { fetchMock } = scan({ [AGREE]: () => new Promise<Response>((resolve) => (answer = resolve)) });
    await offered();
    await userEvent.dblClick(screen.getByRole('button', { name: 'I agree' }));
    expect(screen.getByRole('button', { name: 'No' })).toBeDisabled();
    answer(json(201, SHARE));
    await screen.findByText(/^Done\./);
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(1);
  });

  it('the patient refuses: nothing is shared, and no yes is left to press', async () => {
    const { fetchMock } = scan();
    await offered();
    await press('No');
    expect(await screen.findByText(REFUSED)).toBeInTheDocument();
    expect(bodies(fetchMock, REFUSE)).toEqual([{ token: 'code-1' }]);
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(0);
    expect(screen.queryByRole('button', { name: 'I agree' })).toBeNull();
  });

  it('after a "no", the list is one press away: an older yes to the same doctor may still be open', async () => {
    scan();
    await offered();
    await press('No');
    await screen.findByText(REFUSED);
    expect(screen.getByRole('link', { name: 'See who can see your record' })).toHaveAttribute('href', '/portal/sharing');
  });

  // The same code may have had its yes in another tab: a phone opens each scan in a new one.
  it.each([
    ['the code was used already', refused(400, 'RECORD_SHARE_REQUEST_INVALID')],
    ['the connection dropped', offline],
  ])('a "no" that was not saved, because %s, never says that nothing is shared', async (_why, answer) => {
    scan({ [REFUSE]: answer });
    await offered();
    await press('No');
    expect(await screen.findByText(REFUSAL_UNKNOWN)).toBeInTheDocument();
    expect(screen.queryByText(REFUSED)).toBeNull();
    expect(screen.getByRole('link', { name: 'See who can see your record' })).toHaveAttribute('href', '/portal/sharing');
  });

  it('"I agree" that could not renew the session says so, and can be pressed again', async () => {
    let refreshes = 0;
    scan({
      [REFRESH]: () => (++refreshes === 1 ? json(200, { token: 'pt-1', expires_in: 900 }) : offline()),
      [AGREE]: refused(401, 'UNAUTHORIZED'),
    });
    await offered();
    await press('I agree');
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Try again in a moment.');
    expect(screen.getByRole('button', { name: 'I agree' })).toBeEnabled();
  });

  it('the code ended while the patient was still reading', async () => {
    scan({ [AGREE]: refused(400, 'RECORD_SHARE_REQUEST_INVALID') });
    await offered();
    await press('I agree');
    expect(await screen.findByText(INVALID)).toBeInTheDocument();
    expect(screen.queryByText(/^Done\./)).toBeNull();
    expect(screen.queryByRole('button', { name: 'I agree' })).toBeNull();
  });

  it.each([
    ['the connection dropped', offline],
    ['a proxy answered', () => new Response('<html>', { status: 504 })],
    ['the answer was cut off', () => new Response('', { status: 201 })],
  ])('after "I agree" %s: it says that it does not know, and the list tells', async (_what, answer) => {
    const { fetchMock, view } = scan({ [AGREE]: answer });
    await offered();
    await press('I agree');
    expect(await screen.findByText(UNKNOWN)).toBeInTheDocument();
    expect(screen.queryByText(REFUSED)).toBeNull();
    expect(screen.queryByText(/^Done\./)).toBeNull();
    expect(screen.queryByRole('button', { name: 'I agree' })).toBeNull();
    await userEvent.click(screen.getByRole('link', { name: 'See who can see your record' }));
    expect(view.path()).toBe('/portal/sharing');
    expect(await screen.findByText('Mona Adel')).toBeInTheDocument();
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(1);
  });

  it('the text changed: the new one is shown, and a new yes is needed', async () => {
    let version = 'draft-2';
    const { fetchMock } = scan({
      [OPEN]: () => json(200, { ...OFFER, consent: { version, language: 'EN', text: `Text of ${version}` } }),
      [AGREE]: (body) => {
        version = 'draft-3';
        return body?.consent_version === 'draft-3' ? json(201, SHARE) : refused(409, 'RECORD_SHARE_TEXT_CHANGED')();
      },
    });
    await offered();
    await press('I agree');
    expect(await screen.findByText('Text of draft-3')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('The text has changed since you opened it. Read it again before you answer.');
    await press('I agree');
    await screen.findByText(/^Done\./);
    expect(requestsTo(fetchMock, AGREE)).toHaveLength(2);
  });

  it('a clinic went meanwhile: the list is shown again, and nothing was shared', async () => {
    let clinics = OFFER.clinics;
    scan({
      [OPEN]: () => json(200, { ...OFFER, clinics }),
      [AGREE]: () => {
        clinics = [OFFER.clinics[1]];
        return refused(409, 'RECORD_SHARE_CLINICS_CHANGED')();
      },
    });
    await offered();
    await press('I agree');
    expect(await screen.findByRole('alert')).toHaveTextContent('Your clinics have changed since you opened this page. Check them again before you answer.');
    expect(screen.queryByRole('checkbox', { name: 'Delta Clinic' })).toBeNull();
    expect(screen.getByRole('button', { name: 'I agree' })).toBeEnabled();
  });

  it('too many answers: it waits, with the page as it was', async () => {
    scan({ [AGREE]: refused(429, 'RATE_LIMITED') });
    await offered();
    await press('I agree');
    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts. Wait a few minutes and try again.');
    expect(screen.getByRole('button', { name: 'I agree' })).toBeEnabled();
  });

  it('a page that did not load can be tried again', async () => {
    let tries = 0;
    scan({ [OPEN]: () => (++tries === 1 ? offline() : json(200, OFFER)) });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    await offered();
  });

  it('a second code scanned in this tab starts again from nothing', async () => {
    const { fetchMock, view } = scan();
    await offered();
    await press('No');
    await screen.findByText(REFUSED);
    await view.go('/portal/share#token=code-2');
    await offered();
    expect(bodies(fetchMock, OPEN).map((b) => b.token)).toEqual(['code-1', 'code-2']);
    await waitFor(() => expect(view.hash()).toBe(''));
  });
});
