import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, errorText } from '../api/client';
import type { AdmissionRequest, Page, Patient } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { PatientPicker, PatientSummary } from '../components/PatientPicker';
import { can } from '../config/screens';
import { formatDateTime } from '../utils/format';
import { t } from '../i18n/messages';

/** Clinic side of the handoff: ask reception to admit a patient. */
export function AdmissionRequestPage() {
  const { me } = useAuth();
  const [patient, setPatient] = useState<Patient | null>(null);
  const [reason, setReason] = useState('');
  const [doctor, setDoctor] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [sent, setSent] = useState('');
  const [pending, setPending] = useState<AdmissionRequest[]>([]);

  const load = useCallback(() => {
    api<Page<AdmissionRequest>>('GET', '/api/v1/admission-requests').then((p) => setPending(p.items)).catch(() => setPending([]));
  }, []);
  useEffect(load, [load]);

  if (!me) return null;
  const canEdit = can(me.permissions, 'ADMISSION_REQUEST', 'EDIT');

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!patient || reason.trim().length < 3) return;
    setBusy(true);
    setError('');
    try {
      await api('POST', '/api/v1/admission-requests', { patientId: patient.id, reason: reason.trim(), requestingDoctor: doctor.trim() || null });
      setSent(t('request.sent', { name: patient.fullName }));
      setPatient(null); setReason(''); setDoctor('');
      load();
    } catch (err) {
      setError(errorText(err, t('common.saveError')));
    } finally {
      setBusy(false);
    }
  }

  async function cancel(id: string) {
    try {
      await api('POST', `/api/v1/admission-requests/${id}/cancel`);
      load();
    } catch (err) {
      setError(errorText(err, t('common.saveError')));
    }
  }

  return (
    <section className="cp-page">
      <h1 className="cp-h1">{t('request.title')}</h1>
      <p className="cp-muted">{t('request.sub')}</p>
      <div aria-live="polite">{sent && <p className="cp-success" role="status">{sent}</p>}</div>
      {canEdit && (
        <form onSubmit={submit} noValidate className="cp-stack cp-step">
          {patient ? (
            <div className="cp-chosen">
              <PatientSummary patient={patient} />
              <button type="button" className="cp-link" onClick={() => setPatient(null)}>{t('common.change')}</button>
            </div>
          ) : (
            <PatientPicker onPick={(p) => { setPatient(p); setSent(''); }} canCreate />
          )}
          <label htmlFor="r-reason" className="cp-label">{t('request.reason')}</label>
          <textarea id="r-reason" className="cp-input cp-textarea" rows={3} maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} />
          <label htmlFor="r-doctor" className="cp-label">{t('request.doctor')}</label>
          <input id="r-doctor" className="cp-input" maxLength={200} value={doctor} onChange={(e) => setDoctor(e.target.value)} />
          {error && <p className="cp-alert" role="alert">{error}</p>}
          <button type="submit" className="cp-btn cp-btn-block" disabled={busy || !patient || reason.trim().length < 3}>
            {busy ? t('common.saving') : t('request.send')}
          </button>
        </form>
      )}
      <h2 className="cp-h2">{t('request.pending')} ({pending.length})</h2>
      {pending.length === 0 ? <p className="cp-muted">{t('request.none')}</p> : (
        <ul className="cp-list">
          {pending.map((r) => (
            <li key={r.id} className="cp-list-row">
              <span className="cp-stack-tight">
                <strong>{r.patient?.fullName}</strong>
                <span className="cp-muted">{r.reason} · {formatDateTime(r.createdAt)}</span>
              </span>
              {canEdit && <button type="button" className="cp-link" onClick={() => void cancel(r.id)}>{t('request.cancel')}</button>}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
