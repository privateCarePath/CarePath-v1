import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { accessLogApi, type AccessLine, type FileLog } from '../../api/accessLog';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Tabs } from '../../components/admin/Tabs';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { formatDateTime } from '../../lib/dates';
import { jobNames } from '../../lib/jobs';
import { normalizeDigitsField } from '../../lib/normalize';
import { useAuthLost } from '../patients/shared';
import { Byline } from '../portal/visitParts';

type Filter = 'changed' | 'all';

const FILTERS: Filter[] = ['changed', 'all'];
const FIRST_DAY = '2000-01-01';
const LAST_DAY = '2999-12-31';

// A page left open while the server was updated can meet an action that isn't here: its line still
// shows, without the raw code.
const ACTIONS: Partial<Record<string, MessageKey>> = {
  REGISTER_PATIENT: 'accessLog.action.REGISTER_PATIENT',
  VIEW_PROFILE: 'accessLog.action.VIEW_PROFILE',
  UPDATE_PATIENT: 'accessLog.action.UPDATE_PATIENT',
  PATIENT_ID_ADDED: 'accessLog.action.PATIENT_ID_ADDED',
  VIEW_VISIT_HISTORY: 'accessLog.action.VIEW_VISIT_HISTORY',
  CREATE_VISIT: 'accessLog.action.CREATE_VISIT',
  AMEND_VISIT: 'accessLog.action.AMEND_VISIT',
  VOID_VISIT: 'accessLog.action.VOID_VISIT',
  DISPUTE_LIST_VIEWED: 'accessLog.action.DISPUTE_LIST_VIEWED',
  CLINIC_ANSWERED_DISPUTE: 'accessLog.action.CLINIC_ANSWERED_DISPUTE',
  VIEW_ALLERGIES: 'accessLog.action.VIEW_ALLERGIES',
  UPDATE_ALLERGIES: 'accessLog.action.UPDATE_ALLERGIES',
  CHANGE_APPOINTMENT: 'accessLog.action.CHANGE_APPOINTMENT',
  VIEW_SHARED_RECORD: 'accessLog.action.VIEW_SHARED_RECORD',
  PATIENT_FILES_LINKED: 'accessLog.action.PATIENT_FILES_LINKED',
  PATIENT_FILES_UNLINKED: 'accessLog.action.PATIENT_FILES_UNLINKED',
  LINK_PATIENT_ACCOUNT: 'accessLog.action.LINK_PATIENT_ACCOUNT',
  UNLINK_PATIENT_ACCOUNT: 'accessLog.action.UNLINK_PATIENT_ACCOUNT',
  SEARCH_RESULT_SHOWN: 'accessLog.action.SEARCH_RESULT_SHOWN',
  PORTAL_VIEW_HISTORY: 'accessLog.action.PORTAL_VIEW_HISTORY',
  PORTAL_EXPORT_HISTORY: 'accessLog.action.PORTAL_EXPORT_HISTORY',
  PORTAL_VIEW_VISIT: 'accessLog.action.PORTAL_VIEW_VISIT',
  PORTAL_VIEW_ALLERGIES: 'accessLog.action.PORTAL_VIEW_ALLERGIES',
  PATIENT_REVIEW_CONFIRMED: 'accessLog.action.PATIENT_REVIEW_CONFIRMED',
  PATIENT_REVIEW_DISPUTED: 'accessLog.action.PATIENT_REVIEW_DISPUTED',
};

/**
 * The file number typed or in the address, or null. Nine digits at most: a national ID or a mobile
 * typed here by mistake must not reach an address.
 */
function readFileNo(raw: string): number | null {
  const digits = normalizeDigitsField(raw);
  return /^\d{1,9}$/.test(digits) && Number(digits) > 0 ? Number(digits) : null;
}

