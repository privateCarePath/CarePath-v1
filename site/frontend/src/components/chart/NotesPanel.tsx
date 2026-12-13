import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../../api/client';
import type { RoundNote } from '../../api/clinical';
import { formatDateTime } from '../../utils/format';

export function NotesPanel({ admissionId, canWrite }: { admissionId: string; canWrite: boolean }) {
  const [notes, setNotes] = useState<RoundNote[] | null>(null);
  const [note, setNote] = useState('');
  const [plan, setPlan] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    api<RoundNote[]>('GET', `/api/v1/admissions/${admissionId}/rounds`).then(setNotes).catch(() => setError('معرفناش نحمّل الملاحظات.'));
  }, [admissionId]);
  useEffect(load, [load]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!note.trim()) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/rounds`, { note: note.trim(), plan: plan.trim() || null });
      setNote(''); setPlan('');
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ الملاحظة. جرّب تاني.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="cp-stack">
      {canWrite && (
        <form onSubmit={submit} noValidate className="cp-stack cp-panel">
          <label htmlFor="rn-note" className="cp-label">ملاحظة المرور</label>
          <textarea id="rn-note" className="cp-input cp-textarea" rows={4} maxLength={4000} value={note} onChange={(e) => setNote(e.target.value)}
            placeholder="حالة المريض النهارده، الشكوى، الفحص…" />
          <label htmlFor="rn-plan" className="cp-label">الخطة (اختياري)</label>
          <textarea id="rn-plan" className="cp-input cp-textarea" rows={2} maxLength={2000} value={plan} onChange={(e) => setPlan(e.target.value)} />
          <button type="submit" className="cp-btn" disabled={busy || !note.trim()}>{busy ? 'جاري الحفظ…' : 'حفظ الملاحظة'}</button>
          <p className="cp-muted">الملاحظة بعد الحفظ متتعدلش. لو فيه تصحيح اكتب ملاحظة جديدة.</p>
        </form>
      )}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {notes?.length === 0 && <p className="cp-muted">مفيش ملاحظات مرور لسه.</p>}
      <ol className="cp-timeline">
        {notes?.map((n) => (
          <li key={n.id} className="cp-timeline-item">
            <span className="cp-muted">{formatDateTime(n.createdAt)} · {n.author}</span>
            <p className="cp-pre">{n.note}</p>
            {n.plan && <p className="cp-pre"><strong>الخطة: </strong>{n.plan}</p>}
          </li>
        ))}
      </ol>
    </div>
  );
}
