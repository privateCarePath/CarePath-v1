import { useId, useState, type FormEvent } from 'react';
import { visitsApi, type Visit } from '../../api/visits';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { useAuthLost } from './shared';
import { DIAGNOSIS_MAX, NOTES_MAX, REASON_MAX, standing, visitErrorKey } from './visitShared';

/**
 * Corrects a visit: a new entry under the original, which stays as it was. Starts from the latest
 * wording that stands and needs a reason before it can be saved. Only opened when something stands.
 */
export function CorrectVisitDialog({ visit, onClose, onSaved }: { visit: Visit; onClose: () => void; onSaved: () => void }) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const base = useId();
  const { target, text } = standing(visit)!;
  const [diagnosis, setDiagnosis] = useState(text.diagnosis ?? '');
  const [notes, setNotes] = useState(text.notes ?? '');
  const [reason, setReason] = useState('');
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  const ready = reason.trim() !== '' && (diagnosis.trim() !== '' || notes.trim() !== '');

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !ready) return;
    setBusy(true);
    setFailure(null);
    try {
      await visitsApi.amend(target, {
        diagnosis: diagnosis.trim() || undefined,
        notes: notes.trim() || undefined,
        amendmentReason: reason.trim(),
      });
      onSaved();
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(visitErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t('patients.visits.correct')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-diagnosis`}>
            {t('patients.visits.diagnosis')}
          </label>
          <textarea
            id={`${base}-diagnosis`}
            className="input"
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
          <textarea
            id={`${base}-notes`}
            className="input"
            rows={5}
            maxLength={NOTES_MAX}
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
          />
        </div>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-reason`}>
            {t('patients.visits.reason')}
          </label>
          <textarea
            id={`${base}-reason`}
            className="input"
            rows={2}
            maxLength={REASON_MAX}
            aria-describedby={visit.patientVisible ? `${base}-reason-hint` : undefined}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
          />
          {/* A correction is as visible as the visit it corrects. */}
          {visit.patientVisible && (
            <span id={`${base}-reason-hint`} className="field-hint">
              {t('patients.visits.reasonHint')}
            </span>
          )}
        </div>
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('patients.visits.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || !ready} aria-busy={busy || undefined}>
            {busy ? t('patients.edit.saving') : t('patients.visits.save')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
