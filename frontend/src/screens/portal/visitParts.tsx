import { Fragment } from 'react';
import type { PortalCorrection, PortalVisit } from '../../api/portal';
import { useI18n } from '../../i18n/I18n';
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

/** Corrections under the visit they correct, oldest first. */
export function Corrections({ of }: { of: PortalCorrection[] }) {
  const { t, locale } = useI18n();
  return of.map((c) => (
    <div key={c.id} role="group" aria-label={t('patients.visits.correctionLabel')} className="visit-correction">
      <div className="visit-meta">
        <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>
        <time dateTime={c.createdAt} className="text-muted">
          {formatDateTime(c.createdAt, locale)}
        </time>
        <Byline parts={[c.doctorName, c.doctorSpecialty]} />
      </div>
      <Written value={c.diagnosis} className="visit-diagnosis" />
      <Written value={c.notes} className="visit-notes" />
      <NotesOnly of={c} />
      <Reason value={c.reason} />
    </div>
  ));
}
