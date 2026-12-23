import { useId, useState, type FormEvent } from 'react';
import { visitsApi, type Amendment, type Visit } from '../../api/visits';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { useAuthLost } from './shared';
import { Reported } from './VisitReport';
import { REASON_MAX, visitErrorKey } from './visitShared';

interface Props {
  /** The version the patient reported. */
  version: Visit | Amendment;
  when: Intl.DateTimeFormat;
  onClose: () => void;
  onSaved: () => void;
}

/**
 * Answers a patient's report on one version of a visit. A reply can't be changed once it is sent, so
 * the dialog shows which report it answers. A correction shows the visit's date too: the patient's
 * "that day" is the visit's.
 */
export function ReplyDialog({ version, when, onClose, onSaved }: Props) {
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
      await visitsApi.answer(version.id, body.trim());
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
        <div className="span-2">
          <div id={`${base}-version`} className="visit-meta">
            <time dateTime={version.visitDatetime} className="visit-when">
              {when.format(new Date(version.visitDatetime))}
            </time>{' '}
            {version.amendmentReason !== null && (
              <>
                <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>{' '}
                <time dateTime={version.createdAt} className="text-muted">
                  {when.format(new Date(version.createdAt))}
                </time>{' '}
              </>
            )}
            {version.voided && <span className="tag tag-outline">{t('patients.visits.review.voided')}</span>}
          </div>
          {version.review && <Reported reason={version.review.reason} detail={version.review.detail} id={`${base}-report`} />}
        </div>
        <div className="field span-2">
          <label className="field-label" htmlFor={`${base}-body`}>
            {t('patients.visits.review.replyLabel')}
          </label>
          <textarea
            id={`${base}-body`}
            className="input"
            rows={4}
            maxLength={REASON_MAX}
            aria-describedby={`${base}-version ${base}-report ${base}-hint`}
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
