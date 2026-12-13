import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api, ApiError, errorText } from '../api/client';
import { METHOD_AR, PAYMENT_TYPE_AR, money, type Account, type CashierDay, type Discount, type DiscountKind, type Payment, type PaymentMethod, type PaymentType } from '../api/billing';
import { useAuth } from '../auth/AuthContext';
import { AccountPicker } from '../components/billing/AccountPicker';
import { TotalsBox } from '../components/billing/AccountView';
import { can } from '../config/screens';
import { toLatinDigits } from '../utils/digits';
import { formatDateTime, newRequestKey } from '../utils/format';

const METHODS = Object.keys(METHOD_AR) as PaymentMethod[];

/** The cashier desk: take deposits and payments, refunds and discounts, and the day's money. */
export function PaymentsPage() {
  const { me } = useAuth();
  const [params, setParams] = useSearchParams();
  const id = params.get('admission');
  const [reload, setReload] = useState(0);
  if (!me) return null;
  const canApprove = can(me.permissions, 'PAYMENTS', 'APPROVE');
  const canTake = can(me.permissions, 'PAYMENTS', 'EDIT');
  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">الماليات</h1>
        {id && <button type="button" className="cp-link" onClick={() => setParams({})}>كل الحسابات</button>}
      </div>
      {canApprove && <PendingDiscounts onChange={() => setReload((n) => n + 1)} />}
      {id
        ? <Cashier admissionId={id} canTake={canTake} canApprove={canApprove} onChange={() => setReload((n) => n + 1)} />
        : <AccountPicker reloadKey={reload} onSelect={(r) => setParams({ admission: r.admissionId })} />}
      <CashierDayView reloadKey={reload} />
    </section>
  );
}

function Cashier({ admissionId, canTake, canApprove, onChange }: { admissionId: string; canTake: boolean; canApprove: boolean; onChange: () => void }) {
  const [account, setAccount] = useState<Account | null>(null);
  const [receipt, setReceipt] = useState<Payment | null>(null);
  const [mode, setMode] = useState<'pay' | 'discount'>('pay');
  const load = useCallback(() => {
    api<Account>('GET', `/api/v1/admissions/${admissionId}/account`).then(setAccount).catch(() => setAccount(null));
  }, [admissionId]);
  useEffect(load, [load]);
  if (!account) return <p role="status">جاري التحميل…</p>;
  return (
    <div className="cp-stack">
      <div className="cp-patient-head">
        <span className="cp-stack-tight"><strong className="cp-patient-name">{account.patient?.fullName}</strong>
          <span className="cp-muted">ملف <bdi dir="ltr">{account.patient?.mrn}</bdi> · سرير <bdi dir="ltr">{account.bedCode}</bdi> · {account.payerType === 'CASH' ? 'نقدي' : 'متعاقد: ' + account.contractName}</span></span>
      </div>
      <TotalsBox t={account.totals} />
      {receipt && <Receipt payment={receipt} patient={account.patient?.fullName ?? ''} onClose={() => setReceipt(null)} />}
      {canTake && !receipt && (
        <>
          <div className="cp-segmented" role="radiogroup" aria-label="العملية">
            <button type="button" role="radio" aria-checked={mode === 'pay'} className={mode === 'pay' ? 'is-active' : ''} onClick={() => setMode('pay')}>دفع</button>
            <button type="button" role="radio" aria-checked={mode === 'discount'} className={mode === 'discount' ? 'is-active' : ''} onClick={() => setMode('discount')}>خصم</button>
          </div>
          {mode === 'pay'
            ? <PaymentForm account={account} canRefund={canApprove} onDone={(p) => { setReceipt(p); load(); onChange(); }} />
            : <DiscountForm admissionId={admissionId} canApprove={canApprove} onDone={() => { load(); onChange(); }} />}
        </>
      )}
    </div>
  );
}

