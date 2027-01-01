import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError } from '../../api/http';
import { patientsApi } from '../../api/patients';
import { recordShareApi, type SharedRecord } from '../../api/recordShare';
import { IconArrowBack, IconWarning } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { Words } from '../../i18n/Words';
import { codeOf } from '../../lib/apiErrors';
import { formatDateTime } from '../../lib/dates';
import { since } from '../../lib/since';
import { PatientName } from './PatientName';
import { useAuthLost } from './shared';
import { SharedClinicRecord } from './SharedClinics';

/** Is it still open? */
const ASK_MS = 15_000;
/** Without an answer for this long, the record leaves the screen (SHR-16). */
const SILENCE_MS = 60_000;
/** Without a touch for this long too (SHR-15). */
const IDLE_MS = 5 * 60_000;
const TOUCHES = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart', 'scroll'] as const;

type Closed = 'ended' | 'replaced' | 'idle' | 'noAnswer';
type Load =
  | { state: 'loading' }
  | { state: 'failed'; why: MessageKey }
  | { state: 'closed'; why: Closed }
  | { state: 'ready'; name: string | null; trial: boolean; record: SharedRecord };

const ID = /^[1-9]\d{0,14}$/;
const sameTime = (a: string | null, b: string) => a !== null && new Date(a).getTime() === new Date(b).getTime();

/**
 * What the patient agreed to share from other clinics (D32), for the doctor they shared it with. Each opening is a
 * line that the patient sees. The record is in this page's memory only, and goes from it when the share is over or
 * can't be checked, and when nobody uses the screen. It can't be printed, and the browser's title never names the patient.
 */
export function SharedRecordPage() {
  const { id = '' } = useParams();
  // Keyed, so one patient's record never shows under another's address.
  return <RecordPage key={id} patientId={ID.test(id) ? Number(id) : null} />;
}

function RecordPage({ patientId }: { patientId: number | null }) {
  const { t, locale } = useI18n();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const latestRead = useRef(0);

  const open = useCallback(async () => {
    const read = ++latestRead.current;
    const show = (next: Load) => read === latestRead.current && setLoad(next);
    if (patientId === null) return show({ state: 'closed', why: 'ended' });
    show({ state: 'loading' });
    try {
      const status = await recordShareApi.status(patientId);
      if (status.state !== 'OPEN') return show({ state: 'closed', why: 'ended' });
      // The name first: a record is never read, and logged, only to be shown without whose it is.
      const { fullName } = await patientsApi.get(patientId);
      if (read !== latestRead.current) return;
      show({ state: 'ready', name: fullName, trial: status.trial, record: await recordShareApi.record(patientId) });
    } catch (err) {
      if (read !== latestRead.current || onAuthLost(err)) return;
      if (err instanceof ApiError && err.status === 404) show({ state: 'closed', why: 'ended' });
      else show({ state: 'failed', why: codeOf(err) === 'RATE_LIMITED' ? 'sharedRecord.tooMany' : 'sharedRecord.notLoaded' });
    }
  }, [patientId, onAuthLost]);

  useEffect(() => {
    void open();
    return () => void latestRead.current++;
  }, [open]);

  const until = load.state === 'ready' ? load.record.until : null;
  useEffect(() => {
    if (patientId === null || until === null) return;
    let current = true;
    let touched = since();
    let answered = since();
    let asked = since();
    const close = (why: Closed) => current && setLoad({ state: 'closed', why });

    async function ask() {
      asked = since();
      try {
        const now = await recordShareApi.status(patientId!);
        if (now.state !== 'OPEN') close('ended');
        // Another end is another share, which may have fewer clinics. It opens on a press: each opening is a line in the log.
        else if (!sameTime(now.until, until!)) close('replaced');
        else answered = since();
      } catch (err) {
        if (!current || onAuthLost(err)) return;
        if (err instanceof ApiError && err.status === 404) close('ended');
      }
    }
    /** By the clocks and not by counting, so a laptop that slept closes the record when it wakes. */
    function tick() {
      if (touched() >= IDLE_MS) close('idle');
      else if (answered() >= SILENCE_MS) close('noAnswer');
      else if (asked() >= ASK_MS) void ask();
    }
    const touch = () => {
      // A touch that wakes a screen left for too long doesn't save it.
      if (touched() < IDLE_MS) touched = since();
    };
    const timer = setInterval(tick, 1_000);
    for (const kind of TOUCHES) document.addEventListener(kind, touch, { passive: true, capture: true });
    document.addEventListener('visibilitychange', tick);
    return () => {
      current = false;
      clearInterval(timer);
      for (const kind of TOUCHES) document.removeEventListener(kind, touch, { capture: true });
      document.removeEventListener('visibilitychange', tick);
    };
  }, [patientId, until, onAuthLost]);

  const back = (
    <Link to={patientId === null ? '/staff/patients' : `/staff/patients/${patientId}`} className="back-link">
      <IconArrowBack />
      <span>{t('visitPrint.back')}</span>
    </Link>
  );

  if (load.state !== 'ready') {
    return (
      <>
        <div className="page-head">{back}</div>
        {load.state === 'loading' && <Skeleton rows={3} />}
        {load.state === 'failed' && <ErrorRetry message={t(load.why)} onRetry={() => void open()} />}
        {load.state === 'closed' && (
          <div className="empty" role="alert">
            <h1 className="empty-title">{t(`sharedRecord.${load.why}`)}</h1>
            {load.why !== 'ended' && (
              <button type="button" className="btn btn-secondary" onClick={() => void open()}>
                {t(load.why === 'replaced' ? 'sharedRecord.openNew' : 'sharedRecord.openAgain')}
              </button>
            )}
          </div>
        )}
      </>
    );
  }

  const { name, trial, record } = load;
  return (
    <>
      <p className="print-refused">{t('sharedRecord.notPrinted')}</p>
      <div className="shared-record">
        <PageHead
          above={back}
          title={<Words k="sharedRecord.title" names={{ name: <PatientName name={name} /> }} />}
          meta={trial && <span className="tag tag-accent-2">{t('share.trial')}</span>}
          intro={t('patients.share.until', { date: formatDateTime(record.until, locale) })}
        />
        <div className="notice notice-accent shared-sentence">
          <IconWarning />
          <p>{t('sharedRecord.sentence')}</p>
        </div>
        {record.clinics.length === 0 ? (
          <p className="text-muted">{t('sharedRecord.noClinics')}</p>
        ) : (
          record.clinics.map((clinic, i) => <SharedClinicRecord key={i} of={clinic} />)
        )}
      </div>
    </>
  );
}
