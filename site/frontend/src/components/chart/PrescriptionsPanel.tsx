import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../../api/client';
import { ROUTE_AR, type DrugRoute, type Prescription } from '../../api/clinical';
import { FREQUENCY_AR, type FrequencyCode } from '../../api/nursing';
import type { DrugItem } from '../../api/pharmacy';

const FREQUENCIES = Object.keys(FREQUENCY_AR) as FrequencyCode[];
import { formatDateTime } from '../../utils/format';

const ROUTES = Object.keys(ROUTE_AR) as DrugRoute[];

export function PrescriptionsPanel({ admissionId, canWrite }: { admissionId: string; canWrite: boolean }) {
  const [items, setItems] = useState<Prescription[] | null>(null);
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    api<Prescription[]>('GET', `/api/v1/admissions/${admissionId}/prescriptions`).then(setItems).catch(() => setError('معرفناش نحمّل العلاج.'));
  }, [admissionId]);
  useEffect(load, [load]);

  async function stop(p: Prescription) {
    const reason = window.prompt(`سبب إيقاف ${p.drugName}؟`);
    if (!reason || reason.trim().length < 3) return;
    try {
      await api('POST', `/api/v1/prescriptions/${p.id}/stop`, { reason: reason.trim() });
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نوقف العلاج. جرّب تاني.'));
    }
  }

  const active = items?.filter((p) => p.status === 'ACTIVE') ?? [];
  const stopped = items?.filter((p) => p.status === 'STOPPED') ?? [];
  return (
    <div className="cp-stack">
      {canWrite && (adding
        ? <NewPrescription admissionId={admissionId} onDone={() => { setAdding(false); load(); }} onCancel={() => setAdding(false)} />
        : <button type="button" className="cp-btn" onClick={() => setAdding(true)}>+ علاج جديد</button>)}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <h3 className="cp-h3">العلاج الحالي ({active.length})</h3>
      {items && active.length === 0 && <p className="cp-muted">مفيش علاج شغال.</p>}
      <ul className="cp-list">
        {active.map((p) => (
          <li key={p.id} className="cp-list-row">
            <span className="cp-stack-tight">
              <strong dir="auto">{p.drugName} <bdi>{p.dose}</bdi>{!p.drugId && <span className="cp-tag">من بره</span>}</strong>
              <span>{ROUTE_AR[p.route]} · {FREQUENCY_AR[p.frequencyCode]}{p.frequency ? ' · ' + p.frequency : ''}{p.durationDays ? ` · ${p.durationDays} يوم` : ''}</span>
              {p.instructions && <span className="cp-muted">{p.instructions}</span>}
              <span className="cp-muted">{p.prescribedBy} · {formatDateTime(p.prescribedAt)}</span>
            </span>
            {canWrite && <button type="button" className="cp-link" onClick={() => void stop(p)}>إيقاف</button>}
          </li>
        ))}
      </ul>
      {stopped.length > 0 && (
        <details>
          <summary className="cp-label">علاج متوقف ({stopped.length})</summary>
          <ul className="cp-list">
            {stopped.map((p) => (
              <li key={p.id} className="cp-list-row is-muted">
                <span className="cp-stack-tight">
                  <span dir="auto"><s>{p.drugName} {p.dose}</s></span>
                  <span className="cp-muted">اتوقف {formatDateTime(p.stoppedAt)} · {p.stoppedBy} · {p.stopReason}</span>
                </span>
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  );
}

function NewPrescription({ admissionId, onDone, onCancel }: { admissionId: string; onDone: () => void; onCancel: () => void }) {
  const [drugs, setDrugs] = useState<DrugItem[]>([]);
  const [drugId, setDrugId] = useState('');
  const [drugName, setDrugName] = useState('');
  useEffect(() => {
    api<DrugItem[]>('GET', '/api/v1/pharmacy/drugs').then(setDrugs).catch(() => setDrugs([]));
  }, []);
  const picked = drugs.find((d) => d.id === drugId);
  const other = drugId === 'OTHER';
  const [dose, setDose] = useState('');
  const [route, setRoute] = useState<DrugRoute>('ORAL');
  const [frequencyCode, setFrequencyCode] = useState<FrequencyCode | ''>('');
  const [frequency, setFrequency] = useState('');
  const [days, setDays] = useState('');
  const [instructions, setInstructions] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const ready = (picked || (other && drugName.trim())) && dose.trim() && frequencyCode;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/prescriptions`, {
        drugId: picked ? picked.id : null, drugName: picked ? null : drugName.trim(), dose: dose.trim(), route, frequencyCode, frequency: frequency.trim() || null,
        durationDays: days ? Number(days) : null, instructions: instructions.trim() || null,
      });
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ العلاج. راجع البيانات وجرّب تاني.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel">
      <h3 className="cp-h3">علاج جديد</h3>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="rx-drug" className="cp-label">الدوا</label>
          <select id="rx-drug" className="cp-input" value={drugId} onChange={(e) => {
            setDrugId(e.target.value);
            const d = drugs.find((x) => x.id === e.target.value);
            if (d && !dose) setDose(d.strength);
          }}>
            <option value="" disabled>اختار من أدوية الصيدلية</option>
            {drugs.map((d) => <option key={d.id} value={d.id}>{d.name} {d.strength} · {d.form}{d.onHand === 0 ? ' (مش متوفر)' : ''}</option>)}
            <option value="OTHER">دوا تاني مش في القايمة…</option>
          </select>
          {other && <input aria-label="اسم الدوا" className="cp-input" dir="auto" value={drugName} onChange={(e) => setDrugName(e.target.value)} maxLength={200} placeholder="اسم الدوا" />}
          {other && <span className="cp-muted">الصيدلية مش هتصرفه، بيتجاب من بره.</span>}
        </div>
        <div className="cp-stack"><label htmlFor="rx-dose" className="cp-label">الجرعة</label>
          <input id="rx-dose" className="cp-input" value={dose} onChange={(e) => setDose(e.target.value)} maxLength={50} placeholder="مثلاً 1 جم" /></div>
      </div>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="rx-route" className="cp-label">الطريقة</label>
          <select id="rx-route" className="cp-input" value={route} onChange={(e) => setRoute(e.target.value as DrugRoute)}>
            {ROUTES.map((r) => <option key={r} value={r}>{ROUTE_AR[r]}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="rx-freqc" className="cp-label">كل قد إيه</label>
          <select id="rx-freqc" className="cp-input" value={frequencyCode} onChange={(e) => setFrequencyCode(e.target.value as FrequencyCode)}>
            <option value="" disabled>اختار</option>
            {FREQUENCIES.map((f) => <option key={f} value={f}>{FREQUENCY_AR[f]}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="rx-days" className="cp-label">المدة بالأيام (اختياري)</label>
          <input id="rx-days" className="cp-input" type="number" min={1} max={90} inputMode="numeric" value={days} onChange={(e) => setDays(e.target.value)} /></div>
      </div>
      <label htmlFor="rx-freq" className="cp-label">ملاحظة التوقيت (اختياري)</label>
      <input id="rx-freq" className="cp-input" value={frequency} onChange={(e) => setFrequency(e.target.value)} maxLength={50} placeholder="مثلاً قبل الأكل بنص ساعة" />
      <p className="cp-muted">أول جرعة ميعادها الساعة دي، والتمريض هيشوف المواعيد الجاية لوحدها.</p>
      <label htmlFor="rx-instr" className="cp-label">تعليمات (اختياري)</label>
      <input id="rx-instr" className="cp-input" value={instructions} onChange={(e) => setInstructions(e.target.value)} maxLength={500} placeholder="مثلاً بعد الأكل" />
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || !ready}>{busy ? 'جاري الحفظ…' : 'حفظ العلاج'}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}
