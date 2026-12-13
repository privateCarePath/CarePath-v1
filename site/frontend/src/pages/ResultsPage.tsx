import { useCallback, useEffect, useMemo, useState } from 'react';
import { api, errorText } from '../api/client';
import { CATEGORY_AR, FLAG_AR, PRIORITY_AR, range, type Order, type OrderStatus, type ServiceCategory, type ServiceItem } from '../api/clinical';
import type { Page } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { AdmissionSelector } from '../components/AdmissionSelector';
import { ResultsPanel } from '../components/chart/ResultsPanel';
import { Tabs } from '../components/Tabs';
import { can } from '../config/screens';
import { toLatinDigits } from '../utils/digits';
import { formatDateTime } from '../utils/format';

/** Lab and radiology get the worklist; doctors and nurses look up a patient's final results. */
export function ResultsPage() {
  const { me } = useAuth();
  if (!me) return null;
  const isLab = can(me.permissions, 'RESULTS', 'EDIT') || can(me.permissions, 'RESULTS', 'APPROVE');
  if (isLab) return <Worklist canEnter={can(me.permissions, 'RESULTS', 'EDIT')} canApprove={can(me.permissions, 'RESULTS', 'APPROVE')} />;
  return (
    <section className="cp-page">
      <h1 className="cp-h1">النتائج</h1>
      <AdmissionSelector title="اختار المريض">
        {(a) => <ResultsPanel admissionId={a.id} canAcknowledge={can(me.permissions, 'ROUND', 'EDIT')} />}
      </AdmissionSelector>
    </section>
  );
}

const STEPS: { status: OrderStatus; label: string }[] = [
  { status: 'ORDERED', label: 'محتاج استلام' },
  { status: 'COLLECTED', label: 'محتاج نتيجة' },
  { status: 'RESULTED', label: 'محتاج اعتماد' },
];

