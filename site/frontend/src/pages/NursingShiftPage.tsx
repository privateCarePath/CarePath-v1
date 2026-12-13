import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, errorText } from '../api/client';
import { ROUTE_AR } from '../api/clinical';
import { DOSE_STATE_AR, SKIP_REASONS, type Dose, type Mar, type PatientMar, type Shift } from '../api/nursing';
import { useAuth } from '../auth/AuthContext';
import { WardPicker } from '../components/WardPicker';
import { can } from '../config/screens';
import { formatTime } from '../utils/time';

/** The nurse's medication round for one ward and one shift. */
export function NursingShiftPage() {
  const { me } = useAuth();
  const [ward, setWard] = useState<string | null>(null);
  const [pick, setPick] = useState<{ date: string; shift: Shift } | null>(null);
  const [mar, setMar] = useState<Mar | null>(null);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    if (!ward) return;
    setError('');
    const q = pick ? `?date=${pick.date}&shift=${pick.shift}` : '';
    api<Mar>('GET', `/api/v1/wards/${ward}/mar${q}`).then(setMar).catch(() => setError('معرفناش نحمّل جدول الأدوية.'));
  }, [ward, pick]);
  useEffect(load, [load]);

  if (!me) return null;
  const canGive = can(me.permissions, 'NURSING', 'EDIT');
  const canChart = can(me.permissions, 'NURSING_ENTRY', 'VIEW');
  const all = mar?.patients.flatMap((p) => p.doses) ?? [];
  const overdue = all.filter((d) => d.state === 'OVERDUE').length;
  const due = all.filter((d) => d.state === 'DUE').length;

  function shiftStep(delta: number) {
    const w = pick ?? (mar ? { date: mar.window.date, shift: mar.window.shift } : null);
    if (!w) return;
    const d = new Date(w.date + 'T12:00:00Z');
    let shift: Shift = w.shift;
    if (delta > 0) { if (shift === 'DAY') shift = 'NIGHT'; else { shift = 'DAY'; d.setUTCDate(d.getUTCDate() + 1); } }
    else { if (shift === 'NIGHT') shift = 'DAY'; else { shift = 'NIGHT'; d.setUTCDate(d.getUTCDate() - 1); } }
    setPick({ date: d.toISOString().slice(0, 10), shift });
  }

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">وردية التمريض</h1>
        <button type="button" className="cp-link" onClick={load}>تحديث</button>
      </div>
      <WardPicker value={ward} onChange={(id) => { setWard(id); setMar(null); }} />
      {mar && (
        <div className="cp-shiftbar">
          <button type="button" className="cp-link" onClick={() => shiftStep(-1)}>→ الوردية اللي فاتت</button>
          <strong>{mar.window.shift === 'DAY' ? 'وردية النهار' : 'وردية الليل'} · <bdi dir="ltr">{mar.window.date}</bdi> · {formatTime(mar.window.from)} – {formatTime(mar.window.to)}</strong>
          <button type="button" className="cp-link" onClick={() => shiftStep(1)}>الوردية الجاية ←</button>
          {pick && <button type="button" className="cp-link" onClick={() => setPick(null)}>الوردية الحالية</button>}
        </div>
      )}
      {mar && (overdue > 0 || due > 0) && (
        <ul className="cp-counts" aria-label="ملخص">
          {overdue > 0 && <li className="cp-count is-overdue"><strong>{overdue}</strong> جرعة متأخرة</li>}
          {due > 0 && <li className="cp-count is-free"><strong>{due}</strong> ميعادها دلوقتي</li>}
        </ul>
      )}
      <div aria-live="polite">{error && <p className="cp-alert" role="alert">{error}</p>}</div>
      {mar?.patients.length === 0 && <p className="cp-muted">مفيش مرضى في القسم ده.</p>}
      {mar?.patients.map((p) => (
        <PatientRound key={p.admissionId} patient={p} canGive={canGive} canChart={canChart} myName={me.fullName} onChange={load} onError={setError} />
      ))}
    </section>
  );
}

