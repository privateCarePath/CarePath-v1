import type { AppointmentDoctor } from '../../api/appointments';
import { TextField } from '../patients/TextField';
import { DoctorField } from './DoctorField';

export interface PlaceForm {
  /** Null when the doctor it stands with has left. */
  doctorId: number | null;
  day: string;
  time: string;
}

/** The day a year after this one, as the server counts it: 29 February becomes the 28th. */
export function aYearAfter(day: string): string {
  const [year, month, date] = day.split('-');
  return `${Number(year) + 1}-${month}-${month === '02' && date === '29' ? '28' : date}`;
}

/** Which doctor, day and time. Only doctors who can be booked, and no choice where there is one. */
export function PlaceFields({
  place,
  onChange,
  doctors,
  today,
}: {
  place: PlaceForm;
  onChange: (place: PlaceForm) => void;
  doctors: AppointmentDoctor[];
  today: string;
}) {
  return (
    <>
      <DoctorField value={place.doctorId} onChange={(doctorId) => onChange({ ...place, doctorId })} doctors={doctors} />
      <TextField half label="today.day" type="date" dir="ltr" min={today} max={aYearAfter(today)} value={place.day} onChange={(e) => onChange({ ...place, day: e.target.value })} />
      <TextField half label="today.time" type="time" dir="ltr" value={place.time} onChange={(e) => onChange({ ...place, time: e.target.value })} />
    </>
  );
}
