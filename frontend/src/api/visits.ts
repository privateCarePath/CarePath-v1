// A patient's visits, for doctors: read the history, record a visit, correct one, answer a report. Visits are
// append-only: a correction is a new row that the history nests under the visit it corrects.
// Times travel as ISO strings with their offset, never re-based, so a visit at 23:30 Cairo time
// stays on its own day.

import { request } from './http';
import { toFileRef, type FileRef } from './patients';
import { staffAuth } from './staff';

export type DisputeReason = 'I_DID_NOT_ATTEND' | 'ATTENDED_BUT_CONTENT_WRONG' | 'NOT_THIS_DOCTOR' | 'OTHER';

export interface DisputeAnswer {
  id: number;
  kind: 'REPLY' | 'CORRECTION' | 'WITHDRAWAL';
  body: string;
  authorName: string | null;
  createdAt: string;
}

/** What the patient said about one version, and what the clinic answered. */
export interface VisitReview {
  state: 'CONFIRMED' | 'DISPUTED';
  reason: DisputeReason | null;
  detail: string | null;
  reviewedAt: string;
  answers: DisputeAnswer[];
  /** Another patient wrote it, while the file was linked to theirs by mistake. */
  linkUndone: boolean;
}

export interface VisitVoid {
  reason: string;
  voidedAt: string;
}

export interface Amendment {
  id: number;
  doctorName: string | null;
  doctorSpecialty: string | null;
  visitDatetime: string;
  diagnosis: string | null;
  notes: string | null;
  amendmentReason: string;
  createdAt: string;
  review: VisitReview | null;
  /** Set only on a voided version the patient reported: other voided versions aren't sent. */
  voided: VisitVoid | null;
}

export interface Visit {
  id: number;
  /** Set on a correction listed on its own because the visit it corrects was voided. */
  amendsVisitId: number | null;
  doctorName: string | null;
  doctorSpecialty: string | null;
  departmentName: string | null;
  visitDatetime: string;
  diagnosis: string | null;
  notes: string | null;
  amendmentReason: string | null;
  patientVisible: boolean;
  createdAt: string;
  amendments: Amendment[];
  review: VisitReview | null;
  voided: VisitVoid | null;
  /** The emergency file it was recorded in, when a doctor linked that one to this patient's file. */
  fromFile: FileRef | null;
}

export interface NewVisit {
  visitDatetime?: string;
  diagnosis?: string;
  notes?: string;
  patientVisible: boolean;
}

export interface VisitCorrection {
  diagnosis?: string;
  notes?: string;
  amendmentReason: string;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

const nullable = <T>(v: unknown): T | null => (v === undefined || v === null ? null : (v as T));

export function toAnswer(r: Raw): DisputeAnswer {
  return {
    id: r.id as number,
    kind: r.kind as DisputeAnswer['kind'],
    body: r.body as string,
    authorName: nullable<string>(r.author_name),
    createdAt: r.created_at as string,
  };
}

function toReview(r: Raw | null): VisitReview | null {
  if (!r) return null;
  return {
    state: r.state as VisitReview['state'],
    reason: nullable<DisputeReason>(r.reason),
    detail: nullable<string>(r.detail),
    reviewedAt: r.reviewed_at as string,
    answers: Array.isArray(r.answers) ? (r.answers as Raw[]).map(toAnswer) : [],
    linkUndone: r.link_undone === true,
  };
}

function toVoid(r: Raw | null): VisitVoid | null {
  return r ? { reason: r.reason as string, voidedAt: r.voided_at as string } : null;
}

function toAmendment(r: Raw): Amendment {
  return {
    id: r.id as number,
    doctorName: nullable<string>(r.doctor_name),
    doctorSpecialty: nullable<string>(r.doctor_specialty),
    visitDatetime: r.visit_datetime as string,
    diagnosis: nullable<string>(r.diagnosis),
    notes: nullable<string>(r.notes),
    amendmentReason: r.amendment_reason as string,
    createdAt: r.created_at as string,
    review: toReview(nullable<Raw>(r.review)),
    voided: toVoid(nullable<Raw>(r.voided)),
  };
}

function toVisit(r: Raw): Visit {
  return {
    id: r.id as number,
    amendsVisitId: nullable<number>(r.amends_visit_id),
    doctorName: nullable<string>(r.doctor_name),
    doctorSpecialty: nullable<string>(r.doctor_specialty),
    departmentName: nullable<string>(r.department_name),
    visitDatetime: r.visit_datetime as string,
    diagnosis: nullable<string>(r.diagnosis),
    notes: nullable<string>(r.notes),
    amendmentReason: nullable<string>(r.amendment_reason),
    patientVisible: r.patient_visible === true,
    createdAt: r.created_at as string,
    amendments: Array.isArray(r.amendments) ? (r.amendments as Raw[]).map(toAmendment) : [],
    review: toReview(nullable<Raw>(r.review)),
    voided: toVoid(nullable<Raw>(r.voided)),
    fromFile: r.from_file ? toFileRef(r.from_file as Raw) : null,
  };
}

const snake = (key: string) => key.replace(/[A-Z]/g, (c) => `_${c.toLowerCase()}`);

/** camelCase keys to snake_case, leaving out undefined fields. */
function toWire(input: object): Raw {
  const out: Raw = {};
  for (const [key, value] of Object.entries(input)) {
    if (value !== undefined) out[snake(key)] = value;
  }
  return out;
}

export const visitsApi = {
  async list(patientId: number): Promise<Visit[]> {
    const rows = await request<Raw[]>('GET', `/patients/${encodeURIComponent(patientId)}/visits`, auth);
    return (rows ?? []).map(toVisit);
  },

  async record(patientId: number, input: NewVisit): Promise<Visit> {
    return toVisit(
      await request<Raw>('POST', `/patients/${encodeURIComponent(patientId)}/visits`, { ...auth, body: toWire(input) }),
    );
  },

  /** A reply on the report about one version. */
  async answer(visitId: number, body: string): Promise<DisputeAnswer> {
    return toAnswer(
      await request<Raw>('POST', `/visits/${encodeURIComponent(visitId)}/dispute/responses`, { ...auth, body: { body } }),
    );
  },

  async amend(visitId: number, input: VisitCorrection): Promise<Visit> {
    return toVisit(await request<Raw>('POST', `/visits/${encodeURIComponent(visitId)}/amend`, { ...auth, body: toWire(input) }));
  },
};
