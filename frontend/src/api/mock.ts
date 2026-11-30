// In-memory mock of the auth contract, for `npm run dev` before the backend serves Track B.
// A production build refuses to start without VITE_API_MODE=live (vite.config.ts), and
// scripts/check-no-mock.mjs fails CI if this marker reaches dist/: CAREPATH_MOCK_API
//
// Demo sign-in (any of the four identifiers, password "demo1234"):
//   m.hassan · CP-4K7T2MW · 01012345678 · mona.h@gmail.com  → three facilities (L2a)
//   nour.admin                                               → one facility, bound server-side (skips L2)
// Recovery code: 123456. Signup SMS code: 123456.

import { normalizeIdentifier } from '../lib/normalize';
import { turnstileSiteKey } from '../lib/turnstile';
import { ApiError, type AuthApi, type Facility } from './types';

const LATENCY_MS = 500;
const LOCK_AFTER = 5;
const LOCK_SECONDS = 15 * 60;
const DEMO_PASSWORD = 'demo1234';
const DEMO_CODE = '123456';

interface Account {
  identifiers: string[];
  facilities: Facility[];
}

const ACCOUNTS: Account[] = [
  {
    identifiers: ['m.hassan', 'CP-4K7T2MW', '01012345678', 'mona.h@gmail.com'],
    facilities: [
      { facility_id: 'f-nile', name: 'مستشفى النيل', type: 'hospital', role: 'doctor', last_used_at: '2026-11-27T08:10:00Z' },
      { facility_id: 'f-nour', name: 'عيادة النور', type: 'clinic', role: 'admin', last_used_at: '2026-11-20T12:00:00Z' },
      { facility_id: 'f-shifa', name: 'معمل الشفاء', type: 'lab', role: 'doctor', last_used_at: null },
    ],
  },
  {
    identifiers: ['nour.admin'],
    facilities: [{ facility_id: 'f-nour', name: 'عيادة النور', type: 'clinic', role: 'admin', last_used_at: null }],
  },
];

const failures = new Map<string, { count: number; lockedUntil: number }>();
const preAuth = new Map<string, Account>();
const resets = new Map<string, { attempts: number }>();
const resetTokens = new Set<string>();
const signups = new Set<string>();
const signupTokens = new Set<string>();

const wait = <T>(value: T): Promise<T> => new Promise((r) => setTimeout(() => r(value), LATENCY_MS));
const reject = (err: ApiError): Promise<never> =>
  new Promise((_, rej) => setTimeout(() => rej(err), LATENCY_MS));
const token = (prefix: string) => `${prefix}_${Math.random().toString(36).slice(2, 12)}`;

function findAccount(identifier: string): Account | undefined {
  const id = normalizeIdentifier(identifier).toLowerCase();
  return ACCOUNTS.find((a) => a.identifiers.some((x) => x.toLowerCase() === id));
}

/** Counter keyed on the normalized identifier, so unknown identifiers lock the same as real ones. */
function lockState(key: string): number | null {
  const entry = failures.get(key);
  if (!entry || entry.lockedUntil <= Date.now()) return null;
  return Math.ceil((entry.lockedUntil - Date.now()) / 1000);
}

function recordFailure(key: string) {
  const entry = failures.get(key) ?? { count: 0, lockedUntil: 0 };
  entry.count += 1;
  if (entry.count >= LOCK_AFTER) {
    entry.lockedUntil = Date.now() + LOCK_SECONDS * 1000;
    entry.count = 0;
  }
  failures.set(key, entry);
}

/** Like the backend's TurnstileFilter: with a site key configured, a protected call needs a token. */
const missingTurnstile = (turnstileToken: string | undefined) =>
  turnstileSiteKey() !== undefined && !turnstileToken;

