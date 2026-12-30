import { useId } from 'react';
import type { AppointmentDoctor } from '../../api/appointments';
import { useI18n } from '../../i18n/I18n';

/** Which doctor, of those who take patients. Not asked where there is only one. */
export function DoctorField({
  value,
  onChange,
  doctors,
}: {
  /** Null when the doctor it stood with has left. */
  value: number | null;
  onChange: (doctorId: number) => void;
  doctors: AppointmentDoctor[];
}) {
  const { t } = useI18n();
  const id = useId();
  const active = doctors.filter((d) => d.active);
  if (active.length <= 1 && value !== null) return null;
  return (
    <div className="field span-2">
      <label className="field-label" htmlFor={id}>
        {t('today.doctor')}
      </label>
      <select id={id} className="input" value={value ?? ''} onChange={(e) => onChange(Number(e.target.value))}>
        {value === null && (
          <option value="" disabled>
            {t('today.chooseDoctor')}
          </option>
        )}
        {active.map((d) => (
          <option key={d.id} value={d.id}>
            {d.name}
          </option>
        ))}
      </select>
    </div>
  );
}
