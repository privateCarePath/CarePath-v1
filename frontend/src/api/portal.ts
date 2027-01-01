// The patient's client: setup from a doctor's link, sign-in, and the portal home.
//
// The access token is held in memory only. The rotating refresh token lives in an HttpOnly cookie
// scoped to /api/v1/portal/auth, so a reload restores the session (at most 14 days after the last
// use and 30 days after sign-in; the server enforces both).

import type { AllergyState } from './allergies';
import { ApiError, request, requestFile } from './http';
import type { Locale } from '../i18n/I18n';
import { withTabLock } from '../lib/tabLock';

export interface LinkedClinic {
  id: number;
  name: string;
}

export interface PortalProfile {
  /** From the newest linked clinic; null when none is linked. */
  fullName: string | null;
  email: string;
  identityVerified: boolean;
  identityVerifiedAt: string | null;
  identityVerifiedClinic: string | null;
  clinics: LinkedClinic[];
  /** Whether the patient can share their record with a doctor here (D32). */
  recordSharing: boolean;
}

/** One clinic's answer. `state` says what the list means: an empty one is not "none". */
export interface PortalAllergies {
  clinic: string;
  state: AllergyState;
  allergies: { substance: string; reaction: string | null; recordedAt: string }[];
  noneKnownAt: string | null;
}

export type DisputeReason = 'I_DID_NOT_ATTEND' | 'ATTENDED_BUT_CONTENT_WRONG' | 'NOT_THIS_DOCTOR' | 'OTHER';

/** What the clinic said about a report. It never names a staff member. */
export interface PortalAnswer {
  kind: 'REPLY' | 'CORRECTION' | 'WITHDRAWAL';
  body: string;
  createdAt: string;
}

/** The patient's one check of one version: confirmed, or reported with a reason and maybe some words. */
export interface PortalReview {
  state: 'CONFIRMED' | 'DISPUTED';
  reason: DisputeReason | null;
  detail: string | null;
  reviewedAt: string;
  answers: PortalAnswer[];
}

/** A correction, shown under the visit it corrects. */
export interface PortalCorrection {
  id: number;
  doctorName: string;
  doctorSpecialty: string | null;
  diagnosis: string | null;
  hasNotes: boolean;
  /** Only on the visit's own page; the list says {@link hasNotes}. */
  notes: string | null;
  /** Null when the clinic withdrew this version. */
  reason: string | null;
  createdAt: string;
  review: PortalReview | null;
}

export interface PortalVisit {
  id: number;
  clinic: string;
  doctorName: string;
  doctorSpecialty: string | null;
  departmentName: string | null;
  visitDatetime: string;
  diagnosis: string | null;
  hasNotes: boolean;
  /** Only on the visit's own page; the list says {@link hasNotes}. */
  notes: string | null;
  /** Set when this corrects a visit that was voided, so it stands on its own. */
  correctionReason: string | null;
  createdAt: string;
  corrections: PortalCorrection[];
  review: PortalReview | null;
  /** The patient reported it and the clinic took it back: no clinical text is left to show. */
  withdrawn: boolean;
  /** Withdrawn, while another version of the same visit still stands. */
  versionOnly: boolean;
}

/** One time clinic staff opened or changed the record. It never names who, or the exact action. */
export interface PortalAccess {
  at: string;
  clinic: string;
  /** The person's jobs then; empty when none was recorded. */
  roles: string[];
  activity: string;
}

type Raw = Record<string, unknown>;

const text = (value: unknown): string | null => (value as string | null | undefined) ?? null;

function toReview(r: Raw): PortalReview {
  return {
    state: r.state as PortalReview['state'],
    reason: text(r.reason) as DisputeReason | null,
    detail: text(r.detail),
    reviewedAt: r.reviewed_at as string,
    answers: ((r.answers as Raw[] | undefined) ?? []).map((a) => ({
      kind: a.kind as PortalAnswer['kind'],
      body: a.body as string,
      createdAt: a.created_at as string,
    })),
  };
}

const review = (value: unknown): PortalReview | null => (value ? toReview(value as Raw) : null);

function toCorrection(r: Raw): PortalCorrection {
  return {
    id: r.id as number,
    doctorName: r.doctor_name as string,
    doctorSpecialty: text(r.doctor_specialty),
    diagnosis: text(r.diagnosis),
    hasNotes: r.has_notes === true,
    notes: text(r.notes),
    reason: text(r.reason),
    createdAt: r.created_at as string,
    review: review(r.review),
  };
}

function toVisit(r: Raw): PortalVisit {
  return {
    id: r.id as number,
    clinic: r.clinic as string,
    doctorName: r.doctor_name as string,
    doctorSpecialty: text(r.doctor_specialty),
    departmentName: text(r.department_name),
    visitDatetime: r.visit_datetime as string,
    diagnosis: text(r.diagnosis),
    hasNotes: r.has_notes === true,
    notes: text(r.notes),
    correctionReason: text(r.correction_reason),
    createdAt: r.created_at as string,
    corrections: ((r.corrections as Raw[] | undefined) ?? []).map(toCorrection),
    review: review(r.review),
    withdrawn: r.withdrawn === true,
    versionOnly: r.version_only === true,
  };
}

