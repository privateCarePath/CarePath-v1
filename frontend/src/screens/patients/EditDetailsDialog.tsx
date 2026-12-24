import { useId, useState, type FormEvent } from 'react';
import { patientsApi, type Patient, type PatientPatch } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, fieldErrorsOf, genericErrorKey } from '../../lib/apiErrors';
import { holdsLongNumber, normalizeDigitsField, normalizePhone } from '../../lib/normalize';
import { MOBILE, useAuthLost } from './shared';

const MARITAL = ['SINGLE', 'MARRIED', 'DIVORCED', 'WIDOWED'] as const;
const BLOOD = ['A+', 'A-', 'B+', 'B-', 'AB+', 'AB-', 'O+', 'O-'] as const;

type Key = keyof PatientPatch;
type Errors = Partial<Record<Key, MessageKey>>;

const SERVER_FIELDS: Record<string, Key> = {
  full_name: 'fullName',
  phone: 'phone',
  address: 'address',
  governorate: 'governorate',
  occupation: 'occupation',
  marital_status: 'maritalStatus',
  emergency_contact_name: 'emergencyContactName',
  emergency_contact_phone: 'emergencyContactPhone',
  emergency_contact_relation: 'emergencyContactRelation',
  blood_type: 'bloodType',
  gender: 'gender',
  description: 'description',
};

function initialValues(p: Patient): Record<Key, string> {
  return {
    fullName: p.fullName ?? '',
    phone: p.phone ?? '',
    address: p.address ?? '',
    governorate: p.governorate ?? '',
    occupation: p.occupation ?? '',
    maritalStatus: p.maritalStatus ?? '',
    emergencyContactName: p.emergencyContactName ?? '',
    emergencyContactPhone: p.emergencyContactPhone ?? '',
    emergencyContactRelation: p.emergencyContactRelation ?? '',
    bloodType: p.bloodType ?? '',
    gender: p.gender ?? '',
    description: p.description ?? '',
  };
}

function clean(key: Key, value: string): string {
  if (key === 'phone') return normalizePhone(value);
  if (key === 'emergencyContactPhone') return normalizeDigitsField(value);
  return value.trim();
}

/**
 * Edits what may change. Birth date, sex and the ID are not fields here, except the sex of a patient
 * whose file has no ID yet: that file also has a description, and its name may be missing. Only what
 * changed is sent, and an emptied optional field is sent empty, which clears it.
 */
