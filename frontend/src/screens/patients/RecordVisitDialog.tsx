import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { visitsApi } from '../../api/visits';
import { Dialog } from '../../components/admin/Dialog';
import { NoteBox } from '../../components/admin/NoteBox';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { AllergyAnswer } from './AllergyAnswer';
import { useAuthLost } from './shared';
import type { Allergies } from './useAllergies';
import { DIAGNOSIS_MAX, NOTES_MAX, localNow, visitErrorKey, withOffset } from './visitShared';

/**
 * Records a visit under the signed-in doctor's name. Save stays disabled while the request is in
 * flight, so one press writes one visit. The allergies stand at its top, read again when it opens, because
 * the file may have been open for a while; if that fails it says so, and the visit can still be saved.
 */
export function RecordVisitDialog({
  patientId,
  allergies,
  onClose,
  onSaved,
}: {
  patientId: number;
  allergies: Allergies;
  onClose: () => void;
  onSaved: () => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const base = useId();
  const [opened] = useState(localNow);
  const [when, setWhen] = useState(opened);
  const [diagnosis, setDiagnosis] = useState('');
  const [notes, setNotes] = useState('');
  const [hidden, setHidden] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  const { refresh } = allergies;
  useEffect(() => void refresh(), [refresh]);

  // Not on "Try again", which stands above the form after a reading that failed.
  const date = useRef<HTMLInputElement>(null);
  useEffect(() => date.current?.focus(), []);

  const empty = diagnosis.trim() === '' && notes.trim() === '';

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || empty) return;
    setBusy(true);
    setFailure(null);
    try {
      await visitsApi.record(patientId, {
        // Untouched, the time is left to the server's clock, so a fast PC clock cannot make it "future".
        visitDatetime: when && when !== opened ? withOffset(when) : undefined,
        diagnosis: diagnosis.trim() || undefined,
        notes: notes.trim() || undefined,
        patientVisible: !hidden,
      });
      onSaved();
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(visitErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t('patients.visits.record')}>
      <section className="visit-allergies" aria-labelledby={`${base}-allergies`}>
        <div className="visit-allergies-head">
          <h3 id={`${base}-allergies`} className="visit-allergies-title">
            {t('allergies.title')}
          </h3>
          <span role="status" className="text-muted">
            {allergies.reading && allergies.load !== 'loading' && t('allergies.checking')}
          </span>
        </div>
        <AllergyAnswer load={allergies.load} onRetry={() => void allergies.reload()} />
      </section>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-when`}>
            {t('patients.visits.datetime')}
          </label>
          <input
            ref={date}
            id={`${base}-when`}
            className="input"
            type="datetime-local"
            dir="ltr"
            value={when}
            max={localNow()}
            onChange={(e) => setWhen(e.target.value)}
          />
        </div>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-diagnosis`}>
            {t('patients.visits.diagnosis')}
          </label>
          <NoteBox
            id={`${base}-diagnosis`}
            rows={2}
            maxLength={DIAGNOSIS_MAX}
            value={diagnosis}
            onChange={(e) => setDiagnosis(e.target.value)}
          />
        </div>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-notes`}>
            {t('patients.visits.notes')}
          </label>
          <NoteBox
            id={`${base}-notes`}
            rows={5}
            maxLength={NOTES_MAX}
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
          />
        </div>
        <div className="span-2">
          <label className="check">
            <input type="checkbox" checked={hidden} onChange={(e) => setHidden(e.target.checked)} />
            {t('patients.visits.hideFromPatient')}
          </label>
        </div>
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('patients.visits.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || empty} aria-busy={busy || undefined}>
            {busy ? t('patients.edit.saving') : t('patients.visits.save')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
