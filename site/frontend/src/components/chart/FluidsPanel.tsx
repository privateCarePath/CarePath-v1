import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../../api/client';
import { FLUID_KIND_AR, INTAKE_KINDS, OUTPUT_KINDS, type FluidDay, type FluidDirection, type FluidKind } from '../../api/nursing';
import { toLatinDigits } from '../../utils/digits';
import { formatTime } from '../../utils/time';

export function FluidsPanel({ admissionId, canWrite }: { admissionId: string; canWrite: boolean }) {
  const [day, setDay] = useState<FluidDay | null>(null);
  const [direction, setDirection] = useState<FluidDirection>('INTAKE');
  const [kind, setKind] = useState<FluidKind>('IV');
  const [amount, setAmount] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    api<FluidDay>('GET', `/api/v1/admissions/${admissionId}/fluids`).then(setDay).catch(() => setError('معرفناش نحمّل السوائل.'));
  }, [admissionId]);
  useEffect(load, [load]);

  const kinds = direction === 'INTAKE' ? INTAKE_KINDS : OUTPUT_KINDS;
  const ml = Number(toLatinDigits(amount.trim()));
  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!(ml >= 1 && ml <= 5000)) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/fluids`, { direction, kind, amountMl: ml });
      setAmount('');
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="cp-stack">
      {day && (
        <ul className="cp-counts" aria-label="ميزان السوائل">
          <li className="cp-count"><strong>{day.intakeMl}</strong> مل داخل</li>
          <li className="cp-count"><strong>{day.outputMl}</strong> مل خارج</li>
          <li className={'cp-count' + (day.balanceMl < 0 ? ' is-overdue' : ' is-free')}><strong dir="ltr">{day.balanceMl > 0 ? '+' : ''}{day.balanceMl}</strong> مل الميزان</li>
          <li className="cp-count cp-muted">يوم <bdi dir="ltr">{day.date}</bdi> من 8 الصبح لـ 8 الصبح</li>
        </ul>
      )}
      {canWrite && (
        <form onSubmit={submit} noValidate className="cp-stack cp-panel">
          <div className="cp-segmented" role="radiogroup" aria-label="داخل ولا خارج">
            {(['INTAKE', 'OUTPUT'] as FluidDirection[]).map((d) => (
              <button key={d} type="button" role="radio" aria-checked={direction === d} className={direction === d ? 'is-active' : ''}
                onClick={() => { setDirection(d); setKind(d === 'INTAKE' ? 'IV' : 'URINE'); }}>{d === 'INTAKE' ? 'داخل' : 'خارج'}</button>
            ))}
          </div>
          <div className="cp-row">
            <div className="cp-stack"><label htmlFor="fl-kind" className="cp-label">النوع</label>
              <select id="fl-kind" className="cp-input" value={kind} onChange={(e) => setKind(e.target.value as FluidKind)}>
                {kinds.map((k) => <option key={k} value={k}>{FLUID_KIND_AR[k]}</option>)}
              </select></div>
            <div className="cp-stack"><label htmlFor="fl-ml" className="cp-label">الكمية (مل)</label>
              <input id="fl-ml" className="cp-input" inputMode="numeric" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
          </div>
          {error && <p className="cp-alert" role="alert">{error}</p>}
          <button type="submit" className="cp-btn" disabled={busy || !(ml >= 1 && ml <= 5000)}>{busy ? 'جاري الحفظ…' : 'تسجيل'}</button>
        </form>
      )}
      <ul className="cp-list">
        {day?.entries.slice().reverse().map((e) => (
          <li key={e.id} className="cp-list-row">
            <span>{formatTime(e.measuredAt)} · {e.direction === 'INTAKE' ? 'داخل' : 'خارج'} · {FLUID_KIND_AR[e.kind]} · <strong>{e.amountMl} مل</strong></span>
            <span className="cp-muted">{e.recordedBy}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
