import { useId, useState, type FormEvent } from 'react';
import { portalAccessApi, type PortalAccessStatus } from '../../api/portalAccess';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { genericErrorKey } from '../../lib/apiErrors';
import { useAuthLost } from './shared';

/** An administrator ends the patient's view of this clinic, with a reason. The account itself stays. */
export function RemoveAccessDialog({
  patientId,
  onClose,
  onRemoved,
}: {
  patientId: number;
  onClose: () => void;
  onRemoved: (status: PortalAccessStatus) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const field = useId();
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
      onRemoved(await portalAccessApi.remove(patientId, reason.trim()));
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(genericErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open busy={busy} onClose={() => !busy && onClose()} title={t('patients.portal.remove')}>
      <form className="portal-dialog" onSubmit={submit} noValidate aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error" role="alert">
            {t(failure)}
          </p>
        )}
        <p>{t('patients.portal.removeBody')}</p>
        <div className="field">
          <label className="field-label" htmlFor={field}>
            {t('patients.portal.reason')}
          </label>
          <textarea id={field} className="input" rows={2} maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} />
        </div>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('patients.visits.cancel')}
          </button>
          <button type="submit" className="btn btn-danger" disabled={busy || !ready} aria-busy={busy || undefined}>
            {t('patients.portal.remove')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
