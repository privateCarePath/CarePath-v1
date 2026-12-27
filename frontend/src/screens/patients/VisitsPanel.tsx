import { Fragment, useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { visitsApi, type Amendment, type Visit } from '../../api/visits';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { useStaffSession } from '../../state/staffSession';
import { CorrectVisitDialog } from './CorrectVisitDialog';
import { RecordVisitDialog } from './RecordVisitDialog';
import { ReplyDialog } from './ReplyDialog';
import { useAuthLost } from './shared';
import type { Allergies } from './useAllergies';
import { VisitReport } from './VisitReport';
import { printable, reportedVersion, standing } from './visitShared';

type Load = { state: 'loading' } | { state: 'failed' } | { state: 'ready'; visits: Visit[] };

/**
 * The Visits area of a patient's file. Only doctors read visits: anyone else sees one line and no
 * request is made. Each correction shows under the visit it corrects, with its reason. What the
 * patient said about a version shows under that version. A visit from a linked emergency file names
 * that file; the linked file itself takes no new visits (`closed`), and its visits print from the
 * patient's own file, where the paper gets their name. Until a doctor's licence is verified they read,
 * and one line says why nothing can be written; an administrator among them still replies (LIC-1 to 3).
 */
export function VisitsPanel({ patientId, closed, allergies }: { patientId: number; closed: boolean; allergies: Allergies }) {
  const { t, locale } = useI18n();
  const { staffTypes, isAdmin, doctorBlocked } = useStaffSession();
  const onAuthLost = useAuthLost();
  const isDoctor = staffTypes.includes('DOCTOR');
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [recording, setRecording] = useState(false);
  const [correcting, setCorrecting] = useState<Visit | null>(null);
  /** The reported version being replied to. */
  const [replying, setReplying] = useState<Visit | Amendment | null>(null);

  const fetchVisits = useCallback(async () => {
    setLoad({ state: 'loading' });
    try {
      setLoad({ state: 'ready', visits: await visitsApi.list(patientId) });
    } catch (err) {
      if (onAuthLost(err)) return;
      setLoad({ state: 'failed' });
    }
  }, [patientId, onAuthLost]);

  useEffect(() => {
    if (isDoctor) void fetchVisits();
  }, [isDoctor, fetchVisits]);

  const when = new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG' : 'en-GB', { dateStyle: 'medium', timeStyle: 'short' });
  /** Doctor, specialty, department: each isolated, so a name in one script keeps its place in the other. */
  const byline = (v: Visit | Amendment) => {
    const parts = [v.doctorName, v.doctorSpecialty, 'departmentName' in v ? v.departmentName : null].filter(
      (part): part is string => Boolean(part),
    );
    return (
      <span className="text-muted visit-byline">
        {parts.map((part, i) => (
          <Fragment key={i}>
            {i > 0 && ' · '}
            <bdi>{part}</bdi>
          </Fragment>
        ))}
      </span>
    );
  };

  const text = (value: string | null, className: string) =>
    value ? (
      <p className={className}>
        <bdi>{value}</bdi>
      </p>
    ) : null;

  const reason = (value: string) => (
    <p className="visit-reason">
      <span className="text-muted">{t('patients.visits.reason')}: </span>
      <bdi>{value}</bdi>
    </p>
  );

  const voidedTag = (v: Visit | Amendment) =>
    v.voided && <span className="tag tag-outline">{t('patients.visits.review.voided')}</span>;

  const report = (v: Visit | Amendment) =>
    v.review && <VisitReport versionId={v.id} review={v.review} when={when} onReply={doctorBlocked && !isAdmin ? undefined : () => setReplying(v)} />;

  let body;
  if (!isDoctor) body = <p className="text-muted">{t('patients.visits.doctorsOnly')}</p>;
  else if (load.state === 'loading') body = <Skeleton rows={2} />;
  else if (load.state === 'failed') body = <ErrorRetry onRetry={() => void fetchVisits()} />;
  else if (load.visits.length === 0) body = <Empty title={t('patients.file.visitsEmpty')} body={closed || doctorBlocked ? undefined : t('patients.file.visitsBody')} />;
  else
    body = (
      <ol className="visit-list">
        {load.visits.map((v) => (
          <li key={v.id}>
            <article className="visit">
              <div className="visit-head">
                <div className="visit-meta">
                  <time id={`visit-when-${v.id}`} dateTime={v.visitDatetime} className="visit-when">
                    {when.format(new Date(v.visitDatetime))}
                  </time>
                  {byline(v)}
                  {v.amendmentReason !== null && <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>}
                  {!v.patientVisible && <span className="tag tag-neutral">{t('patients.visits.hiddenTag')}</span>}
                  {v.fromFile && <span className="tag tag-neutral">{t('patients.link.from', { fileNo: v.fromFile.fileNo })}</span>}
                  {voidedTag(v)}
                </div>
                <div className="visit-actions">
                  {!closed && printable(v) && (
                    <Link
                      id={`visit-print-${v.id}`}
                      className="btn btn-secondary btn-sm"
                      aria-labelledby={`visit-print-${v.id} visit-when-${v.id}`}
                      to={`/staff/patients/${patientId}/visits/${v.id}/print`}
                    >
                      {t('patients.visits.print')}
                    </Link>
                  )}
                  {!doctorBlocked && standing(v) && (
                    <button type="button" className="btn btn-secondary btn-sm" onClick={() => setCorrecting(v)}>
                      {t('patients.visits.correct')}
                    </button>
                  )}
                </div>
              </div>
              {text(v.diagnosis, 'visit-diagnosis')}
              {text(v.notes, 'visit-notes')}
              {v.amendmentReason !== null && reason(v.amendmentReason)}
              {report(v)}
              {v.amendments.map((a) => (
                <div key={a.id} role="group" aria-label={t('patients.visits.correctionLabel')} className="visit-correction">
                  <div className="visit-meta">
                    <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>
                    <time id={`visit-when-${a.id}`} dateTime={a.createdAt} className="text-muted">
                      {when.format(new Date(a.createdAt))}
                    </time>
                    {byline(a)}
                    {voidedTag(a)}
                  </div>
                  {text(a.diagnosis, 'visit-diagnosis')}
                  {text(a.notes, 'visit-notes')}
                  {reason(a.amendmentReason)}
                  {report(a)}
                </div>
              ))}
            </article>
          </li>
        ))}
      </ol>
    );

  return (
    <section className="panel" aria-labelledby="patient-visits-title">
      <div className="panel-head">
        <h2 id="patient-visits-title" className="panel-title">
          {t('patients.file.visits')}
        </h2>
        {isDoctor && !closed && !doctorBlocked && (
          <button type="button" className="btn btn-primary btn-sm" onClick={() => setRecording(true)}>
            {t('patients.visits.record')}
          </button>
        )}
      </div>
      {isDoctor && doctorBlocked && <p className="text-muted visits-blocked">{t('patients.visits.blocked')}</p>}
      {body}

      {recording && (
        <RecordVisitDialog
          patientId={patientId}
          allergies={allergies}
          onClose={() => setRecording(false)}
          onSaved={() => {
            setRecording(false);
            void fetchVisits();
          }}
        />
      )}
      {replying && (
        <ReplyDialog
          version={reportedVersion(replying)}
          when={when}
          onClose={() => setReplying(null)}
          onSaved={() => {
            setReplying(null);
            void fetchVisits();
          }}
        />
      )}
      {correcting && (
        <CorrectVisitDialog
          visit={correcting}
          onClose={() => setCorrecting(null)}
          onSaved={() => {
            setCorrecting(null);
            void fetchVisits();
          }}
        />
      )}
    </section>
  );
}
