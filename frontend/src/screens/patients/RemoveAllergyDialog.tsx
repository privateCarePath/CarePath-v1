import { useId, useState, type FormEvent } from 'react';
import { allergiesApi, type AllergyLine, type AllergyList } from '../../api/allergies';
import { Dialog } from '../../components/admin/Dialog';
import { NoteBox } from '../../components/admin/NoteBox';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { AllergyWords } from './AllergyAnswer';
import { useAuthLost } from './shared';
import { allergyErrorKey, REASON_MAX } from './useAllergies';

/** Takes a line off the list, with a reason. It stays among the earlier entries. */
export function RemoveAllergyDialog({
  line,
  onClose,
  onRemoved,
  onStale,
}: {
  line: AllergyLine;
  onClose: () => void;
  onRemoved: (list: AllergyList) => void;
  /** Somebody changed the line first: say so, and read the list again. */
  onStale: (reason: MessageKey) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const base = useId();
  const [reason, setReason] = useState('');
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  const ready = reason.trim() !== '';

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !ready) return;
    setBusy(true);
    setFailure(null);
    try {
      onRemoved(await allergiesApi.remove(line.id, reason.trim()));
    } catch (err) {
      if (onAuthLost(err)) return;
      if (codeOf(err) === 'ALLERGY_CHANGED') return onStale(allergyErrorKey(err));
      setFailure(allergyErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t('allergies.remove')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <p className="span-2 allergy-removing">
          <AllergyWords line={line} />
        </p>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-reason`}>
            {t('allergies.reason')}
          </label>
          <NoteBox id={`${base}-reason`} rows={2} maxLength={REASON_MAX} value={reason} onChange={(e) => setReason(e.target.value)} />
        </div>
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-danger" disabled={busy || !ready} aria-busy={busy || undefined}>
            {t('allergies.remove')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
