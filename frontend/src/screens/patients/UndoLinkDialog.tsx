import { useState } from 'react';
import { ApiError } from '../../api/http';
import { patientsApi, type FileRef, type Patient } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { genericErrorKey } from '../../lib/apiErrors';
import { useAuthLost } from './shared';

/** A doctor takes a wrong link back: the visits leave the main file and the patient's portal. */
export function UndoLinkDialog({
  file,
  main,
  onClose,
  onUndone,
  onStale,
}: {
  file: Patient;
  main: FileRef;
  onClose: () => void;
  onUndone: (file: Patient) => void;
  /** The file changed since this page read it: say why, and read it again. */
  onStale: (reason: MessageKey) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  async function undo() {
    if (busy) return;
    setBusy(true);
    setFailure(null);
    try {
      onUndone(await patientsApi.unlink(file.id));
    } catch (err) {
      if (onAuthLost(err)) return;
      if (err instanceof ApiError && err.status === 409) return onStale('patients.link.changed');
      setFailure(genericErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open busy={busy} onClose={() => !busy && onClose()} title={t('patients.link.undo')}>
      <div className="link-dialog">
        {failure && (
          <p className="form-error" role="alert">
            {t(failure)}
          </p>
        )}
        <p>{t('patients.link.undoBody', { fileNo: main.fileNo })}</p>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="button" className="btn btn-danger" onClick={() => void undo()} disabled={busy} aria-busy={busy || undefined}>
            {t('patients.link.undo')}
          </button>
        </div>
      </div>
    </Dialog>
  );
}
