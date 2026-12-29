import { useState, type FormEvent } from 'react';
import { appointmentsApi, type Appointment, type AppointmentDoctor } from '../../api/appointments';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { PatientName } from '../patients/PatientName';
import { useAuthLost } from '../patients/shared';
import { PlaceFields, type PlaceForm } from './PlaceFields';
import { canMove, canSwapFile, otherSteps, refusal, type Step } from './shared';

/**
 * What can be done with an appointment besides its next step: another day, doctor or time, and cancelling, not
 * coming, or taking a step back. `onOvertaken` closes it when somebody else changed the appointment first.
 */
export function ChangeDialog({
  row,
  doctors,
  today,
  onStep,
  onSwapFile,
  onMoved,
  onOvertaken,
  onClose,
}: {
  row: Appointment;
  doctors: AppointmentDoctor[];
  today: string;
  onStep: (step: Step) => void;
  onSwapFile: () => void;
  onMoved: (appointment: Appointment) => void;
  onOvertaken: (why: MessageKey) => void;
  onClose: () => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const stays = doctors.some((d) => d.id === row.doctorId && d.active);
  const [place, setPlace] = useState<PlaceForm>({
    doctorId: stays ? row.doctorId : null,
    day: row.day < today ? today : row.day,
    time: row.time ?? '',
  });
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    if (place.doctorId === null) return setFailure('today.chooseDoctor');
    if (!place.day) return setFailure('today.error.DAY');
    setBusy(true);
    setFailure(null);
    try {
      onMoved(await appointmentsApi.move(row, { ...place, doctorId: place.doctorId }));
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'APPOINTMENT_CHANGED' || code === 'APPOINTMENT_NOT_FOUND') onOvertaken(refusal(err));
      else setFailure(refusal(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={<PatientName name={row.fullName} />}>
      {canMove(row) && (
        <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
          <PlaceFields place={place} onChange={setPlace} doctors={doctors} today={today} />
          <p className="field-hint span-2">{t('today.moveHint')}</p>
          {failure && (
            <p className="form-error span-2" role="alert">
              {t(failure)}
            </p>
          )}
          <button type="submit" className="btn btn-primary span-2" disabled={busy} aria-busy={busy || undefined}>
            {busy ? t('today.moving') : t('today.move')}
          </button>
        </form>
      )}
      <div className="change-steps">
        {otherSteps(row, today).map((step) => (
          <button
            key={step.to}
            type="button"
            className={step.to === 'CANCELLED' ? 'btn btn-danger-outline' : 'btn btn-secondary'}
            disabled={busy}
            onClick={() => onStep(step)}
          >
            {t(step.label)}
          </button>
        ))}
        {canSwapFile(row, today) && (
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={onSwapFile}>
            {t('today.wrongFile')}
          </button>
        )}
      </div>
      <div className="dialog-actions">
        <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
          {t('admin.cancel')}
        </button>
      </div>
    </Dialog>
  );
}
