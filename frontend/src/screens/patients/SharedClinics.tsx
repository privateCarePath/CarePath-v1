import { useId } from 'react';
import type { SharedClinic, SharedCorrection, SharedReport, SharedVisit } from '../../api/recordShare';
import { IconCheck, IconQuestion, IconWarning } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import { formatDate, formatDateTime } from '../../lib/dates';
import { Byline, Reason, Written } from '../portal/visitParts';
import { Reported } from './VisitReport';

/** What one other clinic wrote, for a doctor the patient shared it with. Nothing here can be pressed. */
export function SharedClinicRecord({ of }: { of: SharedClinic }) {
  const { t } = useI18n();
  const title = useId();
  return (
    <section className="panel shared-clinic" aria-labelledby={title}>
      <h2 id={title} className="panel-title">
        <bdi>{of.clinic}</bdi>
      </h2>
      <h3 className="portal-visit-label">{t('allergies.title')}</h3>
      <Allergies of={of.allergies} />
      <h3 className="portal-visit-label">{t('patients.file.visits')}</h3>
      {of.visits.length === 0 ? (
        <p className="text-muted">{t('sharedRecord.noVisits')}</p>
      ) : (
        <ol className="visit-list">
          {of.visits.map((visit, i) => (
            <li key={i}>
              <Visit of={visit} />
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

/** The three answers of a clinic (D29). One that wrote nothing says so, and never reads as "none". */
function Allergies({ of }: { of: SharedClinic['allergies'] }) {
  const { t, locale } = useI18n();
  const written = (at: string | null) =>
    at && <span className="text-muted allergy-byline">{t('portal.allergies.written', { date: formatDate(at, locale) })}</span>;
  if (of.state === 'LISTED') {
    return (
      <div className="notice notice-warn allergy-answer">
        <IconWarning />
        <ul className="allergy-list">
          {of.lines.map((line, i) => (
            <li key={i} className="allergy-line">
              <span className="allergy-words">
                <strong>
                  <bdi>{line.substance}</bdi>
                </strong>
                {line.reaction && (
                  <>
                    {' · '}
                    <bdi>{line.reaction}</bdi>
                  </>
                )}
              </span>
              {written(line.recordedAt)}
            </li>
          ))}
        </ul>
      </div>
    );
  }
  if (of.state === 'NONE_KNOWN') {
    return (
      <div className="notice notice-accent allergy-answer">
        <IconCheck />
        <div className="allergy-line">
          <strong>{t('allergies.noneKnown')}</strong>
          {written(of.noneKnownAt)}
        </div>
      </div>
    );
  }
  return (
    <div className="notice allergy-answer allergy-unknown">
      <IconQuestion />
      <p>{t('allergies.notWritten')}</p>
    </div>
  );
}

function Visit({ of: v }: { of: SharedVisit }) {
  const { t, locale } = useI18n();
  return (
    <article className="visit">
      <div className="visit-meta">
        <time dateTime={v.visitDatetime} className="visit-when">
          {formatDateTime(v.visitDatetime, locale)}
        </time>
        <Byline parts={[v.doctorName, v.doctorSpecialty, v.departmentName]} />
        {v.correctionReason && <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>}
      </div>
      <Written value={v.diagnosis} className="visit-diagnosis" />
      <Written value={v.notes} className="visit-notes" />
      {v.correctionReason && <Reason value={v.correctionReason} />}
      <Report of={v.report} />
      {v.corrections.map((c, i) => (
        <Correction key={i} of={c} />
      ))}
    </article>
  );
}

function Correction({ of: c }: { of: SharedCorrection }) {
  const { t, locale } = useI18n();
  return (
    <div role="group" aria-label={t('patients.visits.correctionLabel')} className="visit-correction">
      <div className="visit-meta">
        <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>
        <time dateTime={c.createdAt} className="text-muted">
          {formatDateTime(c.createdAt, locale)}
        </time>
        <Byline parts={[c.doctorName, c.doctorSpecialty]} />
      </div>
      <Written value={c.diagnosis} className="visit-diagnosis" />
      <Written value={c.notes} className="visit-notes" />
      {c.reason && <Reason value={c.reason} />}
      <Report of={c.report} />
    </div>
  );
}

/** What the patient reported about this version, and the clinic's answers, as in the patient's PDF (D21). */
function Report({ of }: { of: SharedReport | null }) {
  const { t, locale } = useI18n();
  if (!of) return null;
  return (
    <div className="visit-review">
      <span className="tag tag-accent-2">{t('patients.visits.review.reported')}</span>
      <Reported reason={of.reason} detail={of.detail} />
      {of.answers.map((a, i) => (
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
