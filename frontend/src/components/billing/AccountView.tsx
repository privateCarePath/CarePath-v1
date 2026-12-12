import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, errorText } from '../../api/client';
import { KIND_AR, METHOD_AR, PAYMENT_TYPE_AR, money, type Account, type Charge, type ChargeKind } from '../../api/billing';
import { useAuth } from '../../auth/AuthContext';
import { can } from '../../config/screens';
import { toLatinDigits } from '../../utils/digits';
import { formatDateTime } from '../../utils/format';

const KINDS: ChargeKind[] = ['BED_DAY', 'ORDER', 'SURGERY', 'DRUG', 'MANUAL'];

export function TotalsBox({ t, compact = false }: { t: Account['totals']; compact?: boolean }) {
  const due = Number(t.balance);
  return (
    <dl className={compact ? 'cp-totals is-compact' : 'cp-totals'}>
      <div><dt>إجمالي الحساب</dt><dd>{money(t.gross)}</dd></div>
      {Number(t.contractDiscount) > 0 && <div><dt>خصم التعاقد</dt><dd>− {money(t.contractDiscount)}</dd></div>}
      {Number(t.payer) > 0 && <div className="is-payer"><dt>على الجهة المتعاقدة</dt><dd>{money(t.payer)}</dd></div>}
      {Number(t.discount) > 0 && <div><dt>خصم المستشفى</dt><dd>− {money(t.discount)}</dd></div>}
      <div><dt>{Number(t.payer) > 0 ? 'على المريض' : 'الصافي'}</dt><dd>{money(t.net)}</dd></div>
      <div><dt>المدفوع</dt><dd>{money(t.paid)}</dd></div>
      <div className={due > 0 ? 'is-due' : due < 0 ? 'is-credit' : 'is-settled'}>
        <dt>{due > 0 ? 'الباقي على المريض' : due < 0 ? 'للمريض (مرتجع)' : 'الحساب متسدد'}</dt>
        <dd>{money(Math.abs(due))}</dd>
      </div>
    </dl>
  );
}

