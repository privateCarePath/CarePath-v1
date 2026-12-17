import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { platformApi, type ClinicStatus, type ClinicSummary } from '../../api/platform';
import { DataTable, type Column } from '../../components/admin/DataTable';
import { IconPlus } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Tabs } from '../../components/admin/Tabs';
import { useI18n } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import { usePlatformSession } from '../../state/platformSession';
import { AddClinicDialog } from './AddClinicDialog';
import { FirstAdminTag } from './tags';

const STATUSES: ClinicStatus[] = ['PENDING', 'VERIFIED', 'REJECTED', 'SUSPENDED'];

function isStatus(value: string | null): value is ClinicStatus {
  return value !== null && (STATUSES as string[]).includes(value);
}

/** Every clinic in one call; the tabs filter it here and count it, so switching tabs is instant. */
export function PlatformClinics() {
  const { t, locale } = useI18n();
  const { guard } = usePlatformSession();
  const [params, setParams] = useSearchParams();
  const status: ClinicStatus = isStatus(params.get('status')) ? (params.get('status') as ClinicStatus) : 'PENDING';
  const [clinics, setClinics] = useState<ClinicSummary[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [adding, setAdding] = useState(false);

  const load = useCallback(() => {
    setFailed(false);
    guard(platformApi.listClinics())
      .then(setClinics)
      .catch(() => setFailed(true));
  }, [guard]);

  useEffect(load, [load]);

  const counts = useMemo(() => {
    const c: Record<ClinicStatus, number> = { PENDING: 0, VERIFIED: 0, REJECTED: 0, SUSPENDED: 0 };
    for (const clinic of clinics ?? []) c[clinic.status] += 1;
    return c;
  }, [clinics]);

  const rows = (clinics ?? []).filter((c) => c.status === status);

  const columns: Column<ClinicSummary>[] = [
    {
      key: 'name',
      label: t('platform.col.clinic'),
      className: 'col-strong',
      render: (c) => (
        <Link className="row-link" to={`/platform/clinics/${c.id}`}>
          {c.name}
          {c.address && <span className="cell-sub">{c.address}</span>}
        </Link>
      ),
    },
    { key: 'type', label: t('platform.col.type'), render: (c) => t(`platform.type.${c.type}`) },
    {
      key: 'licence',
      label: t('platform.col.licence'),
      render: (c) => (c.licenseNumber ? <bdi className="num">{c.licenseNumber}</bdi> : <span className="text-muted">{t('platform.notGiven')}</span>),
    },
    {
      key: 'phone',
      label: t('platform.col.phone'),
      render: (c) => (c.phone ? <bdi dir="ltr" className="num">{c.phone}</bdi> : <span className="text-muted">{t('platform.notGiven')}</span>),
    },
    {
      key: 'admin',
      label: t('platform.col.firstAdmin'),
      render: (c) => <FirstAdminTag status={c.firstAdminStatus ?? 'NONE'} />,
    },
    { key: 'added', label: t('platform.col.added'), className: 'col-muted', render: (c) => formatDate(c.createdAt, locale) },
  ];

  return (
    <>
      <PageHead
        title={t('platform.clinics.title')}
        intro={t('platform.clinics.intro')}
        action={
          <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}>
            <IconPlus />
            {t('platform.clinics.add')}
          </button>
        }
      />
      <div className="tabs-bar">
        <Tabs
          label={t('platform.clinics.tabs')}
          value={status}
          onChange={(id) => setParams(id === 'PENDING' ? {} : { status: id }, { replace: true })}
          controls="clinic-list"
          items={STATUSES.map((s) => ({ id: s, label: t(`platform.status.${s}`), count: clinics ? counts[s] : undefined }))}
        />
      </div>
      <section id="clinic-list" role="tabpanel" aria-labelledby={`tab-${status}`} className="list-region">
        {failed ? (
          <ErrorRetry onRetry={load} />
        ) : clinics === null ? (
          <Skeleton />
        ) : rows.length === 0 ? (
          <Empty
            title={t(`platform.clinics.empty.${status}`)}
            body={status === 'PENDING' ? t('platform.clinics.emptyHint') : undefined}
            action={
              status === 'PENDING' ? (
                <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}>
                  <IconPlus />
                  {t('platform.clinics.add')}
                </button>
              ) : undefined
            }
          />
        ) : (
          <DataTable caption={t(`platform.status.${status}`)} columns={columns} rows={rows} rowKey={(c) => c.id} />
        )}
      </section>
      <AddClinicDialog
        open={adding}
        onClose={(added) => {
          setAdding(false);
          if (added) load();
        }}
      />
    </>
  );
}
