import { useEffect, useState } from 'react';
import { api } from '../../api/client';
import { money, type AccountRow } from '../../api/billing';

/** Inpatient accounts (and those discharged this week) with their balances. */
export function AccountPicker({ onSelect, reloadKey = 0 }: { onSelect: (row: AccountRow) => void; reloadKey?: number }) {
  const [rows, setRows] = useState<AccountRow[] | null>(null);
  const [filter, setFilter] = useState('');
  const [error, setError] = useState(false);
  useEffect(() => {
    api<AccountRow[]>('GET', '/api/v1/accounts').then(setRows).catch(() => setError(true));
  }, [reloadKey]);
  if (error) return <p className="cp-alert" role="alert">معرفناش نحمّل الحسابات.</p>;
  if (!rows) return <p role="status">جاري التحميل…</p>;
  const f = filter.trim();
  const shown = f ? rows.filter((r) => [r.patientName, r.patientMrn, r.bedCode, r.admissionNo].some((v) => v?.includes(f))) : rows;
  return (
    <div className="cp-stack">
      <label htmlFor="acc-f" className="cp-label">دوّر على المريض</label>
      <input id="acc-f" className="cp-input" value={filter} onChange={(e) => setFilter(e.target.value)} placeholder="الاسم أو رقم الملف أو السرير أو رقم الدخول" />
      {rows.length === 0 && <p className="cp-muted">مفيش حسابات مفتوحة.</p>}
      <div className="cp-scroll">
        <table className="cp-table">
          <thead><tr><th scope="col">المريض</th><th scope="col">السرير</th><th scope="col">الصافي</th><th scope="col">المدفوع</th><th scope="col">الباقي</th><th scope="col"><span className="cp-sr">اختيار</span></th></tr></thead>
          <tbody>
            {shown.map((r) => {
              const due = Number(r.totals.balance);
              return (
                <tr key={r.admissionId}>
                  <td><strong>{r.patientName}</strong><br /><span className="cp-muted">ملف <bdi dir="ltr">{r.patientMrn}</bdi>
                    {r.payerType === 'CONTRACT' ? ' · متعاقد' : ''}{r.status === 'DISCHARGED' ? ' · خرج' : ''}{r.pendingDiscount ? ' · خصم مستني' : ''}</span></td>
                  <td><bdi dir="ltr">{r.bedCode}</bdi></td>
                  <td>{money(r.totals.net)}</td>
                  <td>{money(r.totals.paid)}</td>
                  <td className={due > 0 ? 'cp-flag' : undefined}>{due < 0 ? '− ' : ''}{money(Math.abs(due))}</td>
                  <td><button type="button" className="cp-btn cp-btn-secondary" onClick={() => onSelect(r)}>افتح</button></td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}
