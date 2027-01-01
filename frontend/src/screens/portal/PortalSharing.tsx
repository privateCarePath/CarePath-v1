import { useCallback, useEffect, useRef, useState } from 'react';
import { Navigate } from 'react-router-dom';
import { ApiError } from '../../api/http';
import { portalSharesApi, type PortalShare } from '../../api/portalShares';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { Words } from '../../i18n/Words';
import { formatDateTime } from '../../lib/dates';
import { usePortalSession } from '../../state/portalSession';
import { readErrorKey } from './shared';
import { Byline } from './visitParts';

type Load = { state: 'loading' } | { state: 'failed'; why: MessageKey } | { state: 'off' } | { state: 'ready'; shares: PortalShare[] };

// A page left open while the server was updated can meet a reason that isn't here: then it just says that it stopped.
const WHY: Partial<Record<string, MessageKey>> = {
  EXPIRED: 'portal.sharing.why.EXPIRED',
  STOPPED: 'portal.sharing.why.STOPPED',
  REPLACED: 'portal.sharing.why.REPLACED',
};
/** The rest are behind a press: a day with many openings would fill a phone. */
const SHOWN = 3;

/** The doctors who may read the patient's record from other clinics (D32), with Stop, and those who could before. */
export function PortalSharing() {
  const { t } = useI18n();
  const { guard } = usePortalSession();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [stopping, setStopping] = useState<number | null>(null);
  const [stopped, setStopped] = useState<string | null>(null);
  /** The share whose Stop got no answer. */
  const [unsure, setUnsure] = useState<number | null>(null);
  const said = useRef<HTMLParagraphElement>(null);
  const latestRead = useRef(0);

  /** `quiet` keeps the list until the new one comes, also when it doesn't. */
  const read = useCallback(
    async (quiet = false) => {
      const mine = ++latestRead.current;
      const show = (next: Load) => mine === latestRead.current && setLoad(next);
      if (!quiet) show({ state: 'loading' });
      try {
        show({ state: 'ready', shares: await guard(() => portalSharesApi.list()) });
      } catch (err) {
        if (!quiet) show(err instanceof ApiError && err.status === 404 ? { state: 'off' } : { state: 'failed', why: readErrorKey(err) });
      }
    },
    [guard],
  );
  useEffect(() => {
    void read();
    return () => void latestRead.current++;
  }, [read]);

  // The button that had the focus goes with its share.
  useEffect(() => {
    if (stopped !== null) said.current?.focus();
  }, [stopped]);

  async function stop(share: PortalShare) {
    if (stopping !== null) return;
    setStopping(share.id);
    setStopped(null);
    setUnsure(null);
    try {
      await guard(() => portalSharesApi.stop(share.id));
      // At once, without waiting for the new list.
      setLoad((now) =>
        now.state === 'ready'
          ? { ...now, shares: now.shares.map((one) => (one.id === share.id ? { ...one, open: false, ended: 'STOPPED' } : one)) }
          : now,
      );
      setStopped(share.doctorName);
      void read(true);
    } catch {
      setUnsure(share.id);
    } finally {
      setStopping(null);
    }
  }

  if (load.state === 'off') return <Navigate to="/portal" replace />;
  const shares = load.state === 'ready' ? load.shares : [];
  const now = shares.filter((share) => share.open);
  const ended = shares.filter((share) => !share.open);
  return (
    <>
      <PageHead title={t('portal.sharing.title')} intro={t('portal.sharing.intro')} />
      <div className="portal-home">
        <p ref={said} role="status" tabIndex={-1} className={stopped === null ? 'visually-hidden' : 'notice notice-accent'}>
          {stopped !== null && (
            <span>
              <Words k="portal.sharing.stopped" names={{ doctor: stopped }} />
            </span>
          )}
        </p>
        {load.state === 'loading' && <Skeleton rows={2} />}
        {load.state === 'failed' && <ErrorRetry message={t(load.why)} onRetry={() => void read()} />}
        {load.state === 'ready' && (
          <section className="panel" aria-labelledby="sharing-now">
            <h2 id="sharing-now" className="panel-title">
              {t('portal.sharing.now')}
            </h2>
            {now.length === 0 ? (
              <p className="text-muted">{t('portal.sharing.nobody')}</p>
            ) : (
              <ul className="visit-list">
                {now.map((share) => (
                  <li key={share.id}>
                    <ShareLine share={share}>
                      <button
                        type="button"
                        id={`stop-${share.id}`}
                        className="btn btn-primary"
                        aria-labelledby={`stop-${share.id} sharing-${share.id}`}
                        aria-busy={stopping === share.id || undefined}
                        disabled={stopping !== null}
                        onClick={() => void stop(share)}
                      >
                        {t('portal.sharing.stop')}
                      </button>
                      {unsure === share.id && (
                        <p className="form-error" role="alert">
                          {t('portal.sharing.stopUnsure')}
                        </p>
                      )}
                    </ShareLine>
                  </li>
                ))}
              </ul>
            )}
          </section>
        )}
        {ended.length > 0 && (
          <section className="panel" aria-labelledby="sharing-ended">
            <h2 id="sharing-ended" className="panel-title">
              {t('portal.sharing.ended')}
            </h2>
            <ul className="visit-list">
              {ended.map((share) => (
                <li key={share.id}>
                  <ShareLine share={share} />
                </li>
              ))}
            </ul>
          </section>
        )}
      </div>
    </>
  );
}

