import { useCallback, useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { patientsApi, type WaitingPage, type WaitingPatient } from '../../api/patients';
import { DataTable, type Column } from '../../components/admin/DataTable';
import { ErrorRetry } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { formatDateTime } from '../../lib/dates';
import { PatientName } from './PatientName';
import { sexKey, useAuthLost } from './shared';

/**
 * The files opened without an ID, newest first, until someone adds it. Nothing shows while none
 * waits, and a list that can't be read leaves the rest of the page as it is.
 */
export function WaitingList() {
  const { t, locale } = useI18n();
  const onAuthLost = useAuthLost();
  const titleId = useId();
  const [page, setPage] = useState<WaitingPage | null>(null);
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);

  const load = useCallback(
    async (cursor?: string) => {
      setBusy(true);
      setFailed(false);
      try {
        const next = await patientsApi.waiting(cursor);
        setPage((shown) => {
          const before = cursor && shown ? shown.items : [];
          const known = new Set(before.map((p) => p.id));
          return { ...next, items: [...before, ...next.items.filter((p) => !known.has(p.id))] };
        });
      } catch (err) {
        if (!onAuthLost(err)) setFailed(true);
      } finally {
        setBusy(false);
      }
    },
    [onAuthLost],
  );

  useEffect(() => {
    void load();
  }, [load]);

  const next = page?.nextCursor ?? undefined;
  const retry = failed && <ErrorRetry onRetry={() => void load(next)} />;
  if (!page || page.items.length === 0) return retry || null;

  const columns: Column<WaitingPatient>[] = [
    {
      key: 'name',
      label: t('patients.col.name'),
      className: 'col-strong',
      render: (p) => (
        <Link className="row-link" to={`/staff/patients/${p.id}`}>
          <PatientName name={p.fullName} />
        </Link>
      ),
    },
    { key: 'file', label: t('patients.col.fileNo'), render: (p) => <bdi dir="ltr">{p.fileNo}</bdi> },
    {
      key: 'sex',
      label: t('patients.col.sex'),
      render: (p) => {
        const k = sexKey(p.gender);
        return k ? t(k) : '—';
      },
    },
    { key: 'description', label: t('patients.field.description'), render: (p) => (p.description ? <bdi>{p.description}</bdi> : '—') },
    { key: 'opened', label: t('patients.noId.openedAt'), className: 'col-muted', render: (p) => formatDateTime(p.createdAt, locale) },
  ];
  const title = t('patients.noId.waiting', { n: page.total });

  return (
    <section className="waiting-list" aria-labelledby={titleId}>
      <h2 id={titleId} className="panel-title">
        {title}
      </h2>
      <DataTable columns={columns} rows={page.items} rowKey={(p) => p.id} caption={title} />
      {retry ||
        (next && (
          <button type="button" className="btn btn-secondary" onClick={() => void load(next)} disabled={busy} aria-busy={busy || undefined}>
            {t('patients.noId.more')}
          </button>
        ))}
    </section>
  );
}
