// The platform operator's checks of doctors' syndicate licences: who waits, one request, and the decisions.

import { request } from './http';
import type { Syndicate } from './licence';
import { platformAuth as auth, type ClinicStatus } from './platform';

/** The four lists. */
export const DOCTOR_LISTS = ['PENDING', 'VERIFIED', 'REJECTED', 'WITHDRAWN'] as const;
export type DoctorList = (typeof DOCTOR_LISTS)[number];
/** REPLACED: the doctor sent another number while this one waited. */
export type LicenceState = DoctorList | 'REPLACED';

export interface DoctorRow {
  /** The request's, not the doctor's. */
  id: number;
  fullName: string;
  clinicName: string;
  specialty: string | null;
  syndicate: Syndicate;
  number: string;
  sentAt: string;
}

export interface DoctorPage {
  items: DoctorRow[];
  waiting: number;
  nextCursor: string | null;
}

export type DoctorAction = 'SENT' | 'DOCTOR_VERIFY' | 'DOCTOR_REJECT' | 'DOCTOR_WITHDRAW';

export interface DoctorRequest {
  id: number;
  state: LicenceState;
  fullName: string;
  email: string;
  specialty: string | null;
  clinic: { id: number; name: string; phone: string | null; status: ClinicStatus };
  syndicate: Syndicate;
  number: string;
  sentAt: string;
  /** Other logins with this syndicate and number. */
  sameNumber: { id: number; fullName: string; clinicName: string; status: LicenceState }[];
  /** Everything this login sent and what was decided, newest first. */
  history: { action: DoctorAction; at: string; syndicate: Syndicate; number: string; reason: string | null }[];
}

type Raw = Record<string, unknown>;

const DOCTORS = '/platform/doctors';
/** Both are needed to verify (LIC-10); the server checks that too. */
const CHECKS = ['REGISTER', 'CARD'];

function toRequest(r: Raw): DoctorRequest {
  const clinic = r.clinic as Raw;
  return {
    id: r.id as number,
    state: r.state as LicenceState,
    fullName: r.full_name as string,
    email: r.email as string,
    specialty: (r.specialty as string | undefined) ?? null,
    clinic: {
      id: clinic.id as number,
      name: clinic.name as string,
      phone: (clinic.phone as string | undefined) ?? null,
      status: clinic.status as ClinicStatus,
    },
    syndicate: r.syndicate as Syndicate,
    number: r.number as string,
    sentAt: r.sent_at as string,
    sameNumber: ((r.same_number as Raw[] | undefined) ?? []).map((s) => ({
      id: s.id as number,
      fullName: s.full_name as string,
      clinicName: s.clinic_name as string,
      status: s.status as LicenceState,
    })),
    history: ((r.history as Raw[] | undefined) ?? []).map((h) => ({
      action: h.action as DoctorAction,
      at: h.at as string,
      syndicate: h.syndicate as Syndicate,
      number: h.number as string,
      reason: (h.reason as string | undefined) ?? null,
    })),
  };
}

const decide = async (id: number, verb: string, body: object) =>
  toRequest(await request<Raw>('POST', `${DOCTORS}/${id}/${verb}`, { ...auth, body }));

export const platformDoctorsApi = {
  async list(status: DoctorList, cursor?: string): Promise<DoctorPage> {
    const more = cursor ? `&cursor=${encodeURIComponent(cursor)}` : '';
    const r = await request<Raw>('GET', `${DOCTORS}?status=${status}${more}`, auth);
    return {
      items: (r.items as Raw[]).map((d) => ({
        id: d.id as number,
        fullName: d.full_name as string,
        clinicName: d.clinic_name as string,
        specialty: (d.specialty as string | undefined) ?? null,
        syndicate: d.syndicate as Syndicate,
        number: d.number as string,
        sentAt: d.sent_at as string,
      })),
      waiting: r.waiting as number,
      nextCursor: (r.next_cursor as string | undefined) ?? null,
    };
  },

  async doctor(id: number): Promise<DoctorRequest> {
    return toRequest(await request<Raw>('GET', `${DOCTORS}/${id}`, auth));
  },

  verify: (id: number) => decide(id, 'verify', { checks: CHECKS }),
  reject: (id: number, reason: string) => decide(id, 'reject', { reason }),
  withdraw: (id: number, reason: string) => decide(id, 'withdraw', { reason }),
};
