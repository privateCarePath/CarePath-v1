import { useEffect, useState } from 'react';
import { api, ApiError, errorText } from '../api/client';
import type { Gender, Page, Patient } from '../api/types';
import { toLatinDigits } from '../utils/digits';
import { t } from '../i18n/messages';

const FIELD_HELP: Record<string, string> = {
  fullName: 'اكتب اسم المريض بالكامل (3 حروف على الأقل).',
  nationalId: 'الرقم القومي 14 رقم ويبدأ بـ 2 أو 3.',
  phone: 'رقم الموبايل 11 رقم ويبدأ بـ 010 أو 011 أو 012 أو 015.',
  birthDate: 'تاريخ الميلاد لازم يكون قبل النهارده.',
  gender: 'اختار النوع.',
};

export function PatientSummary({ patient }: { patient: Patient }) {
  return (
    <span className="cp-patient">
      <strong>{patient.fullName}</strong>
      <span className="cp-muted">
        ملف <bdi dir="ltr">{patient.mrn}</bdi>
        {patient.age != null && <> · {patient.age} سنة</>}
        {patient.phone && <> · <bdi dir="ltr">{patient.phone}</bdi></>}
      </span>
    </span>
  );
}

/** Find a patient by name, file number, phone or national id; or register a new one. */
export function PatientPicker({ onPick, canCreate }: { onPick: (p: Patient) => void; canCreate: boolean }) {
  const [q, setQ] = useState('');
  const [results, setResults] = useState<Patient[] | null>(null);
  const [error, setError] = useState('');
  const [creating, setCreating] = useState(false);

  useEffect(() => {
    const query = toLatinDigits(q.trim());
    if (query.length < 2) {
      setResults(null);
      return;
    }
    let cancelled = false;
    const timer = setTimeout(() => {
      api<Page<Patient>>('GET', '/api/v1/patients?size=10&q=' + encodeURIComponent(query))
        .then((r) => { if (!cancelled) { setResults(r.items); setError(''); } })
        .catch(() => { if (!cancelled) setError(t('patient.searchError')); });
    }, 300);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [q]);

  if (creating) {
    return <NewPatientForm initialName={/\d/.test(toLatinDigits(q)) ? '' : q.trim()} onCancel={() => setCreating(false)} onCreated={onPick} />;
  }
  return (
    <div className="cp-stack">
      <label htmlFor="patient-q" className="cp-label">{t('patient.search')}</label>
      <input id="patient-q" className="cp-input" value={q} onChange={(e) => setQ(e.target.value)} maxLength={100}
        placeholder={t('patient.searchHint')} autoComplete="off" />
      <div aria-live="polite">
        {error && <p className="cp-alert" role="alert">{error}</p>}
        {results && results.length === 0 && <p className="cp-muted">{t('patient.none')}</p>}
      </div>
      {results && results.length > 0 && (
        <ul className="cp-list" aria-label={t('patient.results')}>
          {results.map((p) => (
            <li key={p.id}>
              <button type="button" className="cp-list-item" onClick={() => onPick(p)}>
                <PatientSummary patient={p} />
                <span className="cp-card-go">{t('common.choose')}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {canCreate && (
        <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setCreating(true)}>{t('patient.new')}</button>
      )}
    </div>
  );
}

function NewPatientForm({ initialName, onCancel, onCreated }: { initialName: string; onCancel: () => void; onCreated: (p: Patient) => void }) {
  const [fullName, setFullName] = useState(initialName);
  const [gender, setGender] = useState<Gender | ''>('');
  const [birthDate, setBirthDate] = useState('');
  const [phone, setPhone] = useState('');
  const [nationalId, setNationalId] = useState('');
  const [fields, setFields] = useState<Record<string, string>>({});
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  // Not a <form>: this sits inside the admit / request forms, and forms cannot be nested.
  async function submit() {
    setBusy(true);
    setError('');
    setFields({});
    try {
      const created = await api<Patient>('POST', '/api/v1/patients', {
        fullName: fullName.trim(),
        gender: gender || null,
        birthDate: birthDate || null,
        phone: toLatinDigits(phone.trim()) || null,
        nationalId: toLatinDigits(nationalId.trim()) || null,
      });
      onCreated(created);
    } catch (err) {
      if (err instanceof ApiError && err.status === 422) {
        setFields(Object.fromEntries(Object.keys(err.fields).map((k) => [k, FIELD_HELP[k] ?? err.fields[k]])));
      } else {
        setError(errorText(err, t('common.saveError')));
      }
    } finally {
      setBusy(false);
    }
  }

  const fieldError = (name: string) => fields[name] && <p className="cp-field-error" id={name + '-err'}>{fields[name]}</p>;
  return (
    <div className="cp-stack cp-panel" role="group" aria-labelledby="np-h">
      <h3 className="cp-h3" id="np-h">{t('patient.new')}</h3>
      <label htmlFor="np-name" className="cp-label">{t('patient.name')}</label>
      <input id="np-name" className="cp-input" value={fullName} onChange={(e) => setFullName(e.target.value)} maxLength={200} required
        aria-invalid={!!fields.fullName} aria-describedby={fields.fullName ? 'fullName-err' : undefined} />
      {fieldError('fullName')}
      <fieldset className="cp-fieldset">
        <legend className="cp-label">{t('patient.gender')}</legend>
        <label className="cp-choice"><input type="radio" name="g" checked={gender === 'MALE'} onChange={() => setGender('MALE')} /> {t('patient.male')}</label>
        <label className="cp-choice"><input type="radio" name="g" checked={gender === 'FEMALE'} onChange={() => setGender('FEMALE')} /> {t('patient.female')}</label>
      </fieldset>
      {fieldError('gender')}
      <div className="cp-row">
        <div className="cp-stack">
          <label htmlFor="np-phone" className="cp-label">{t('patient.phone')}</label>
          <input id="np-phone" className="cp-input" dir="ltr" inputMode="tel" value={phone} onChange={(e) => setPhone(e.target.value)} maxLength={11}
            aria-invalid={!!fields.phone} />
          {fieldError('phone')}
        </div>
        <div className="cp-stack">
          <label htmlFor="np-birth" className="cp-label">{t('patient.birthDate')}</label>
          <input id="np-birth" className="cp-input" type="date" value={birthDate} onChange={(e) => setBirthDate(e.target.value)}
            aria-invalid={!!fields.birthDate} />
          {fieldError('birthDate')}
        </div>
      </div>
      <label htmlFor="np-nid" className="cp-label">{t('patient.nationalId')}</label>
      <input id="np-nid" className="cp-input" dir="ltr" inputMode="numeric" value={nationalId} onChange={(e) => setNationalId(e.target.value)} maxLength={14}
        aria-invalid={!!fields.nationalId} />
      {fieldError('nationalId')}
      {error && <p className="cp-alert" role="alert">{error}</p>}
      <div className="cp-actions">
        <button type="button" className="cp-btn" onClick={() => void submit()} disabled={busy || fullName.trim().length < 3 || !gender}>{busy ? t('common.saving') : t('patient.save')}</button>
        <button type="button" className="cp-link" onClick={onCancel}>{t('common.back')}</button>
      </div>
    </div>
  );
}
