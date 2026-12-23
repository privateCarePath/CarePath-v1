// Clinical staff's patient calls: register, open a file without an ID and add the ID later, look up by
// national ID, search, open and edit. They ride on the staff session (./staff.ts). A national ID only ever travels in a POST body, never in
// a URL, so it cannot land in an access log, browser history or a Referer header.

import { ApiError, request } from './http';
import { staffAuth } from './staff';

export type IdType = 'NATIONAL_ID' | 'PASSPORT';
/** `NONE`: the file was opened without an ID and still waits for one. */
export type IdentifierType = IdType | 'NONE';
export type Gender = 'M' | 'F';

export interface PatientSummary {
  id: number;
  fileNo: number;
  /** Null while nobody knows it: only on a file without an ID. */
  fullName: string | null;
  age: number | null;
  gender: string | null;
  phoneLast4: string | null;
  identifierType: IdentifierType;
}

/** Another file of the same patient, by its id and the number on paper. */
export interface FileRef {
  id: number;
  fileNo: number;
}

export interface Patient {
  id: number;
  fileNo: number;
  fullName: string | null;
  identifierType: IdentifierType;
  /** What tells an unknown patient apart; only on a file without an ID. */
  description: string | null;
  /** The patient's own file, once a doctor linked this one to it. */
  linkedTo: FileRef | null;
  /** The files opened without an ID that a doctor linked to this one. */
  linkedFiles: FileRef[];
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

/** A person with their ID: what registering and adding the ID to a file both take. */
export interface IdentifiedPerson {
  identifierType: IdType;
  nationalId?: string;
  passportNumber?: string;
  fullName: string;
  phone: string;
  adultAttested?: boolean;
  acknowledgeDuplicateWarning?: boolean;
}

export interface NewPatient extends IdentifiedPerson {
  address?: string;
  governorate?: string;
}

/** Whatever is known about someone with no ID, which may be nothing. */
export interface NewWithoutId {
  fullName?: string;
  phone?: string;
  gender?: Gender;
  description?: string;
  acknowledgeDuplicateWarning?: boolean;
}

/** A file that waits for its patient's ID. */
export interface WaitingPatient extends FileRef {
  fullName: string | null;
  gender: string | null;
  description: string | null;
  createdAt: string;
}

export interface WaitingPage {
  items: WaitingPatient[];
  total: number;
  nextCursor: string | null;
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
  /** This and the description change only on a file without an ID. */
  gender?: string;
  description?: string;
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
    fullName: nullable<string>(r.full_name),
    age: nullable<number>(r.age),
    gender: nullable<string>(r.gender),
    phoneLast4: nullable<string>(r.phone_last4),
    identifierType: r.identifier_type as IdentifierType,
  };
}

export const toFileRef = (r: Raw): FileRef => ({ id: r.id as number, fileNo: r.file_no as number });

function toWaiting(r: Raw): WaitingPatient {
  return {
    ...toFileRef(r),
    fullName: nullable<string>(r.full_name),
    gender: nullable<string>(r.gender),
    description: nullable<string>(r.description),
    createdAt: r.created_at as string,
  };
}

function toPatient(r: Raw): Patient {
  return {
    id: r.id as number,
    fileNo: r.file_no as number,
    fullName: nullable<string>(r.full_name),
    identifierType: r.identifier_type as IdentifierType,
    description: nullable<string>(r.description),
    linkedTo: r.linked_to ? toFileRef(r.linked_to as Raw) : null,
    linkedFiles: ((r.linked_files as Raw[] | undefined) ?? []).map(toFileRef),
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

  /** Opens a file for someone with no ID. */
  async openWithoutId(input: NewWithoutId): Promise<Patient> {
    return toPatient(await request<Raw>('POST', '/patients/without-id', { ...auth, body: toWire(input) }));
  },

  /** The files that wait for an ID, newest first; `cursor` is the page before's `nextCursor`. */
  async waiting(cursor?: string): Promise<WaitingPage> {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    const res = await request<Raw>('GET', `/patients/without-id${query}`, auth);
    return {
      items: ((res.items as Raw[]) ?? []).map(toWaiting),
      total: res.total as number,
      nextCursor: nullable<string>(res.next_cursor),
    };
  },

  /** Gives a file that waits for one its patient's ID. */
  async addIdentity(id: number, input: IdentifiedPerson): Promise<Patient> {
    return toPatient(
      await request<Raw>('POST', `/patients/${encodeURIComponent(id)}/identity`, { ...auth, body: toWire(input) }),
    );
  },

  /** Says that a file opened without an ID is the same person as `mainPatientId`. Doctors only. */
  async link(id: number, mainPatientId: number): Promise<Patient> {
    return toPatient(
      await request<Raw>('POST', `/patients/${encodeURIComponent(id)}/link`, { ...auth, body: { main_patient_id: mainPatientId } }),
    );
  },

  async unlink(id: number): Promise<Patient> {
    return toPatient(await request<Raw>('POST', `/patients/${encodeURIComponent(id)}/unlink`, auth));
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
