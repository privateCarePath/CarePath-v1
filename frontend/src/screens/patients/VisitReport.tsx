import type { DisputeAnswer, DisputeReason, VisitReview } from '../../api/visits';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';

const REASON_KEYS: Record<DisputeReason, MessageKey> = {
  I_DID_NOT_ATTEND: 'patients.visits.review.reason.I_DID_NOT_ATTEND',
  ATTENDED_BUT_CONTENT_WRONG: 'patients.visits.review.reason.ATTENDED_BUT_CONTENT_WRONG',
  NOT_THIS_DOCTOR: 'patients.visits.review.reason.NOT_THIS_DOCTOR',
  OTHER: 'patients.visits.review.reason.OTHER',
};

/** What the patient reported about one version: the reason, and their own words if they left any. */
export function Reported({ reason, detail, id }: { reason: DisputeReason | null; detail: string | null; id?: string }) {
  const { t } = useI18n();
  return (
    <div id={id}>
      {reason && <p className="visit-reason">{t(REASON_KEYS[reason])}</p>}{' '}
      {detail && (
        <p className="visit-reason">
          <bdi>{detail}</bdi>
        </p>
      )}
    </div>
  );
}

/**
 * The clinic's answers to a report, oldest first. `markCorrections` tags those a correction gave, for
 * a page that doesn't show the corrections themselves.
 */
export function Answers({
  answers,
  when,
  markCorrections = false,
}: {
  answers: DisputeAnswer[];
  when: Intl.DateTimeFormat;
  markCorrections?: boolean;
}) {
  const { t } = useI18n();
  return answers.map((a) => (
    <div key={a.id} className="visit-answer">
      <div className="visit-meta">
        {a.authorName && (
          <strong>
            <bdi>{a.authorName}</bdi>
          </strong>
        )}
        <time dateTime={a.createdAt} className="text-muted">
          {when.format(new Date(a.createdAt))}
        </time>
        {markCorrections && a.kind === 'CORRECTION' && (
          <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>
        )}
      </div>
      <p className="visit-reason">
        <bdi>{a.body}</bdi>
      </p>
    </div>
  ));
}

interface Props {
  /** The reviewed version's own id, not the visit's. */
  versionId: number;
  review: VisitReview;
  when: Intl.DateTimeFormat;
  /** Left out for someone the server would refuse. */
  onReply?: () => void;
}

/**
 * What the patient said about one version: confirmed, or a report with its answers and a Reply
 * button. A report by another patient, from before a wrong link was undone, says so and takes no reply:
 * nobody would read it. The version's date must be on the page with the id `visit-when-{versionId}`.
 */
export function VisitReport({ versionId, review, when, onReply }: Props) {
  const { t } = useI18n();
  if (review.state === 'CONFIRMED') {
    return (
      <div className="visit-review">
        <span className="tag tag-neutral">{t('patients.visits.review.confirmed')}</span>
      </div>
    );
  }
  return (
    <div className="visit-review">
      {review.linkUndone ? (
        <span className="tag tag-neutral">{t('patients.visits.review.linkUndone')}</span>
      ) : (
        <span className="tag tag-accent-2">{t('patients.visits.review.reported')}</span>
      )}
      <Reported reason={review.reason} detail={review.detail} />
      <Answers answers={review.answers} when={when} />
      {/* Named with the version's date, so the buttons can be told apart by ear. */}
      {!review.linkUndone && onReply && (
        <button
          type="button"
          id={`visit-reply-${versionId}`}
          className="btn btn-secondary btn-sm"
          aria-labelledby={`visit-reply-${versionId} visit-when-${versionId}`}
          onClick={onReply}
        >
          {t('patients.visits.review.reply')}
        </button>
      )}
    </div>
  );
}