export function PaymentForm({ account, canRefund, onDone }: { account: Account; canRefund: boolean; onDone: (p: Payment) => void }) {
  const due = Number(account.totals.balance);
  // First money in while the patient is inside is the deposit; later money settles the bill; a credit is refunded.
  const firstDeposit = account.status === 'ACTIVE' && account.payments.every((p) => p.voided);
  const [type, setType] = useState<PaymentType>(due > 0 ? (firstDeposit ? 'DEPOSIT' : 'PAYMENT') : canRefund ? 'REFUND' : 'PAYMENT');
  const [method, setMethod] = useState<PaymentMethod>('CASH');
  const [amount, setAmount] = useState(due !== 0 ? Math.abs(due).toFixed(2) : '');
  const [reference, setReference] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const key = useRef(newRequestKey());
  const value = Number(toLatinDigits(amount.trim()));
  const types: PaymentType[] = canRefund ? ['DEPOSIT', 'PAYMENT', 'REFUND'] : ['DEPOSIT', 'PAYMENT'];
  const needsRef = method !== 'CASH';

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!(value > 0)) return;
    setBusy(true);
    setError('');
    try {
      const p = await api<Payment>('POST', `/api/v1/admissions/${account.admissionId}/payments`,
        { type, method, amount: value, reference: reference.trim() || null }, { headers: { 'Idempotency-Key': key.current } });
      key.current = newRequestKey();
      onDone(p);
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل المبلغ. جرّب تاني.'));
      if (err instanceof ApiError) key.current = newRequestKey();
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <fieldset className="cp-fieldset">
        <legend className="cp-label">النوع</legend>
        {types.map((t) => <label key={t} className="cp-choice"><input type="radio" name="ptype" checked={type === t} onChange={() => setType(t)} /> {PAYMENT_TYPE_AR[t]}</label>)}
      </fieldset>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="pay-amount" className="cp-label">المبلغ (ج.م)</label>
          <input id="pay-amount" className="cp-input cp-amount" inputMode="decimal" dir="ltr" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="pay-method" className="cp-label">طريقة الدفع</label>
          <select id="pay-method" className="cp-input" value={method} onChange={(e) => setMethod(e.target.value as PaymentMethod)}>
            {METHODS.map((m) => <option key={m} value={m}>{METHOD_AR[m]}</option>)}
          </select></div>
      </div>
      {needsRef && (
        <>
          <label htmlFor="pay-ref" className="cp-label">رقم العملية / المرجع</label>
          <input id="pay-ref" className="cp-input" dir="ltr" value={reference} onChange={(e) => setReference(e.target.value)} maxLength={100} />
        </>
      )}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <button type="submit" className="cp-btn cp-btn-block" disabled={busy || !(value > 0)}>
        {busy ? 'جاري التسجيل…' : `${type === 'REFUND' ? 'صرف مرتجع' : 'استلام'} ${value > 0 ? money(value) : ''}`}
      </button>
    </form>
  );
}

function DiscountForm({ admissionId, canApprove, onDone }: { admissionId: string; canApprove: boolean; onDone: () => void }) {
  const [kind, setKind] = useState<DiscountKind>('PERCENT');
  const [value, setValue] = useState('');
  const [reason, setReason] = useState('');
  const [msg, setMsg] = useState('');
  const [error, setError] = useState('');
  const v = Number(toLatinDigits(value.trim()));

  async function submit(e: FormEvent) {
    e.preventDefault();
    setError('');
    try {
      const d = await api<Discount>('POST', `/api/v1/admissions/${admissionId}/discounts`, { kind, value: v, reason: reason.trim() });
      setMsg(d.status === 'APPROVED' ? 'اتعمل الخصم.' : 'الخصم أكبر من الحد المسموح، واتبعت للماليات تعتمده.');
      setValue(''); setReason('');
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل الخصم.'));
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <fieldset className="cp-fieldset">
        <legend className="cp-label">نوع الخصم</legend>
        <label className="cp-choice"><input type="radio" name="dk" checked={kind === 'PERCENT'} onChange={() => setKind('PERCENT')} /> نسبة %</label>
        <label className="cp-choice"><input type="radio" name="dk" checked={kind === 'AMOUNT'} onChange={() => setKind('AMOUNT')} /> مبلغ</label>
      </fieldset>
      <label htmlFor="disc-v" className="cp-label">{kind === 'PERCENT' ? 'النسبة' : 'المبلغ (ج.م)'}</label>
      <input id="disc-v" className="cp-input cp-amount" dir="ltr" inputMode="decimal" value={value} onChange={(e) => setValue(e.target.value)} />
      <label htmlFor="disc-r" className="cp-label">السبب</label>
      <input id="disc-r" className="cp-input" value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} />
      {!canApprove && <p className="cp-muted">لحد 10% أو 500 ج.م بيتعمل على طول، والأكبر بيستنى اعتماد الماليات.</p>}
      <div aria-live="polite">{msg && <p className="cp-success" role="status">{msg}</p>}</div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <button type="submit" className="cp-btn" disabled={!(v > 0) || reason.trim().length < 3}>تسجيل الخصم</button>
    </form>
  );
}

