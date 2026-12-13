import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api, errorText } from '../api/client';
import { DISCHARGE_AR, money, type Checklist, type DischargeType } from '../api/billing';
import type { Admission } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { PatientHeader } from '../components/PatientHeader';
import { can } from '../config/screens';
import { formatDateTime } from '../utils/format';

interface Row { admission: Admission; orderWritten: boolean; orderedAt: string | null }

export function DischargePage() {
  const [params, setParams] = useSearchParams();
  const id = params.get('admission');
  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">خروج مريض</h1>
        {id && <button type="button" className="cp-link" onClick={() => setParams({})}>كل المرضى</button>}
      </div>
      {id ? <DischargeDetail admissionId={id} /> : <DischargeList onSelect={(a) => setParams({ admission: a })} />}
    </section>
  );
}

function DischargeList({ onSelect }: { onSelect: (id: string) => void }) {
  const [rows, setRows] = useState<Row[] | null>(null);
  useEffect(() => {
    api<Row[]>('GET', '/api/v1/discharges').then(setRows).catch(() => setRows([]));
  }, []);
  if (!rows) return <p role="status">جاري التحميل…</p>;
  if (rows.length === 0) return <p className="cp-muted">مفيش مرضى داخليين.</p>;
  return (
    <ul className="cp-list">
      {rows.map((r) => (
        <li key={r.admission.id} className={'cp-list-row' + (r.orderWritten ? ' is-ready' : '')}>
          <span className="cp-stack-tight">
            <strong>{r.admission.patient?.fullName}</strong>
            <span className="cp-muted">سرير <bdi dir="ltr">{r.admission.bed?.code}</bdi> · {r.admission.attendingDoctor}</span>
          </span>
          <span className="cp-order-tags">
            {r.orderWritten ? <span className="cp-tag is-new">أمر خروج من {formatDateTime(r.orderedAt)}</span> : <span className="cp-tag">لسه</span>}
            <button type="button" className="cp-btn cp-btn-secondary" onClick={() => onSelect(r.admission.id)}>افتح</button>
          </span>
        </li>
      ))}
    </ul>
  );
}

