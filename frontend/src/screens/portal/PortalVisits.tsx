import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { portalApi, type PortalVisit } from '../../api/portal';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDateTime } from '../../lib/dates';
import { usePortalSession } from '../../state/portalSession';
import { HistoryDownload } from './HistoryDownload';
import { newestVersion, readErrorKey } from './shared';
import { Byline, Corrections, NotesOnly, Reason, underVersion, WaitingTag, Withdrawn, Written } from './visitParts';

type Load = { state: 'loading' } | { state: 'failed'; why: MessageKey } | { state: 'ready'; visits: PortalVisit[] };

/** The patient's visits from every clinic linked to them, newest first. Notes are on each visit's own page. */
export function PortalVisits() {
  const { t } = useI18n();
  const { guard } = usePortalSession();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    setLoad({ state: 'loading' });
    guard(() => portalApi.visits()).then(
      (visits) => current && setLoad({ state: 'ready', visits }),
      (err: unknown) => current && setLoad({ state: 'failed', why: readErrorKey(err) }),
    );
    return () => {
      current = false;
    };
  }, [guard, attempt]);

  if (load.state === 'loading') return <Skeleton rows={2} />;
  if (load.state === 'failed') return <ErrorRetry message={t(load.why)} onRetry={() => setAttempt((n) => n + 1)} />;
  if (load.visits.length === 0) return <p className="text-muted">{t('portal.visits.empty')}</p>;
  return (
    <>
      {load.visits.some((v) => !v.withdrawn) && <HistoryDownload />}
      <ol className="visit-list">
        {load.visits.map((v) => (
          <li key={v.id}>
            <article className="visit">{v.withdrawn ? <WithdrawnEntry visit={v} /> : <Entry visit={v} />}</article>
          </li>
        ))}
      </ol>
    </>
  );
}

function When({ visit }: { visit: PortalVisit }) {
  const { locale } = useI18n();
  return (
    <time id={`visit-when-${visit.id}`} dateTime={visit.visitDatetime} className="visit-when">
      {formatDateTime(visit.visitDatetime, locale)}
    </time>
  );
}

function Entry({ visit: v }: { visit: PortalVisit }) {
  const { t } = useI18n();
  const under = underVersion(newestVersion(v).id, () => <WaitingTag />);
  return (
    <>
      <div className="visit-head">
        <div className="visit-meta">
          <When visit={v} />
          <Byline parts={[v.clinic, v.doctorName, v.doctorSpecialty]} />
          {v.correctionReason && <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>}
        </div>
        {/* Named with its date, so a list of these links can be told apart by ear. */}
        <Link
          id={`visit-open-${v.id}`}
          to={`/portal/visits/${v.id}`}
          className="btn btn-secondary btn-sm"
          aria-labelledby={`visit-open-${v.id} visit-when-${v.id}`}
        >
          {t('portal.visits.open')}
        </Link>
      </div>
      <Written value={v.diagnosis} className="visit-diagnosis" />
      <NotesOnly of={v} />
      {v.correctionReason && <Reason value={v.correctionReason} />}
      {under(v)}
      <Corrections of={v.corrections} under={under} />
    </>
  );
}

/** When, where and what was said: nothing of what the clinic wrote about the visit, and nothing to open. */
function WithdrawnEntry({ visit: v }: { visit: PortalVisit }) {
  return (
    <>
      <div className="visit-meta">
        <When visit={v} />
        <Byline parts={[v.clinic]} />
      </div>
      <Withdrawn visit={v} />
    </>
  );
}
