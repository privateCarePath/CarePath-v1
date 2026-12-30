// The clinic's appointments: a doctor's day, booking, the next step, moving. Every change names the version the
// screen showed, so the server can refuse one that somebody else overtook.

import { request } from './http';
import { staffAuth } from './staff';

export type AppointmentStatus = 'BOOKED' | 'WAITING' | 'WITH_DOCTOR' | 'DONE' | 'CANCELLED' | 'NO_SHOW';

export interface Appointment {
  id: number;
  doctorId: number;
  /** YYYY-MM-DD: the clinic's day, which ends at 05:00 in Cairo. */
  day: string;
  number: number;
  /** HH:mm. */
  time: string | null;
  status: AppointmentStatus;
  /** Null until someone without a file arrives. */
  patientId: number | null;
  fileNo: number | null;
  /** Null for a file whose patient nobody knows yet. */
  fullName: string | null;
  /** The whole mobile, only while there is no file. */
  phone: string | null;
  phoneLast4: string | null;
  note: string | null;
  /** One more with every change. */
  version: number;
  /** When they arrived, were called in, and were done or left. Null where it isn't known, or hasn't happened. */
  arrivedAt: string | null;
  calledAt: string | null;
  endedAt: string | null;
  /** Done, and nobody recorded a visit. Only on the doctor's own list. */
  withoutVisit: boolean;
}

export interface AppointmentDay {
  day: string;
  /** The clinic's day now, by the server's clock. */
  today: string;
  /** The id of whom "Next" would call. Null when nobody waits, and on any other day. */
  next: number | null;
  appointments: Appointment[];
}

export interface AppointmentDoctor {
  id: number;
  name: string;
  specialty: string | null;
  /** False: they left, and patients are still on their list. */
  active: boolean;
}

export interface Place {
  doctorId: number;
  day: string;
  time?: string;
}

/** Who a booking is for: a patient's file, or a name and a mobile. */
export type Booker = { patientId: number } | { fullName: string; phone: string };

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

const nullable = <T>(v: unknown): T | null => (v === undefined || v === null ? null : (v as T));

function toAppointment(r: Raw): Appointment {
  return {
    id: r.id as number,
    doctorId: r.doctor_id as number,
    day: r.day as string,
    number: r.number as number,
    time: nullable<string>(r.time),
    status: r.status as AppointmentStatus,
    patientId: nullable<number>(r.patient_id),
    fileNo: nullable<number>(r.file_no),
    fullName: nullable<string>(r.full_name),
    phone: nullable<string>(r.phone),
    phoneLast4: nullable<string>(r.phone_last4),
    note: nullable<string>(r.note),
    version: r.version as number,
    arrivedAt: nullable<string>(r.arrived_at),
    calledAt: nullable<string>(r.called_at),
    endedAt: nullable<string>(r.ended_at),
    withoutVisit: r.without_visit === true,
  };
}

const place = ({ doctorId, day, time }: Place): Raw => ({ doctor_id: doctorId, day, ...(time ? { time } : {}) });
const of = (id: number) => `/appointments/${encodeURIComponent(id)}`;

export const appointmentsApi = {
  /** The doctors whose lists this person may open. */
  async doctors(): Promise<AppointmentDoctor[]> {
    const rows = await request<Raw[]>('GET', '/appointments/doctors', auth);
    return rows.map((r) => ({
      id: r.id as number,
      name: r.name as string,
      specialty: nullable<string>(r.specialty),
      active: r.active === true,
    }));
  },

  /** One doctor's day; without a day, the clinic's today. */
  async day(doctorId: number, day: string | null): Promise<AppointmentDay> {
    const params = new URLSearchParams({ doctor_id: String(doctorId), ...(day ? { day } : {}) });
    const r = await request<Raw>('GET', `/appointments?${params.toString()}`, auth);
    return {
      day: r.day as string,
      today: r.today as string,
      next: nullable<number>(r.next),
      appointments: (r.appointments as Raw[]).map(toAppointment),
    };
  },

  async book(where: Place, who: Booker, note?: string): Promise<Appointment> {
    const patient = 'patientId' in who ? { patient_id: who.patientId } : { full_name: who.fullName, phone: who.phone };
    const body = { ...place(where), ...patient, ...(note ? { note } : {}) };
    return toAppointment(await request<Raw>('POST', '/appointments', { ...auth, body }));
  },

  /** A patient with a file is here: their booking with this doctor today, or a new number. */
  async arrive(doctorId: number, patientId: number): Promise<Appointment> {
    return toAppointment(await request<Raw>('POST', '/appointments/arrivals', { ...auth, body: { doctor_id: doctorId, patient_id: patientId } }));
  },

  /** Calls whoever is next now, who may be somebody else than the screen shows. */
  async callNext(doctorId: number): Promise<Appointment> {
    return toAppointment(await request<Raw>('POST', '/appointments/call-next', { ...auth, body: { doctor_id: doctorId } }));
  },

  /** `patientId`: the file just found or made for someone who arrives, in place of none or of a wrong one. */
  async step(seen: Appointment, to: AppointmentStatus, patientId?: number): Promise<Appointment> {
    const body = { version: seen.version, to, ...(patientId === undefined ? {} : { patient_id: patientId }) };
    return toAppointment(await request<Raw>('POST', `${of(seen.id)}/status`, { ...auth, body }));
  },

  /** Leaving the time out clears it. */
  async move(seen: Appointment, to: Place): Promise<Appointment> {
    return toAppointment(await request<Raw>('POST', `${of(seen.id)}/move`, { ...auth, body: { version: seen.version, ...place(to) } }));
  },
};
