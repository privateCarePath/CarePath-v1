import { Fragment, useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../api/client';
import { money } from '../api/billing';
import { FREQUENCY_AR } from '../api/nursing';
import {
  REQUEST_STATUS_AR, type DispensedLine, type DrugItem, type Proposal, type RequestDetail, type RequestRow, type ReturnRow, type StockRow,
} from '../api/pharmacy';
import { useAuth } from '../auth/AuthContext';
import { AdmissionSelector } from '../components/AdmissionSelector';
import { Tabs } from '../components/Tabs';
import { can } from '../config/screens';
import { toLatinDigits } from '../utils/digits';
import { newRequestKey } from '../utils/format';
import { formatTime, todayCairo } from '../utils/time';

const STATUS_TAG: Record<string, string> = { NEW: 'cp-tag is-critical', DISPENSED: 'cp-tag is-new', CANCELLED: 'cp-tag' };
const freq = (f: string | null) => (f ? FREQUENCY_AR[f as keyof typeof FREQUENCY_AR] ?? f : '');

export function PharmacyPage() {
  const { me } = useAuth();
  const [tab, setTab] = useState('requests');
  if (!me) return null;
  const pharmacist = can(me.permissions, 'PHARMACY', 'APPROVE');
  const ward = !pharmacist && can(me.permissions, 'PHARMACY', 'EDIT');
  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <div>
          <h1 className="cp-h1">{pharmacist ? 'الصيدلية · صرف للمرضى الداخليين' : 'الصيدلية'}</h1>
          <p className="cp-muted">{pharmacist ? 'طلبات الصرف من الأقسام، المرتجعات، والنواقص' : ward ? 'اطلب علاج المريض من الصيدلية ورجّع اللي مش محتاجه' : 'طلبات الصرف والمخزون'}</p>
        </div>
      </div>
      <Tabs label="الصيدلية" value={tab} onChange={setTab} tabs={ward
        ? [{ id: 'requests', label: 'طلب صرف' }, { id: 'queue', label: 'الطلبات' }]
        : [{ id: 'requests', label: 'طلبات الصرف' }, { id: 'stock', label: 'المخزون' }]} />
      {ward ? (tab === 'requests' ? <WardRequest /> : <Queue onOpen={() => undefined} selected={null} />)
        : tab === 'stock' ? <StockView canReceive={pharmacist} /> : <Dispensary canDispense={pharmacist} />}
    </section>
  );
}

// ---------------- pharmacist ----------------

function Dispensary({ canDispense }: { canDispense: boolean }) {
  const [selected, setSelected] = useState<string | null>(null);
  const [tick, setTick] = useState(0);
  const refresh = () => setTick((t) => t + 1);
  return (
    <div className="cp-stack">
      <div className="cp-split">
        <div className="cp-split-side"><Queue key={tick} onOpen={setSelected} selected={selected} /></div>
        <div className="cp-split-main">
          {selected ? <DispensePanel id={selected} canDispense={canDispense} onDone={refresh} />
            : <p className="cp-muted cp-panel">اختار طلب من القايمة عشان تصرفه.</p>}
        </div>
      </div>
      <div className="cp-split">
        <div className="cp-split-main"><Returns key={'r' + tick} canReceive={canDispense} /></div>
        <div className="cp-split-side"><Shortages key={'s' + tick} /></div>
      </div>
    </div>
  );
}

