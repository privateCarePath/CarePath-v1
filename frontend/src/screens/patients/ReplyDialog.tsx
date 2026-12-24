import { useId, useState, type FormEvent } from 'react';
import { visitsApi } from '../../api/visits';
import { Dialog } from '../../components/admin/Dialog';
import { NoteBox } from '../../components/admin/NoteBox';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { ReportHead, type ReportHeadProps } from './ReportHead';
import { useAuthLost } from './shared';
import { REASON_MAX, visitErrorKey } from './visitShared';

interface Props extends Omit<ReportHeadProps, 'id'> {
  onClose: () => void;
  onSaved: () => void;
}

/**
 * Answers a patient's report on one version of a visit. A reply can't be changed once it is sent, so
 * the dialog shows which report it answers.
 */
export function ReplyDialog({ onClose, onSaved, ...report }: Props) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const base = useId();
  const [body, setBody] = useState('');
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  const ready = body.trim() !== '';

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !ready) return;
    setBusy(true);
    setFailure(null);
    try {
      await visitsApi.answer(report.version.visitId, body.trim());
      onSaved();
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(visitErrorKey(err));
      setBusy(false);
    }
  }

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} title={t('patients.visits.review.replyTitle')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        <ReportHead {...report} id={`${base}-report`} />
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-body`}>
            {t('patients.visits.review.replyLabel')}
          </label>
          <NoteBox
            id={`${base}-body`}
            rows={4}
            maxLength={REASON_MAX}
            aria-describedby={`${base}-report ${base}-hint`}
            value={body}
            onChange={(e) => setBody(e.target.value)}
          />
          <span id={`${base}-hint`} className="field-hint">
            {t('patients.visits.review.replyHint')}
          </span>
        </div>
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('patients.visits.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || !ready} aria-busy={busy || undefined}>
            {busy ? t('signup.review.sending') : t('patients.visits.review.send')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
