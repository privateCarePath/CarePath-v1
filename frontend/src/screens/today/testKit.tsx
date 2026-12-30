import { screen, waitFor, within } from '@testing-library/react';
import { expect } from 'vitest';
import { json, type Handler } from '../../test-backend';
import type { Locale } from '../../i18n/I18n';
import { openAs } from '../patients/testKit';

// What the tests of the Today page share: a doctor's day on the wire, and ways to find what it shows.

export const DOCTORS = '/api/v1/appointments/doctors';
export const BOOK = '/api/v1/appointments';
export const TODAY = '2026-12-29';
export const day = (doctor = 5, on?: string) => `/api/v1/appointments?doctor_id=${doctor}${on ? `&day=${on}` : ''}`;
export const step = (id: number) => `/api/v1/appointments/${id}/status`;
export const move = (id: number) => `/api/v1/appointments/${id}/move`;
export const FOUND = '/api/v1/patients/search?q=Omar+Adel&phone=01001234568';

export const MONA_DOC = { id: 5, name: 'Dr. Mona Adel', specialty: 'Cardiology', active: true };
export const KARIM = { id: 6, name: 'Dr. Karim Wahba', specialty: 'ENT', active: true };

export const row = (over: Record<string, unknown>) => ({
  id: 1, doctor_id: 5, day: TODAY, number: 1, status: 'BOOKED', patient_id: 41, file_no: 12, full_name: 'Ahmed Ali',
  phone_last4: '4567', version: 1, ...over,
});
export const AHMED = row({ time: '18:00', status: 'WITH_DOCTOR' });
export const SARA = row({ id: 2, number: 2, time: '17:20', status: 'WAITING', patient_id: 42, file_no: 13, full_name: 'Sara Hassan', note: 'Bring the scan', version: 4 });
export const OMAR = {
  id: 3, doctor_id: 5, day: TODAY, number: 3, status: 'BOOKED', full_name: 'Omar Adel', phone: '01001234568', version: 1,
};

/** The answer names whom "Next" would call: here, the first who waits. */
export const list = (rows: unknown[], on = TODAY) => () => {
  const next = on === TODAY ? (rows as { id: number; status: string }[]).find((r) => r.status === 'WAITING')?.id : undefined;
  return json(200, { day: on, today: TODAY, appointments: rows, ...(next === undefined ? {} : { next }) });
};

export function open(handlers: Record<string, Handler> = {}, types = ['RECEPTIONIST'], locale: Locale = 'en') {
  return openAs(types, '/staff/today', {
    [DOCTORS]: () => json(200, [MONA_DOC]),
    [day()]: list([AHMED, SARA, OMAR]),
    ...handlers,
  }, locale);
}

/** A patient's line in the list. The cards above it can name the same patient. */
export const line = (name: string) =>
  waitFor(() => {
    const found = [...document.querySelectorAll('tr')].find((tr) => tr.querySelector('bdi.appointment-name')?.textContent === name);
    if (!found) throw new Error(`${name} isn't on the list`);
    return found;
  });
/** "With you now" and "Next patient", above the list. */
export const card = (title: string) => screen.findByRole('region', { name: title });
export const names = (table: HTMLElement) =>
  within(table).getAllByRole('row').slice(1).map((r) => r.querySelector('bdi.appointment-name')!.textContent);
/** The line that says what happened; its names sit in elements of their own. */
export const said = (text: string) => waitFor(() => expect(document.querySelector('.today-said')).toHaveTextContent(text));
export const bodyOf = (init: RequestInit) => JSON.parse(init.body as string) as Record<string, unknown>;
