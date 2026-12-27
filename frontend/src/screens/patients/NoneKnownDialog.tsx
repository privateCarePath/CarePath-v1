import { useState } from 'react';
import { allergiesApi, type AllergyList } from '../../api/allergies';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { useAuthLost } from './shared';
import { allergyErrorKey } from './useAllergies';

/** "No known allergies" says that somebody asked, so it asks that first. */
export function NoneKnownDialog({
  patientId,
  onClose,
  onSaved,
  onStale,
  onFileChanged,
}: {
  patientId: number;
  onClose: () => void;
  onSaved: (list: AllergyList) => void;
  /** Somebody has written an allergy since: say so, and read the list again. */
  onStale: (reason: MessageKey) => void;
  /** The file was linked to another: read it again behind the window. */
  onFileChanged: () => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  async function save() {
    if (busy) return;
    setBusy(true);
    setFailure(null);
    try {
      onSaved(await allergiesApi.noneKnown(patientId));
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'ALLERGY_STANDS') return onStale(allergyErrorKey(err));
      if (code === 'PATIENT_FILE_LINKED') onFileChanged();
      setFailure(allergyErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open busy={busy} onClose={() => !busy && onClose()} title={t('allergies.noneKnown')}>
      <div className="link-dialog">
        {failure && (
          <p className="form-error" role="alert">
            {t(failure)}
          </p>
        )}
        <p>{t('allergies.question')}</p>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="button" className="btn btn-primary" onClick={() => void save()} disabled={busy} aria-busy={busy || undefined}>
            {t('allergies.noneKnown')}
          </button>
        </div>
      </div>
    </Dialog>
  );
}
