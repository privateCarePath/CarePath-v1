// Clinical staff's patient calls: register, look up by national ID, search, open and edit. They
// ride on the staff session (./staff.ts). A national ID only ever travels in a POST body, never in
// a URL, so it cannot land in an access log, browser history or a Referer header.

import { ApiError, request } from './http';
import { staffAuth } from './staff';

export type IdentifierType = 'NATIONAL_ID' | 'PASSPORT';
export type Gender = 'M' | 'F';

export interface PatientSummary {
  id: number;
  fileNo: number;
  fullName: string;
  age: number | null;
  gender: string | null;
  phoneLast4: string | null;
}

export interface Patient {
  id: number;
  fileNo: number;
  fullName: string;
  identifierType: IdentifierType;
  passportNumber: string | null;
  birthDate: string | null;
  age: number | null;
  gender: string | null;
  birthGovernorate: string | null;
  phone: string | null;
  address: string | null;
  governorate: string | null;
  occupation: string | null;
  maritalStatus: string | null;
  emergencyContactName: string | null;
  emergencyContactPhone: string | null;
  emergencyContactRelation: string | null;
  bloodType: string | null;
  createdAt: string;
}

export interface NewPatient {
  identifierType: IdentifierType;
  nationalId?: string;
  passportNumber?: string;
  fullName: string;
  phone: string;
  address?: string;
  governorate?: string;
  adultAttested?: boolean;
  acknowledgeDuplicateWarning?: boolean;
}

/** A field left out stays as it is; an empty string clears it where it may be empty. */
export interface PatientPatch {
  fullName?: string;
  phone?: string;
  address?: string;
  governorate?: string;
  occupation?: string;
  maritalStatus?: string;
  emergencyContactName?: string;
  emergencyContactPhone?: string;
  emergencyContactRelation?: string;
  bloodType?: string;
}

export interface PatientSearch {
  q?: string;
  phone?: string;
  birthDate?: string;
  gender?: Gender;
  fileNo?: number;
}

export interface SearchResult {
  items: PatientSummary[];
  truncated: boolean;
}

export type Duplicate = { kind: 'exists'; match: PatientSummary } | { kind: 'possible'; candidates: PatientSummary[] };

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

const nullable = <T>(v: unknown): T | null => (v === undefined || v === null ? null : (v as T));

function toSummary(r: Raw): PatientSummary {
  return {
    id: r.id as number,
    fileNo: r.file_no as number,
    fullName: r.full_name as string,
    age: nullable<number>(r.age),
    gender: nullable<string>(r.gender),
    phoneLast4: nullable<string>(r.phone_last4),
  };
}

function toPatient(r: Raw): Patient {
  return {
    id: r.id as number,
    fileNo: r.file_no as number,
    fullName: r.full_name as string,
    identifierType: r.identifier_type as IdentifierType,
    passportNumber: nullable<string>(r.passport_number),
    birthDate: nullable<string>(r.birth_date),
    age: nullable<number>(r.age),
    gender: nullable<string>(r.gender),
    birthGovernorate: nullable<string>(r.birth_governorate),
    phone: nullable<string>(r.phone),
    address: nullable<string>(r.address),
    governorate: nullable<string>(r.governorate),
    occupation: nullable<string>(r.occupation),
    maritalStatus: nullable<string>(r.marital_status),
    emergencyContactName: nullable<string>(r.emergency_contact_name),
    emergencyContactPhone: nullable<string>(r.emergency_contact_phone),
    emergencyContactRelation: nullable<string>(r.emergency_contact_relation),
    bloodType: nullable<string>(r.blood_type),
    createdAt: r.created_at as string,
  };
}

const snake = (key: string) => key.replace(/[A-Z]/g, (c) => `_${c.toLowerCase()}`);

/** camelCase keys to snake_case, leaving out undefined so a PATCH carries only what changed. */
function toWire(input: object): Raw {
  const out: Raw = {};
  for (const [key, value] of Object.entries(input)) {
    if (value !== undefined) out[snake(key)] = value;
  }
  return out;
}

export const patientsApi = {
  async register(input: NewPatient): Promise<Patient> {
    return toPatient(await request<Raw>('POST', '/patients', { ...auth, body: toWire(input) }));
  },

  async lookup(nationalId: string): Promise<PatientSummary> {
    return toSummary(await request<Raw>('POST', '/patients/lookup', { ...auth, body: { national_id: nationalId } }));
  },

  async search(criteria: PatientSearch): Promise<SearchResult> {
    const params = new URLSearchParams();
    for (const [key, value] of Object.entries(toWire(criteria))) {
      if (value !== '' && value !== null) params.set(key, String(value));
    }
    const res = await request<Raw>('GET', `/patients/search?${params.toString()}`, auth);
    return { items: ((res.items as Raw[]) ?? []).map(toSummary), truncated: res.truncated === true };
  },

  async get(id: number): Promise<Patient> {
    return toPatient(await request<Raw>('GET', `/patients/${encodeURIComponent(id)}`, auth));
  },

  async update(id: number, patch: PatientPatch): Promise<Patient> {
    return toPatient(await request<Raw>('PATCH', `/patients/${encodeURIComponent(id)}`, { ...auth, body: toWire(patch) }));
  },
};

/** The existing patient (or likely matches) a registration ran into, or null for any other error. */
export function duplicateOf(error: unknown): Duplicate | null {
  if (!(error instanceof ApiError) || error.status !== 409) return null;
  const body = (error.body && typeof error.body === 'object' ? error.body : {}) as Raw;
  if (error.code === 'PATIENT_EXISTS' && body.match && typeof body.match === 'object') {
    return { kind: 'exists', match: toSummary(body.match as Raw) };
  }
  if (error.code === 'POSSIBLE_DUPLICATE' && Array.isArray(body.candidates)) {
    return { kind: 'possible', candidates: (body.candidates as Raw[]).map(toSummary) };
  }
  return null;
}
