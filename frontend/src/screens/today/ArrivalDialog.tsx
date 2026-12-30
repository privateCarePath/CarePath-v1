import { useRef, useState, type FormEvent } from 'react';
import { appointmentsApi, type Appointment, type AppointmentDoctor } from '../../api/appointments';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { NewPatientDialog } from '../patients/NewPatientDialog';
import { PatientName } from '../patients/PatientName';
import { useAuthLost } from '../patients/shared';
import { ChosenFile, type Chosen } from './ChosenFile';
import { DoctorField } from './DoctorField';
import { refusal } from './shared';

/** Said of the list on screen elsewhere; here another doctor may be chosen, and another day is no use. */
const HERE: Record<string, MessageKey> = {
  APPOINTMENT_EXISTS: 'today.arrival.EXISTS',
  APPOINTMENT_LIST_FULL: 'today.arrival.FULL',
};

/**
 * Somebody walks in: their file, or a new one, then the doctor, then the number to tell them. Someone who is booked
 * with that doctor today keeps the number they have.
 */
export function ArrivalDialog({
  startWith,
  doctors,
  onAsked,
  onClose,
}: {
  startWith: number | null;
  doctors: AppointmentDoctor[];
  /** Answered or refused, the list may have changed: the answer to an earlier press can have got lost. */
  onAsked: () => void;
  onClose: (arrived: Appointment | null) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const [registering, setRegistering] = useState(false);
  const [chosen, setChosen] = useState<Chosen | null>(null);
  const [doctorId, setDoctorId] = useState(startWith);
  const [arrived, setArrived] = useState<Appointment | null>(null);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const close = useRef<HTMLButtonElement>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    if (chosen === null) return setFailure('today.choosePatient');
    if (doctorId === null) return setFailure('today.chooseDoctor');
    setBusy(true);
    setFailure(null);
    try {
      setArrived(await appointmentsApi.arrive(doctorId, chosen.id));
      // The button that was pressed is gone.
      setTimeout(() => close.current?.focus());
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(HERE[codeOf(err)] ?? refusal(err));
    } finally {
      setBusy(false);
    }
    onAsked();
  }

  if (registering) {
    return (
      <NewPatientDialog
        onClose={() => setRegistering(false)}
        onPatient={(patient) => {
          setChosen(patient);
          setFailure(null);
          setRegistering(false);
        }}
      />
    );
  }
  return (
    <Dialog open onClose={() => !busy && onClose(arrived)} busy={busy} variant="sheet" title={t('today.patientArrived')}>
      {/* Here from the start, so that the number is read out when it comes. */}
      <div role="status">
        {arrived && (
          <div className="arrival">
            <p>
              <PatientName name={arrived.fullName} />
            </p>
            <p className="arrival-number">
              <bdi>{doctors.find((d) => d.id === arrived.doctorId)?.name}</bdi>
              {' · '}
              <strong>{arrived.number}</strong>
            </p>
          </div>
        )}
      </div>
      {arrived ? (
        <div className="dialog-actions">
          <button ref={close} type="button" className="btn btn-primary" onClick={() => onClose(arrived)}>
            {t('admin.close')}
          </button>
        </div>
      ) : (
        <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
          <ChosenFile
            chosen={chosen}
            onChange={(patient) => {
              setChosen(patient);
              setFailure(null);
            }}
          />
          {chosen === null && (
            <button type="button" className="btn btn-secondary span-2" onClick={() => setRegistering(true)}>
              {t('today.registerNew')}
            </button>
          )}
          <DoctorField value={doctorId} onChange={setDoctorId} doctors={doctors} />
          {failure && (
            <p className="form-error span-2" role="alert">
              {t(failure)}
            </p>
          )}
          <div className="dialog-actions span-2">
            <button type="button" className="btn btn-secondary" onClick={() => onClose(null)} disabled={busy}>
              {t('admin.cancel')}
            </button>
            <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
              {busy ? t('today.arriving') : t('today.patientArrived')}
            </button>
          </div>
        </form>
      )}
    </Dialog>
  );
}
