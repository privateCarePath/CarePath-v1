import { useId, useState, type FormEvent } from 'react';
import { visitsApi, type VisitReview } from '../../api/visits';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { useAuthLost } from './shared';
import { Reported } from './VisitReport';
import { REASON_MAX, visitErrorKey } from './visitShared';

/** A patient's report on one version of a visit, and how the file names that version. */
export interface ReportedVersion {
  versionId: number;
  review: VisitReview;
  /** The date the version shows in the file. */
  date: string;
  isCorrection: boolean;
}

interface Props {
  report: ReportedVersion;
  when: Intl.DateTimeFormat;
  onClose: () => void;
  onSaved: () => void;
}

/**
 * Answers a patient's report on one version of a visit. A reply can't be changed once it is sent, so
 * the dialog shows which report it answers.
 */
export function ReplyDialog({ report, when, onClose, onSaved }: Props) {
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
      await visitsApi.answer(report.versionId, body.trim());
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
            {report.isCorrection && <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>}{' '}
            <time dateTime={report.date} className="visit-when">
              {when.format(new Date(report.date))}
            </time>
          </div>
          <Reported review={report.review} reasonId={`${base}-reason`} />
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
            aria-describedby={`${base}-version ${base}-reason ${base}-hint`}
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
