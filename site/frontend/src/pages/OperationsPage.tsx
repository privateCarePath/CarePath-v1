import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../api/client';
import { DURATIONS, SURGERY_STATUS_AR, dm, hm, type Procedure, type Room, type Surgery, type SurgeryDetail } from '../api/operations';
import type { Admission, Page } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { can } from '../config/screens';
import { formatDateTime, newRequestKey } from '../utils/format';
import { todayCairo } from '../utils/time';

const TAG: Record<string, string> = { SCHEDULED: 'cp-tag', IN_PROGRESS: 'cp-tag is-running', DONE: 'cp-tag is-new', POSTPONED: 'cp-tag is-urgent' };

function shiftDay(day: string, by: number) {
  const d = new Date(day + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + by);
  return d.toISOString().slice(0, 10);
}

export function OperationsPage() {
  const { me } = useAuth();
  const [day, setDay] = useState(todayCairo());
  const [list, setList] = useState<Surgery[] | null>(null);
  const [postponed, setPostponed] = useState<Surgery[]>([]);
  const [booking, setBooking] = useState(false);
  const [selected, setSelected] = useState<string | null>(null);
  const [postponing, setPostponing] = useState<Surgery | null>(null);
  const [error, setError] = useState('');
  const load = useCallback(() => {
    api<Surgery[]>('GET', '/api/v1/operations?date=' + day).then(setList).catch(() => setError('معرفناش نحمّل الجدول.'));
    api<Surgery[]>('GET', '/api/v1/operations/postponed').then(setPostponed).catch(() => setPostponed([]));
  }, [day]);
  useEffect(load, [load]);
  if (!me) return null;
  const canEdit = can(me.permissions, 'OPERATIONS', 'EDIT');
  const canSign = can(me.permissions, 'OPERATIONS', 'APPROVE');

  async function act(s: Surgery, action: 'start' | 'finish') {
    setError('');
    try {
      await api('POST', `/api/v1/operations/${s.id}/${action}`);
      load();
      if (action === 'finish') setSelected(s.id);
    } catch (err) {
      setError(errorText(err, 'معرفناش نسجّل ده.'));
    }
  }

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <div>
          <h1 className="cp-h1">العمليات</h1>
          <p className="cp-muted">جدول غرف العمليات، الحجز، التأجيل، وتقرير العملية</p>
        </div>
        {canEdit && !booking && <button type="button" className="cp-btn" onClick={() => { setBooking(true); setSelected(null); }}>+ حجز عملية</button>}
      </div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {booking && <BookingForm day={day} onCancel={() => setBooking(false)} onDone={(s) => { setBooking(false); setDay(s.startsAt.slice(0, 10) === day ? day : day); load(); }} />}

      <div className="cp-actions">
        <button type="button" className="cp-link" onClick={() => setDay(shiftDay(day, -1))} aria-label="اليوم اللي قبله">→</button>
        <label htmlFor="op-day" className="cp-sr">اليوم</label>
        <input id="op-day" type="date" className="cp-input cp-select-inline" value={day} onChange={(e) => setDay(e.target.value || todayCairo())} />
        <button type="button" className="cp-link" onClick={() => setDay(shiftDay(day, 1))} aria-label="اليوم اللي بعده">←</button>
        {day !== todayCairo() && <button type="button" className="cp-link" onClick={() => setDay(todayCairo())}>النهارده</button>}
      </div>

      <section aria-label="جدول اليوم" className="cp-stack">
        <h2 className="cp-h2">{day === todayCairo() ? 'جدول النهارده' : 'جدول ' + day.split('-').reverse().join('/')}</h2>
        {list?.length === 0 && <p className="cp-muted">مفيش عمليات في اليوم ده.</p>}
        {!!list?.length && (
          <div className="cp-scroll-x">
            <table className="cp-table">
              <thead><tr><th scope="col">الوقت</th><th scope="col">الغرفة</th><th scope="col">المريض</th><th scope="col">العملية</th><th scope="col">الجراح</th>
                <th scope="col">التخدير</th><th scope="col">الحالة</th><th scope="col"><span className="cp-sr">إجراء</span></th></tr></thead>
              <tbody>
                {list.map((s) => (
                  <tr key={s.id} className={selected === s.id ? 'is-selected' : ''}>
                    <td><bdi dir="ltr">{hm(s.startsAt)} – {hm(s.endsAt)}</bdi></td>
                    <td>{s.room?.name}</td>
                    <td>{s.patientName}<br /><span className="cp-muted">سرير <bdi dir="ltr">{s.bedCode}</bdi></span></td>
                    <td>{s.procedure?.nameAr}</td>
                    <td>{s.surgeon}</td>
                    <td>{s.anesthetist ?? '—'}</td>
                    <td><span className="cp-tags"><span className={TAG[s.status]}>{SURGERY_STATUS_AR[s.status]}</span>
                      {s.status === 'SCHEDULED' && !(s.surgeryConsent && s.anesthesiaConsent) && <span className="cp-tag is-critical">ناقص إقرار</span>}</span></td>
                    <td><div className="cp-actions cp-actions-tight">
                      {canEdit && s.status === 'SCHEDULED' && <button type="button" className="cp-btn cp-btn-secondary" onClick={() => void act(s, 'start')}
                        disabled={!(s.surgeryConsent && s.anesthesiaConsent)} title={s.surgeryConsent && s.anesthesiaConsent ? '' : 'لازم الإقرارين الأول'}>ابدأ</button>}
                      {canEdit && s.status === 'SCHEDULED' && <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setPostponing(s)}>تأجيل</button>}
                      {canEdit && s.status === 'IN_PROGRESS' && <button type="button" className="cp-btn" onClick={() => void act(s, 'finish')}>خلصت</button>}
                      <button type="button" className="cp-link" onClick={() => setSelected(selected === s.id ? null : s.id)}>
                        {s.status === 'SCHEDULED' ? 'التفاصيل' : 'التقرير'}</button>
                    </div></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {postponing && <PostponeForm s={postponing} onCancel={() => setPostponing(null)} onDone={() => { setPostponing(null); load(); }} />}
      {selected && <SurgeryPanel id={selected} canEdit={canEdit} canSign={canSign} onChange={load} />}

      <section aria-label="العمليات المؤجلة" className="cp-stack">
        <h2 className="cp-h2">العمليات المؤجلة</h2>
        {postponed.length === 0 ? <p className="cp-muted">مفيش عمليات اتأجلت آخر 30 يوم.</p> : (
          <div className="cp-scroll-x">
            <table className="cp-table">
              <thead><tr><th scope="col">المريض</th><th scope="col">العملية</th><th scope="col">الموعد الأصلي</th><th scope="col">السبب</th><th scope="col">بواسطة</th><th scope="col">الموعد الجديد</th></tr></thead>
              <tbody>
                {postponed.map((s) => (
                  <tr key={s.id}>
                    <td>{s.patientName}</td><td>{s.procedure?.nameAr}</td><td><bdi dir="ltr">{dm(s.startsAt)} {hm(s.startsAt)}</bdi></td>
                    <td>{s.postponeReason}</td><td>{s.postponedBy}</td>
                    <td>{s.rescheduledTo ? <bdi dir="ltr">{dm(s.rescheduledTo)} {hm(s.rescheduledTo)}</bdi> : <span className="cp-muted">لسه</span>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </section>
  );
}

export function BookingForm({ day, onDone, onCancel }: { day: string; onDone: (s: Surgery) => void; onCancel: () => void }) {
  const [patients, setPatients] = useState<Admission[]>([]);
  const [procedures, setProcedures] = useState<Procedure[]>([]);
  const [rooms, setRooms] = useState<Room[]>([]);
  const [admissionId, setAdmissionId] = useState('');
  const [procedureId, setProcedureId] = useState('');
  const [surgeon, setSurgeon] = useState('');
  const [anesthetist, setAnesthetist] = useState('');
  const [roomId, setRoomId] = useState('');
  const [startsAt, setStartsAt] = useState(day + 'T09:00');
  const [minutes, setMinutes] = useState(60);
  const [surgeryConsent, setSurgeryConsent] = useState(false);
  const [anesthesiaConsent, setAnesthesiaConsent] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [key] = useState(newRequestKey);

  useEffect(() => {
    api<Page<Admission>>('GET', '/api/v1/admissions?size=200').then((p) => setPatients(p.items)).catch(() => setPatients([]));
    api<Procedure[]>('GET', '/api/v1/operations/procedures').then(setProcedures).catch(() => setProcedures([]));
    api<Room[]>('GET', '/api/v1/operations/rooms').then((r) => { setRooms(r); if (r.length) setRoomId(r[0].id); }).catch(() => setRooms([]));
  }, []);

  const ready = admissionId && procedureId && surgeon.trim() && roomId && startsAt;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setBusy(true);
    setError('');
    try {
      const s = await api<Surgery>('POST', '/api/v1/operations', {
        admissionId, procedureId, roomId, surgeon: surgeon.trim(), anesthetist: anesthetist.trim() || null, startsAt, minutes, surgeryConsent, anesthesiaConsent,
      }, { headers: { 'Idempotency-Key': key } });
      onDone(s);
    } catch (err) {
      setError(errorText(err, 'معرفناش نحجز العملية.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel" aria-label="حجز عملية">
      <h2 className="cp-h2">حجز عملية</h2>
      <div className="cp-grid-fields">
        <div className="cp-stack"><label htmlFor="bk-patient" className="cp-label">المريض *</label>
          <select id="bk-patient" className="cp-input" value={admissionId} onChange={(e) => setAdmissionId(e.target.value)}>
            <option value="" disabled>اختار المريض</option>
            {patients.map((a) => <option key={a.id} value={a.id}>{a.patient?.fullName} · سرير {a.bed?.code}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="bk-proc" className="cp-label">العملية *</label>
          <select id="bk-proc" className="cp-input" value={procedureId} onChange={(e) => {
            setProcedureId(e.target.value);
            const p = procedures.find((x) => x.id === e.target.value);
            if (p) setMinutes(p.defaultMinutes);
          }}>
            <option value="" disabled>اختار العملية</option>
            {procedures.map((p) => <option key={p.id} value={p.id}>{p.nameAr}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="bk-surgeon" className="cp-label">الجراح *</label>
          <input id="bk-surgeon" className="cp-input" value={surgeon} onChange={(e) => setSurgeon(e.target.value)} maxLength={120} placeholder="د. …" /></div>
        <div className="cp-stack"><label htmlFor="bk-anes" className="cp-label">طبيب التخدير</label>
          <input id="bk-anes" className="cp-input" value={anesthetist} onChange={(e) => setAnesthetist(e.target.value)} maxLength={120} placeholder="د. …" /></div>
        <div className="cp-stack"><label htmlFor="bk-room" className="cp-label">غرفة العمليات *</label>
          <select id="bk-room" className="cp-input" value={roomId} onChange={(e) => setRoomId(e.target.value)}>
            {rooms.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
          </select></div>
        <div className="cp-stack"><label htmlFor="bk-when" className="cp-label">التاريخ والوقت *</label>
          <input id="bk-when" className="cp-input" type="datetime-local" step={900} value={startsAt} onChange={(e) => setStartsAt(e.target.value)} /></div>
        <div className="cp-stack"><label htmlFor="bk-dur" className="cp-label">المدة المتوقعة</label>
          <select id="bk-dur" className="cp-input" value={minutes} onChange={(e) => setMinutes(Number(e.target.value))}>
            {(DURATIONS.some(([m]) => m === minutes) ? DURATIONS : [...DURATIONS, [minutes, minutes + ' دقيقة'] as [number, string]])
              .map(([m, l]) => <option key={m} value={m}>{l}</option>)}
          </select></div>
      </div>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <fieldset className="cp-fieldset">
        <legend className="cp-label">قبل العملية</legend>
        <label className="cp-choice"><input type="checkbox" checked={surgeryConsent} onChange={(e) => setSurgeryConsent(e.target.checked)} /> إقرار موافقة العملية مرفوع</label>
        <label className="cp-choice"><input type="checkbox" checked={anesthesiaConsent} onChange={(e) => setAnesthesiaConsent(e.target.checked)} /> إقرار موافقة التخدير مرفوع</label>
        <p className="cp-muted">العملية متبدأش من غير الإقرارين. ممكن تكملهم بعدين من التفاصيل.</p>
      </fieldset>
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || !ready}>{busy ? 'جاري الحجز…' : 'حجز العملية'}</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}

function PostponeForm({ s, onDone, onCancel }: { s: Surgery; onDone: () => void; onCancel: () => void }) {
  const [reason, setReason] = useState('');
  const [when, setWhen] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!reason.trim()) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/operations/${s.id}/postpone`, { reason: reason.trim(), newStartsAt: when || null });
      onDone();
    } catch (err) {
      setError(errorText(err, 'معرفناش نأجل العملية.'));
    } finally {
      setBusy(false);
    }
  }
  return (
    <form onSubmit={submit} noValidate className="cp-stack cp-panel" aria-label="تأجيل عملية">
      <h2 className="cp-h2">تأجيل: {s.procedure?.nameAr} · {s.patientName}</h2>
      <label htmlFor="pp-reason" className="cp-label">السبب *</label>
      <input id="pp-reason" className="cp-input" value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} placeholder="مثلاً المريض عنده حرارة" />
      <label htmlFor="pp-when" className="cp-label">الموعد الجديد (اختياري)</label>
      <input id="pp-when" className="cp-input" type="datetime-local" step={900} value={when} onChange={(e) => setWhen(e.target.value)} />
      <p className="cp-muted">لو سبت الموعد فاضي، العملية بتفضل في قايمة المؤجلة لحد ما تتحجز تاني.</p>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="submit" className="cp-btn" disabled={busy || !reason.trim()}>تأجيل</button>
        <button type="button" className="cp-link" onClick={onCancel}>رجوع</button>
      </div>
    </form>
  );
}

function SurgeryPanel({ id, canEdit, canSign, onChange }: { id: string; canEdit: boolean; canSign: boolean; onChange: () => void }) {
  const [d, setD] = useState<SurgeryDetail | null>(null);
  const [error, setError] = useState('');
  const [correcting, setCorrecting] = useState(false);
  const load = useCallback(() => {
    api<SurgeryDetail>('GET', '/api/v1/operations/' + id).then(setD).catch(() => setError('معرفناش نحمّل العملية.'));
  }, [id]);
  useEffect(load, [load]);
  if (!d) return error ? <p className="cp-alert" role="alert">{error}</p> : <p role="status">جاري التحميل…</p>;
  const s = d.surgery;

  async function consents(surgery: boolean, anesthesia: boolean) {
    try {
      await api('POST', `/api/v1/operations/${s.id}/consents`, { surgeryConsent: surgery, anesthesiaConsent: anesthesia });
      load();
      onChange();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ الإقرار.'));
    }
  }

  return (
    <section className="cp-panel cp-stack" aria-label="تفاصيل العملية">
      <h2 className="cp-h2">{s.procedure?.nameAr} · {s.patientName}</h2>
      <p className="cp-muted">{s.room?.name} · <bdi dir="ltr">{dm(s.startsAt)} {hm(s.startsAt)} – {hm(s.endsAt)}</bdi> · {s.surgeon}{s.anesthetist ? ' · تخدير ' + s.anesthetist : ''} · حجزها {s.bookedBy}</p>
      {s.status === 'SCHEDULED' && (
        <fieldset className="cp-fieldset">
          <legend className="cp-label">قبل العملية</legend>
          <label className="cp-choice"><input type="checkbox" checked={s.surgeryConsent} disabled={!canEdit} onChange={(e) => void consents(e.target.checked, s.anesthesiaConsent)} /> إقرار موافقة العملية مرفوع</label>
          <label className="cp-choice"><input type="checkbox" checked={s.anesthesiaConsent} disabled={!canEdit} onChange={(e) => void consents(s.surgeryConsent, e.target.checked)} /> إقرار موافقة التخدير مرفوع</label>
        </fieldset>
      )}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {(s.status === 'IN_PROGRESS' || s.status === 'DONE') && canSign && d.reports.length === 0 && <ReportForm id={s.id} last={null} onSaved={(x) => { setD(x); onChange(); }} />}
      {d.reports.length > 0 && (
        <div className="cp-stack">
          <h3 className="cp-h3">تقرير العملية</h3>
          {d.reports.map((r, i) => (
            <article key={r.id} className={i === 0 ? 'cp-report' : 'cp-report is-old'}>
              <p className="cp-muted">نسخة {r.versionNo} · وقّعها {r.signedBy} · {formatDateTime(r.signedAt)}{i > 0 ? ' · نسخة قديمة' : ''}</p>
              <p><strong>قبل العملية:</strong> {r.preDiagnosis} · <strong>بعد العملية:</strong> {r.postDiagnosis}</p>
              <p className="cp-pre">{r.steps}</p>
              {r.complications && <p><strong>مضاعفات:</strong> {r.complications}</p>}
            </article>
          ))}
        </div>
      )}
      {canSign && d.reports.length > 0 && (correcting
        ? <ReportForm id={s.id} last={d.reports[0]} onSaved={(x) => { setD(x); setCorrecting(false); onChange(); }} />
        : <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setCorrecting(true)}>تصحيح التقرير</button>)}
      {s.status === 'SCHEDULED' && d.reports.length === 0 && <p className="cp-muted">التقرير بيتكتب بعد ما العملية تبدأ.</p>}
    </section>
  );
}

function ReportForm({ id, last, onSaved }: { id: string; last: SurgeryDetail['reports'][number] | null; onSaved: (d: SurgeryDetail) => void }) {
  const [pre, setPre] = useState(last?.preDiagnosis ?? '');
  const [post, setPost] = useState(last?.postDiagnosis ?? '');
  const [steps, setSteps] = useState(last?.steps ?? '');
  const [comp, setComp] = useState(last?.complications ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const ready = pre.trim() && post.trim() && steps.trim();
  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setBusy(true);
    setError('');
    try {
      onSaved(await api<SurgeryDetail>('POST', `/api/v1/operations/${id}/reports`, {
        preDiagnosis: pre.trim(), postDiagnosis: post.trim(), steps: steps.trim(), complications: comp.trim() || null,
      }));
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ التقرير.'));
    } finally {
      setBusy(false);
    }
  }
  return (
    <form onSubmit={submit} noValidate className="cp-stack" aria-label="تقرير العملية">
      <h3 className="cp-h3">{last ? 'تصحيح التقرير (نسخة جديدة)' : 'تقرير العملية'}</h3>
      <div className="cp-row">
        <div className="cp-stack"><label htmlFor="rp-pre" className="cp-label">التشخيص قبل العملية *</label>
          <input id="rp-pre" className="cp-input" value={pre} onChange={(e) => setPre(e.target.value)} maxLength={300} /></div>
        <div className="cp-stack"><label htmlFor="rp-post" className="cp-label">التشخيص بعد العملية *</label>
          <input id="rp-post" className="cp-input" value={post} onChange={(e) => setPost(e.target.value)} maxLength={300} /></div>
      </div>
      <label htmlFor="rp-steps" className="cp-label">خطوات العملية *</label>
      <textarea id="rp-steps" className="cp-input cp-textarea" rows={4} value={steps} onChange={(e) => setSteps(e.target.value)} maxLength={5000} />
      <label htmlFor="rp-comp" className="cp-label">مضاعفات</label>
      <textarea id="rp-comp" className="cp-input cp-textarea" rows={2} value={comp} onChange={(e) => setComp(e.target.value)} maxLength={2000} />
      <p className="cp-info">التقرير بيتوقّع باسمك ومينفعش يتعدّل بعد الحفظ. أي تصحيح بيعمل نسخة جديدة والقديمة بتفضل محفوظة.</p>
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <button type="submit" className="cp-btn" disabled={busy || !ready}>{busy ? 'جاري الحفظ…' : 'حفظ وتوقيع'}</button>
    </form>
  );
}