interface Issued {
  token: string;
}

let token: string | null = null;
/** One refresh at a time: two callers in the same moment share it instead of replaying the cookie. */
let inflight: Promise<boolean> | null = null;
// A refresh that fails for any reason counts as "no new token", so the caller sees the original 401.
const auth = { token: () => token, refresh: () => portalApi.refresh().catch(() => false) };
/** For the patient's other clients. */
export const portalAuth = auth;

export const portalApi = {
  hasSession: (): boolean => token !== null,
  /** Drops the in-memory token only; {@link logout} also ends the session on the server. */
  signOut(): void {
    token = null;
  },

  /** Exchanges the refresh cookie for a new token; false when the server refuses. Other failures are rethrown. */
  refresh(): Promise<boolean> {
    inflight ??= (async () => {
      try {
        token = (await withTabLock('carepath-portal-refresh', () => request<Issued>('POST', '/portal/auth/refresh'))).token;
        return true;
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) {
          token = null;
          return false;
        }
        throw err;
      } finally {
        inflight = null;
      }
    })();
    return inflight;
  },

  async setup(linkToken: string, email: string, password: string, turnstile?: string): Promise<void> {
    const body = { token: linkToken, email, password };
    token = (await request<Issued>('POST', '/portal/auth/setup', { body, turnstile })).token;
  },

  /** Signs in to the account the patient already has, from a doctor's link, and adds that clinic. */
  async addClinic(linkToken: string, email: string, password: string, turnstile?: string): Promise<void> {
    const body = { token: linkToken, email, password };
    token = (await request<Issued>('POST', '/portal/auth/link', { body, turnstile })).token;
  },

  async login(email: string, password: string, turnstile?: string): Promise<void> {
    token = (await request<Issued>('POST', '/portal/auth/login', { body: { email, password }, turnstile })).token;
  },

  /**
   * Drops the in-memory token, then ends the session on the server. Rejects when the server was not
   * reached: the cookie is then still good, and the caller must not call the patient signed out.
   */
  async logout(): Promise<void> {
    token = null;
    await request('POST', '/portal/auth/logout');
  },

  async me(): Promise<PortalProfile> {
    const r = await request<Record<string, unknown>>('GET', '/portal/me', auth);
    return {
      fullName: (r.full_name as string | null) ?? null,
      email: r.email as string,
      identityVerified: r.identity_verified === true,
      identityVerifiedAt: (r.identity_verified_at as string | null) ?? null,
      identityVerifiedClinic: (r.identity_verified_clinic as string | null) ?? null,
      clinics: (r.clinics as LinkedClinic[] | undefined) ?? [],
      recordSharing: r.record_sharing === true,
    };
  },

  /** Every visit the patient may read, newest first, without notes. */
  async visits(): Promise<PortalVisit[]> {
    return (await request<Raw[]>('GET', '/portal/visits', auth)).map(toVisit);
  },

  /** What each linked clinic has written about their allergies, in the order `me` lists the clinics. */
  async allergies(): Promise<PortalAllergies[]> {
    return (await request<Raw[]>('GET', '/portal/allergies', auth)).map((r) => ({
      clinic: r.clinic as string,
      state: r.state as AllergyState,
      allergies: (r.allergies as Raw[]).map((line) => ({
        substance: line.substance as string,
        reaction: text(line.reaction),
        recordedAt: line.recorded_at as string,
      })),
      noneKnownAt: text(r.none_known_at),
    }));
  },

  /** One visit with its notes; a 404 for any visit the patient may not read. */
  async visit(id: number): Promise<PortalVisit> {
    return toVisit(await request<Raw>('GET', `/portal/visits/${id}`, auth));
  },

  /** A page of the staff who opened or changed the record, newest first; no `nextCursor` on the last one. */
  async accessLog(cursor?: string): Promise<{ items: PortalAccess[]; nextCursor: string | null }> {
    const after = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    const page = await request<Raw>('GET', `/portal/access-log${after}`, auth);
    return {
      items: (page.items as Raw[]).map((r) => ({
        at: r.at as string,
        clinic: r.clinic as string,
        roles: r.roles as string[],
        activity: r.activity as string,
      })),
      nextCursor: text(page.next_cursor),
    };
  },

  /** Every visit that stands, with notes, as a PDF with labels in this language. */
  historyPdf(locale: Locale): Promise<{ blob: Blob; name: string }> {
    return requestFile(`/portal/history.pdf?lang=${locale.toUpperCase()}`, auth);
  },

  /** The patient's check of one version, by that version's own id. It can't be changed later. */
  async confirm(id: number): Promise<PortalReview> {
    return toReview(await request<Raw>('POST', `/portal/visits/${id}/confirm`, auth));
  },

  async dispute(id: number, body: { reason: DisputeReason; detail?: string }): Promise<PortalReview> {
    return toReview(await request<Raw>('POST', `/portal/visits/${id}/dispute`, { ...auth, body }));
  },
};
