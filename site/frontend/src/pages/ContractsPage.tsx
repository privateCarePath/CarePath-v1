import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api, ApiError, errorText } from '../api/client';
import { money } from '../api/billing';
import type { ServiceItem } from '../api/clinical';
import { PAYER_KIND_AR, type Claim, type Contract, type ItemRef, type PayerKind, type PriceListSummary } from '../api/pricing';
import { useAuth } from '../auth/AuthContext';
import { Tabs } from '../components/Tabs';
import { can } from '../config/screens';
import { toLatinDigits } from '../utils/digits';
import { formatDateTime } from '../utils/format';
import { todayCairo } from '../utils/time';

export function ContractsPage() {
  const { me } = useAuth();
  const [params, setParams] = useSearchParams();
  const id = params.get('contract');
  const [tab, setTab] = useState('contracts');
  const [contracts, setContracts] = useState<Contract[] | null>(null);
  const load = useCallback(() => {
    api<Contract[]>('GET', '/api/v1/contracts').then(setContracts).catch(() => setContracts([]));
  }, []);
  useEffect(load, [load]);
  if (!me) return null;
  const canEdit = can(me.permissions, 'CONTRACTS', 'EDIT');
  const canClaims = can(me.permissions, 'CONTRACTS', 'APPROVE');
  const selected = id === 'new' ? null : contracts?.find((c) => c.id === id);

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">التعاقدات</h1>
        {id && <button type="button" className="cp-link" onClick={() => setParams({})}>كل التعاقدات</button>}
      </div>
      {!id && canClaims && <Tabs label="التعاقدات" value={tab} onChange={setTab} tabs={[{ id: 'contracts', label: 'الجهات' }, { id: 'claims', label: 'المطالبات' }]} />}
      {id ? (
        contracts === null ? <p role="status">جاري التحميل…</p>
          : canEdit ? <ContractForm key={id} contract={selected ?? null} onSaved={(c) => { load(); setParams({ contract: c.id }); }} />
          : selected ? <ContractCard c={selected} /> : null
      ) : tab === 'claims' && canClaims ? <ClaimsList /> : (
        <div className="cp-stack">
          <ul className="cp-list">
            {contracts?.map((c) => (
              <li key={c.id} className="cp-list-row">
                <span className="cp-stack-tight">
                  <strong>{c.name}</strong>
                  <span className="cp-muted">{PAYER_KIND_AR[c.payerKind]} · بتغطي {Number(c.coveragePercent)}% · خصم {Number(c.discountPercent)}%{c.maxPerAdmission ? ' · حد أقصى ' + money(c.maxPerAdmission) : ''} · {c.priceListName}</span>
                </span>
                <span className="cp-order-tags">
                  {!c.usableToday && <span className="cp-tag is-critical">موقوف</span>}
                  <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setParams({ contract: c.id })}>افتح</button>
                </span>
              </li>
            ))}
          </ul>
          {contracts?.length === 0 && <p className="cp-muted">مفيش تعاقدات لسه.</p>}
          {canEdit && <button type="button" className="cp-btn" onClick={() => setParams({ contract: 'new' })}>+ تعاقد جديد</button>}
        </div>
      )}
    </section>
  );
}

function ContractCard({ c }: { c: Contract }) {
  return (
    <div className="cp-panel cp-stack-tight">
      <h2 className="cp-h2">{c.name}</h2>
      <span>{PAYER_KIND_AR[c.payerKind]} · قايمة الأسعار: {c.priceListName}</span>
      <span>الجهة بتغطي {Number(c.coveragePercent)}% بعد خصم {Number(c.discountPercent)}%{c.maxPerAdmission ? ` · حد أقصى ${money(c.maxPerAdmission)} للدخول` : ''}</span>
      <span>من <bdi dir="ltr">{c.validFrom}</bdi>{c.validTo ? <> لحد <bdi dir="ltr">{c.validTo}</bdi></> : ''} · {c.usableToday ? 'شغال' : 'موقوف'}</span>
      {c.exclusions.length > 0 && <span>مستثنى (على المريض): {c.exclusions.map((e) => e.itemKey).join('، ')}</span>}
    </div>
  );
}