function Queue({ onOpen, selected }: { onOpen: (id: string) => void; selected: string | null }) {
  const [rows, setRows] = useState<RequestRow[] | null>(null);
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<RequestRow[]>('GET', '/api/v1/pharmacy/requests').then(setRows).catch(() => setError('معرفناش نحمّل الطلبات.'));
  }, []);
  useEffect(load, [load]);
  async function cancel(r: RequestRow) {
    if (!window.confirm('إلغاء طلب صرف ' + r.patientName + '؟')) return;
    try {
      await api('POST', `/api/v1/pharmacy/requests/${r.id}/cancel`);
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نلغي الطلب.'));
    }
  }
  return (
    <section aria-label="طلبات الصرف" className="cp-stack">
      <h2 className="cp-h2">طلبات الصرف</h2>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {rows?.length === 0 && <p className="cp-muted">مفيش طلبات.</p>}
      {!!rows?.length && (
        <table className="cp-table">
          <thead><tr><th scope="col">الوقت</th><th scope="col">القسم · السرير</th><th scope="col">المريض</th><th scope="col">الأصناف</th><th scope="col">الحالة</th></tr></thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id} className={selected === r.id ? 'is-selected cp-clickable' : 'cp-clickable'} onClick={() => onOpen(r.id)}>
                <td><bdi dir="ltr">{formatTime(r.requestedAt)}</bdi></td>
                <td>{r.wardName} · <bdi dir="ltr">{r.bedCode}</bdi></td>
                <td><button type="button" className="cp-link" onClick={() => onOpen(r.id)}>{r.patientName}</button></td>
                <td><bdi dir="ltr">{r.items}</bdi></td>
                <td><span className={STATUS_TAG[r.status]}>{REQUEST_STATUS_AR[r.status]}</span>
                  {r.status === 'NEW' && selected === null && <button type="button" className="cp-link" onClick={(e) => { e.stopPropagation(); void cancel(r); }}> إلغاء</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

export function DispensePanel({ id, canDispense, onDone }: { id: string; canDispense: boolean; onDone: () => void }) {
  const [d, setD] = useState<RequestDetail | null>(null);
  const [qty, setQty] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState('');
  useEffect(() => {
    setD(null);
    setDone('');
    setError('');
    api<RequestDetail>('GET', '/api/v1/pharmacy/requests/' + id).then((x) => {
      setD(x);
      setQty(Object.fromEntries(x.lines.map((l) => [l.id, String(Math.min(l.requested, l.onHand))])));
    }).catch(() => setError('معرفناش نحمّل الطلب.'));
  }, [id]);
  if (!d) return error ? <p className="cp-alert" role="alert">{error}</p> : <p role="status">جاري التحميل…</p>;
  const open = d.request.status === 'NEW';
  const n = (v: string | undefined) => Number(toLatinDigits((v ?? '').trim()));
  const invalid = d.lines.some((l) => !(n(qty[l.id]) >= 0 && n(qty[l.id]) <= l.requested && Number.isInteger(n(qty[l.id]))));

  async function dispense(e: FormEvent) {
    e.preventDefault();
    if (!d || invalid) return;
    setBusy(true);
    setError('');
    try {
      const x = await api<RequestDetail>('POST', `/api/v1/pharmacy/requests/${id}/dispense`, { lines: d.lines.map((l) => ({ lineId: l.id, quantity: n(qty[l.id]) })) });
      setD(x);
      setDone('اتصرف واتسجل على حساب المريض.');
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نصرف الطلب.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={dispense} noValidate className="cp-panel cp-stack" aria-label="صرف طلب">
      <h2 className="cp-h2">{open ? 'صرف طلب' : 'طلب'} · {d.request.wardName} <bdi dir="ltr">{d.request.bedCode}</bdi> · {d.request.patientName}</h2>
      <p className="cp-muted">طلبه {d.request.requestedBy} · {formatTime(d.request.requestedAt)}{d.note ? ' · ' + d.note : ''}{d.dispensedBy ? ' · صرفه ' + d.dispensedBy : ''}</p>
      <div className="cp-scroll-x">
        <table className="cp-table">
          <thead><tr><th scope="col">الصنف</th><th scope="col">الجرعة الموصوفة</th><th scope="col">المطلوب</th><th scope="col">المصروف</th><th scope="col">المخزون</th><th scope="col">السعر</th></tr></thead>
          <tbody>
            {d.lines.map((l) => (
              <tr key={l.id}>
                <td>{l.drugName}</td>
                <td>{l.dose} · {freq(l.frequency)}</td>
                <td><bdi dir="ltr">{l.requested}</bdi></td>
                <td>{open && canDispense
                  ? <input className="cp-input cp-qty" dir="ltr" inputMode="numeric" aria-label={'المصروف من ' + l.drugName} value={qty[l.id] ?? ''}
                      onChange={(e) => setQty((q) => ({ ...q, [l.id]: e.target.value }))} />
                  : <bdi dir="ltr">{l.dispensed}{l.returned ? ` (رجع ${l.returned})` : ''}</bdi>}</td>
                <td>{l.onHand < l.requested ? <span className="cp-tag is-critical">{l.onHand} بس</span> : <bdi dir="ltr">{l.onHand}</bdi>}</td>
                <td><bdi dir="ltr">{money(l.unitPrice)}</bdi></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="cp-sum-row"><span className="cp-muted">{d.contractName ? 'الإجمالي بسعر التعاقد (' + d.contractName + ')' : 'الإجمالي'}</span><span>{money(d.total)}</span></div>
      <div className="cp-sum-row is-strong"><span>على المريض</span><span>{money(d.patientTotal)}</span></div>
      <div aria-live="polite">{done && <p className="cp-success" role="status">{done}</p>}</div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {open && canDispense && <button type="submit" className="cp-btn" disabled={busy || invalid}>{busy ? 'جاري الصرف…' : 'صرف وتسجيل على الحساب'}</button>}
    </form>
  );
}

function Returns({ canReceive }: { canReceive: boolean }) {
  const [rows, setRows] = useState<ReturnRow[]>([]);
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<ReturnRow[]>('GET', '/api/v1/pharmacy/returns').then(setRows).catch(() => setRows([]));
  }, []);
  useEffect(load, [load]);
  async function receive(r: ReturnRow) {
    try {
      await api('POST', `/api/v1/pharmacy/returns/${r.id}/receive`);
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نستلم المرتجع.'));
    }
  }
  return (
    <section aria-label="مرتجعات من الأقسام" className="cp-stack">
      <h2 className="cp-h2">مرتجعات من الأقسام</h2>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {rows.length === 0 ? <p className="cp-muted">مفيش مرتجعات مستنية.</p> : (
        <table className="cp-table">
          <thead><tr><th scope="col">الوقت</th><th scope="col">القسم</th><th scope="col">المريض</th><th scope="col">الصنف</th><th scope="col">الكمية</th><th scope="col"><span className="cp-sr">إجراء</span></th></tr></thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id}>
                <td><bdi dir="ltr">{formatTime(r.requestedAt)}</bdi></td><td>{r.wardName}</td><td>{r.patientName}</td>
                <td>{r.drugName}{r.reason ? <span className="cp-muted"> · {r.reason}</span> : ''}</td><td><bdi dir="ltr">{r.quantity}</bdi></td>
                <td>{canReceive && <button type="button" className="cp-btn" onClick={() => void receive(r)}>استلام</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <p className="cp-muted">استلام المرتجع بيرجّع المخزون وبيعمل قيد عكسي على حساب المريض.</p>
    </section>
  );
}

function Shortages() {
  const [rows, setRows] = useState<StockRow[]>([]);
  useEffect(() => {
    api<StockRow[]>('GET', '/api/v1/pharmacy/stock').then((s) => setRows(s.filter((x) => x.short_))).catch(() => setRows([]));
  }, []);
  return (
    <section aria-label="نواقص" className="cp-panel cp-stack">
      <h2 className="cp-h2">نواقص</h2>
      {rows.length === 0 ? <p className="cp-muted">كل الأصناف فوق حد الطلب.</p> : (
        <table className="cp-table">
          <thead><tr><th scope="col">الصنف</th><th scope="col">المتاح</th><th scope="col">حد الطلب</th></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.drugId}><td>{r.name} {r.strength}</td><td><bdi dir="ltr">{r.onHand}</bdi></td><td><bdi dir="ltr">{r.reorderLevel}</bdi></td></tr>)}</tbody>
        </table>
      )}
    </section>
  );
}

function StockView({ canReceive }: { canReceive: boolean }) {
  const [rows, setRows] = useState<StockRow[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const load = useCallback(() => {
    api<StockRow[]>('GET', '/api/v1/pharmacy/stock').then(setRows).catch(() => setRows([]));
  }, []);
  useEffect(load, [load]);
  return (
    <div className="cp-stack">
      {canReceive && rows && <ReceiveForm drugs={rows} onDone={load} />}
      <table className="cp-table">
        <thead><tr><th scope="col">الصنف</th><th scope="col">المتاح</th><th scope="col">أقرب صلاحية</th><th scope="col">حد الطلب</th><th scope="col"><span className="cp-sr">تفاصيل</span></th></tr></thead>
        <tbody>
          {rows?.map((r) => (
            <Fragment key={r.drugId}>
              <tr>
                <td>{r.name} {r.strength} <span className="cp-muted">· {r.form}</span></td>
                <td>{r.short_ ? <span className="cp-tag is-critical">{r.onHand}</span> : <bdi dir="ltr">{r.onHand}</bdi>}
                  {r.expired > 0 && <span className="cp-tag is-critical">منتهي {r.expired}</span>}</td>
                <td><bdi dir="ltr">{r.nearestExpiry ?? '—'}</bdi></td>
                <td><bdi dir="ltr">{r.reorderLevel}</bdi></td>
                <td>{r.batches.length > 0 && <button type="button" className="cp-link" onClick={() => setOpen(open === r.drugId ? null : r.drugId)}>{open === r.drugId ? 'إخفاء' : `التشغيلات (${r.batches.length})`}</button>}</td>
              </tr>
              {open === r.drugId && r.batches.map((b) => (
                <tr key={b.id} className="cp-subrow">
                  <td>تشغيلة <bdi dir="ltr">{b.batchNo}</bdi>{b.supplier ? ' · ' + b.supplier : ''}</td>
                  <td><bdi dir="ltr">{b.quantity}</bdi> <span className="cp-muted">من {b.receivedQty}</span></td>
                  <td><bdi dir="ltr">{b.expiryDate}</bdi>{b.expired && <span className="cp-tag is-critical">منتهية</span>}</td>
                  <td colSpan={2}>{canReceive && <AdjustButton batchId={b.id} current={b.quantity} onDone={load} />}</td>
                </tr>
              ))}
            </Fragment>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function AdjustButton({ batchId, current, onDone }: { batchId: string; current: number; onDone: () => void }) {
  async function adjust() {
    const q = window.prompt('العدد الفعلي في التشغيلة (حالياً ' + current + ')', String(current));
    if (q == null) return;
    const reason = window.prompt('سبب التعديل (تالف، جرد…)');
    if (!reason?.trim()) return;
    try {
      await api('POST', `/api/v1/pharmacy/batches/${batchId}/adjust`, { quantity: Number(toLatinDigits(q)), reason: reason.trim() });
      onDone();
    } catch {
      window.alert('معرفناش نعدّل الكمية.');
    }
  }
  return <button type="button" className="cp-link" onClick={() => void adjust()}>تعديل الكمية</button>;
}

function ReceiveForm({ drugs, onDone }: { drugs: StockRow[]; onDone: () => void }) {
  const [drugId, setDrugId] = useState('');
  const [batchNo, setBatchNo] = useState('');
  const [expiry, setExpiry] = useState('');
  const [quantity, setQuantity] = useState('');
  const [supplier, setSupplier] = useState('');
  const [msg, setMsg] = useState('');
  const [error, setError] = useState('');
  const q = Number(toLatinDigits(quantity.trim()));
  const ready = drugId && batchNo.trim() && expiry && q > 0 && Number.isInteger(q);
  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setError('');
    setMsg('');
    try {
      await api('POST', `/api/v1/pharmacy/drugs/${drugId}/batches`, { batchNo: batchNo.trim(), expiryDate: expiry, quantity: q, supplier: supplier.trim() || null });
      setMsg('اتضاف للمخزون.');
      setBatchNo('');
      setQuantity('');
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نضيف الكمية.'));
    }
  }
  return (
    <form onSubmit={submit} noValidate className="cp-panel cp-stack" aria-label="استلام مخزون">
      <h2 className="cp-h2">استلام مخزون</h2>
      <div className="cp-grid-fields">
        <div className="cp-stack"><label htmlFor="rc-drug" className="cp-label">الصنف</label>
          <select id="rc-drug" className="cp-input" value={drugId} onChange={(e) => setDrugId(e.target.value)}>
            <option value="" disabled>اختار</option>
            {drugs.map((d) => <option key={d.drugId} value={d.drugId}>{d.name} {d.strength}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="rc-batch" className="cp-label">رقم التشغيلة</label>
          <input id="rc-batch" className="cp-input" dir="ltr" value={batchNo} onChange={(e) => setBatchNo(e.target.value)} maxLength={40} /></div>
        <div className="cp-stack"><label htmlFor="rc-exp" className="cp-label">الصلاحية</label>
          <input id="rc-exp" className="cp-input" type="date" min={todayCairo()} value={expiry} onChange={(e) => setExpiry(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="rc-qty" className="cp-label">الكمية</label>
          <input id="rc-qty" className="cp-input" dir="ltr" inputMode="numeric" value={quantity} onChange={(e) => setQuantity(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="rc-sup" className="cp-label">المورد (اختياري)</label>
          <input id="rc-sup" className="cp-input" value={supplier} onChange={(e) => setSupplier(e.target.value)} maxLength={120} /></div>
      </div>
      <div aria-live="polite">{msg && <p className="cp-success" role="status">{msg}</p>}</div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <button type="submit" className="cp-btn" disabled={!ready}>إضافة للمخزون</button>
    </form>
  );
}

// ---------------- ward ----------------

function WardRequest() {
  return (
    <AdmissionSelector title="اختار المريض">
      {(a) => (
        <div className="cp-stack">
          <ProposalForm admissionId={a.id} />
          <ReturnForm admissionId={a.id} />
        </div>
      )}
    </AdmissionSelector>
  );
}

export function ProposalForm({ admissionId }: { admissionId: string }) {
  const [p, setP] = useState<Proposal | null>(null);
  const [qty, setQty] = useState<Record<string, string>>({});
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState('');
  const [key, setKey] = useState(newRequestKey);
  const load = useCallback(() => {
    api<Proposal>('GET', `/api/v1/admissions/${admissionId}/dispense-proposal`).then((x) => {
      setP(x);
      setQty(Object.fromEntries(x.lines.map((l) => [l.prescriptionId, String(l.suggested)])));
    }).catch(() => setError('معرفناش نحمّل علاج المريض.'));
  }, [admissionId]);
  useEffect(load, [load]);
  if (!p) return error ? <p className="cp-alert" role="alert">{error}</p> : <p role="status">جاري التحميل…</p>;
  const n = (v: string | undefined) => Number(toLatinDigits((v ?? '').trim()));
  const total = p.lines.reduce((s, l) => s + (n(qty[l.prescriptionId]) || 0), 0);
  const invalid = p.lines.some((l) => !(n(qty[l.prescriptionId]) >= 0 && n(qty[l.prescriptionId]) <= 200));

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!p || invalid || total === 0) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/dispense-requests`, {
        lines: p.lines.map((l) => ({ prescriptionId: l.prescriptionId, quantity: n(qty[l.prescriptionId]) })), note: note.trim() || null,
      }, { headers: { 'Idempotency-Key': key } });
      setDone('الطلب وصل الصيدلية.');
      setKey(newRequestKey());
      setNote('');
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نبعت الطلب.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-panel cp-stack" aria-label="طلب صرف">
      <h2 className="cp-h2">طلب صرف من الصيدلية</h2>
      <div aria-live="polite">{done && <p className="cp-success" role="status">{done}</p>}</div>
      {p.open && <p className="cp-info">فيه طلب للمريض ده لسه مستني الصيدلية. أول ما يتصرف تقدر تطلب تاني.</p>}
      {p.lines.length === 0 && <p className="cp-muted">مفيش علاج شغال من أدوية الصيدلية.</p>}
      {p.lines.length > 0 && (
        <table className="cp-table">
          <thead><tr><th scope="col">الصنف</th><th scope="col">الجرعة</th><th scope="col">في القسم</th><th scope="col">الكمية المطلوبة</th></tr></thead>
          <tbody>
            {p.lines.map((l) => (
              <tr key={l.prescriptionId}>
                <td>{l.drugName}{l.onHand === 0 && <span className="cp-tag is-critical">مش متوفر</span>}</td>
                <td>{l.dose} · {freq(l.frequency)}</td>
                <td><bdi dir="ltr">{l.onWard}</bdi></td>
                <td><input className="cp-input cp-qty" dir="ltr" inputMode="numeric" aria-label={'كمية ' + l.drugName} value={qty[l.prescriptionId] ?? ''}
                  disabled={p.open} onChange={(e) => setQty((q) => ({ ...q, [l.prescriptionId]: e.target.value }))} /></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {p.notInPharmacy.length > 0 && <p className="cp-muted">مش من أدوية الصيدلية (بيتجاب من بره): {p.notInPharmacy.join('، ')}</p>}
      <p className="cp-muted">الكمية المقترحة جرعات 24 ساعة ناقص اللي موجود في القسم.</p>
      {!p.open && p.lines.length > 0 && (
        <>
          <label htmlFor="pr-note" className="cp-label">ملاحظة (اختياري)</label>
          <input id="pr-note" className="cp-input" value={note} onChange={(e) => setNote(e.target.value)} maxLength={300} placeholder="مثلاً عاجل قبل العملية" />
        </>
      )}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {!p.open && p.lines.length > 0 && <button type="submit" className="cp-btn" disabled={busy || invalid || total === 0}>{busy ? 'جاري الإرسال…' : `ابعت للصيدلية (${total} وحدة)`}</button>}
    </form>
  );
}

function ReturnForm({ admissionId }: { admissionId: string }) {
  const [rows, setRows] = useState<DispensedLine[]>([]);
  const [msg, setMsg] = useState('');
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<DispensedLine[]>('GET', `/api/v1/admissions/${admissionId}/dispensed`).then(setRows).catch(() => setRows([]));
  }, [admissionId]);
  useEffect(load, [load]);
  async function send(l: DispensedLine) {
    const q = window.prompt(`كام وحدة ترجع من ${l.drugName}؟ (لحد ${l.canReturn})`, String(l.canReturn));
    if (q == null) return;
    const reason = window.prompt('السبب (اختياري)') ?? '';
    setError('');
    try {
      await api('POST', `/api/v1/pharmacy/lines/${l.lineId}/returns`, { quantity: Number(toLatinDigits(q)), reason: reason.trim() || null });
      setMsg('المرتجع اتبعت. الحساب بيتعدّل لما الصيدلية تستلمه.');
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نبعت المرتجع.'));
    }
  }
  if (rows.length === 0) return null;
  return (
    <section className="cp-stack" aria-label="مرتجع للصيدلية">
      <h2 className="cp-h2">اللي اتصرف للمريض</h2>
      <div aria-live="polite">{msg && <p className="cp-success" role="status">{msg}</p>}</div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <table className="cp-table">
        <thead><tr><th scope="col">الصنف</th><th scope="col">اتصرف</th><th scope="col">رجع</th><th scope="col"><span className="cp-sr">إجراء</span></th></tr></thead>
        <tbody>
          {rows.map((l) => (
            <tr key={l.lineId}>
              <td>{l.drugName} <span className="cp-muted">· {formatTime(l.dispensedAt)}</span></td>
              <td><bdi dir="ltr">{l.dispensed}</bdi></td>
              <td><bdi dir="ltr">{l.returned}</bdi>{l.pendingReturn > 0 && <span className="cp-tag is-urgent">مستني استلام {l.pendingReturn}</span>}</td>
              <td>{l.canReturn > 0 && <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void send(l)}>مرتجع</button>}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

export type { DrugItem };