function PatientRound({ patient, canGive, canChart, myName, onChange, onError }: {
  patient: PatientMar; canGive: boolean; canChart: boolean; myName: string; onChange: () => void; onError: (m: string) => void;
}) {
  const [skipping, setSkipping] = useState<string | null>(null);

  async function record(d: Dose, status: 'GIVEN' | 'SKIPPED', reason?: string) {
    try {
      await api('POST', `/api/v1/prescriptions/${d.prescriptionId}/doses`, { scheduledAt: d.scheduledAt, status, reason: reason ?? null });
      setSkipping(null);
      onChange();
    } catch (err) {
      onError(errorText(err, 'معرفناش نسجّل الجرعة.'));
    }
  }

  async function prn(prescriptionId: string) {
    try {
      await api('POST', `/api/v1/prescriptions/${prescriptionId}/doses`, { status: 'GIVEN' });
      onChange();
    } catch (err) {
      onError(errorText(err, 'معرفناش نسجّل الجرعة.'));
    }
  }

  async function undo(d: Dose) {
    const reason = window.prompt('ليه بتلغي التسجيل ده؟');
    if (!reason || reason.trim().length < 3) return;
    try {
      await api('POST', `/api/v1/doses/${d.recordId}/void`, { reason: reason.trim() });
      onChange();
    } catch (err) {
      onError(errorText(err, 'معرفناش نلغي التسجيل.'));
    }
  }

  const key = (d: Dose) => d.prescriptionId + d.scheduledAt;
  return (
    <section className="cp-ward" aria-label={patient.patientName}>
      <div className="cp-order-head">
        <h2 className="cp-h2">سرير <bdi dir="ltr">{patient.bedCode}</bdi> · {patient.patientName}</h2>
        {canChart && <Link className="cp-btn cp-btn-secondary" to={`/nursing/entry?admission=${patient.admissionId}`}>علامات حيوية وسوائل</Link>}
      </div>
      {patient.doses.length === 0 && patient.prn.length === 0 && <p className="cp-muted">مفيش أدوية في الوردية دي.</p>}
      <ul className="cp-list">
        {patient.doses.map((d) => (
          <li key={key(d)} className={'cp-dose is-' + d.state.toLowerCase()}>
            <span className="cp-dose-time">{formatTime(d.scheduledAt)}</span>
            <span className="cp-stack-tight cp-grow">
              <strong dir="auto">{d.drugName} <bdi>{d.dose}</bdi></strong>
              <span className="cp-muted">{ROUTE_AR[d.route]}{d.instructions ? ' · ' + d.instructions : ''}</span>
              {d.recordedBy && <span className="cp-muted">{d.recordedBy} · {formatTime(d.recordedAt)}{d.reason ? ' · ' + d.reason : ''}</span>}
              {d.onWard !== null && !d.recordId && <WardUnits n={d.onWard} />}
            </span>
            <span className="cp-order-tags">
              <span className={'cp-tag is-' + d.state.toLowerCase()}>{DOSE_STATE_AR[d.state]}</span>
              {canGive && (d.state === 'DUE' || d.state === 'OVERDUE') && skipping !== key(d) && (
                <>
                  <button type="button" className="cp-btn" onClick={() => void record(d, 'GIVEN')}>اتدّت</button>
                  <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setSkipping(key(d))}>متدّتش</button>
                </>
              )}
              {canGive && d.recordId && d.recordedBy === myName && (
                <button type="button" className="cp-link" onClick={() => void undo(d)}>تراجع</button>
              )}
            </span>
            {skipping === key(d) && <SkipReason onPick={(r) => void record(d, 'SKIPPED', r)} onCancel={() => setSkipping(null)} />}
          </li>
        ))}
      </ul>
      {patient.prn.length > 0 && (
        <>
          <h3 className="cp-h3">عند اللزوم</h3>
          <ul className="cp-list">
            {patient.prn.map((p) => (
              <li key={p.prescriptionId} className="cp-list-row">
                <span className="cp-stack-tight">
                  <strong dir="auto">{p.drugName} <bdi>{p.dose}</bdi></strong>
                  <span className="cp-muted">{ROUTE_AR[p.route]}{p.instructions ? ' · ' + p.instructions : ''}
                    {p.givenThisShift.length ? ` · اتدّت ${p.givenThisShift.length} مرة: ${p.givenThisShift.map(formatTime).join('، ')}` : ''}</span>
                  {p.onWard !== null && <WardUnits n={p.onWard} />}
                </span>
                {canGive && <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void prn(p.prescriptionId)}>إدّي جرعة دلوقتي</button>}
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  );
}

function SkipReason({ onPick, onCancel }: { onPick: (reason: string) => void; onCancel: () => void }) {
  const [other, setOther] = useState('');
  return (
    <div className="cp-skip" role="group" aria-label="سبب إن الجرعة متدّتش">
      <span className="cp-label">ليه متدّتش؟</span>
      <div className="cp-actions">
        {SKIP_REASONS.map((r) => <button key={r} type="button" className="cp-btn cp-btn-secondary" onClick={() => onPick(r)}>{r}</button>)}
      </div>
      <div className="cp-actions">
        <label htmlFor="skip-other" className="cp-sr">سبب تاني</label>
        <input id="skip-other" className="cp-input cp-grow" placeholder="سبب تاني…" value={other} onChange={(e) => setOther(e.target.value)} maxLength={300} />
        <button type="button" className="cp-btn" disabled={other.trim().length < 3} onClick={() => onPick(other.trim())}>تسجيل</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </div>
  );
}

/** Units of this medicine on the ward from the pharmacy; none left is a reminder to request more, not a block. */
function WardUnits({ n }: { n: number }) {
  return n > 0 ? <span className="cp-muted">في القسم: <bdi dir="ltr">{n}</bdi></span>
    : <span className="cp-ward-empty">مفيش رصيد في القسم · اطلب من الصيدلية</span>;
}