function Worklist({ canEnter, canApprove }: { canEnter: boolean; canApprove: boolean }) {
  const [category, setCategory] = useState<ServiceCategory>('LAB');
  const [orders, setOrders] = useState<Order[] | null>(null);
  const [step, setStep] = useState<OrderStatus>('ORDERED');
  const [catalog, setCatalog] = useState<ServiceItem[]>([]);
  const [open, setOpen] = useState<string | null>(null);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    setError('');
    api<Page<Order>>('GET', `/api/v1/orders/queue?category=${category}`).then((p) => setOrders(p.items)).catch(() => setError('معرفناش نحمّل الطلبات.'));
  }, [category]);
  useEffect(load, [load]);
  useEffect(() => {
    api<ServiceItem[]>('GET', '/api/v1/catalog/services').then(setCatalog).catch(() => setCatalog([]));
  }, []);

  const counts = useMemo(() => Object.fromEntries(STEPS.map((s) => [s.status, orders?.filter((o) => o.status === s.status).length ?? 0])), [orders]);
  const shown = orders?.filter((o) => o.status === step) ?? [];
  const params = useMemo(() => new Map(catalog.map((s) => [s.id, s])), [catalog]);

  async function act(path: string, fallback: string) {
    try {
      await api('POST', path);
      load();
    } catch (err) {
      setError(errorText(err, fallback));
    }
  }

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">شغل المعمل والأشعة</h1>
        <button type="button" className="cp-link" onClick={load}>تحديث</button>
      </div>
      <div className="cp-segmented" role="radiogroup" aria-label="القسم">
        {(Object.keys(CATEGORY_AR) as ServiceCategory[]).map((c) => (
          <button key={c} type="button" role="radio" aria-checked={category === c} className={category === c ? 'is-active' : ''}
            onClick={() => { setCategory(c); setOpen(null); }}>{CATEGORY_AR[c]}</button>
        ))}
      </div>
      <Tabs label="مرحلة الطلب" value={step} onChange={(s) => { setStep(s as OrderStatus); setOpen(null); }}
        tabs={STEPS.map((s) => ({ id: s.status, label: <>{s.label} <span className="cp-count-badge">{counts[s.status]}</span></> }))} />
      <div aria-live="polite">{error && <p className="cp-alert" role="alert">{error}</p>}</div>
      {orders === null && !error && <p role="status">جاري التحميل…</p>}
      {orders && shown.length === 0 && <p className="cp-muted">مفيش حاجة هنا دلوقتي.</p>}
      <ul className="cp-list" role="tabpanel" id={'panel-' + step} aria-labelledby={'tab-' + step}>
        {shown.map((o) => (
          <li key={o.id} className={'cp-order is-' + o.priority.toLowerCase()}>
            <div className="cp-order-head">
              <span className="cp-stack-tight">
                <strong>{o.service?.nameAr} · {o.patientName}</strong>
                <span className="cp-muted">
                  ملف <bdi dir="ltr">{o.patientMrn}</bdi> · سرير <bdi dir="ltr">{o.bedCode}</bdi> {o.wardName}
                  {o.service?.specimen ? ' · ' + o.service.specimen : ''} · {o.orderedBy} · {formatDateTime(o.orderedAt)}
                </span>
                {o.note && <span>ملاحظة الطبيب: {o.note}</span>}
              </span>
              <span className="cp-order-tags">
                {o.priority !== 'ROUTINE' && <span className={'cp-tag is-' + o.priority.toLowerCase()}>{PRIORITY_AR[o.priority]}</span>}
              </span>
            </div>
            {o.status === 'ORDERED' && canEnter && (
              <button type="button" className="cp-btn" onClick={() => void act(`/api/v1/orders/${o.id}/sample-received`, 'معرفناش نسجّل الاستلام.')}>
                {o.service?.category === 'LAB' ? 'العينة وصلت' : 'المريض وصل'}
              </button>
            )}
            {(o.status === 'COLLECTED' || o.status === 'RESULTED') && canEnter && (open === o.id
              ? <ResultEntry order={o} service={o.service ? params.get(o.service.id) : undefined} onSaved={() => { setOpen(null); load(); }} onCancel={() => setOpen(null)} />
              : <button type="button" className={o.status === 'COLLECTED' ? 'cp-btn' : 'cp-link'} onClick={() => setOpen(o.id)}>
                  {o.status === 'COLLECTED' ? 'اكتب النتيجة' : 'تعديل النتيجة'}
                </button>)}
            {o.status === 'RESULTED' && open !== o.id && (
              <>
                <DraftPreview order={o} />
                {canApprove && (
                  <button type="button" className="cp-btn" onClick={() => void act(`/api/v1/orders/${o.id}/results/approve`, 'معرفناش نعتمد النتيجة.')}>
                    اعتماد النتيجة
                  </button>
                )}
              </>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}

function DraftPreview({ order }: { order: Order }) {
  return (
    <div className="cp-stack-tight">
      {order.results.map((r) => (
        <span key={r.name} dir="ltr" className={r.flag && r.flag !== 'NORMAL' ? 'cp-flag' : undefined}>
          {r.name}: <strong>{r.value}</strong> {r.unit} {r.flag && r.flag !== 'NORMAL' ? FLAG_AR[r.flag] : ''}
        </span>
      ))}
      {order.comment && <span className="cp-pre">{order.comment}</span>}
      {order.critical && <span className="cp-tag is-critical">حرجة</span>}
    </div>
  );
}

/** One input per measured value with its unit and normal range; a report box for imaging and free text. */
export function ResultEntry({ order, service, onSaved, onCancel }: {
  order: Order; service: ServiceItem | undefined; onSaved: () => void; onCancel: () => void;
}) {
  const parameters = service?.parameters ?? [];
  const existing = new Map(order.results.map((r) => [r.name, r.value]));
  const [values, setValues] = useState<Record<string, string>>(
    Object.fromEntries(parameters.map((p) => [p.id, existing.get(p.name) ?? ''])));
  const [comment, setComment] = useState(order.comment ?? '');
  const [critical, setCritical] = useState(order.critical);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const hasAny = Object.values(values).some((v) => v.trim()) || comment.trim();

  async function save() {
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/orders/${order.id}/results`, {
        values: parameters.filter((p) => values[p.id]?.trim()).map((p) => ({ parameterId: p.id, value: toLatinDigits(values[p.id].trim()) })),
        comment: comment.trim() || null,
        critical,
      });
      onSaved();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ النتيجة. جرّب تاني.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="cp-stack cp-panel" role="group" aria-label={'نتيجة ' + (order.service?.nameAr ?? '')}>
      {parameters.length > 0 && (
        <table className="cp-table cp-results">
          <thead><tr><th scope="col">التحليل</th><th scope="col">النتيجة</th><th scope="col">الطبيعي</th></tr></thead>
          <tbody>
            {parameters.map((p) => (
              <tr key={p.id}>
                <th scope="row"><label htmlFor={'v-' + p.id} dir="ltr">{p.name}</label></th>
                <td>
                  <span className="cp-value-input" dir="ltr">
                    <input id={'v-' + p.id} className="cp-input" inputMode="decimal" maxLength={100} value={values[p.id] ?? ''}
                      onChange={(e) => setValues((v) => ({ ...v, [p.id]: e.target.value }))} />
                    <span className="cp-muted">{p.unit}</span>
                  </span>
                </td>
                <td className="cp-muted"><bdi dir="ltr">{range(p.refLow, p.refHigh)}</bdi></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <label htmlFor={'c-' + order.id} className="cp-label">{parameters.length ? 'تعليق (اختياري)' : 'التقرير'}</label>
      <textarea id={'c-' + order.id} className="cp-input cp-textarea" rows={parameters.length ? 2 : 6} maxLength={4000} dir="auto"
        value={comment} onChange={(e) => setComment(e.target.value)} />
      <label className="cp-choice"><input type="checkbox" checked={critical} onChange={(e) => setCritical(e.target.checked)} /> نتيجة حرجة (لازم الطبيب يتبلغ فوراً)</label>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="button" className="cp-btn" disabled={busy || !hasAny} onClick={() => void save()}>{busy ? 'جاري الحفظ…' : 'حفظ النتيجة'}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
      <p className="cp-muted">النتيجة مش هتظهر للطبيب غير بعد الاعتماد.</p>
    </div>
  );
}
