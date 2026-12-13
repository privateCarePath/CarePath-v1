import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api, ApiError, errorText } from '../api/client';
import type { Admission, AdmissionRequest, Page, Patient, PayerType } from '../api/types';
import type { Contract } from '../api/pricing';
import { useAuth } from '../auth/AuthContext';
import { FreeBedPicker } from '../components/FreeBedPicker';
import { InpatientList } from '../components/InpatientList';
import { PatientPicker, PatientSummary } from '../components/PatientPicker';
import { can, departmentName, type Department } from '../config/screens';
import { formatDateTime, newRequestKey } from '../utils/format';
import { t } from '../i18n/messages';

export function AdmitPage() {
  const { me } = useAuth();
  const [params] = useSearchParams();
  if (!me) return null;
  if (!can(me.permissions, 'ADT', 'EDIT')) {
    return (
      <section className="cp-page">
        <h1 className="cp-h1">{t('inpatients.title')}</h1>
        <InpatientList />
      </section>
    );
  }
  return <AdmitWizard initialBed={params.get('bed')} />;
}

function AdmitWizard({ initialBed }: { initialBed: string | null }) {
  const [requests, setRequests] = useState<AdmissionRequest[]>([]);
  const [patient, setPatient] = useState<Patient | null>(null);
  const [requestId, setRequestId] = useState<string | null>(null);
  const [bed, setBed] = useState<{ id: string; label: string } | null>(initialBed ? { id: initialBed, label: '' } : null);
  const [bedReload, setBedReload] = useState(0);
  const [doctor, setDoctor] = useState('');
  const [reason, setReason] = useState('');
  const [payer, setPayer] = useState<PayerType>('CASH');
  const [contract, setContract] = useState('');
  const [contracts, setContracts] = useState<Contract[]>([]);
  useEffect(() => {
    api<Contract[]>('GET', '/api/v1/contracts').then((c) => setContracts(c.filter((x) => x.usableToday))).catch(() => setContracts([]));
  }, []);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState<Admission | null>(null);
  const key = useRef(newRequestKey());

  const loadRequests = useCallback(() => {
    api<Page<AdmissionRequest>>('GET', '/api/v1/admission-requests').then((p) => setRequests(p.items)).catch(() => setRequests([]));
  }, []);
  useEffect(loadRequests, [loadRequests]);

  function startFromRequest(r: AdmissionRequest) {
    if (!r.patient) return;
    setPatient(r.patient);
    setRequestId(r.id);
    setReason(r.reason);
    setDoctor(r.requestingDoctor ?? '');
  }

  function reset() {
    setPatient(null); setRequestId(null); setBed(null); setDoctor(''); setReason(''); setPayer('CASH'); setContract('');
    setDone(null); setError(''); setBedReload((n) => n + 1);
    key.current = newRequestKey();
    loadRequests();
  }

  const ready = !!patient && !!bed && doctor.trim() !== '' && reason.trim() !== '' && (payer === 'CASH' || contract.trim() !== '');

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!ready) return;
    setBusy(true);
    setError('');
    try {
      const admission = await api<Admission>('POST', '/api/v1/admissions', {
        patientId: patient!.id, bedId: bed!.id, attendingDoctor: doctor.trim(), reason: reason.trim(), payerType: payer,
        contractId: payer === 'CONTRACT' ? contract : null, requestId,
      }, { headers: { 'Idempotency-Key': key.current } });
      setDone(admission);
    } catch (err) {
      setError(errorText(err, t('common.saveError')));
      if (err instanceof ApiError && err.code === 'BED_NOT_FREE') {
        setBed(null);
        setBedReload((n) => n + 1);
      }
      // A new attempt after a refusal is a new request; a dropped connection keeps the same key so a retry is safe.
      if (err instanceof ApiError) key.current = newRequestKey();
    } finally {
      setBusy(false);
    }
  }

  if (done) {
    return (
      <section className="cp-page">
        <div className="cp-success" role="status">
          <h1 className="cp-h1">{t('admit.done')}</h1>
          <p><strong>{done.patient?.fullName}</strong> · {t('admit.number')} <bdi dir="ltr">{done.admissionNo}</bdi></p>
          <p>{t('inpatients.bed')} <bdi dir="ltr">{done.bed?.code}</bdi> · {done.bed?.wardName}</p>
          <div className="cp-actions">
            <button type="button" className="cp-btn" onClick={reset}>{t('admit.another')}</button>
            <Link className="cp-btn cp-btn-secondary" to="/beds">{t('nav.beds')}</Link>
          </div>
        </div>
      </section>
    );
  }

  return (
    <section className="cp-page">
      <h1 className="cp-h1">{t('admit.title')}</h1>
      <p className="cp-muted">{t('admit.sub')}</p>

      {requests.length > 0 && !patient && (
        <section className="cp-panel cp-requests" aria-labelledby="req-h">
          <h2 className="cp-h2" id="req-h">{t('admit.requests')} ({requests.length})</h2>
          <ul className="cp-list">
            {requests.map((r) => (
              <li key={r.id} className="cp-list-row">
                <span className="cp-stack-tight">
                  <strong>{r.patient?.fullName}</strong>
                  <span className="cp-muted">{r.reason} · {departmentName(r.requestedDepartment as Department)}{r.requestingDoctor ? ' · ' + r.requestingDoctor : ''} · {formatDateTime(r.createdAt)}</span>
                </span>
                <button type="button" className="cp-btn" onClick={() => startFromRequest(r)}>{t('admit.startRequest')}</button>
              </li>
            ))}
          </ul>
        </section>
      )}

      <form onSubmit={submit} noValidate>
        <section className="cp-step" aria-labelledby="s1">
          <h2 className="cp-h2" id="s1"><span className="cp-step-no">1</span> {t('admit.step.patient')}</h2>
          {patient ? (
            <div className="cp-chosen">
              <PatientSummary patient={patient} />
              <button type="button" className="cp-link" onClick={() => { setPatient(null); setRequestId(null); }}>{t('common.change')}</button>
            </div>
          ) : (
            <PatientPicker onPick={setPatient} canCreate />
          )}
        </section>

        <section className="cp-step" aria-labelledby="s2">
          <h2 className="cp-h2" id="s2"><span className="cp-step-no">2</span> {t('admit.step.bed')}</h2>
          {bed && bed.label ? (
            <div className="cp-chosen">
              <span>{t('inpatients.bed')} <bdi>{bed.label}</bdi></span>
              <button type="button" className="cp-link" onClick={() => setBed(null)}>{t('common.change')}</button>
            </div>
          ) : (
            <FreeBedPicker value={bed?.id ?? null} reloadKey={bedReload} onChange={(id, label) => setBed({ id, label })} />
          )}
        </section>

        <section className="cp-step" aria-labelledby="s3">
          <h2 className="cp-h2" id="s3"><span className="cp-step-no">3</span> {t('admit.step.details')}</h2>
          <div className="cp-stack">
            <label htmlFor="doctor" className="cp-label">{t('admit.doctor')}</label>
            <input id="doctor" className="cp-input" value={doctor} onChange={(e) => setDoctor(e.target.value)} maxLength={200} />
            <label htmlFor="reason" className="cp-label">{t('admit.reason')}</label>
            <textarea id="reason" className="cp-input cp-textarea" value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} rows={3} />
            <fieldset className="cp-fieldset">
              <legend className="cp-label">{t('admit.payer')}</legend>
              <label className="cp-choice"><input type="radio" name="payer" checked={payer === 'CASH'} onChange={() => setPayer('CASH')} /> {t('admit.cash')}</label>
              <label className="cp-choice"><input type="radio" name="payer" checked={payer === 'CONTRACT'} onChange={() => setPayer('CONTRACT')} /> {t('admit.contract')}</label>
            </fieldset>
            {payer === 'CONTRACT' && (
              <>
                <label htmlFor="contract" className="cp-label">{t('admit.contractName')}</label>
                <select id="contract" className="cp-input" value={contract} onChange={(e) => setContract(e.target.value)}>
                  <option value="" disabled>اختار الجهة</option>
                  {contracts.map((c) => <option key={c.id} value={c.id}>{c.name} · بتغطي {Number(c.coveragePercent)}%</option>)}
                </select>
                {contracts.length === 0 && <p className="cp-muted">مفيش تعاقدات شغالة. الماليات بتضيفها من شاشة التعاقدات.</p>}
              </>
            )}
          </div>
        </section>

        <div aria-live="polite">{error && <p className="cp-alert" role="alert">{error}</p>}</div>
        <button type="submit" className="cp-btn cp-btn-block" disabled={!ready || busy}>{busy ? t('common.saving') : t('admit.confirm')}</button>
        {!ready && <p className="cp-muted">{t('admit.missing')}</p>}
      </form>
    </section>
  );
}