function Receipt({ payment, patient, onClose }: { payment: Payment; patient: string; onClose: () => void }) {
  return (
    <div className="cp-success cp-receipt" role="status">
      <h2 className="cp-h2">إيصال <bdi dir="ltr">{payment.receiptNo}</bdi></h2>
      <p>{PAYMENT_TYPE_AR[payment.type]} · {METHOD_AR[payment.method]} · <strong>{money(payment.amount)}</strong></p>
      <p className="cp-muted">{patient} · {payment.receivedBy} · {formatDateTime(payment.receivedAt)}</p>
      <div className="cp-actions cp-noprint">
        <button type="button" className="cp-btn" onClick={() => window.print()}>طباعة الإيصال</button>
        <button type="button" className="cp-link" onClick={onClose}>عملية تانية</button>
      </div>
    </div>
  );
}

function PendingDiscounts({ onChange }: { onChange: () => void }) {
  const [items, setItems] = useState<Discount[]>([]);
  const load = useCallback(() => {
    api<Discount[]>('GET', '/api/v1/discounts/pending').then(setItems).catch(() => setItems([]));
  }, []);
  useEffect(load, [load]);
  async function decide(d: Discount, approve: boolean) {
    await api('POST', `/api/v1/discounts/${d.id}/${approve ? 'approve' : 'reject'}`).catch(() => undefined);
    load();
    onChange();
  }
  if (items.length === 0) return null;
  return (
    <section className="cp-panel cp-requests" aria-labelledby="pd-h">
      <h2 className="cp-h2" id="pd-h">خصومات مستنية اعتماد ({items.length})</h2>
      <ul className="cp-list">
        {items.map((d) => (
          <li key={d.id} className="cp-list-row">
            <span className="cp-stack-tight"><strong>{d.patientName} · {d.kind === 'PERCENT' ? `${Number(d.value)}%` : money(d.value)}</strong>
              <span className="cp-muted">{d.reason} · {d.requestedBy} · {formatDateTime(d.requestedAt)}</span></span>
            <span className="cp-order-tags">
              <button type="button" className="cp-btn" onClick={() => void decide(d, true)}>اعتماد</button>
              <button type="button" className="cp-link" onClick={() => void decide(d, false)}>رفض</button>
            </span>
          </li>
        ))}
      </ul>
    </section>
  );
}

function CashierDayView({ reloadKey }: { reloadKey: number }) {
  const [day, setDay] = useState<CashierDay | null>(null);
  useEffect(() => {
    api<CashierDay>('GET', '/api/v1/cashier/day').then(setDay).catch(() => setDay(null));
  }, [reloadKey]);
  if (!day) return null;
  return (
    <details className="cp-panel">
      <summary className="cp-label">خزنة النهارده: صافي {money(day.net)} ({day.payments.length} عملية)</summary>
      <ul className="cp-counts">
        {Object.entries(day.byMethod).map(([m, v]) => <li key={m} className="cp-count"><strong>{money(v)}</strong> {METHOD_AR[m as PaymentMethod]}</li>)}
        {Number(day.refunded) > 0 && <li className="cp-count is-overdue"><strong>{money(day.refunded)}</strong> مرتجعات</li>}
      </ul>
      <ul className="cp-list">
        {day.payments.map((p) => (
          <li key={p.id} className="cp-list-row">
            <span><bdi dir="ltr">{p.receiptNo}</bdi> · {p.patientName} · {PAYMENT_TYPE_AR[p.type]} · {METHOD_AR[p.method]}{p.voided ? ' · اتلغى' : ''}</span>
            <strong>{p.type === 'REFUND' ? '− ' : ''}{money(p.amount)}</strong>
          </li>
        ))}
      </ul>
    </details>
  );
}
