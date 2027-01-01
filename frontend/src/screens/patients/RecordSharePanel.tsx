import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError } from '../../api/http';
import { recordShareApi, type ShareStatus } from '../../api/recordShare';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDateTime } from '../../lib/dates';
import { AskRecordDialog, type Asking } from './AskRecordDialog';
import { useAuthLost } from './shared';

const WAITING_MS = 3_000;
/** A first answer that didn't come is asked for again, without a word: nobody knows yet whether sharing is on. */
const AGAIN_MS = 10_000;

const REFUSALS: Partial<Record<string, MessageKey>> = {
  RATE_LIMITED: 'patients.share.tooMany',
  PORTAL_NEEDS_NATIONAL_ID: 'patients.share.needsId',
};

/**
 * Asking a patient for their record from other clinics (D32), for doctors. While sharing is off its address is a 404
 * and nothing shows. The doctor makes a code, the patient scans it, and the record opens by itself when they agree.
 * Until then the screen knows only that it waits: a "no" and a wrong person look the same.
 */
export function RecordSharePanel({ patientId }: { patientId: number }) {
  const { t, locale } = useI18n();
  const navigate = useNavigate();
  const onAuthLost = useAuthLost();
  const [status, setStatus] = useState<ShareStatus | null>(null);
  const [off, setOff] = useState(false);
  /** The server didn't answer the last question. */
  const [trouble, setTrouble] = useState(false);
  const [asking, setAsking] = useState<Asking | null>(null);
  const showsCode = asking?.step === 'code';
  const before = showsCode ? asking.before : undefined;
  const latestAsk = useRef(0);
  const here = `/staff/patients/${patientId}/other-clinics`;

  const look = useCallback(async () => {
    try {
      const next = await recordShareApi.status(patientId);
      setTrouble(false);
      setStatus(next);
      return next;
    } catch (err) {
      if (onAuthLost(err)) return null;
      if (err instanceof ApiError && err.status === 404) setOff(true);
      else setTrouble(true);
      return null;
    }
  }, [patientId, onAuthLost]);

  // The first answer.
  useEffect(() => {
    if (off || status) return;
    void look();
    const timer = setInterval(() => void look(), AGAIN_MS);
    return () => clearInterval(timer);
  }, [off, status === null, look]);

  // While a code works: every few seconds, and only on a page that is seen. Only the server says that its time is over.
  const waiting = !off && (showsCode || status?.state === 'WAITING' || status?.newCodeWaiting === true);
  useEffect(() => {
    if (!waiting) return;
    let current = true;
    let busy = false;
    const tick = async () => {
      if (busy || document.hidden) return;
      busy = true;
      const next = await look();
      busy = false;
      if (!current || !next || !showsCode) return;
      if (next.state === 'OPEN' && next.until !== before) navigate(here);
      else if (next.state !== 'WAITING' && !next.newCodeWaiting) setAsking({ step: 'over', stillOpen: next.state === 'OPEN' });
    };
    const timer = setInterval(() => void tick(), WAITING_MS);
    const seen = () => void tick();
    document.addEventListener('visibilitychange', seen);
    return () => {
      current = false;
      clearInterval(timer);
      document.removeEventListener('visibilitychange', seen);
    };
  }, [waiting, showsCode, before, look, navigate, here]);

  async function ask() {
    const mine = ++latestAsk.current;
    setAsking({ step: 'making' });
    setTrouble(false);
    let next: Asking;
    try {
      // What is open now, and not what this page last heard, so that an older share isn't taken for a yes to this code.
      const now = await recordShareApi.status(patientId);
      if (mine !== latestAsk.current) return;
      setStatus(now);
      const { shareLink } = await recordShareApi.ask(patientId);
      next = { step: 'code', link: shareLink, at: Date.now(), before: now.state === 'OPEN' ? now.until : undefined };
    } catch (err) {
      if (onAuthLost(err)) return;
      next = { step: 'failed', why: REFUSALS[codeOf(err)] ?? genericErrorKey(err) };
    }
    if (mine === latestAsk.current) setAsking(next);
  }

  /** A code that was shown goes on working, so the panel goes on asking. */
  function close() {
    latestAsk.current++;
    setAsking(null);
    void look();
  }

  if (off || !status) return null;
  return (
    <section className="panel" aria-labelledby="record-share-title">
      <div className="panel-head">
        <h2 id="record-share-title" className="panel-title">
          {t('patients.share.title')}
        </h2>
        {status.trial && <span className="tag tag-accent-2">{t('share.trial')}</span>}
      </div>
      {status.state === 'OPEN' ? (
        <>
          <p className="portal-state">{status.until && t('patients.share.until', { date: formatDateTime(status.until, locale) })}</p>
          <div className="portal-actions">
            <Link className="btn btn-primary btn-sm" to={here}>
              {t('patients.share.open')}
            </Link>
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => void ask()}>
              {t('patients.share.askAgain')}
            </button>
          </div>
          <p className="text-muted">{t('patients.share.askAgainWhy')}</p>
        </>
      ) : (
        <>
          <p className="portal-state text-muted">{t('patients.share.intro')}</p>
          <div className="portal-actions">
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => void ask()}>
              {t('patients.share.ask')}
            </button>
          </div>
        </>
      )}
      {asking && <AskRecordDialog asking={asking} trial={status.trial} trouble={trouble} onAgain={() => void ask()} onClose={close} />}
    </section>
  );
}