export const mockApi: AuthApi = {
  login(identifier, password, turnstileToken) {
    if (missingTurnstile(turnstileToken)) return reject(new ApiError(403, 'forbidden'));
    const key = normalizeIdentifier(identifier).toLowerCase();
    const locked = lockState(key);
    if (locked) return reject(new ApiError(429, 'locked', locked));
    const account = findAccount(identifier);
    if (!account || password !== DEMO_PASSWORD) {
      recordFailure(key);
      const nowLocked = lockState(key);
      return reject(nowLocked ? new ApiError(429, 'locked', nowLocked) : new ApiError(401, 'invalid_credentials'));
    }
    failures.delete(key);
    const pre_auth_token = token('pre');
    preAuth.set(pre_auth_token, account);
    return wait({ pre_auth_token, next: account.facilities.length > 1 ? 'facility' : 'done' });
  },

  facilities(preAuthToken) {
    const account = preAuth.get(preAuthToken);
    if (!account) return reject(new ApiError(401, 'invalid_credentials'));
    return wait(account.facilities);
  },

  selectFacility(preAuthToken, facilityId) {
    const account = preAuth.get(preAuthToken);
    if (!account?.facilities.some((f) => f.facility_id === facilityId)) return reject(new ApiError(403, 'forbidden'));
    preAuth.delete(preAuthToken);
    return wait({ next: 'done' as const });
  },

  recoveryRequest(_identifier, turnstileToken) {
    if (missingTurnstile(turnstileToken)) return reject(new ApiError(403, 'forbidden'));
    // Always 202 with a reset_id, found or not (decoy for unknown identifiers).
    const reset_id = token('rst');
    resets.set(reset_id, { attempts: 0 });
    return wait({ reset_id, resend_after: 60 });
  },

  recoveryVerify(resetId, code) {
    const entry = resets.get(resetId);
    if (!entry) return reject(new ApiError(401, 'code_invalid'));
    if (entry.attempts >= LOCK_AFTER) return reject(new ApiError(429, 'locked', LOCK_SECONDS));
    if (code !== DEMO_CODE) {
      entry.attempts += 1;
      return reject(
        entry.attempts >= LOCK_AFTER ? new ApiError(429, 'locked', LOCK_SECONDS) : new ApiError(401, 'code_invalid'),
      );
    }
    resets.delete(resetId);
    const reset_token = token('rtk');
    resetTokens.add(reset_token);
    return wait({ reset_token });
  },

  recoveryComplete(resetToken, newPassword) {
    if (!resetTokens.has(resetToken)) return reject(new ApiError(401, 'reset_token_invalid'));
    if (newPassword.length < 8) {
      return reject(new ApiError(422, 'validation', undefined, [{ field: 'new_password', code: 'PW_SHORT' }]));
    }
    resetTokens.delete(resetToken);
    return wait({ sessions_revoked: true });
  },

  signupStart(_body, turnstileToken) {
    if (missingTurnstile(turnstileToken)) return reject(new ApiError(403, 'forbidden'));
    // Always 202, same shape, for a new person, an existing record or an existing account.
    const signup_id = token('sgn');
    signups.add(signup_id);
    return wait({ signup_id, otp: { expires_in: 600, resend_after: 60 } });
  },

  signupVerify(signupId, code) {
    if (!signups.has(signupId) || code !== DEMO_CODE) return reject(new ApiError(400, 'otp_invalid'));
    signups.delete(signupId);
    const signup_token = token('stk');
    signupTokens.add(signup_token);
    return wait({ signup_token });
  },

  platformConsent() {
    return wait({
      version: 'platform-consent v—',
      locale: 'ar',
      summary_items: [],
      full_text_ref: null,
    });
  },

  recordConsent(body) {
    if (!signupTokens.has(body.signup_token)) return reject(new ApiError(401, 'reset_token_invalid'));
    return wait({
      consent_record_id: token('cr'),
      receipt_ref: 'CN-20261018-7Q4R',
      recorded_at: new Date().toISOString(),
    });
  },

  signupComplete(signupToken) {
    if (!signupTokens.has(signupToken)) return reject(new ApiError(401, 'reset_token_invalid'));
    return wait({ user_code: 'CP-4K7T2MW', account_state: 'pending_verification' as const });
  },

  ackUserCode() {
    return wait(undefined);
  },
};
