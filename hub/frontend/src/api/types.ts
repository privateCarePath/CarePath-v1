// Auth API contract (design handoff AUTH-CONTRACT.md §1–§3). Proposed, not yet served by the backend:
// these endpoints land in Track B (B1 unified login, B3 signup + consent). Paths follow the
// roadmap's cross-cutting rule (everything under /api/v1).

import type { SignupFieldCode } from '../lib/normalize';

export type LoginNext = 'otp' | 'account_state' | 'facility' | 'setup' | 'done';

export interface LoginResponse {
  pre_auth_token: string;
  next: LoginNext;
}

export interface Facility {
  facility_id: string;
  name: string;
  type: 'clinic' | 'hospital' | 'lab' | 'radiology';
  role: 'doctor' | 'admin' | 'nurse' | 'receptionist' | 'lab_tech' | 'radiologist';
  last_used_at: string | null;
}

export interface RecoveryRequestResponse {
  reset_id: string;
  resend_after: number;
}

export interface SignupStartRequest {
  national_id: string;
  phone: string;
  email?: string;
  password: string;
}

export interface SignupStartResponse {
  signup_id: string;
  otp: { expires_in: number; resend_after: number };
}

export interface PlatformConsentText {
  version: string;
  locale: string;
  summary_items: string[];
  full_text_ref: string | null;
}

export interface ConsentDecisionRequest {
  signup_token: string;
  version: string;
  decision: 'accept' | 'decline';
  presented_at: string;
  decided_at: string;
  locale: string;
  full_text_opened: boolean;
}

export interface ConsentReceipt {
  consent_record_id: string;
  receipt_ref: string;
  recorded_at: string;
}

export interface SignupCompleteResponse {
  user_code: string;
  account_state: 'pending_verification';
}

export interface FieldError {
  field: string;
  code: SignupFieldCode;
}

/**
 * Errors come back as codes, never display strings (AUTH-CONTRACT §0).
 * `network` is client-side: timeout or no response. It is never shown as invalid_credentials.
 */
export type ApiErrorCode =
  | 'invalid_credentials'
  | 'locked'
  | 'code_invalid'
  | 'reset_token_invalid'
  | 'otp_invalid'
  | 'otp_expired'
  | 'validation'
  | 'forbidden'
  | 'network'
  | 'server';

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: ApiErrorCode,
    readonly retryAfter?: number,
    readonly fieldErrors: FieldError[] = [],
  ) {
    super(code);
    this.name = 'ApiError';
  }
}

/**
 * login, recoveryRequest and signupStart are the Turnstile-protected entry points (AUTH-CONTRACT
 * B1/B3). Each takes the widget's token, sent as X-Turnstile-Token; it is undefined when the build
 * has no Turnstile site key.
 */
export interface AuthApi {
  login(identifier: string, password: string, turnstileToken: string | undefined): Promise<LoginResponse>;
  facilities(preAuthToken: string): Promise<Facility[]>;
  selectFacility(preAuthToken: string, facilityId: string): Promise<{ next: 'setup' | 'done' }>;

  recoveryRequest(identifier: string, turnstileToken: string | undefined): Promise<RecoveryRequestResponse>;
  recoveryVerify(resetId: string, code: string): Promise<{ reset_token: string }>;
  recoveryComplete(resetToken: string, newPassword: string): Promise<{ sessions_revoked: boolean }>;

  signupStart(body: SignupStartRequest, turnstileToken: string | undefined): Promise<SignupStartResponse>;
  signupVerify(signupId: string, code: string): Promise<{ signup_token: string }>;
  platformConsent(): Promise<PlatformConsentText>;
  recordConsent(body: ConsentDecisionRequest): Promise<ConsentReceipt>;
  signupComplete(signupToken: string): Promise<SignupCompleteResponse>;
  ackUserCode(signupToken: string): Promise<void>;
}