/** The day in the address, if it is a real one the server takes. */
function readDay(raw: string | null): string {
  if (!raw || !/^\d{4}-\d{2}-\d{2}$/.test(raw) || raw < FIRST_DAY || raw > LAST_DAY) return '';
  const date = new Date(`${raw}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(raw) ? raw : '';
}

interface Search {
  fileNo: number;
  day: string;
  filter: Filter;
}

function toParams({ fileNo, day, filter }: Search): Record<string, string> {
  return { file: String(fileNo), ...(day && { day }), ...(filter === 'all' && { show: 'all' }) };
}

/**
 * The administrator finds who opened or changed a file, by its number: a patient says when, this page
 * says who. The search is the page's address, so a reload, Back and a link from a file all work.
 */
export function AccessLogPage() {
  const { t } = useI18n();
  const [params, setParams] = useSearchParams();
  const { key, state } = useLocation();
  const fileNo = readFileNo(params.get('file') ?? '');
  const day = readDay(params.get('day'));
  const filter: Filter = params.get('show') === 'all' ? 'all' : 'changed';
  return (
    <>
      <PageHead title={t('accessLog.title')} intro={t('accessLog.intro')} />
      <SearchForm
        fileNo={fileNo}
        day={day}
        onSearch={(search) =>
          // The same search again reads the list anew, and leaves nothing extra for Back.
          setParams(toParams({ ...search, filter }), { replace: search.fileNo === fileNo && search.day === day })
        }
      />
      {fileNo !== null && (
        <>
          <div className="tabs-bar">
            <Tabs
              label={t('accessLog.tabs')}
              value={filter}
              onChange={(id) => setParams(toParams({ fileNo, day, filter: id as Filter }), { replace: true })}
              controls="access-list"
              items={FILTERS.map((f) => ({ id: f, label: t(`accessLog.tab.${f}`) }))}
            />
          </div>
          <section id="access-list" role="tabpanel" aria-labelledby={`tab-${filter}`} className="list-region">
            {/* A list of its own per search: a late answer about one file never lands under another. */}
            <Log key={key} search={{ fileNo, day, filter }} takeFocus={state === FROM_LINK} />
          </section>
        </>
      )}
      <p className="page-intro access-footer">{t('accessLog.footer')}</p>
    </>
  );
}

function SearchForm({
  fileNo,
  day,
  onSearch,
}: {
  fileNo: number | null;
  day: string;
  onSearch: (search: { fileNo: number; day: string }) => void;
}) {
  const { t } = useI18n();
  const ids = { file: useId(), day: useId(), error: useId() };
  const fileBox = useRef<HTMLInputElement>(null);
  const dayBox = useRef<HTMLInputElement>(null);
  const [typed, setTyped] = useState('');
  const [typedDay, setTypedDay] = useState('');
  const [invalid, setInvalid] = useState(false);

  // Back, Forward and a link to another file change the search: the form follows it. A tab doesn't, so
  // it leaves what is typed and not sent yet.
  useEffect(() => {
    setTyped(fileNo === null ? '' : String(fileNo));
    setTypedDay(day);
    setInvalid(false);
  }, [fileNo, day]);

  function submit(e: FormEvent) {
    e.preventDefault();
    const wanted = readFileNo(typed);
    setInvalid(wanted === null);
    if (wanted === null) return fileBox.current?.focus();
    // A half-typed day reads as empty: the browser says so, rather than the list ignoring it.
    if (!dayBox.current!.reportValidity()) return;
    onSearch({ fileNo: wanted, day: typedDay });
  }

  return (
    <form className="patient-search access-search" role="search" aria-label={t('accessLog.title')} onSubmit={submit} noValidate>
      <div className="field">
        <label className="field-label" htmlFor={ids.file}>
          {t('accessLog.file')}
        </label>
        {/* No maxLength: it would cut a pasted ID down to what looks like a file number. */}
        <input
          ref={fileBox}
          id={ids.file}
          className="input"
          dir="ltr"
          inputMode="numeric"
          autoComplete="off"
          value={typed}
          aria-invalid={invalid || undefined}
          aria-describedby={invalid ? ids.error : undefined}
          onChange={(e) => setTyped(e.target.value)}
        />
      </div>
      <div className="field">
        <label className="field-label" htmlFor={ids.day}>
          {t('accessLog.day')}
        </label>
        <input
          ref={dayBox}
          id={ids.day}
          className="input"
          type="date"
          dir="ltr"
          min={FIRST_DAY}
          max={LAST_DAY}
          value={typedDay}
          onChange={(e) => setTypedDay(e.target.value)}
        />
      </div>
      <button type="submit" className="btn btn-primary">
        {t('accessLog.submit')}
      </button>
      {invalid && (
        <span id={ids.error} className="field-error">
          {t('accessLog.badNumber')}
        </span>
      )}
    </form>
  );
}

type Ready = { state: 'ready'; log: FileLog; more: 'idle' | 'loading' | 'failed' };
type Load = { state: 'loading' } | { state: 'failed' } | { state: 'notFound' } | Ready;

const MORE_LABEL = { idle: 'accessLog.more', loading: 'admin.loading', failed: 'admin.retry' } as const;

/** Marks a page change made by the link to another file's log: the link is gone, so focus goes to the log. */
const FROM_LINK = 'linked-file';

const lineId = (index: number) => `access-${index}`;

function Log({ search, takeFocus }: { search: Search; takeFocus: boolean }) {
  const { t } = useI18n();
  const { fileNo, day, filter } = search;
  const everything = filter === 'all';
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  /** The line to move focus to once it is on the page. */
  const focusNext = useRef<number | null>(null);
  /** The latest read: an answer that comes after a newer one, or after the page is left, is dropped. */
  const latestRead = useRef(0);
  const found = useRef<HTMLDivElement>(null);
  const moreButton = useRef<HTMLButtonElement>(null);

  const fetchFirst = useCallback(async () => {
    const read = ++latestRead.current;
    setLoad({ state: 'loading' });
    try {
      const log = await accessLogApi.page({ fileNo, day, everything });
      if (read === latestRead.current) setLoad({ state: 'ready', log, more: 'idle' });
    } catch (err) {
      if (read !== latestRead.current || onAuthLost(err)) return;
      setLoad({ state: codeOf(err) === 'PATIENT_NOT_FOUND' ? 'notFound' : 'failed' });
    }
  }, [fileNo, day, everything, onAuthLost]);

  useEffect(() => {
    void fetchFirst();
    return () => {
      latestRead.current++;
    };
  }, [fetchFirst]);

  useEffect(() => {
    if (takeFocus) found.current?.focus();
  }, [takeFocus]);

  useEffect(() => {
    if (focusNext.current === null) return;
    // Not from someone who went on to type another number while this was loading.
    const at = document.activeElement;
    if (at === document.body || at === moreButton.current) document.getElementById(lineId(focusNext.current))?.focus();
    focusNext.current = null;
  }, [load]);

  function tryAgain() {
    found.current?.focus();
    void fetchFirst();
  }

  async function fetchMore({ log }: Ready) {
    const read = latestRead.current;
    setLoad({ state: 'ready', log, more: 'loading' });
    try {
      const page = await accessLogApi.page({ fileNo, day, everything, cursor: log.nextCursor! });
      if (read !== latestRead.current) return;
      // The button is gone after the last page, so focus goes on to what it brought.
      focusNext.current = page.items.length > 0 ? log.items.length : log.items.length - 1;
      setLoad({ state: 'ready', log: { ...page, items: [...log.items, ...page.items] }, more: 'idle' });
    } catch (err) {
      if (read === latestRead.current && !onAuthLost(err)) setLoad({ state: 'ready', log, more: 'failed' });
    }
  }

  const ready = load.state === 'ready' ? load : null;
  return (
    <>
      {/* What the search found is read out when it arrives; the lines are left to be read at will. */}
      <div ref={found} tabIndex={-1} className="access-found" aria-live="polite">
        {load.state === 'loading' && <Skeleton />}
        {load.state === 'notFound' && <Empty title={t('accessLog.notFound')} />}
        {ready && <Found log={ready.log} search={search} />}
      </div>
      {load.state === 'failed' && <ErrorRetry onRetry={tryAgain} />}
      {ready && ready.log.items.length > 0 && (
        <ol className="visit-list access-lines">
          {/* A line has no id of its own. The list only grows at its end, so its place names it. */}
          {ready.log.items.map((line, i) => (
            <li key={i}>
              <Line id={lineId(i)} line={line} />
            </li>
          ))}
        </ol>
      )}
      {ready?.more === 'failed' && (
        <p className="form-error access-failed" role="alert">
          {t('admin.loadError')}
        </p>
      )}
      {ready?.log.nextCursor && (
        <div className="list-more">
          {/* The same button tries again after a failure, so the focus on it stays. */}
          <button
            ref={moreButton}
            type="button"
            className="btn btn-secondary"
            aria-busy={ready.more === 'loading' || undefined}
            onClick={() => ready.more !== 'loading' && void fetchMore(ready)}
          >
            {t(MORE_LABEL[ready.more])}
          </button>
        </div>
      )}
    </>
  );
}

/** Which file this is, the files that go with it, and whether there is anything to show. */
function Found({ log, search }: { log: FileLog; search: Search }) {
  const { t } = useI18n();
  const other = (file: number, notice: MessageKey) => (
    <div key={file} className="notice notice-accent file-notice">
      <p>{t(notice, { n: file })}</p>
      <Link
        className="row-link"
        to={{ search: `?${new URLSearchParams(toParams({ ...search, fileNo: file }))}` }}
        state={FROM_LINK}
      >
        {t('accessLog.showFile', { n: file })}
      </Link>
    </div>
  );
  return (
    <>
      <h2 className="panel-title">{t('accessLog.heading', { n: log.fileNo })}</h2>
      {log.linkedTo !== null && other(log.linkedTo, 'accessLog.linkedTo')}
      {log.linkedFiles.map((file) => other(file, 'accessLog.linkedFile'))}
      {log.items.length === 0 && <Empty title={t(search.day ? 'accessLog.emptyDay' : 'accessLog.empty')} />}
    </>
  );
}

function Line({ id, line }: { id: string; line: AccessLine }) {
  const { t, locale } = useI18n();
  const action = ACTIONS[line.action];
  const who = line.byPatient
    ? [t('accessLog.patient')]
    : [line.name ?? t('accessLog.noName'), jobNames(line.roles, t, locale)];
  return (
    <article id={id} className="visit" tabIndex={-1} aria-labelledby={`${id}-when ${id}-who ${id}-what`}>
      <div className="visit-meta">
        <time id={`${id}-when`} dateTime={line.at} className="visit-when">
          {formatDateTime(line.at, locale)}
        </time>
        <span id={`${id}-who`}>
          <Byline parts={who} />
        </span>
      </div>
      {action && (
        <p id={`${id}-what`} className="visit-reason">
          {t(action)}
        </p>
      )}
    </article>
  );
}
