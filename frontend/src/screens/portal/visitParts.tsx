import { Fragment, type ReactNode } from 'react';
import type { DisputeReason, PortalCorrection, PortalReview, PortalVisit } from '../../api/portal';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDateTime } from '../../lib/dates';

// The pieces of a visit the list and the visit's own page share. Everything a clinic wrote sits in
// its own <bdi>, so a name or a diagnosis in one script keeps its place in the other.

/** Who saw the patient, and where: each part isolated. */
export function Byline({ parts }: { parts: (string | null)[] }) {
  return (
    <span className="text-muted visit-byline">
      {parts
        .filter((part): part is string => Boolean(part))
        .map((part, i) => (
          <Fragment key={i}>
            {i > 0 && ' · '}
            <bdi>{part}</bdi>
          </Fragment>
        ))}
    </span>
  );
}

export function Written({ value, className }: { value: string | null; className: string }) {
  if (!value) return null;
  return (
    <p className={className}>
      <bdi>{value}</bdi>
    </p>
  );
}

export function Reason({ value }: { value: string }) {
  const { t } = useI18n();
  return (
    <p className="visit-reason">
      <span className="text-muted">{t('patients.visits.reason')}: </span>
      <bdi>{value}</bdi>
    </p>
  );
}

/** The list leaves notes out, so an entry with nothing else to show says where they are. */
export function NotesOnly({ of }: { of: PortalVisit | PortalCorrection }) {
  const { t } = useI18n();
  if (of.diagnosis || of.notes || !of.hasNotes) return null;
  return <p className="visit-notes text-muted">{t('portal.visits.notesOnly')}</p>;
}

export const REASON_KEYS: Record<DisputeReason, MessageKey> = {
  I_DID_NOT_ATTEND: 'portal.review.reason.I_DID_NOT_ATTEND',
  ATTENDED_BUT_CONTENT_WRONG: 'portal.review.reason.ATTENDED_BUT_CONTENT_WRONG',
  NOT_THIS_DOCTOR: 'portal.review.reason.NOT_THIS_DOCTOR',
  OTHER: 'portal.review.reason.OTHER',
};

export function WaitingTag() {
  const { t } = useI18n();
  return (
    <div className="visit-review">
      <span className="tag tag-outline">{t('portal.review.waiting')}</span>
    </div>
  );
}

/** What the patient said about one version, and what the clinic answered. It can take the focus. */
export function ReviewRecord({ versionId, review }: { versionId: number; review: PortalReview }) {
  const { t, locale } = useI18n();
  const disputed = review.state === 'DISPUTED';
  return (
    <div id={`visit-review-${versionId}`} className="visit-review" tabIndex={-1}>
      <span className={disputed ? 'tag tag-accent-2' : 'tag tag-neutral'}>
        {t(disputed ? 'portal.review.reported' : 'portal.review.confirmed')}
      </span>
      {review.reason && <p className="visit-reason">{t(REASON_KEYS[review.reason])}</p>}
      <Written value={review.detail} className="visit-reason" />
      {review.answers.map((a, i) => (
        <div key={i} className="visit-answer">
          <div className="visit-meta">
            <strong>{t('portal.review.answered')}</strong>
            <time dateTime={a.createdAt} className="text-muted">
              {formatDateTime(a.createdAt, locale)}
            </time>
          </div>
          <Written value={a.body} className="visit-reason" />
        </div>
      ))}
    </div>
  );
}

/** What goes under one version: its review, or `pending` under the version that waits for one. */
export function underVersion(newestId: number, pending: (versionId: number) => ReactNode) {
  return (version: PortalVisit | PortalCorrection) => {
    if (version.review) return <ReviewRecord versionId={version.id} review={version.review} />;
    return version.id === newestId ? pending(version.id) : null;
  };
}

/** All that is left of a visit, or of one version of it, that the patient reported and the clinic took back. */
export function Withdrawn({ visit }: { visit: PortalVisit }) {
  return (
    <>
      <WithdrawnVersion version={visit} versionOnly={visit.versionOnly} />
      {/* What was withdrawn holds only what went with it. */}
      {visit.corrections.map((c) => (
        <div key={c.id} className="visit-correction">
          <div className="visit-meta">
            <CorrectedAt correction={c} />
          </div>
          <WithdrawnVersion version={c} versionOnly={visit.versionOnly} />
        </div>
      ))}
    </>
  );
}

function WithdrawnVersion({ version, versionOnly }: { version: PortalVisit | PortalCorrection; versionOnly: boolean }) {
  const { t } = useI18n();
  return (
    <>
      <p className="visit-reason">{t(versionOnly ? 'portal.visits.versionWithdrawn' : 'portal.visits.withdrawn')}</p>
      {version.review && <ReviewRecord versionId={version.id} review={version.review} />}
    </>
  );
}

function CorrectedAt({ correction }: { correction: PortalCorrection }) {
  const { locale } = useI18n();
  return (
    <time dateTime={correction.createdAt} className="text-muted">
      {formatDateTime(correction.createdAt, locale)}
    </time>
  );
}

/** Corrections under the visit they correct, oldest first. `under` adds what belongs to one version. */
export function Corrections({
  of,
  under,
}: {
  of: PortalCorrection[];
  under?: (correction: PortalCorrection) => ReactNode;
}) {
  const { t } = useI18n();
  return of.map((c) => (
    <div key={c.id} role="group" aria-label={t('patients.visits.correctionLabel')} className="visit-correction">
      <div className="visit-meta">
        <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>
        <CorrectedAt correction={c} />
        <Byline parts={[c.doctorName, c.doctorSpecialty]} />
      </div>
      <Written value={c.diagnosis} className="visit-diagnosis" />
      <Written value={c.notes} className="visit-notes" />
      <NotesOnly of={c} />
      {c.reason && <Reason value={c.reason} />}
      {under?.(c)}
    </div>
  ));
}