export function EditDetailsDialog({
  patient,
  onClose,
  onSaved,
  onStale,
}: {
  patient: Patient;
  onClose: () => void;
  onSaved: (patient: Patient) => void;
  /** The file changed since this page read it: say why, and read it again. */
  onStale: (reason: MessageKey) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const base = useId();
  const [values, setValues] = useState(() => initialValues(patient));
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  const set = (key: Key) => (e: { target: { value: string } }) => setValues((v) => ({ ...v, [key]: e.target.value }));

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const before = initialValues(patient);
    const patch: PatientPatch = {};
    for (const key of Object.keys(values) as Key[]) {
      const now = clean(key, values[key]);
      if (now !== clean(key, before[key])) patch[key] = now;
    }
    const found: Errors = {};
    if (patch.fullName !== undefined && patch.fullName.length < 2) found.fullName = 'patients.form.nameInvalid';
    else if (patch.fullName && holdsLongNumber(patch.fullName)) found.fullName = 'patients.noId.longNumber';
    if (patch.description && holdsLongNumber(patch.description)) found.description = 'patients.noId.longNumber';
    if (patch.emergencyContactName && holdsLongNumber(patch.emergencyContactName)) {
      found.emergencyContactName = 'patients.noId.longNumber';
    }
    if (patch.phone !== undefined && !MOBILE.test(patch.phone)) found.phone = 'patients.search.phoneInvalid';
    if (patch.emergencyContactPhone && !/^\+?\d{7,15}$/.test(patch.emergencyContactPhone)) {
      found.emergencyContactPhone = 'patients.edit.emergencyPhoneInvalid';
    }
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) return;
    if (Object.keys(patch).length === 0) return onClose();

    setBusy(true);
    try {
      onSaved(await patientsApi.update(patient.id, patch));
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      // This form offers what an ID decides only for a file without one.
      if (code === 'IMMUTABLE_FIELD' && patient.identifierType === 'NONE') onStale('patients.edit.hasId');
      else if (code === 'IMMUTABLE_FIELD') setFailure('patients.edit.immutable');
      else if (code === 'VALIDATION_ERROR') {
        const mapped: Errors = {};
        for (const key of Object.keys(fieldErrorsOf(err))) {
          const field = SERVER_FIELDS[key];
          if (field) mapped[field] = 'form.checkFields';
        }
        setErrors(mapped);
        setFailure('form.checkFields');
      } else setFailure(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  const field = (key: Key, label: MessageKey, opts: { ltr?: boolean; typed?: boolean; max: number; span?: boolean; inputMode?: 'tel' } = { max: 200 }) => {
    const id = `${base}-${key}`;
    const error = errors[key];
    return (
      <div className={opts.span ? 'field span-2' : 'field'}>
        <label className="field-label" htmlFor={id}>
          {t(label)}
        </label>
        <input
          id={id}
          className="input"
          dir={opts.ltr ? 'ltr' : opts.typed && values[key] ? 'auto' : undefined}
          inputMode={opts.inputMode}
          value={values[key]}
          maxLength={opts.max}
          onChange={set(key)}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-err` : undefined}
        />
        {error && (
          <span id={`${id}-err`} className="field-error">
            {t(error)}
          </span>
        )}
      </div>
    );
  };

  return (
    <Dialog open onClose={() => !busy && onClose()} busy={busy} variant="sheet" title={t('patients.edit.title')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}
        {field('fullName', 'patients.form.name', { max: 200, span: true })}
        {patient.identifierType === 'NONE' && (
          <>
            <div className="field span-2">
              <label className="field-label" htmlFor={`${base}-gender`}>
                {t('patients.col.sex')}
              </label>
              <select id={`${base}-gender`} className="input" value={values.gender} onChange={set('gender')}>
                <option value="">{t('patients.noId.sexUnknown')}</option>
                <option value="M">{t('patients.sex.M')}</option>
                <option value="F">{t('patients.sex.F')}</option>
              </select>
            </div>
            {field('description', 'patients.field.description', { max: 200, span: true, typed: true })}
          </>
        )}
        {field('phone', 'patients.field.phone', { max: 20, ltr: true, inputMode: 'tel' })}
        {field('governorate', 'patients.field.governorate', { max: 50 })}
        {field('address', 'patients.field.address', { max: 500, span: true })}
        {field('occupation', 'patients.field.occupation', { max: 100 })}
        <div className="field">
          <label className="field-label" htmlFor={`${base}-marital`}>
            {t('patients.field.maritalStatus')}
          </label>
          <select id={`${base}-marital`} className="input" value={values.maritalStatus} onChange={set('maritalStatus')}>
            <option value="">{t('patients.marital.none')}</option>
            {MARITAL.map((m) => (
              <option key={m} value={m}>
                {t(`patients.marital.${m}`)}
              </option>
            ))}
          </select>
        </div>
        {field('emergencyContactName', 'patients.field.emergencyName', { max: 200 })}
        {field('emergencyContactRelation', 'patients.field.emergencyRelation', { max: 50 })}
        {field('emergencyContactPhone', 'patients.field.emergencyPhone', { max: 20, ltr: true, inputMode: 'tel' })}
        <div className="field">
          <label className="field-label" htmlFor={`${base}-blood`}>
            {t('patients.field.bloodType')}
          </label>
          <select id={`${base}-blood`} className="input" dir="ltr" value={values.bloodType} onChange={set('bloodType')}>
            <option value="">{t('patients.blood.none')}</option>
            {BLOOD.map((b) => (
              <option key={b} value={b}>
                {b}
              </option>
            ))}
          </select>
        </div>
        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
            {busy ? t('patients.edit.saving') : t('patients.edit.save')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
