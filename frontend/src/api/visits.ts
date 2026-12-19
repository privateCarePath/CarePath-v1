// A patient's visits, for doctors: read the history, record a visit, correct one. Visits are
// append-only: a correction is a new row that the history nests under the visit it corrects.
// Times travel as ISO strings with their offset, never re-based, so a visit at 23:30 Cairo time
// stays on its own day.

import { request } from './http';
import { staffAuth } from './staff';

export interface Amendment {
  id: number;
  doctorName: string | null;
  doctorSpecialty: string | null;
  visitDatetime: string;
  diagnosis: string | null;
  notes: string | null;
  amendmentReason: string;
  createdAt: string;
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

  async amend(visitId: number, input: VisitCorrection): Promise<Visit> {
    return toVisit(await request<Raw>('POST', `/visits/${encodeURIComponent(visitId)}/amend`, { ...auth, body: toWire(input) }));
  },
};
