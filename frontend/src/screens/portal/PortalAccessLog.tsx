import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { portalApi, type PortalAccess } from '../../api/portal';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { Words } from '../../i18n/Words';
import { formatDateTime } from '../../lib/dates';
import { jobNames } from '../../lib/jobs';
import { usePortalSession } from '../../state/portalSession';
import { readErrorKey } from './shared';
import { Byline } from './visitParts';

type Ready = {
  state: 'ready';
  items: PortalAccess[];
  nextCursor: string | null;
  more: 'idle' | 'loading' | { failed: MessageKey };
};
type Load = { state: 'loading' } | { state: 'failed'; why: MessageKey } | Ready;

// A page left open while the server was updated can meet a group that isn't here: its line still
// shows, without the raw code.
const ACTIVITIES: Partial<Record<string, MessageKey>> = {
  REGISTERED: 'portal.access.activity.REGISTERED',
  FILE: 'portal.access.activity.FILE',
  DETAILS: 'portal.access.activity.DETAILS',
  VISITS: 'portal.access.activity.VISITS',
  ALLERGIES: 'portal.access.activity.ALLERGIES',
  APPOINTMENTS: 'portal.access.activity.APPOINTMENTS',
  FILES_LINKED: 'portal.access.activity.FILES_LINKED',
  SHARED_RECORD: 'portal.access.activity.SHARED_RECORD',
  PORTAL_ACCESS: 'portal.access.activity.PORTAL_ACCESS',
};

const lineId = (index: number) => `access-${index}`;

/** When clinic staff opened or changed the patient's record, at which clinic and in what job. */
export function PortalAccessLog() {
  const { t } = useI18n();
  const { profile } = usePortalSession();
  return (
    <>
      <PageHead title={t('portal.access.title')} intro={t('portal.access.intro')} />
      <div className="portal-home">
        <section className="panel" aria-label={t('portal.access.title')}>
          <Lines />
        </section>
        {profile?.recordSharing && (
          <p className="page-intro">
            <Words
              k="portal.sharing.fromLog"
              names={{
                page: (
                  <Link className="row-link" to="/portal/sharing">
                    {t('portal.sharing.title')}
                  </Link>
                ),
              }}
            />
          </p>
        )}
        <p className="page-intro">{t('portal.access.footer')}</p>
      </div>
    </>
  );
}

function Lines() {
  const { t } = useI18n();
  const { guard } = usePortalSession();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  /** The line to move focus to once it is on the page. */
  const focusNext = useRef<number | null>(null);
  /** The latest read of the list: an answer that comes after a newer one, or after the page is left, is dropped. */
  const latestRead = useRef(0);

  const fetchFirst = useCallback(async () => {
    const read = ++latestRead.current;
    setLoad({ state: 'loading' });
    try {
      const page = await guard(() => portalApi.accessLog());
      if (read === latestRead.current) setLoad({ state: 'ready', ...page, more: 'idle' });
    } catch (err) {
      if (read === latestRead.current) setLoad({ state: 'failed', why: readErrorKey(err) });
    }
  }, [guard]);

  useEffect(() => {
    void fetchFirst();
    return () => {
      latestRead.current++;
    };
  }, [fetchFirst]);

  useEffect(() => {
    if (focusNext.current === null) return;
    document.getElementById(lineId(focusNext.current))?.focus();
    focusNext.current = null;
  }, [load]);

  async function fetchMore({ items, nextCursor }: Ready) {
    const read = latestRead.current;
    setLoad({ state: 'ready', items, nextCursor, more: 'loading' });
    try {
      const page = await guard(() => portalApi.accessLog(nextCursor!));
      if (read !== latestRead.current) return;
      // The button is gone after the last page, so focus goes on to what it brought.
      focusNext.current = page.items.length > 0 ? items.length : items.length - 1;
      setLoad({ state: 'ready', items: [...items, ...page.items], nextCursor: page.nextCursor, more: 'idle' });
    } catch (err) {
      if (read === latestRead.current) {
        setLoad({ state: 'ready', items, nextCursor, more: { failed: readErrorKey(err) } });
      }
    }
  }

  if (load.state === 'loading') return <Skeleton />;
  if (load.state === 'failed') return <ErrorRetry message={t(load.why)} onRetry={() => void fetchFirst()} />;
  if (load.items.length === 0) return <Empty title={t('portal.access.empty')} />;
  return (
    <>
      <ol className="visit-list">
        {/* A line has no id of its own. The list only grows at its end, so its place names it. */}
        {load.items.map((line, i) => (
          <li key={i}>
            <Line id={lineId(i)} line={line} />
          </li>
        ))}
      </ol>
      {typeof load.more === 'object' ? (
        <ErrorRetry message={t(load.more.failed)} onRetry={() => void fetchMore(load)} />
      ) : (
        load.nextCursor && (
          <div className="list-more">
            <button
              type="button"
              className="btn btn-secondary"
              aria-busy={load.more === 'loading' || undefined}
              onClick={() => load.more === 'idle' && void fetchMore(load)}
            >
              {t(load.more === 'loading' ? 'admin.loading' : 'portal.access.more')}
            </button>
          </div>
        )
      )}
    </>
  );
}

function Line({ id, line }: { id: string; line: PortalAccess }) {
  const { t, locale } = useI18n();
  const activity = ACTIVITIES[line.activity];
  return (
    <article id={id} className="visit" tabIndex={-1} aria-labelledby={`${id}-when`}>
      <div className="visit-meta">
        <time id={`${id}-when`} dateTime={line.at} className="visit-when">
          {formatDateTime(line.at, locale)}
        </time>
        <Byline parts={[line.clinic, jobNames(line.roles, t, locale) || t('portal.access.noRole')]} />
      </div>
      {activity && <p className="visit-reason">{t(activity)}</p>}
    </article>
  );
}
