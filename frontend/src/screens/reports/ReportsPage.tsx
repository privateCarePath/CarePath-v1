import { useCallback, useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { reportsApi, type Report } from '../../api/reports';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Tabs } from '../../components/admin/Tabs';
import { useI18n } from '../../i18n/I18n';
import { useAuthLost } from '../patients/shared';
import { Answers, Reported } from '../patients/VisitReport';

type Filter = 'unanswered' | 'all';

const FILTERS: Filter[] = ['unanswered', 'all'];

/** The administrator's page of patients' reports about their visits. */
export function ReportsPage() {
  const { t } = useI18n();
  const [params, setParams] = useSearchParams();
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
        {/* A list of its own per tab, so a late answer of one never fills the other. */}
        <ReportList key={filter} filter={filter} />
      </section>
    </>
  );
}

type Load =
  | { state: 'loading' }
  | { state: 'failed' }
  | { state: 'ready'; items: Report[]; nextCursor: string | null; more: 'idle' | 'loading' | 'failed' };

const articleId = (visitId: number) => `report-${visitId}`;

function ReportList({ filter }: { filter: Filter }) {
  const { t, locale } = useI18n();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  /** The report to move focus to once it is on the page. */
  const focusNext = useRef<number | null>(null);
  const unanswered = filter === 'unanswered';

  const fetchFirst = useCallback(async () => {
    setLoad({ state: 'loading' });
    try {
      setLoad({ state: 'ready', ...(await reportsApi.list({ unanswered })), more: 'idle' });
    } catch (err) {
      if (!onAuthLost(err)) setLoad({ state: 'failed' });
    }
  }, [unanswered, onAuthLost]);

  useEffect(() => {
    void fetchFirst();
  }, [fetchFirst]);

  useEffect(() => {
    if (focusNext.current === null) return;
    document.getElementById(articleId(focusNext.current))?.focus();
    focusNext.current = null;
  }, [load]);

  if (load.state === 'loading') return <Skeleton />;
  if (load.state === 'failed') return <ErrorRetry onRetry={() => void fetchFirst()} />;
  const { items, nextCursor, more } = load;
  if (items.length === 0) return <Empty title={t(`reports.empty.${filter}`)} />;

  async function fetchMore(cursor: string) {
    setLoad({ state: 'ready', items, nextCursor, more: 'loading' });
    try {
      const page = await reportsApi.list({ unanswered, cursor });
      // The button is gone after the last page, so focus goes on to what it brought.
      focusNext.current = (page.items[0] ?? items[items.length - 1]).visitId;
      setLoad({ state: 'ready', items: [...items, ...page.items], nextCursor: page.nextCursor, more: 'idle' });
    } catch (err) {
      if (!onAuthLost(err)) setLoad({ state: 'ready', items, nextCursor, more: 'failed' });
    }
  }

  const when = new Intl.DateTimeFormat(locale === 'ar' ? 'ar-EG' : 'en-GB', { dateStyle: 'medium', timeStyle: 'short' });
  return (
    <>
      <ol className="visit-list">
        {items.map((report) => (
          <li key={report.visitId}>
            <ReportItem report={report} when={when} />
          </li>
        ))}
      </ol>
      {more === 'failed' ? (
        <ErrorRetry onRetry={() => void fetchMore(nextCursor!)} />
      ) : (
        nextCursor && (
          <div className="list-more">
            <button
              type="button"
              className="btn btn-secondary"
              aria-busy={more === 'loading' || undefined}
              onClick={() => more === 'idle' && void fetchMore(nextCursor)}
            >
              {t(more === 'loading' ? 'admin.loading' : 'reports.more')}
            </button>
          </div>
        )
      )}
    </>
  );
}

function ReportItem({ report, when }: { report: Report; when: Intl.DateTimeFormat }) {
  const { t } = useI18n();
  const id = articleId(report.visitId);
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
        {!report.answered && <span className="tag tag-accent-2">{t('reports.waiting')}</span>}
        {report.withdrawnAt && <span className="tag tag-outline">{t('reports.withdrawn')}</span>}
      </div>
      <Reported reason={report.reason} detail={report.detail} />
      <p className="visit-reason text-muted">
        <time dateTime={report.reportedAt}>{t('reports.reportedAt', { date: at(report.reportedAt) })}</time>
      </p>
      <Answers answers={report.answers} when={when} markCorrections />
    </article>
  );
}
