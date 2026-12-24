import { useId, useState, type FormEvent } from 'react';
import { reportsApi } from '../../api/reports';
import { Dialog } from '../../components/admin/Dialog';
import { NoteBox } from '../../components/admin/NoteBox';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { ReportHead, type ReportHeadProps } from '../patients/ReportHead';
import { useAuthLost } from '../patients/shared';
import { REASON_MAX } from '../patients/visitShared';

interface Props extends Omit<ReportHeadProps, 'id'> {
  onClose: () => void;
  /** Withdrawn by this request, or already by a colleague's: either way the list is out of date. */
  onDone: (already: boolean) => void;
}

/** Withdraws a reported visit with all its corrections. It is final, so it asks for a reason first. */
export function WithdrawDialog({ onClose, onDone, ...report }: Props) {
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
      await reportsApi.withdraw(report.version.visitId, reason.trim());
      onDone(false);
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'VISIT_ALREADY_VOIDED') return onDone(true);
      setFailure(code === 'OWN_REPORT' ? 'reports.error.OWN_REPORT' : genericErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t('reports.withdraw.title')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <ReportHead {...report} id={`${base}-report`} />
        {/* Next to the field, so a long report can't push it off a phone's screen. */}
        <p id={`${base}-body`} className="dialog-body span-2">
          {t('reports.withdraw.body')}
        </p>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-reason`}>
            {t('reports.withdraw.reason')}
          </label>
          <NoteBox
            id={`${base}-reason`}
            rows={3}
            maxLength={REASON_MAX}
            aria-describedby={`${base}-report ${base}-body ${base}-hint`}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
          />
          <span id={`${base}-hint`} className="field-hint">
            {t('reports.withdraw.hint')}
          </span>
        </div>
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('patients.visits.cancel')}
          </button>
          <button type="submit" className="btn btn-danger" disabled={busy || !ready} aria-busy={busy || undefined}>
            {t('reports.withdraw.confirm')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
