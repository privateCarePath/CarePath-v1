import { useId, useState, type FormEvent } from 'react';
import { allergiesApi, type AllergyLine, type AllergyList } from '../../api/allergies';
import { Dialog } from '../../components/admin/Dialog';
import { NoteBox } from '../../components/admin/NoteBox';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { useAuthLost } from './shared';
import { allergyErrorKey, REACTION_MAX, REASON_MAX, SUBSTANCE_MAX } from './useAllergies';

/**
 * Adds an allergy, or with `line` corrects one: then a reason is needed, and the old line stays among the
 * earlier entries. A refusal keeps what was typed, unless the line itself is gone.
 */
export function AllergyDialog({
  patientId,
  line = null,
  onClose,
  onSaved,
  onListed,
  onStale,
  onFileChanged,
}: {
  patientId: number;
  line?: AllergyLine | null;
  onClose: () => void;
  onSaved: (list: AllergyList) => void;
  /** It is on the list already, perhaps since this page read it. The window stays open. */
  onListed: () => void;
  /** Somebody changed the line first: say so, and read the list again. */
  onStale: (reason: MessageKey) => void;
  /** The file was linked to another: read it again behind the window, which keeps what was typed. */
  onFileChanged: () => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const base = useId();
  const [substance, setSubstance] = useState(line?.substance ?? '');
  const [reaction, setReaction] = useState(line?.reaction ?? '');
  const [reason, setReason] = useState('');
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  const ready = substance.trim() !== '' && (line === null || reason.trim() !== '');

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !ready) return;
    setBusy(true);
    setFailure(null);
    const input = { substance: substance.trim(), reaction: reaction.trim() || undefined };
    try {
      onSaved(line ? await allergiesApi.correct(line.id, { ...input, reason: reason.trim() }) : await allergiesApi.add(patientId, input));
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'ALLERGY_CHANGED') return onStale(allergyErrorKey(err));
      if (code === 'ALLERGY_LISTED') onListed();
      if (code === 'PATIENT_FILE_LINKED') onFileChanged();
      setFailure(allergyErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t(line ? 'allergies.correct' : 'allergies.add')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-substance`}>
            {t('allergies.substance')}
          </label>
          <input
            id={`${base}-substance`}
            className="input"
            dir={substance ? 'auto' : undefined}
            autoComplete="off"
            maxLength={SUBSTANCE_MAX}
            aria-describedby={`${base}-note`}
            value={substance}
            onChange={(e) => setSubstance(e.target.value)}
          />
        </div>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-reaction`}>
            {t('allergies.reaction')}
          </label>
          <NoteBox
            id={`${base}-reaction`}
            rows={2}
            maxLength={REACTION_MAX}
            aria-describedby={`${base}-note`}
            value={reaction}
            onChange={(e) => setReaction(e.target.value)}
          />
          <span id={`${base}-note`} className="field-hint">
            {t('allergies.patientReads')}
          </span>
        </div>
        {line && (
          <div className="field span-2">
            <label className="field-label" htmlFor={`${base}-reason`}>
              {t('allergies.reason')}
            </label>
            <NoteBox id={`${base}-reason`} rows={2} maxLength={REASON_MAX} value={reason} onChange={(e) => setReason(e.target.value)} />
          </div>
        )}
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || !ready} aria-busy={busy || undefined}>
            {busy ? t('patients.edit.saving') : t('patients.visits.save')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
