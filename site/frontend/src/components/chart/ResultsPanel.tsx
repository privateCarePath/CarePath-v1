import { useCallback, useEffect, useState } from 'react';
import { api, errorText } from '../../api/client';
import { FLAG_AR, range, type Order } from '../../api/clinical';
import { formatDateTime } from '../../utils/format';

export function ResultTable({ order }: { order: Order }) {
  return (
    <div className="cp-stack-tight">
      {order.results.length > 0 && (
        <table className="cp-table cp-results">
          <thead><tr><th scope="col">التحليل</th><th scope="col">النتيجة</th><th scope="col">الطبيعي</th><th scope="col"><span className="cp-sr">الحالة</span></th></tr></thead>
          <tbody>
            {order.results.map((r) => (
              <tr key={r.name} className={r.flag && r.flag !== 'NORMAL' ? 'is-abnormal' : undefined}>
                <th scope="row" dir="ltr">{r.name}</th>
                <td><bdi dir="ltr"><strong>{r.value}</strong> {r.unit}</bdi></td>
                <td className="cp-muted"><bdi dir="ltr">{range(r.refLow, r.refHigh)}</bdi></td>
                <td>{r.flag && r.flag !== 'NORMAL' && <span className="cp-flag">{FLAG_AR[r.flag]}</span>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {order.comment && <p className="cp-pre"><strong>تعليق المعمل: </strong>{order.comment}</p>}
      <span className="cp-muted">اعتمد {order.approvedBy} · {formatDateTime(order.approvedAt)}</span>
    </div>
  );
}

/** Final results for one patient; the doctor confirms seeing each new one. */
export function ResultsPanel({ admissionId, canAcknowledge }: { admissionId: string; canAcknowledge: boolean }) {
  const [orders, setOrders] = useState<Order[] | null>(null);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    api<Order[]>('GET', `/api/v1/admissions/${admissionId}/orders`).then(setOrders).catch(() => setError('معرفناش نحمّل النتايج.'));
  }, [admissionId]);
  useEffect(load, [load]);

  async function acknowledge(o: Order) {
    try {
      await api('POST', `/api/v1/orders/${o.id}/acknowledge`);
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل. جرّب تاني.'));
    }
  }

  const finals = orders?.filter((o) => o.status === 'FINAL') ?? [];
  const waiting = orders?.filter((o) => o.status === 'ORDERED' || o.status === 'COLLECTED' || o.status === 'RESULTED') ?? [];
  return (
    <div className="cp-stack">
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {waiting.length > 0 && <p className="cp-muted">فيه {waiting.length} طلب لسه في المعمل أو الأشعة.</p>}
      {orders && finals.length === 0 && <p className="cp-muted">مفيش نتايج جاهزة لسه.</p>}
      <ul className="cp-list">
        {finals.map((o) => (
          <li key={o.id} className={o.acknowledgedAt ? 'cp-order' : 'cp-order is-new'}>
            <div className="cp-order-head">
              <strong>{o.service?.nameAr}</strong>
              <span className="cp-order-tags">
                {o.critical && <span className="cp-tag is-critical">نتيجة حرجة</span>}
                {!o.acknowledgedAt && <span className="cp-tag is-new">جديدة</span>}
              </span>
            </div>
            <ResultTable order={o} />
            {canAcknowledge && !o.acknowledgedAt && (
              <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void acknowledge(o)}>شفت النتيجة</button>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}
