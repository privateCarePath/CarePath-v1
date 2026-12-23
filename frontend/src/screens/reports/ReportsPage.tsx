import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useSearchParams } from 'react-router-dom';
import { reportsApi, type Report } from '../../api/reports';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Tabs } from '../../components/admin/Tabs';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { useStaffSession } from '../../state/staffSession';
import { ReplyDialog } from '../patients/ReplyDialog';
import { useAuthLost } from '../patients/shared';
import { Answers, Reported } from '../patients/VisitReport';
import type { ReportedVersion } from '../patients/visitShared';
import { WithdrawDialog } from './WithdrawDialog';

type Filter = 'unanswered' | 'all';

const FILTERS: Filter[] = ['unanswered', 'all'];

/** The administrator's page of patients' reports about their visits. */
export function ReportsPage() {
  const { t } = useI18n();
  const [params, setParams] = useSearchParams();
  const { key } = useLocation();
  const filter: Filter = params.get('show') === 'all' ? 'all' : 'unanswered';
  return (
    <>
      <PageHead title={t('reports.title')} intro={t('reports.intro')} />
      <div className="tabs-bar">
        <Tabs
          label={t('reports.tabs')}
          value={filter}
          onChange={(id) => setParams(id === 'all' ? { show: 'all' } : {}, { replace: true })}
          controls="report-list"
          items={FILTERS.map((f) => ({ id: f, label: t(`reports.tab.${f}`) }))}
        />
      </div>
      <section id="report-list" role="tabpanel" aria-labelledby={`tab-${filter}`} className="list-region">
        {/* A list of its own per page change: a late answer of one tab never fills the other, and
            Reports in the menu reads the list again, as it does the number. */}
        <ReportList key={key} filter={filter} />
      </section>
    </>
  );
}

type Ready = { state: 'ready'; items: Report[]; nextCursor: string | null; more: 'idle' | 'loading' | 'failed' };
type Load = { state: 'loading' } | { state: 'failed' } | Ready;

type Action = 'reply' | 'withdraw';

const articleId = (reportId: number) => `report-${reportId}`;

function ReportList({ filter }: { filter: Filter }) {
  const { t, locale } = useI18n();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  /** The report to move focus to once it is on the page. */
  const focusNext = useRef<number | null>(null);
  const { refreshOpenReports } = useStaffSession();
  /** The latest read of the list: a page asked for before it is dropped. */
  const latestRead = useRef(0);
  const [acting, setActing] = useState<{ action: Action; report: Report } | null>(null);
  /** What was just done, said above the list. A new object each time, so focus goes there again. */
  const [done, setDone] = useState<{ message: MessageKey } | null>(null);
  const doneLine = useRef<HTMLParagraphElement>(null);
  const unanswered = filter === 'unanswered';

  const fetchFirst = useCallback(async () => {
    const read = ++latestRead.current;
    setLoad({ state: 'loading' });
    try {
      const page = await reportsApi.list({ unanswered });
      if (read === latestRead.current) setLoad({ state: 'ready', ...page, more: 'idle' });
    } catch (err) {
      if (!onAuthLost(err) && read === latestRead.current) setLoad({ state: 'failed' });
    }
  }, [unanswered, onAuthLost]);

  useEffect(() => {
    void fetchFirst();
  }, [fetchFirst]);

  useEffect(() => {
    if (focusNext.current === null) return;
    // Not from under an open dialog: what is being typed there would go nowhere.
    if (!acting) document.getElementById(articleId(focusNext.current))?.focus();
    focusNext.current = null;
  }, [load, acting]);

  // After the dialog has closed and given the focus back to a button that is about to go.
  useEffect(() => {
    if (done) doneLine.current?.focus();
  }, [done]);

  function finish(message: MessageKey) {
    setActing(null);
    setDone({ message });
    void fetchFirst();
    void refreshOpenReports();
  }

  async function fetchMore({ items, nextCursor }: Ready) {
    const read = latestRead.current;
    setLoad({ state: 'ready', items, nextCursor, more: 'loading' });
    try {
      const page = await reportsApi.list({ unanswered, cursor: nextCursor! });
      if (read !== latestRead.current) return;
      // The button is gone after the last page, so focus goes on to what it brought.
      focusNext.current = (page.items[0] ?? items[items.length - 1]).id;
      setLoad({ state: 'ready', items: [...items, ...page.items], nextCursor: page.nextCursor, more: 'idle' });
    } catch (err) {
      if (!onAuthLost(err) && read === latestRead.current) setLoad({ state: 'ready', items, nextCursor, more: 'failed' });
    }
  }

  const when = new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG' : 'en-GB', { dateStyle: 'medium', timeStyle: 'short' });

  let body;
  if (load.state === 'loading') body = <Skeleton />;
  else if (load.state === 'failed') body = <ErrorRetry onRetry={() => void fetchFirst()} />;
  else if (load.items.length === 0) body = <Empty title={t(`reports.empty.${filter}`)} />;
  else
    body = (
      <>
        <ol className="visit-list">
          {load.items.map((report) => (
            <li key={report.id}>
              <ReportItem report={report} when={when} onAct={(action) => setActing({ action, report })} />
            </li>
          ))}
        </ol>
        {load.more === 'failed' ? (
          <ErrorRetry onRetry={() => void fetchMore(load)} />
        ) : (
          load.nextCursor && (
            <div className="list-more">
              <button
                type="button"
                className="btn btn-secondary"
                aria-busy={load.more === 'loading' || undefined}
                onClick={() => load.more === 'idle' && void fetchMore(load)}
              >
                {t(load.more === 'loading' ? 'admin.loading' : 'reports.more')}
              </button>
            </div>
          )
        )}
      </>
    );

  const about = acting && {
    version: reportedVersion(acting.report),
    when,
    file: t('reports.file', { n: acting.report.fileNo }),
    voidedLabel: 'reports.withdrawn' as const,
    onClose: () => setActing(null),
  };
  return (
    <>
      {done && (
        <p ref={doneLine} role="status" tabIndex={-1} className="notice notice-accent list-done">
          <span>{t(done.message)}</span>
        </p>
      )}
      {body}
      {about && acting.action === 'reply' && <ReplyDialog {...about} onSaved={() => finish('reports.done.reply')} />}
      {about && acting.action === 'withdraw' && (
        <WithdrawDialog
          {...about}
          onDone={(already) => finish(already ? 'reports.error.VISIT_ALREADY_VOIDED' : 'reports.done.withdraw')}
        />
      )}
    </>
  );
}

