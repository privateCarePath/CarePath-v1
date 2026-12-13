import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError, errorText } from '../../api/client';
import type { Vitals } from '../../api/nursing';
import { toLatinDigits } from '../../utils/digits';
import { formatDateTime } from '../../utils/format';

const FIELDS: { key: keyof Vitals & string; label: string; unit: string; step?: string; min: number; max: number }[] = [
  { key: 'temperature', label: 'الحرارة', unit: '°C', step: '0.1', min: 30, max: 45 },
  { key: 'pulse', label: 'النبض', unit: '/د', min: 20, max: 250 },
  { key: 'respRate', label: 'التنفس', unit: '/د', min: 4, max: 80 },
  { key: 'bpSystolic', label: 'الضغط الانقباضي', unit: 'mmHg', min: 40, max: 300 },
  { key: 'bpDiastolic', label: 'الضغط الانبساطي', unit: 'mmHg', min: 20, max: 200 },
  { key: 'spo2', label: 'الأكسجين', unit: '%', min: 50, max: 100 },
  { key: 'pain', label: 'الألم (0-10)', unit: '', min: 0, max: 10 },
  { key: 'bloodSugar', label: 'السكر', unit: 'mg/dL', min: 20, max: 800 },
];

function Flagged({ v, field, children }: { v: Vitals; field: string; children: React.ReactNode }) {
  const f = v.flags[field];
  return <span className={f ? 'cp-flag' : undefined}>{children}{f === 'HIGH' ? ' ↑' : f === 'LOW' ? ' ↓' : ''}</span>;
}

export function VitalsPanel({ admissionId, canWrite }: { admissionId: string; canWrite: boolean }) {
  const [list, setList] = useState<Vitals[] | null>(null);
  const [values, setValues] = useState<Record<string, string>>({});
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});

  const load = useCallback(() => {
    api<Vitals[]>('GET', `/api/v1/admissions/${admissionId}/vitals`).then(setList).catch(() => setError('معرفناش نحمّل العلامات الحيوية.'));
  }, [admissionId]);
  useEffect(load, [load]);

  const filled = Object.values(values).some((v) => v.trim());
  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!filled) return;
    setBusy(true);
    setError('');
    setFieldErrors({});
    const body: Record<string, number | string | null> = { note: note.trim() || null };
    for (const f of FIELDS) {
      const raw = toLatinDigits(values[f.key]?.trim() ?? '');
      body[f.key] = raw ? Number(raw) : null;
    }
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/vitals`, body);
      setValues({}); setNote('');
      load();
    } catch (err) {
      if (err instanceof ApiError && err.status === 422) {
        setFieldErrors(err.fields);
        setError(err.message && err.code === 'VALIDATION' && Object.keys(err.fields).length === 1 ? Object.values(err.fields)[0] : 'فيه قيمة مش منطقية. راجع الأرقام.');
      } else {
        setError(errorText(err, 'معرفناش نحفظ القياس.'));
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="cp-stack">
      {canWrite && (
        <form onSubmit={submit} noValidate className="cp-stack cp-panel">
          <div className="cp-vitals-grid">
            {FIELDS.map((f) => (
              <div key={f.key} className="cp-stack-tight">
                <label htmlFor={'vt-' + f.key} className="cp-label">{f.label}</label>
                <span className="cp-value-input" dir="ltr">
                  <input id={'vt-' + f.key} className="cp-input" inputMode="decimal" value={values[f.key] ?? ''} aria-invalid={!!fieldErrors[f.key]}
                    onChange={(e) => setValues((v) => ({ ...v, [f.key]: e.target.value }))} />
                  <span className="cp-muted">{f.unit}</span>
                </span>
              </div>
            ))}
          </div>
          <label htmlFor="vt-note" className="cp-label">ملاحظة (اختياري)</label>
          <input id="vt-note" className="cp-input" value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} />
          {error && <p className="cp-alert" role="alert">{error}</p>}
          <button type="submit" className="cp-btn" disabled={busy || !filled}>{busy ? 'جاري الحفظ…' : 'حفظ القياس'}</button>
        </form>
      )}
      {!canWrite && error && <p className="cp-alert" role="alert">{error}</p>}
      {list?.length === 0 && <p className="cp-muted">مفيش قياسات لسه.</p>}
      {list && list.length > 0 && (
        <div className="cp-scroll">
          <table className="cp-table">
            <thead><tr><th scope="col">الوقت</th><th scope="col">الحرارة</th><th scope="col">النبض</th><th scope="col">التنفس</th><th scope="col">الضغط</th><th scope="col">الأكسجين</th><th scope="col">الألم</th><th scope="col">السكر</th><th scope="col">سجّل</th></tr></thead>
            <tbody>
              {list.map((v) => (
                <tr key={v.id}>
                  <td>{formatDateTime(v.measuredAt)}</td>
                  <td><Flagged v={v} field="temperature">{v.temperature ?? '–'}</Flagged></td>
                  <td><Flagged v={v} field="pulse">{v.pulse ?? '–'}</Flagged></td>
                  <td><Flagged v={v} field="respRate">{v.respRate ?? '–'}</Flagged></td>
                  <td><bdi dir="ltr">{v.bpSystolic != null ? <><Flagged v={v} field="bpSystolic">{v.bpSystolic}</Flagged>/<Flagged v={v} field="bpDiastolic">{v.bpDiastolic}</Flagged></> : '–'}</bdi></td>
                  <td><Flagged v={v} field="spo2">{v.spo2 != null ? v.spo2 + '%' : '–'}</Flagged></td>
                  <td><Flagged v={v} field="pain">{v.pain ?? '–'}</Flagged></td>
                  <td><Flagged v={v} field="bloodSugar">{v.bloodSugar ?? '–'}</Flagged></td>
                  <td className="cp-muted">{v.recordedBy}{v.note ? ' · ' + v.note : ''}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
