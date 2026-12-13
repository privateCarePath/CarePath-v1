import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api, errorText } from '../api/client';
import { money } from '../api/billing';
import { GROUPS, GROUP_AR, startLabel, type PriceLine, type PriceListDetail, type PriceListSummary } from '../api/pricing';
import { useAuth } from '../auth/AuthContext';
import { can } from '../config/screens';
import { toLatinDigits } from '../utils/digits';
import { todayCairo } from '../utils/time';

export function PriceListsPage() {
  const { me } = useAuth();
  const [params, setParams] = useSearchParams();
  const id = params.get('list');
  const [lists, setLists] = useState<PriceListSummary[] | null>(null);
  const [name, setName] = useState('');
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<PriceListSummary[]>('GET', '/api/v1/price-lists').then(setLists).catch(() => setError('معرفناش نحمّل القوائم.'));
  }, []);
  useEffect(load, [load]);
  if (!me) return null;
  const canEdit = can(me.permissions, 'PRICE_LISTS', 'EDIT');

  async function create(e: FormEvent) {
    e.preventDefault();
    try {
      const l = await api<PriceListSummary>('POST', '/api/v1/price-lists', { name: name.trim() });
      setName('');
      load();
      setParams({ list: l.id });
    } catch (err) {
      setError(errorText(err, 'معرفناش نعمل القايمة.'));
    }
  }

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">قوائم الأسعار</h1>
        {id && <button type="button" className="cp-link" onClick={() => setParams({})}>كل القوائم</button>}
      </div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {id ? <PriceListView listId={id} canEdit={canEdit} canApprove={can(me.permissions, 'PRICE_LISTS', 'APPROVE')} onChange={load} /> : (
        <>
          <ul className="cp-list">
            {lists?.map((l) => (
              <li key={l.id} className="cp-list-row">
                <span className="cp-stack-tight">
                  <strong>{l.name}{l.cash ? ' (الأساسية)' : ''}</strong>
                  <span className="cp-muted">{l.current ? `النسخة ${l.current.versionNo} · ${startLabel(l.current.validFrom)}` : 'لسه مفيش نسخة معتمدة'}</span>
                </span>
                <span className="cp-order-tags">
                  {l.pending && <span className="cp-tag is-urgent">نسخة {l.pending.status === 'PENDING' ? 'مستنية اعتماد' : 'هتبدأ قريب'}</span>}
                  <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setParams({ list: l.id })}>افتح</button>
                </span>
              </li>
            ))}
          </ul>
          {canEdit && (
            <form onSubmit={create} noValidate className="cp-actions cp-panel">
              <label htmlFor="pl-name" className="cp-sr">اسم القايمة الجديدة</label>
              <input id="pl-name" className="cp-input cp-grow" placeholder="اسم قايمة جديدة (مثلاً أسعار شركات التأمين)" value={name}
                onChange={(e) => setName(e.target.value)} maxLength={100} />
              <button type="submit" className="cp-btn" disabled={!name.trim()}>قايمة جديدة</button>
            </form>
          )}
          {canEdit && <p className="cp-muted">القايمة الجديدة بتبدأ نسخة من أسعار النقدي، وتعدّلها وتعتمدها.</p>}
        </>
      )}
    </section>
  );
}

function PriceListView({ listId, canEdit, canApprove, onChange }: { listId: string; canEdit: boolean; canApprove: boolean; onChange: () => void }) {
  const [detail, setDetail] = useState<PriceListDetail | null>(null);
  const [version, setVersion] = useState<string | null>(null);
  const [editing, setEditing] = useState(false);
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<PriceListDetail>('GET', `/api/v1/price-lists/${listId}${version ? '?version=' + version : ''}`).then(setDetail).catch(() => setError('معرفناش نحمّل الأسعار.'));
  }, [listId, version]);
  useEffect(load, [load]);

  async function decide(id: string, approve: boolean) {
    try {
      await api('POST', `/api/v1/price-list-versions/${id}/${approve ? 'approve' : 'reject'}`);
      setVersion(null);
      load();
      onChange();
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل القرار.'));
    }
  }

  if (!detail) return error ? <p className="cp-alert" role="alert">{error}</p> : <p role="status">جاري التحميل…</p>;
  const shown = detail.versions.find((v) => v.id === detail.shownVersionId);
  const pending = detail.versions.find((v) => v.status === 'PENDING');
  return (
    <div className="cp-stack">
      <h2 className="cp-h2">{detail.list.name}</h2>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {pending && (
        <div className="cp-panel cp-requests">
          <strong>النسخة {pending.versionNo} مستنية اعتماد</strong> · تبدأ {startLabel(pending.validFrom).replace('من ', '')} · {pending.createdBy}{pending.note ? ' · ' + pending.note : ''}
          <div className="cp-actions">
            {pending.id !== detail.shownVersionId && <button type="button" className="cp-link" onClick={() => setVersion(pending.id)}>اعرضها</button>}
            {canApprove && <button type="button" className="cp-btn" onClick={() => void decide(pending.id, true)}>اعتماد</button>}
            {canApprove && <button type="button" className="cp-link" onClick={() => void decide(pending.id, false)}>رفض</button>}
          </div>
        </div>
      )}
      <div className="cp-actions">
        <label htmlFor="pl-ver" className="cp-label">النسخة</label>
        <select id="pl-ver" className="cp-input cp-select-inline" value={detail.shownVersionId ?? ''} onChange={(e) => setVersion(e.target.value)}>
          {detail.versions.map((v) => (
            <option key={v.id} value={v.id}>{v.versionNo} · {v.status === 'ACTIVE' ? 'معتمدة' : v.status === 'PENDING' ? 'مستنية' : 'مرفوضة'} · {startLabel(v.validFrom)}</option>
          ))}
        </select>
        {canEdit && !editing && !pending && <button type="button" className="cp-btn" onClick={() => setEditing(true)}>تعديل الأسعار (نسخة جديدة)</button>}
      </div>
      {shown && <p className="cp-muted">النسخة {shown.versionNo}: {shown.createdBy ?? 'النظام'}{shown.decidedBy ? ' · اعتمدها ' + shown.decidedBy : ''}</p>}
      {editing
        ? <VersionEditor listId={listId} lines={detail.lines} onCancel={() => setEditing(false)} onDone={() => { setEditing(false); setVersion(null); load(); onChange(); }} />
        : <PriceTable lines={detail.lines} />}
    </div>
  );
}

