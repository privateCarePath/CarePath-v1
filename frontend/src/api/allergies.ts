// A patient's allergies. The server says in `state` what the list means, so no screen works it out from
// an empty one, and every change answers with the whole new list.

import { request } from './http';
import { toFileRef, type FileRef } from './patients';
import { staffAuth } from './staff';

export type AllergyKind = 'ALLERGY' | 'NONE_KNOWN';
export type AllergyState = 'LISTED' | 'NONE_KNOWN' | 'NOT_RECORDED';
export type AllergyEnding = 'CORRECTED' | 'REMOVED' | 'OUTDATED';

export interface AllergyLine {
  id: number;
  /** Null for "no known allergies". */
  substance: string | null;
  reaction: string | null;
  recordedBy: string | null;
  recordedAs: string;
  recordedAt: string;
  /** The emergency file it was written in, when a doctor linked that one to this patient's file. */
  fromFile: FileRef | null;
}

export interface EarlierAllergy extends AllergyLine {
  kind: AllergyKind;
  ending: AllergyEnding;
  /** Who ended it, when and why: null when an allergy written later outdated a "none known". */
  endedBy: string | null;
  endedAt: string | null;
  reason: string | null;
}

export interface AllergyList {
  state: AllergyState;
  /** Those that stand, oldest first. */
  allergies: AllergyLine[];
  noneKnown: AllergyLine | null;
  /** Newest first, 100 at most. */
  earlier: EarlierAllergy[];
  /** How many there are, sent or not. */
  earlierTotal: number;
}

export interface AllergyInput {
  substance: string;
  reaction?: string;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

const nullable = <T>(v: unknown): T | null => (v === undefined || v === null ? null : (v as T));

function toLine(r: Raw): AllergyLine {
  return {
    id: r.id as number,
    substance: nullable<string>(r.substance),
    reaction: nullable<string>(r.reaction),
    recordedBy: nullable<string>(r.recorded_by),
    recordedAs: r.recorded_as as string,
    recordedAt: r.recorded_at as string,
    fromFile: r.from_file ? toFileRef(r.from_file as Raw) : null,
  };
}

function toEarlier(r: Raw): EarlierAllergy {
  return {
    ...toLine(r),
    kind: r.kind as AllergyKind,
    ending: r.ending as AllergyEnding,
    endedBy: nullable<string>(r.ended_by),
    endedAt: nullable<string>(r.ended_at),
    reason: nullable<string>(r.reason),
  };
}

function toList(r: Raw): AllergyList {
  return {
    state: r.state as AllergyState,
    allergies: (r.allergies as Raw[]).map(toLine),
    noneKnown: r.none_known ? toLine(r.none_known as Raw) : null,
    earlier: (r.earlier as Raw[]).map(toEarlier),
    earlierTotal: r.earlier_total as number,
  };
}

const ofPatient = (patientId: number) => `/patients/${encodeURIComponent(patientId)}/allergies`;
const ofLine = (id: number) => `/allergies/${encodeURIComponent(id)}`;

export const allergiesApi = {
  async list(patientId: number): Promise<AllergyList> {
    return toList(await request<Raw>('GET', ofPatient(patientId), auth));
  },

  async add(patientId: number, input: AllergyInput): Promise<AllergyList> {
    return toList(await request<Raw>('POST', ofPatient(patientId), { ...auth, body: input }));
  },

  /** The patient was asked, and knows of none. */
  async noneKnown(patientId: number): Promise<AllergyList> {
    return toList(await request<Raw>('POST', `${ofPatient(patientId)}/none-known`, auth));
  },

  async correct(id: number, input: AllergyInput & { reason: string }): Promise<AllergyList> {
    return toList(await request<Raw>('POST', `${ofLine(id)}/correct`, { ...auth, body: input }));
  },

  async remove(id: number, reason: string): Promise<AllergyList> {
    return toList(await request<Raw>('POST', `${ofLine(id)}/remove`, { ...auth, body: { reason } }));
  },
};
