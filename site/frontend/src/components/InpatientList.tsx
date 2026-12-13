import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { Admission, Page } from '../api/types';
import { formatDateTime } from '../utils/format';
import { t } from '../i18n/messages';

/** Current inpatients. Read-only: what nurses, lab and pharmacy see on the admissions screen. */
export function InpatientList({ onSelect, selectedId, filter = '' }: {
  onSelect?: (a: Admission) => void; selectedId?: string | null; filter?: string;
}) {
  const [items, setItems] = useState<Admission[] | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    api<Page<Admission>>('GET', '/api/v1/admissions?size=200').then((p) => setItems(p.items)).catch(() => setError(true));
  }, []);
  if (error) return <p className="cp-alert" role="alert">{t('inpatients.error')}</p>;
  if (!items) return <p role="status">{t('loading')}</p>;
  const f = filter.trim();
  const shown = f ? items.filter((a) => [a.patient?.fullName, a.patient?.mrn, a.bed?.code].some((v) => v?.includes(f))) : items;
  if (items.length === 0) return <p className="cp-muted">{t('inpatients.empty')}</p>;
  return (
    <table className="cp-table">
      <caption className="cp-sr">{t('inpatients.title')}</caption>
      <thead>
        <tr><th scope="col">{t('inpatients.patient')}</th><th scope="col">{t('inpatients.bed')}</th><th scope="col">{t('admit.doctor')}</th><th scope="col">{t('inpatients.since')}</th>{onSelect && <th scope="col"><span className="cp-sr">{t('common.choose')}</span></th>}</tr>
      </thead>
      <tbody>
        {shown.map((a) => (
          <tr key={a.id} className={a.id === selectedId ? 'is-selected' : undefined}>
            <td><strong>{a.patient?.fullName}</strong><br /><span className="cp-muted">ملف <bdi dir="ltr">{a.patient?.mrn}</bdi></span></td>
            <td><bdi dir="ltr">{a.bed?.code}</bdi><br /><span className="cp-muted">{a.bed?.wardName}</span></td>
            <td>{a.attendingDoctor}</td>
            <td>{formatDateTime(a.admittedAt)}</td>
            {onSelect && <td><button type="button" className="cp-btn cp-btn-secondary" onClick={() => onSelect(a)}>{t('common.choose')}</button></td>}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