function ShareLine({ share, children }: { share: PortalShare; children?: React.ReactNode }) {
  const { t, locale } = useI18n();
  const at = (time: string) => formatDateTime(time, locale);
  return (
    <article className="visit share-line" aria-labelledby={`sharing-${share.id}`}>
      <h3 id={`sharing-${share.id}`} className="share-doctor">
        <bdi>{share.doctorName}</bdi>
      </h3>
      <p>
        <Byline parts={[share.doctorSpecialty, share.clinic]} />
      </p>
      {share.open ? (
        <p>
          <strong>{t('portal.sharing.until', { date: at(share.until) })}</strong>
        </p>
      ) : (
        <p className="visit-meta">
          <span className="tag tag-neutral">{t(WHY[share.ended ?? ''] ?? 'portal.sharing.why.CLOSED')}</span>
          {share.endedAt && <span className="text-muted">{at(share.endedAt)}</span>}
        </p>
      )}
      <p>
        {t('portal.sharing.clinics')}: <Byline parts={share.clinics} />
      </p>
      {!share.open && <p className="text-muted">{t('portal.sharing.agreedAt', { date: at(share.agreedAt) })}</p>}
      <Openings of={share} />
      {children}
    </article>
  );
}

function Openings({ of: { open, openings } }: { of: PortalShare }) {
  const { t, locale } = useI18n();
  const { total, times } = openings;
  if (total === 0) return <p>{t(open ? 'portal.sharing.notYet' : 'portal.sharing.never')}</p>;
  // Arabic counts three to ten with another word than eleven and more, or two.
  const key = total === 1 ? 'portal.sharing.openedOnce' : total >= 3 && total <= 10 ? 'portal.sharing.opened' : 'portal.sharing.openedMany';
  const line = (time: string, i: number) => (
    <li key={i}>
      <time dateTime={time}>{formatDateTime(time, locale)}</time>
    </li>
  );
  const older = times.slice(SHOWN);
  return (
    <div className="share-openings">
      <p>{t(key, { n: total })}</p>
      <ul>{times.slice(0, SHOWN).map(line)}</ul>
      {older.length > 0 && (
        <details>
          <summary>{t('portal.sharing.earlier')}</summary>
          <ul>{older.map(line)}</ul>
          {total > times.length && <p className="text-muted">{t('portal.sharing.last', { n: times.length })}</p>}
        </details>
      )}
    </div>
  );
}