export function DischargeDetail({ admissionId }: { admissionId: string }) {
  const { me } = useAuth();
  const [admission, setAdmission] = useState<Admission | null>(null);
  const [checklist, setChecklist] = useState<Checklist | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    api<{ admission: Admission }>('GET', `/api/v1/admissions/${admissionId}`).then((d) => setAdmission(d.admission)).catch(() => undefined);
    api<Checklist>('GET', `/api/v1/admissions/${admissionId}/discharge-checklist`).then(setChecklist).catch(() => setError('معرفناش نحمّل قايمة الخروج.'));
  }, [admissionId]);
  useEffect(load, [load]);

  if (!me) return null;
  const isDoctor = can(me.permissions, 'DISCHARGE', 'EDIT') && can(me.permissions, 'ROUND', 'EDIT');
  const canComplete = can(me.permissions, 'DISCHARGE', 'APPROVE');
  const done = checklist?.status === 'DISCHARGED';

  async function complete() {
    setBusy(true);
    setError('');
    try {
      setChecklist(await api<Checklist>('POST', `/api/v1/admissions/${admissionId}/discharge`));
    } catch (err) {
      setError(errorText(err, 'معرفناش نعمل الخروج.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="cp-stack">
      {admission && <PatientHeader admission={admission} />}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {done && (
        <div className="cp-success" role="status">
          <h2 className="cp-h2">المريض خرج</h2>
          <p>{checklist?.order?.dischargedBy} · {formatDateTime(checklist?.order?.dischargedAt)}. السرير اتعلّم "تنظيف"، والعلاج اتوقف.</p>
          <div className="cp-actions cp-noprint">
            <Link className="cp-btn" to={`/accounts/print?admission=${admissionId}`}>طباعة الفاتورة وملخص الخروج</Link>
          </div>
        </div>
      )}
      {checklist && !done && (
        <section className="cp-panel" aria-labelledby="cl-h">
          <h2 className="cp-h2" id="cl-h">قبل الخروج</h2>
          <ul className="cp-checklist">
            {checklist.items.map((i) => (
              <li key={i.key} className={i.done ? 'is-done' : i.blocking ? 'is-blocking' : 'is-info'}>
                <span aria-hidden="true" className="cp-check-mark">{i.done ? '✓' : i.blocking ? '✗' : 'ℹ'}</span>
                <span className="cp-stack-tight"><strong>{i.label}</strong>{i.detail && <span className="cp-muted">{i.detail}</span>}</span>
                <span className="cp-sr">{i.done ? 'تم' : 'لسه'}</span>
              </li>
            ))}
          </ul>
          {checklist.items.some((i) => i.key === 'BALANCE' && !i.done) && (
            <Link className="cp-link" to={`/payments?admission=${admissionId}`}>روح للماليات: باقي {money(checklist.totals.balance)}</Link>
          )}
          {canComplete && (
            <button type="button" className="cp-btn cp-btn-block" disabled={!checklist.ready || busy} onClick={() => void complete()}>
              {busy ? 'جاري الخروج…' : 'تأكيد خروج المريض'}
            </button>
          )}
          {canComplete && !checklist.ready && <p className="cp-muted">الزرار بيشتغل لما كل البنود اللي عليها ✗ تخلص.</p>}
        </section>
      )}
      {checklist?.order && (
        <section className="cp-panel" aria-labelledby="ord-h">
          <h2 className="cp-h2" id="ord-h">أمر الخروج</h2>
          <p><strong>{DISCHARGE_AR[checklist.order.type]}</strong> · {checklist.order.orderedBy} · {formatDateTime(checklist.order.orderedAt)}</p>
          <p className="cp-pre">{checklist.order.summary}</p>
          {checklist.order.followUp && <p className="cp-pre"><strong>المتابعة: </strong>{checklist.order.followUp}</p>}
        </section>
      )}
      {isDoctor && checklist && !done && <DischargeOrderForm admissionId={admissionId} existing={checklist.order} onDone={load} />}
    </div>
  );
}

function DischargeOrderForm({ admissionId, existing, onDone }: { admissionId: string; existing: Checklist['order']; onDone: () => void }) {
  const [type, setType] = useState<DischargeType>(existing?.type ?? 'HOME');
  const [summary, setSummary] = useState(existing?.summary ?? '');
  const [followUp, setFollowUp] = useState(existing?.followUp ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/discharge-order`, { type, summary: summary.trim(), followUp: followUp.trim() || null });
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ أمر الخروج.'));
    } finally {
      setBusy(false);
    }
  }
  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <h2 className="cp-h2">{existing ? 'تعديل أمر الخروج' : 'كتابة أمر الخروج'}</h2>
      <fieldset className="cp-fieldset">
        <legend className="cp-label">نوع الخروج</legend>
        {(Object.keys(DISCHARGE_AR) as DischargeType[]).map((t) => (
          <label key={t} className="cp-choice"><input type="radio" name="dt" checked={type === t} onChange={() => setType(t)} /> {DISCHARGE_AR[t]}</label>
        ))}
      </fieldset>
      <label htmlFor="ds-sum" className="cp-label">ملخص الحالة والعلاج</label>
      <textarea id="ds-sum" className="cp-input cp-textarea" rows={5} maxLength={4000} value={summary} onChange={(e) => setSummary(e.target.value)}
        placeholder="التشخيص، اللي اتعمل، حالة المريض وقت الخروج، العلاج في البيت" />
      <label htmlFor="ds-fu" className="cp-label">المتابعة (اختياري)</label>
      <input id="ds-fu" className="cp-input" maxLength={1000} value={followUp} onChange={(e) => setFollowUp(e.target.value)} placeholder="مثلاً العيادة بعد أسبوع، فك الغرز بعد 10 أيام" />
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <button type="submit" className="cp-btn" disabled={busy || !summary.trim()}>{busy ? 'جاري الحفظ…' : 'حفظ أمر الخروج'}</button>
    </form>
  );
}