function PriceTable({ lines }: { lines: PriceLine[] }) {
  return (
    <>
      {GROUPS.map((g) => {
        const rows = lines.filter((l) => l.group === g);
        if (!rows.length) return null;
        return (
          <section key={g} aria-label={GROUP_AR[g]}>
            <h3 className="cp-h3">{GROUP_AR[g]}</h3>
            <table className="cp-table">
              <tbody>
                {rows.map((l) => (
                  <tr key={l.itemType + l.itemKey}><td>{l.name}</td><td className="cp-muted" dir="ltr">{l.itemKey}</td><td><strong>{l.price == null ? '—' : money(l.price)}</strong></td></tr>
                ))}
              </tbody>
            </table>
          </section>
        );
      })}
    </>
  );
}

/** Edit the prices in a table; only changed rows are sent (the rest keep their price). */
export function VersionEditor({ listId, lines, onDone, onCancel }: { listId: string; lines: PriceLine[]; onDone: () => void; onCancel: () => void }) {
  const [values, setValues] = useState<Record<string, string>>(() => Object.fromEntries(lines.map((l) => [l.itemType + ':' + l.itemKey, l.price == null ? '' : String(l.price)])));
  const [validFrom, setValidFrom] = useState(todayCairo());
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const changed = useMemo(() => lines.filter((l) => {
    const v = values[l.itemType + ':' + l.itemKey]?.trim();
    return v !== '' && v !== undefined && Number(toLatinDigits(v)) !== Number(l.price ?? NaN);
  }), [lines, values]);
  const invalid = Object.values(values).some((v) => v.trim() !== '' && !(Number(toLatinDigits(v)) >= 0));

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!changed.length || invalid) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/price-lists/${listId}/versions`, {
        validFrom, note: note.trim() || null,
        lines: changed.map((l) => ({ itemType: l.itemType, itemKey: l.itemKey, price: Number(toLatinDigits(values[l.itemType + ':' + l.itemKey])) })),
      });
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ النسخة.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <h3 className="cp-h3">نسخة أسعار جديدة</h3>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="ve-from" className="cp-label">تبدأ من</label>
          <input id="ve-from" className="cp-input" type="date" min={todayCairo()} value={validFrom} onChange={(e) => setValidFrom(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="ve-note" className="cp-label">ملاحظة (اختياري)</label>
          <input id="ve-note" className="cp-input" value={note} onChange={(e) => setNote(e.target.value)} maxLength={300} placeholder="مثلاً زيادة يناير" /></div>
      </div>
      <p className="cp-muted">الأسعار الجديدة بتشتغل بعد الاعتماد. اللي اتحسب على المرضى قبل كده مش بيتغير.</p>
      {GROUPS.map((g) => {
        const rows = lines.filter((l) => l.group === g);
        if (!rows.length) return null;
        return (
          <fieldset key={g} className="cp-fieldset cp-price-edit">
            <legend className="cp-label">{GROUP_AR[g]}</legend>
            {rows.map((l) => {
              const k = l.itemType + ':' + l.itemKey;
              const isChanged = changed.includes(l);
              return (
                <label key={k} className={isChanged ? 'cp-price-row is-changed' : 'cp-price-row'}>
                  <span className="cp-grow">{l.name}</span>
                  <span className="cp-muted">{l.price == null ? '—' : money(l.price)}</span>
                  <input className="cp-input" dir="ltr" inputMode="decimal" aria-label={'سعر ' + l.name} value={values[k] ?? ''}
                    onChange={(e) => setValues((v) => ({ ...v, [k]: e.target.value }))} />
                </label>
              );
            })}
          </fieldset>
        );
      })}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || !changed.length || invalid}>{busy ? 'جاري الحفظ…' : `حفظ النسخة (${changed.length} سعر اتغير)`}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}
