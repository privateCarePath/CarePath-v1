import { useId, useRef, useState, type FormEvent } from 'react';
import { appointmentsApi, type Appointment, type AppointmentDoctor, type Booker } from '../../api/appointments';
import type { PatientSummary } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { holdsLongNumber, normalizePhone } from '../../lib/normalize';
import { MOBILE, useAuthLost } from '../patients/shared';
import { TextField } from '../patients/TextField';
import { FindFile } from './FindFile';
import { PlaceFields, type PlaceForm } from './PlaceFields';
import { refusal } from './shared';

type Errors = Partial<Record<'name' | 'phone' | 'note', MessageKey>>;

/** Books a patient who has a file, or someone who phones and only gives a name and a mobile. */
export function BookDialog({
  start,
  doctors,
  today,
  onBooked,
  onClose,
}: {
  start: PlaceForm;
  doctors: AppointmentDoctor[];
  today: string;
  onBooked: (appointment: Appointment) => void;
  onClose: () => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const who = useId();
  const [place, setPlace] = useState(start);
  const [isNew, setIsNew] = useState(false);
  const [chosen, setChosen] = useState<PatientSummary | null>(null);
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [note, setNote] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const change = useRef<HTMLButtonElement>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const found: Errors = {};
    const fullName = name.trim();
    const mobile = normalizePhone(phone);
    if (isNew) {
      if (fullName.length < 2) found.name = 'patients.form.nameInvalid';
      else if (holdsLongNumber(fullName)) found.name = 'patients.noId.longNumber';
      if (!MOBILE.test(mobile)) found.phone = 'patients.search.phoneInvalid';
    }
    if (holdsLongNumber(note)) found.note = 'patients.noId.longNumber';
    setErrors(found);
    const missing =
      !isNew && !chosen ? 'today.choosePatient' : place.doctorId === null ? 'today.chooseDoctor' : !place.day ? 'today.error.DAY' : null;
    setFailure(missing);
    if (Object.keys(found).length > 0 || missing || place.doctorId === null) return;

    const booker: Booker = !isNew && chosen ? { patientId: chosen.id } : { fullName, phone: mobile };
    setBusy(true);
    try {
      onBooked(await appointmentsApi.book({ ...place, doctorId: place.doctorId }, booker, note.trim()));
    } catch (err) {
      if (!onAuthLost(err)) setFailure(refusal(err));
    } finally {
      setBusy(false);
    }
  }

  const choice = (value: boolean, label: MessageKey) => (
    <label className="check">
      <input
        type="radio"
        name={who}
        checked={isNew === value}
        onChange={() => {
          setIsNew(value);
          setFailure(null);
        }}
      />
      {t(label)}
    </label>
  );

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} variant="sheet" title={t('today.bookTitle')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        <fieldset className="checks span-2">
          <legend>{t('today.who')}</legend>
          {choice(false, 'today.hasFile')}
          {choice(true, 'today.newHere')}
        </fieldset>
        {isNew ? (
          <>
            <TextField label="patients.form.name" error={errors.name} value={name} maxLength={200} autoComplete="off" onChange={(e) => setName(e.target.value)} />
            <TextField label="patients.form.phone" error={errors.phone} dir="ltr" inputMode="tel" value={phone} maxLength={20} autoComplete="off" onChange={(e) => setPhone(e.target.value)}>
              <span className="field-hint">{t('today.newHint')}</span>
            </TextField>
          </>
        ) : chosen ? (
          <div className="notice notice-accent span-2 chosen-file">
            <p>
              <T k="today.chosen" vars={{ name: chosen.fullName ?? t('patients.noId.unidentified'), n: chosen.fileNo }} />
            </p>
            <button ref={change} type="button" className="btn btn-secondary btn-sm" onClick={() => setChosen(null)}>
              {t('today.chooseOther')}
            </button>
          </div>
        ) : (
          <FindFile
            pick="today.choose"
            onPick={(patient) => {
              setChosen(patient);
              setFailure(null);
              // The button that was pressed is gone.
              setTimeout(() => change.current?.focus());
            }}
          />
        )}
        <PlaceFields place={place} onChange={setPlace} doctors={doctors} today={today} />
        <TextField label="today.note" error={errors.note} value={note} maxLength={300} autoComplete="off" onChange={(e) => setNote(e.target.value)} />
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
            {busy ? t('today.booking') : t('today.book')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
