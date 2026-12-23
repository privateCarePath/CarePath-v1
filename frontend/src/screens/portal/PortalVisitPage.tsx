import { useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError } from '../../api/http';
import { portalApi, type PortalCorrection, type PortalReview, type PortalVisit } from '../../api/portal';
import { IconArrowBack } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDateTime } from '../../lib/dates';
import { usePortalSession } from '../../state/portalSession';
import { ReviewVisit, type Stale } from './ReviewVisit';
import { newestVersion, readErrorKey } from './shared';
import { Byline, Corrections, Reason, underVersion, Withdrawn, Written } from './visitParts';

type Load =
  | { state: 'loading' }
  | { state: 'failed'; why: MessageKey }
  | { state: 'missing' }
  | { state: 'ready'; visit: PortalVisit };

/** The visit an address names, or null when it can't name one. */
function visitId(param: string | undefined): number | null {
  return param && /^[1-9]\d{0,14}$/.test(param) ? Number(param) : null;
}

/** The visit with a just-saved review on the version it was made for. */
function withReview(visit: PortalVisit, versionId: number, review: PortalReview): PortalVisit {
  const add = <T extends PortalVisit | PortalCorrection>(version: T): T =>
    version.id === versionId ? { ...version, review } : version;
  return { ...add(visit), corrections: visit.corrections.map(add) };
}

/** One visit with its notes and corrections. A visit the patient can't read looks like one that never was. */
export function PortalVisitPage() {
  const id = visitId(useParams().id);
  // Keyed, so nothing said about one visit carries over to another.
  return <VisitPage key={id} id={id} />;
}

function VisitPage({ id }: { id: number | null }) {
  const { t, locale } = useI18n();
  const { guard } = usePortalSession();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [attempt, setAttempt] = useState(0);
  /** The version was corrected or withdrawn while the patient was checking it; said until the next saved check. */
  const [replaced, setReplaced] = useState<'changed' | 'gone' | null>(null);
  /** Set when a dialog is over and its button may be gone: the focus then needs somewhere to go. */
  const [land, setLand] = useState<Stale | null>(null);
  const notice = useRef<HTMLParagraphElement>(null);
  const page = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (id === null) {
      setLoad({ state: 'missing' });
      return;
    }
    let current = true;
    setLoad({ state: 'loading' });
    guard(() => portalApi.visit(id)).then(
      (visit) => current && setLoad({ state: 'ready', visit }),
      (err: unknown) =>
        current &&
        setLoad(err instanceof ApiError && err.status === 404 ? { state: 'missing' } : { state: 'failed', why: readErrorKey(err) }),
    );
    return () => {
      current = false;
    };
  }, [guard, id, attempt]);

  useEffect(() => {
    if (!land || (load.state !== 'ready' && load.state !== 'missing')) return;
    let target: HTMLElement | null = null;
    if (land === 'changed' || land === 'gone') target = notice.current;
    else if (land === 'reviewed' && load.state === 'ready') {
      target = document.getElementById(`visit-review-${newestVersion(load.visit).id}`);
    }
    (target ?? page.current)?.focus();
    setLand(null);
  }, [land, load]);

  function reviewed(versionId: number, review: PortalReview) {
    setReplaced(null);
    setLoad((now) => (now.state === 'ready' ? { state: 'ready', visit: withReview(now.visit, versionId, review) } : now));
    setLand('reviewed');
  }

  /** The visit isn't as the patient saw it: load it again. */
  function stale(why: Stale) {
    setReplaced(why === 'reviewed' ? null : why);
    setLand(why);
    setLoad({ state: 'loading' });
    setAttempt((n) => n + 1);
  }

  const back = (
    <Link to="/portal" className="back-link">
      <IconArrowBack />
      <span>{t('portal.visits.back')}</span>
    </Link>
  );

  if (load.state === 'missing') {
    return (
      <div ref={page} tabIndex={-1}>
        <PageHead above={back} title={t('portal.visits.missing')} />
      </div>
    );
  }
  if (load.state !== 'ready') {
    return (
      <>
        <div className="page-head">{back}</div>
        {load.state === 'loading' ? (
          <Skeleton rows={3} />
        ) : (
          <ErrorRetry message={t(load.why)} onRetry={() => setAttempt((n) => n + 1)} />
        )}
      </>
    );
  }

  const v = load.visit;
  const when = formatDateTime(v.visitDatetime, locale);
  if (v.withdrawn) {
    return (
      <>
        <PageHead above={back} title={when} intro={<Byline parts={[v.clinic]} />} />
        <div className="panel portal-visit" ref={page} tabIndex={-1}>
          <Withdrawn version={v} />
          <Corrections of={v.corrections} withdrawn />
        </div>
      </>
    );
  }

  const under = underVersion(newestVersion(v).id, (versionId) => (
    <ReviewVisit key={versionId} versionId={versionId} onReviewed={reviewed} onStale={stale} />
  ));
  return (
    <>
      <PageHead
        above={back}
        title={when}
        intro={<Byline parts={[v.clinic, v.doctorName, v.doctorSpecialty]} />}
        meta={v.correctionReason && <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>}
      />
      {replaced && (
        <p ref={notice} className="notice notice-accent review-notice" role="alert" tabIndex={-1}>
          {t(`portal.review.${replaced}`)}
        </p>
      )}
      <div className="panel portal-visit" ref={page} tabIndex={-1}>
        {v.departmentName && (
          <p className="visit-reason">
            {t('portal.visits.department')}: <bdi>{v.departmentName}</bdi>
          </p>
        )}
        {v.diagnosis && (
          <section aria-labelledby="visit-diagnosis">
            <h2 id="visit-diagnosis" className="portal-visit-label">
              {t('patients.visits.diagnosis')}
            </h2>
            <Written value={v.diagnosis} className="visit-diagnosis" />
          </section>
        )}
        {v.notes && (
          <section aria-labelledby="visit-notes">
            <h2 id="visit-notes" className="portal-visit-label">
              {t('patients.visits.notes')}
            </h2>
            <Written value={v.notes} className="visit-notes" />
          </section>
        )}
        {v.correctionReason && <Reason value={v.correctionReason} />}
        {under(v)}
        <Corrections of={v.corrections} under={under} />
      </div>
    </>
  );
}
