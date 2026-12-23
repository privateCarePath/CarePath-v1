import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError } from '../../api/http';
import { portalApi, type PortalVisit } from '../../api/portal';
import { IconArrowBack } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDateTime } from '../../lib/dates';
import { usePortalSession } from '../../state/portalSession';
import { readErrorKey } from './shared';
import { Byline, Corrections, Reason, Written } from './visitParts';

type Load =
  | { state: 'loading' }
  | { state: 'failed'; why: MessageKey }
  | { state: 'missing' }
  | { state: 'ready'; visit: PortalVisit };

/** The visit an address names, or null when it can't name one. */
function visitId(param: string | undefined): number | null {
  return param && /^[1-9]\d{0,14}$/.test(param) ? Number(param) : null;
}

/** One visit with its notes and corrections. A visit the patient can't read looks like one that never was. */
export function PortalVisitPage() {
  const { t, locale } = useI18n();
  const { guard } = usePortalSession();
  const id = visitId(useParams().id);
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [attempt, setAttempt] = useState(0);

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

  const back = (
    <Link to="/portal" className="back-link">
      <IconArrowBack />
      <span>{t('portal.visits.back')}</span>
    </Link>
  );

  if (load.state === 'missing') return <PageHead above={back} title={t('portal.visits.missing')} />;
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
  return (
    <>
      <PageHead
        above={back}
        title={formatDateTime(v.visitDatetime, locale)}
        intro={<Byline parts={[v.clinic, v.doctorName, v.doctorSpecialty]} />}
        meta={v.correctionReason && <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>}
      />
      <div className="panel portal-visit">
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
        <Corrections of={v.corrections} />
      </div>
    </>
  );
}
