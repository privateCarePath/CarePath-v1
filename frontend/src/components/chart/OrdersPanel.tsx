import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { api, ApiError, errorText } from '../../api/client';
import { CATEGORY_AR, PRIORITY_AR, STATUS_AR, type Order, type OrderPriority, type ServiceCategory, type ServiceItem } from '../../api/clinical';
import { money } from '../../api/billing';
import type { Quote } from '../../api/pricing';
import { formatDateTime, newRequestKey } from '../../utils/format';
import { ResultTable } from './ResultsPanel';

export function OrdersPanel({ admissionId, canOrder }: { admissionId: string; canOrder: boolean }) {
  const [orders, setOrders] = useState<Order[] | null>(null);
  const [ordering, setOrdering] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState('');

  const load = useCallback(() => {
    api<Order[]>('GET', `/api/v1/admissions/${admissionId}/orders`).then(setOrders).catch(() => setError('معرفناش نحمّل الطلبات.'));
  }, [admissionId]);
  useEffect(load, [load]);

  async function cancel(o: Order) {
    const reason = window.prompt(`سبب إلغاء ${o.service?.nameAr}؟`);
    if (!reason || reason.trim().length < 3) return;
    try {
      await api('POST', `/api/v1/orders/${o.id}/cancel`, { reason: reason.trim() });
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نلغي الطلب.'));
    }
  }

  return (
    <div className="cp-stack">
      <div aria-live="polite">{done && <p className="cp-success" role="status">{done}</p>}</div>
      {canOrder && (ordering
        ? <NewOrder admissionId={admissionId} onCancel={() => setOrdering(false)}
            onDone={(n) => { setOrdering(false); setDone(`اتبعت ${n} طلب للمعمل والأشعة.`); load(); }} />
        : <button type="button" className="cp-btn" onClick={() => { setOrdering(true); setDone(''); }}>+ طلب تحاليل أو أشعة</button>)}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {orders?.length === 0 && <p className="cp-muted">مفيش طلبات للمريض ده.</p>}
      <ul className="cp-list">
        {orders?.map((o) => (
          <li key={o.id} className={'cp-order is-' + o.status.toLowerCase()}>
            <div className="cp-order-head">
              <span className="cp-stack-tight">
                <strong>{o.service?.nameAr}</strong>
                <span className="cp-muted">{CATEGORY_AR[o.service?.category ?? 'LAB']} · {o.orderedBy} · {formatDateTime(o.orderedAt)}{o.note ? ' · ' + o.note : ''}</span>
              </span>
              <span className="cp-order-tags">
                {o.priority !== 'ROUTINE' && <span className={'cp-tag is-' + o.priority.toLowerCase()}>{PRIORITY_AR[o.priority]}</span>}
                {o.critical && <span className="cp-tag is-critical">نتيجة حرجة</span>}
                <span className="cp-tag">{STATUS_AR[o.status]}</span>
              </span>
            </div>
            {o.status === 'FINAL' && <ResultTable order={o} />}
            {o.status === 'CANCELLED' && o.cancelReason && <p className="cp-muted">سبب الإلغاء: {o.cancelReason}</p>}
            {canOrder && o.status === 'ORDERED' && <button type="button" className="cp-link" onClick={() => void cancel(o)}>إلغاء الطلب</button>}
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Tick tests from the catalog (searchable, grouped), pick urgency, send them all at once. */
export function NewOrder({ admissionId, onDone, onCancel }: { admissionId: string; onDone: (count: number) => void; onCancel: () => void }) {
  const [catalog, setCatalog] = useState<ServiceItem[] | null>(null);
  const [category, setCategory] = useState<ServiceCategory>('LAB');
  const [q, setQ] = useState('');
  const [picked, setPicked] = useState<string[]>([]);
  const [priority, setPriority] = useState<OrderPriority>('ROUTINE');
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const key = useRef(newRequestKey());
  const [quote, setQuote] = useState<Quote | null>(null);

  useEffect(() => {
    if (picked.length === 0) { setQuote(null); return; }
    const timer = setTimeout(() => {
      api<Quote>('POST', '/api/v1/pricing/quote', { admissionId, serviceIds: picked }).then(setQuote).catch(() => setQuote(null));
    }, 300);
    return () => clearTimeout(timer);
  }, [admissionId, picked]);

  useEffect(() => {
    api<ServiceItem[]>('GET', '/api/v1/catalog/services').then(setCatalog).catch(() => setError('معرفناش نحمّل قايمة التحاليل.'));
  }, []);

  const shown = useMemo(() => {
    const term = q.trim().toLowerCase();
    return (catalog ?? []).filter((s) => s.category === category)
      .filter((s) => !term || s.nameAr.includes(term) || s.code.toLowerCase().includes(term) || (s.nameEn ?? '').toLowerCase().includes(term));
  }, [catalog, category, q]);
  const byId = useMemo(() => new Map((catalog ?? []).map((s) => [s.id, s])), [catalog]);

  function toggle(id: string) {
    setPicked((p) => (p.includes(id) ? p.filter((x) => x !== id) : [...p, id]));
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (picked.length === 0) return;
    setBusy(true);
    setError('');
    try {
      const created = await api<Order[]>('POST', `/api/v1/admissions/${admissionId}/orders`,
        { serviceIds: picked, priority, note: note.trim() || null }, { headers: { 'Idempotency-Key': key.current } });
      onDone(created.length);
    } catch (err) {
      setError(errorText(err, 'معرفناش نبعت الطلب. جرّب تاني.'));
      if (err instanceof ApiError) key.current = newRequestKey();
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <h3 className="cp-h3">طلب جديد</h3>
      <div className="cp-segmented" role="radiogroup" aria-label="النوع">
        {(Object.keys(CATEGORY_AR) as ServiceCategory[]).map((c) => (
          <button key={c} type="button" role="radio" aria-checked={category === c} className={category === c ? 'is-active' : ''} onClick={() => setCategory(c)}>
            {CATEGORY_AR[c]}
          </button>
        ))}
      </div>
      <label htmlFor="ord-q" className="cp-sr">دوّر</label>
      <input id="ord-q" className="cp-input" value={q} onChange={(e) => setQ(e.target.value)} placeholder="دوّر بالاسم أو الكود (CBC، أشعة صدر…)" />
      {!catalog && !error && <p role="status">جاري التحميل…</p>}
      <div className="cp-checks">
        {shown.map((s) => (
          <label key={s.id} className={picked.includes(s.id) ? 'cp-check is-checked' : 'cp-check'}>
            <input type="checkbox" checked={picked.includes(s.id)} onChange={() => toggle(s.id)} />
            <span className="cp-stack-tight"><span>{s.nameAr}</span><span className="cp-muted" dir="ltr">{s.code}{s.nameEn ? ' · ' + s.nameEn : ''}</span></span>
          </label>
        ))}
        {catalog && shown.length === 0 && <p className="cp-muted">مفيش نتايج.</p>}
      </div>
      {picked.length > 0 && (
        <p className="cp-chosen"><span><strong>هتطلب ({picked.length}): </strong>{picked.map((id) => byId.get(id)?.nameAr).join('، ')}</span>
          {quote && <span className="cp-muted">{Number(quote.payerTotal) > 0
            ? `تقريباً: على المريض ${money(quote.patientTotal)} وعلى ${quote.contractName} ${money(quote.payerTotal)}`
            : `التكلفة تقريباً ${money(quote.patientTotal)}`}</span>}</p>
      )}
      <fieldset className="cp-fieldset">
        <legend className="cp-label">الأولوية</legend>
        {(Object.keys(PRIORITY_AR) as OrderPriority[]).map((p) => (
          <label key={p} className="cp-choice"><input type="radio" name="prio" checked={priority === p} onChange={() => setPriority(p)} /> {PRIORITY_AR[p]}</label>
        ))}
      </fieldset>
      <label htmlFor="ord-note" className="cp-label">ملاحظة للمعمل (اختياري)</label>
      <input id="ord-note" className="cp-input" value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="مثلاً صايم من 8 ساعات" />
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || picked.length === 0}>{busy ? 'جاري الإرسال…' : `ابعت الطلب${picked.length ? ` (${picked.length})` : ''}`}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}
