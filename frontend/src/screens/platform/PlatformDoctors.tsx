import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { DOCTOR_LISTS, platformDoctorsApi, type DoctorList, type DoctorPage, type DoctorRow } from '../../api/platformDoctors';
import { DataTable, type Column } from '../../components/admin/DataTable';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Tabs } from '../../components/admin/Tabs';
import { useI18n } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import { usePlatformSession } from '../../state/platformSession';

function isList(value: string | null): value is DoctorList {
  return (DOCTOR_LISTS as readonly (string | null)[]).includes(value);
}

/** The doctors who sent a licence number, one state at a time: each tab is its own read, 50 at a time. */
export function PlatformDoctors() {
  const { t, locale } = useI18n();
  const { guard, doctorsWaiting, doctorsWaitingAre } = usePlatformSession();
  const [params, setParams] = useSearchParams();
  const asked = params.get('status');
  const status: DoctorList = isList(asked) ? asked : 'PENDING';
  const [page, setPage] = useState<DoctorPage | null>(null);
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  /** The latest read: an answer for the tab before is dropped. */
  const latest = useRef(0);

  const load = useCallback(
    async (cursor?: string) => {
      const read = ++latest.current;
      if (!cursor) setPage(null);
      setFailed(false);
      setBusy(true);
      try {
        const next = await guard(platformDoctorsApi.list(status, cursor));
        if (read !== latest.current) return;
        doctorsWaitingAre(next.waiting);
        setPage((shown) => {
          const before = cursor && shown ? shown.items : [];
          const known = new Set(before.map((d) => d.id));
          return { ...next, items: [...before, ...next.items.filter((d) => !known.has(d.id))] };
        });
      } catch {
        if (read === latest.current) setFailed(true);
      } finally {
        if (read === latest.current) setBusy(false);
      }
    },
    [guard, doctorsWaitingAre, status],
  );

  useEffect(() => {
    void load();
    return () => {
      latest.current++;
    };
  }, [load]);

  const next = page?.nextCursor ?? undefined;
  const columns: Column<DoctorRow>[] = [
    {
      key: 'name',
      label: t('doctors.col.name'),
      className: 'col-strong',
      render: (d) => (
        <Link className="row-link" to={`/platform/doctors/${d.id}`}>
          <bdi>{d.fullName}</bdi>
        </Link>
      ),
    },
    { key: 'clinic', label: t('platform.col.clinic'), render: (d) => <bdi>{d.clinicName}</bdi> },
    {
      key: 'specialty',
      label: t('doctors.col.specialty'),
      render: (d) => (d.specialty ? <bdi>{d.specialty}</bdi> : <span className="text-muted">{t('platform.notGiven')}</span>),
    },
    { key: 'syndicate', label: t('licence.syndicate'), render: (d) => t(`syndicate.${d.syndicate}`) },
    { key: 'number', label: t('licence.number'), render: (d) => <bdi dir="ltr">{d.number}</bdi> },
    { key: 'sent', label: t('doctors.col.sent'), className: 'col-muted', render: (d) => formatDate(d.sentAt, locale) },
  ];

  return (
    <>
      <PageHead title={t('doctors.title')} intro={t('doctors.intro')} />
      <div className="tabs-bar">
        <Tabs
          label={t('doctors.tabs')}
          value={status}
          onChange={(id) => setParams(id === 'PENDING' ? {} : { status: id }, { replace: true })}
          controls="doctor-list"
          items={DOCTOR_LISTS.map((s) => ({
            id: s,
            label: t(`doctors.status.${s}`),
            count: s === 'PENDING' ? (doctorsWaiting ?? undefined) : undefined,
          }))}
        />
      </div>
      <section id="doctor-list" role="tabpanel" aria-labelledby={`tab-${status}`} className="list-region">
        {page === null ? (
          failed ? <ErrorRetry onRetry={() => void load()} /> : <Skeleton />
        ) : page.items.length === 0 ? (
          <Empty title={t(`doctors.empty.${status}`)} />
        ) : (
          <>
            <DataTable caption={t(`doctors.status.${status}`)} columns={columns} rows={page.items} rowKey={(d) => d.id} />
            {failed ? (
              <ErrorRetry onRetry={() => void load(next)} />
            ) : (
              next && (
                <button
                  type="button"
                  className="btn btn-secondary list-more"
                  aria-busy={busy || undefined}
                  onClick={() => !busy && void load(next)}
                >
                  {t('patients.noId.more')}
                </button>
              )
            )}
          </>
        )}
      </section>
    </>
  );
}
