import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../../api/client';
import type { NursingNote } from '../../api/nursing';
import { formatDateTime } from '../../utils/format';

export function NursingNotesPanel({ admissionId, canWrite }: { admissionId: string; canWrite: boolean }) {
  const [notes, setNotes] = useState<NursingNote[] | null>(null);
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    api<NursingNote[]>('GET', `/api/v1/admissions/${admissionId}/nursing-notes`).then(setNotes).catch(() => setError('معرفناش نحمّل الملاحظات.'));
  }, [admissionId]);
  useEffect(load, [load]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!note.trim()) return;
    setBusy(true);
    try {
      await api('POST', `/api/v1/admissions/${admissionId}/nursing-notes`, { note: note.trim() });
      setNote('');
      load();
    } catch (err) {
      setError(errorText(err, 'معرفناش نحفظ.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="cp-stack">
      {canWrite && (
        <form onSubmit={submit} noValidate className="cp-stack cp-panel">
          <label htmlFor="nn" className="cp-label">ملاحظة الوردية</label>
          <textarea id="nn" className="cp-input cp-textarea" rows={3} maxLength={4000} value={note} onChange={(e) => setNote(e.target.value)} />
          <button type="submit" className="cp-btn" disabled={busy || !note.trim()}>{busy ? 'جاري الحفظ…' : 'حفظ'}</button>
        </form>
      )}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      {notes?.length === 0 && <p className="cp-muted">مفيش ملاحظات تمريض لسه.</p>}
      <ol className="cp-timeline">
        {notes?.map((n) => (
          <li key={n.id} className="cp-timeline-item">
            <span className="cp-muted">{formatDateTime(n.createdAt)} · {n.author}</span>
            <p className="cp-pre">{n.note}</p>
          </li>
        ))}
      </ol>
    </div>
  );
}
