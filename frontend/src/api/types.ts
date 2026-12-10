export interface Page<T> { items: T[]; page: number; size: number; total: number }

export type Gender = 'MALE' | 'FEMALE';
export interface Patient {
  id: string;
  mrn: string;
  fullName: string;
  nationalIdMasked: string | null;
  birthDate: string | null;
  age: number | null;
  gender: Gender | null;
  phone: string | null;
}

export type BedStatus = 'FREE' | 'OCCUPIED' | 'CLEANING' | 'RESERVED';
export interface Bed {
  id: string;
  code: string;
  bedClass: string;
  status: BedStatus;
  admissionId: string | null;
  patientName: string | null;
  patientMrn: string | null;
  admittedAt: string | null;
}
export interface Ward { id: string; name: string; floor: string | null; beds: Bed[] }

export type PayerType = 'CASH' | 'CONTRACT';
export interface BedRef { id: string; code: string; wardName: string | null }
export interface Admission {
  id: string;
  admissionNo: string;
  patient: Patient | null;
  bed: BedRef | null;
  attendingDoctor: string;
  reason: string;
  payerType: PayerType;
  contractName: string | null;
  status: 'ACTIVE' | 'DISCHARGED' | 'CANCELLED';
  admittedAt: string;
  endedAt: string | null;
}
export interface AdmissionDetail {
  admission: Admission;
  transfers: { from: BedRef | null; to: BedRef | null; reason: string; at: string }[];
}
export interface AdmissionRequest {
  id: string;
  patient: Patient | null;
  requestedDepartment: string;
  requestingDoctor: string | null;
  reason: string;
  status: 'PENDING' | 'ADMITTED' | 'CANCELLED';
  createdAt: string;
}