/** One patient's bill: charges grouped by kind, discounts, payments and the totals. */
export function AccountView({ admissionId, reloadKey = 0 }: { admissionId: string; reloadKey?: number }) {
  const { me } = useAuth();
  const [account, setAccount] = useState<Account | null>(null);
  const [error, setError] = useState('');
  const [adding, setAdding] = useState(false);

  const load = useCallback(() => {
    api<Account>('GET', `/api/v1/admissions/${admissionId}/account`).then(setAccount).catch(() => setError('معرفناش نحمّل الحساب.'));
  }, [admissionId]);
  useEffect(load, [load, reloadKey]);

  if (!me) return null;
  const canCharge = can(me.permissions, 'ACCOUNT', 'EDIT');
  const canVoid = can(me.permissions, 'PAYMENTS', 'APPROVE');

  async function voidCharge(c: Charge) {
    const reason = window.prompt(`سبب إلغاء "${c.description}"؟`);
    if (!reason || reason.trim().length < 3) return;
    try {
      await api('POST', `/api/v1/charges/${c.id}/void`, { reason: reason.trim() });
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نلغي البند.'));
    }
  }

  if (!account) return error ? <p className="cp-alert" role="alert">{error}</p> : <p role="status">جاري التحميل…</p>;
  const split = account.payerType === 'CONTRACT';
  return (
    <div className="cp-stack">
      <div className="cp-account-head">
        <TotalsBox t={account.totals} />
        <div className="cp-stack-tight">
          <span>{account.payerType === 'CASH' ? 'نقدي' : 'جهة متعاقدة: ' + account.contractName}</span>
          <span className="cp-muted">رقم الدخول <bdi dir="ltr">{account.admissionNo}</bdi>{account.status === 'DISCHARGED' ? ' · خرج ' + formatDateTime(account.endedAt) : ''}</span>
          <Link className="cp-link" to={`/accounts/print?admission=${account.admissionId}`}>طباعة الفاتورة</Link>
        </div>
      </div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {account.charges.some((c) => c.estimated) && (
        <p className="cp-muted">الإقامة محسوبة لحد النهارده، وبتتثبت في الفاتورة يوم الخروج.</p>
      )}
      {KINDS.map((k) => {
        const rows = account.charges.filter((c) => c.kind === k);
        if (rows.length === 0) return null;
        return (
          <section key={k} aria-label={KIND_AR[k]}>
            <h3 className="cp-h3">{KIND_AR[k]}</h3>
            <table className="cp-table">
              <thead><tr><th scope="col">البند</th><th scope="col">العدد</th><th scope="col">السعر</th><th scope="col">القيمة</th>
                {split && <><th scope="col">على الجهة</th><th scope="col">على المريض</th></>}<th scope="col"><span className="cp-sr">إجراء</span></th></tr></thead>
              <tbody>
                {rows.map((c, i) => (
                  <tr key={c.id ?? 'est' + i} className={c.voided ? 'is-voided' : undefined}>
                    <td>{c.voided ? <s>{c.description}</s> : c.description}{c.estimated && <span className="cp-muted"> (لحد النهارده)</span>}
                      {c.voided && <span className="cp-muted"> · اتلغى: {c.voidReason}</span>}
                      {c.chargedBy && <span className="cp-muted"> · {c.chargedBy}</span>}</td>
                    <td>{c.quantity}{k === 'BED_DAY' ? ' ليلة' : ''}</td>
                    <td>{money(c.unitPrice)}</td>
                    <td><strong>{money(c.amount)}</strong>{Number(c.contractDiscount) > 0 && <span className="cp-muted"> (− {money(c.contractDiscount)})</span>}</td>
                    {split && <><td>{money(c.payerAmount)}</td><td>{money(c.patientAmount)}</td></>}
                    <td>{canVoid && c.id && !c.voided && c.kind !== 'BED_DAY' && c.kind !== 'DRUG' && <button type="button" className="cp-link" onClick={() => void voidCharge(c)}>إلغاء</button>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        );
      })}
      {canCharge && (adding
        ? <NewCharge admissionId={admissionId} onDone={() => { setAdding(false); load(); }} onCancel={() => setAdding(false)} />
        : <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setAdding(true)}>+ بند على الحساب</button>)}
      {account.discounts.length > 0 && (
        <section aria-label="الخصومات">
          <h3 className="cp-h3">الخصومات</h3>
          <ul className="cp-list">
            {account.discounts.map((d) => (
              <li key={d.id} className="cp-list-row">
                <span>{d.kind === 'PERCENT' ? `${Number(d.value)}%` : money(d.value)} · {d.reason} · {d.requestedBy}</span>
                <span className={'cp-tag' + (d.status === 'PENDING' ? ' is-urgent' : d.status === 'REJECTED' ? ' is-critical' : '')}>
                  {d.status === 'PENDING' ? 'مستني اعتماد' : d.status === 'APPROVED' ? '− ' + money(d.amount) : 'مرفوض'}
                </span>
              </li>
            ))}
          </ul>
        </section>
      )}
      {account.payments.length > 0 && (
        <section aria-label="المدفوعات">
          <h3 className="cp-h3">المدفوعات</h3>
          <table className="cp-table">
            <thead><tr><th scope="col">الإيصال</th><th scope="col">النوع</th><th scope="col">الطريقة</th><th scope="col">المبلغ</th><th scope="col">استلم</th></tr></thead>
            <tbody>
              {account.payments.map((p) => (
                <tr key={p.id} className={p.voided ? 'is-voided' : undefined}>
                  <td><bdi dir="ltr">{p.receiptNo}</bdi>{p.voided && <span className="cp-muted"> · اتلغى</span>}</td>
                  <td>{PAYMENT_TYPE_AR[p.type]}</td>
                  <td>{METHOD_AR[p.method]}{p.reference ? <span className="cp-muted"> · {p.reference}</span> : ''}</td>
                  <td><strong>{p.type === 'REFUND' ? '− ' : ''}{money(p.amount)}</strong></td>
                  <td className="cp-muted">{p.receivedBy} · {formatDateTime(p.receivedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
    </div>
  );
}

function NewCharge({ admissionId, onDone, onCancel }: { admissionId: string; onDone: () => void; onCancel: () => void }) {
  const [description, setDescription] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [price, setPrice] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const q = Number(toLatinDigits(quantity));
  const p = Number(toLatinDigits(price));
  const ready = description.trim() && q >= 1 && price.trim() !== '' && p >= 0;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setBusy(true);
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/charges`, { description: description.trim(), quantity: q, unitPrice: p });
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نضيف البند.'));
    } finally {
      setBusy(false);
    }
  }
  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <h3 className="cp-h3">بند جديد</h3>
      <label htmlFor="ch-desc" className="cp-label">الوصف</label>
      <input id="ch-desc" className="cp-input" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={200} placeholder="مثلاً مستلزمات، زيارة استشاري" />
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="ch-q" className="cp-label">العدد</label>
          <input id="ch-q" className="cp-input" inputMode="numeric" value={quantity} onChange={(e) => setQuantity(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="ch-p" className="cp-label">سعر الوحدة (ج.م)</label>
          <input id="ch-p" className="cp-input" inputMode="decimal" value={price} onChange={(e) => setPrice(e.target.value)} /></div>
      </div>
      {ready && <p className="cp-muted">القيمة: {money(q * p)}</p>}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || !ready}>{busy ? 'جاري الحفظ…' : 'إضافة'}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}
