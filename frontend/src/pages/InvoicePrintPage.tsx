import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api } from '../api/client';
import { DISCHARGE_AR, KIND_AR, METHOD_AR, PAYMENT_TYPE_AR, money, type Account, type Checklist, type ChargeKind } from '../api/billing';
import { useAuth } from '../auth/AuthContext';
import { TotalsBox } from '../components/billing/AccountView';
import { formatDateTime } from '../utils/format';

const KINDS: ChargeKind[] = ['BED_DAY', 'ORDER', 'SURGERY', 'DRUG', 'MANUAL'];

/** Printable invoice (and discharge summary once discharged). The browser's print dialog saves it as PDF. */
export function InvoicePrintPage() {
  const { me } = useAuth();
  const [params] = useSearchParams();
  const id = params.get('admission');
  const [account, setAccount] = useState<Account | null>(null);
  const [checklist, setChecklist] = useState<Checklist | null>(null);
  useEffect(() => {
    if (!id) return;
    api<Account>('GET', `/api/v1/admissions/${id}/account`).then(setAccount).catch(() => setAccount(null));
    api<Checklist>('GET', `/api/v1/admissions/${id}/discharge-checklist`).then(setChecklist).catch(() => setChecklist(null));
  }, [id]);
  if (!me || !account) return <p className="cp-page" role="status">جاري التحميل…</p>;
  const order = checklist?.order;
  const split = account.payerType === 'CONTRACT';
  return (
    <article className="cp-invoice">
      <div className="cp-actions cp-noprint"><button type="button" className="cp-btn" onClick={() => window.print()}>طباعة / حفظ PDF</button></div>
      <header className="cp-invoice-head">
        <div><span className="cp-brand" dir="ltr">CarePath</span><p>{me.hospitalName}</p></div>
        <div className="cp-stack-tight">
          <strong className="cp-h2">{account.status === 'DISCHARGED' ? 'فاتورة نهائية' : 'كشف حساب مبدئي'}</strong>
          <span>رقم الدخول <bdi dir="ltr">{account.admissionNo}</bdi></span>
          <span>اتطبع {formatDateTime(new Date().toISOString())}</span>
        </div>
      </header>
      <section className="cp-invoice-patient">
        <p><strong>{account.patient?.fullName}</strong> · ملف <bdi dir="ltr">{account.patient?.mrn}</bdi> · سرير <bdi dir="ltr">{account.bedCode}</bdi> {account.wardName}</p>
        <p>دخل {formatDateTime(account.admittedAt)}{account.endedAt ? ' · خرج ' + formatDateTime(account.endedAt) : ''} · {account.payerType === 'CASH' ? 'نقدي' : 'جهة متعاقدة: ' + account.contractName}</p>
      </section>
      <table className="cp-table">
        <thead><tr><th scope="col">البند</th><th scope="col">العدد</th><th scope="col">السعر</th><th scope="col">القيمة</th>
          {split && <><th scope="col">على الجهة</th><th scope="col">على المريض</th></>}</tr></thead>
        {KINDS.map((k) => {
          const rows = account.charges.filter((c) => c.kind === k && !c.voided);
          if (rows.length === 0) return null;
          return (
            <tbody key={k}>
              <tr className="cp-invoice-group"><th colSpan={split ? 6 : 4} scope="rowgroup">{KIND_AR[k]}</th></tr>
              {rows.map((c, i) => (
                <tr key={(c.id ?? 'e') + i}><td>{c.description}</td><td>{c.quantity}</td><td>{money(c.unitPrice)}</td><td>{money(c.amount)}</td>
                  {split && <><td>{money(c.payerAmount)}</td><td>{money(c.patientAmount)}</td></>}</tr>
              ))}
            </tbody>
          );
        })}
      </table>
      <TotalsBox t={account.totals} compact />
      {account.payments.filter((p) => !p.voided).length > 0 && (
        <section>
          <h3 className="cp-h3">المدفوعات</h3>
          <ul className="cp-invoice-list">
            {account.payments.filter((p) => !p.voided).map((p) => (
              <li key={p.id}><bdi dir="ltr">{p.receiptNo}</bdi> · {PAYMENT_TYPE_AR[p.type]} · {METHOD_AR[p.method]} · {p.type === 'REFUND' ? '− ' : ''}{money(p.amount)} · {formatDateTime(p.receivedAt)}</li>
            ))}
          </ul>
        </section>
      )}
      {order && account.status === 'DISCHARGED' && (
        <section className="cp-invoice-summary">
          <h3 className="cp-h3">ملخص الخروج</h3>
          <p><strong>{DISCHARGE_AR[order.type]}</strong> · {order.orderedBy}</p>
          <p className="cp-pre">{order.summary}</p>
          {order.followUp && <p className="cp-pre"><strong>المتابعة: </strong>{order.followUp}</p>}
        </section>
      )}
      <footer className="cp-invoice-foot"><span>توقيع الماليات: ____________</span><span>توقيع المريض / المرافق: ____________</span></footer>
    </article>
  );
}