export function ContractForm({ contract, onSaved }: { contract: Contract | null; onSaved: (c: Contract) => void }) {
  const [lists, setLists] = useState<PriceListSummary[]>([]);
  const [services, setServices] = useState<ServiceItem[]>([]);
  const [name, setName] = useState(contract?.name ?? '');
  const [kind, setKind] = useState<PayerKind>(contract?.payerKind ?? 'INSURER');
  const [listId, setListId] = useState(contract?.priceListId ?? '');
  const [coverage, setCoverage] = useState(contract ? String(Number(contract.coveragePercent)) : '80');
  const [discount, setDiscount] = useState(contract ? String(Number(contract.discountPercent)) : '0');
  const [cap, setCap] = useState(contract?.maxPerAdmission != null ? String(contract.maxPerAdmission) : '');
  const [from, setFrom] = useState(contract?.validFrom ?? todayCairo());
  const [to, setTo] = useState(contract?.validTo ?? '');
  const [active, setActive] = useState(contract?.active ?? true);
  const [note, setNote] = useState(contract?.note ?? '');
  const [excluded, setExcluded] = useState<string[]>(contract?.exclusions.map((e) => e.itemKey) ?? []);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState('');

  useEffect(() => {
    api<PriceListSummary[]>('GET', '/api/v1/price-lists').then((l) => { setLists(l); if (!listId && l.length) setListId(l[0].id); }).catch(() => undefined);
    api<ServiceItem[]>('GET', '/api/v1/catalog/services').then(setServices).catch(() => setServices([]));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const num = (v: string) => Number(toLatinDigits(v.trim()));
  const valid = name.trim() && listId && num(coverage) >= 0 && num(coverage) <= 100 && num(discount) >= 0 && num(discount) <= 100 && from && (!cap.trim() || num(cap) > 0);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!valid) return;
    setBusy(true);
    setError('');
    setSaved('');
    const body = {
      name: name.trim(), payerKind: kind, priceListId: listId, coveragePercent: num(coverage), discountPercent: num(discount),
      maxPerAdmission: cap.trim() ? num(cap) : null, validFrom: from, validTo: to || null, active, note: note.trim() || null,
      exclusions: excluded.map((k): ItemRef => ({ itemType: 'SERVICE', itemKey: k })),
    };
    try {
      const c = await api<Contract>(contract ? 'PUT' : 'POST', contract ? `/api/v1/contracts/${contract.id}` : '/api/v1/contracts', body);
      setSaved('اتحفظ. الشروط الجديدة بتسري على اللي يتحسب من دلوقتي.');
      onSaved(c);
    } catch (err) {
      setError(err instanceof ApiError && err.status === 422 ? (err.message || 'راجع البيانات.') : errorText(err, 'معرفناش نحفظ التعاقد.'));
    } finally {
      setBusy(false);
    }
  }

  const sample = 1000;
  const afterDisc = sample * (1 - num(discount) / 100);
  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <h2 className="cp-h2">{contract ? contract.name : 'تعاقد جديد'}</h2>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="ct-name" className="cp-label">اسم الجهة</label>
          <input id="ct-name" className="cp-input" value={name} onChange={(e) => setName(e.target.value)} maxLength={150} /></div>
        <div className="cp-stack"><label htmlFor="ct-kind" className="cp-label">النوع</label>
          <select id="ct-kind" className="cp-input" value={kind} onChange={(e) => setKind(e.target.value as PayerKind)}>
            {(Object.keys(PAYER_KIND_AR) as PayerKind[]).map((k) => <option key={k} value={k}>{PAYER_KIND_AR[k]}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="ct-list" className="cp-label">قايمة الأسعار</label>
          <select id="ct-list" className="cp-input" value={listId} onChange={(e) => setListId(e.target.value)}>
            {lists.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
          </select></div>
      </div>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="ct-cov" className="cp-label">الجهة بتغطي (%)</label>
          <input id="ct-cov" className="cp-input" dir="ltr" inputMode="decimal" value={coverage} onChange={(e) => setCoverage(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="ct-disc" className="cp-label">خصم التعاقد (%)</label>
          <input id="ct-disc" className="cp-input" dir="ltr" inputMode="decimal" value={discount} onChange={(e) => setDiscount(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="ct-cap" className="cp-label">حد أقصى للدخول (اختياري)</label>
          <input id="ct-cap" className="cp-input" dir="ltr" inputMode="decimal" value={cap} onChange={(e) => setCap(e.target.value)} /></div>
      </div>
      {valid && (
        <p className="cp-muted">مثال: بند بـ {money(sample)} ← بعد الخصم {money(afterDisc)} ← الجهة {money(afterDisc * num(coverage) / 100)} والمريض {money(afterDisc * (1 - num(coverage) / 100))}</p>
      )}
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="ct-from" className="cp-label">من</label>
          <input id="ct-from" className="cp-input" type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="ct-to" className="cp-label">لحد (اختياري)</label>
          <input id="ct-to" className="cp-input" type="date" value={to} onChange={(e) => setTo(e.target.value)} /></div>
        <label className="cp-choice"><input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} /> التعاقد شغال</label>
      </div>
      <fieldset className="cp-fieldset">
        <legend className="cp-label">مستثنى من التعاقد (المريض يدفعه كامل)</legend>
        <div className="cp-checks">
          {services.map((s) => (
            <label key={s.id} className={excluded.includes(s.code) ? 'cp-check is-checked' : 'cp-check'}>
              <input type="checkbox" checked={excluded.includes(s.code)} onChange={() => setExcluded((x) => (x.includes(s.code) ? x.filter((k) => k !== s.code) : [...x, s.code]))} />
              <span>{s.nameAr}</span>
            </label>
          ))}
        </div>
      </fieldset>
      <label htmlFor="ct-note" className="cp-label">ملاحظات (اختياري)</label>
      <input id="ct-note" className="cp-input" value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="مثلاً لازم موافقة مسبقة للأشعة المقطعية" />
      <div aria-live="polite">{saved && <p className="cp-success" role="status">{saved}</p>}</div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <button type="submit" className="cp-btn" disabled={busy || !valid}>{busy ? 'جاري الحفظ…' : 'حفظ التعاقد'}</button>
    </form>
  );
}

function ClaimsList() {
  const [claims, setClaims] = useState<Claim[] | null>(null);
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<Claim[]>('GET', '/api/v1/claims').then(setClaims).catch(() => setError('معرفناش نحمّل المطالبات.'));
  }, []);
  useEffect(load, [load]);

  async function settle(c: Claim) {
    const amount = window.prompt(`المبلغ اللي وصل من ${c.contractName} (المطالبة ${c.amount} ج.م)`, String(c.amount));
    if (amount == null) return;
    const reference = window.prompt('رقم الشيك أو التحويل (اختياري)') ?? '';
    try {
      await api('POST', `/api/v1/claims/${c.id}/settle`, { amount: Number(toLatinDigits(amount)), reference: reference.trim() || null });
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل التحصيل.'));
    }
  }

  if (!claims) return error ? <p className="cp-alert" role="alert">{error}</p> : <p role="status">جاري التحميل…</p>;
  const open = claims.filter((c) => c.status === 'OPEN');
  const due = open.reduce((s, c) => s + Number(c.amount), 0);
  return (
    <div className="cp-stack">
      <ul className="cp-counts"><li className="cp-count is-overdue"><strong>{money(due)}</strong> مستحق على الجهات ({open.length} مطالبة)</li></ul>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {claims.length === 0 && <p className="cp-muted">مفيش مطالبات لسه. المطالبة بتتعمل لوحدها مع خروج مريض متعاقد.</p>}
      <table className="cp-table">
        <thead><tr><th scope="col">الجهة</th><th scope="col">المريض</th><th scope="col">المطالبة</th><th scope="col">الحالة</th><th scope="col"><span className="cp-sr">إجراء</span></th></tr></thead>
        <tbody>
          {claims.map((c) => (
            <tr key={c.id}>
              <td>{c.contractName}</td>
              <td>{c.patientName}<br /><span className="cp-muted"><bdi dir="ltr">{c.admissionNo}</bdi> · {formatDateTime(c.createdAt)}</span></td>
              <td><strong>{money(c.amount)}</strong></td>
              <td>{c.status === 'OPEN' ? <span className="cp-tag is-urgent">مفتوحة</span>
                : <span className="cp-tag is-new">اتحصّل {money(c.settledAmount)}{Number(c.settledAmount) < Number(c.amount) ? ` (ناقص ${money(Number(c.amount) - Number(c.settledAmount))})` : ''}</span>}
                {c.reference && <span className="cp-muted"> · {c.reference}</span>}</td>
              <td>{c.status === 'OPEN' && <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void settle(c)}>تسجيل التحصيل</button>}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