function reportedVersion(r: Report): ReportedVersion {
  const { visitId, visitDatetime, correctedAt, reason, detail } = r;
  return { visitId, visitDatetime, correctedAt, voided: r.withdrawnAt !== null, reason, detail };
}

function ReportItem({
  report,
  when,
  onAct,
}: {
  report: Report;
  when: Intl.DateTimeFormat;
  onAct: (action: Action) => void;
}) {
  const { t } = useI18n();
  const id = articleId(report.id);
  const at = (iso: string) => when.format(new Date(iso));
  return (
    <article id={id} className="visit" tabIndex={-1} aria-labelledby={`${id}-file ${id}-when`}>
      <div className="visit-meta">
        <strong id={`${id}-file`}>{t('reports.file', { n: report.fileNo })}</strong>
        <time id={`${id}-when`} dateTime={report.visitDatetime} className="visit-when">
          {at(report.visitDatetime)}
        </time>
        {report.doctorName && (
          <span className="text-muted">
            <bdi>{report.doctorName}</bdi>
          </span>
        )}
        {report.correctedAt && (
          <>
            <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>
            <time dateTime={report.correctedAt} className="text-muted">
              {at(report.correctedAt)}
            </time>
          </>
        )}
        {report.linkUndone ? (
          <span className="tag tag-neutral">{t('patients.visits.review.linkUndone')}</span>
        ) : (
          !report.answered && <span className="tag tag-accent-2">{t('reports.waiting')}</span>
        )}
        {report.withdrawnAt && <span className="tag tag-outline">{t('reports.withdrawn')}</span>}
      </div>
      <Reported reason={report.reason} detail={report.detail} />
      <p className="visit-reason text-muted">
        <time dateTime={report.reportedAt}>{t('reports.reportedAt', { date: at(report.reportedAt) })}</time>
      </p>
      <Answers answers={report.answers} when={when} markCorrections />
      {!report.linkUndone && (
        <div className="review-buttons">
          {/* Named with the file and the date, so the buttons can be told apart by ear. */}
          <button
            type="button"
            id={`${id}-reply`}
            className="btn btn-secondary btn-sm"
            aria-labelledby={`${id}-reply ${id}-file ${id}-when`}
            onClick={() => onAct('reply')}
          >
            {t('patients.visits.review.reply')}
          </button>
          {!report.withdrawnAt && (
            <button
              type="button"
              id={`${id}-withdraw`}
              className="btn btn-secondary btn-sm"
              aria-labelledby={`${id}-withdraw ${id}-file ${id}-when`}
              onClick={() => onAct('withdraw')}
            >
              {t('reports.withdraw')}
            </button>
          )}
        </div>
      )}
    </article>
  );
}
