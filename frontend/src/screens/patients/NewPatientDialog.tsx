import { useId, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { duplicateOf, patientsApi, type Duplicate, type IdentifierType } from '../../api/patients';
import { Dialog } from '../../components/admin/Dialog';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, fieldErrorsOf, genericErrorKey } from '../../lib/apiErrors';
import { checkNationalId, normalizeDigitsField, normalizePhone, toWesternDigits } from '../../lib/normalize';
import { ADULT_AGE, decodeNationalId, MOBILE, sexKey, useAuthLost } from './shared';

type Field = 'nid' | 'passport' | 'adult' | 'name' | 'phone';
type Errors = Partial<Record<Field, MessageKey>>;

const SERVER_FIELDS: Record<string, Field> = {
  national_id: 'nid',
  passport_number: 'passport',
  full_name: 'name',
  phone: 'phone',
  adult_attested: 'adult',
};

/**
 * Registers one patient: national ID (birth date and sex read from the number) or passport (with
 * the 21-or-older tick). A patient already here offers their file; a likely match lists the
 * candidates until the user says this is a different person. A sheet on phones.
 */
export function NewPatientDialog({
  initialName = '',
  initialPhone = '',
  onClose,
}: {
  initialName?: string;
  initialPhone?: string;
  onClose: () => void;
}) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const onAuthLost = useAuthLost();
  const ids = { nid: useId(), passport: useId(), name: useId(), phone: useId(), address: useId(), gov: useId(), type: useId() };
  const [idType, setIdType] = useState<IdentifierType>('NATIONAL_ID');
  const [nid, setNid] = useState('');
  const [passport, setPassport] = useState('');
  const [adult, setAdult] = useState(false);
  const [name, setName] = useState(initialName);
  const [phone, setPhone] = useState(initialPhone);
  const [address, setAddress] = useState('');
  const [governorate, setGovernorate] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [duplicate, setDuplicate] = useState<Duplicate | null>(null);
  const [different, setDifferent] = useState(false);
  const [busy, setBusy] = useState(false);

  const decoded = idType === 'NATIONAL_ID' ? decodeNationalId(nid) : null;
  const minor = decoded !== null && decoded.age < ADULT_AGE;

  function close() {
    if (!busy) onClose();
  }

  function chooseType(next: IdentifierType) {
    setIdType(next);
    setErrors({});
    setDuplicate(null);
    setDifferent(false);
  }

  /**
   * The duplicate warning and its "different person" tick answered for the details as they were;
   * a change to who this is asks the server again (review #7, finding F6).
   */
  function editIdentity(set: (value: string) => void, value: string) {
    set(value);
    setDuplicate(null);
    setDifferent(false);
  }

  function openFile(id: number) {
    onClose();
    navigate(`/staff/patients/${id}`);
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const found: Errors = {};
    const fullName = name.trim();
    const mobile = normalizePhone(phone);
    const nationalId = normalizeDigitsField(nid);
    const passportNumber = toWesternDigits(passport).replace(/\s+/g, '').toUpperCase();
    if (idType === 'NATIONAL_ID') {
      if (checkNationalId(nationalId) !== null) found.nid = 'patients.search.idInvalid';
    } else {
      if (!/^[A-Z0-9]{5,20}$/.test(passportNumber)) found.passport = 'patients.form.passportInvalid';
      if (!adult) found.adult = 'patients.form.adultRequired';
    }
    if (fullName.length < 2) found.name = 'patients.form.nameInvalid';
    if (!MOBILE.test(mobile)) found.phone = 'patients.search.phoneInvalid';
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0 || minor) return;

    setBusy(true);
    try {
      const patient = await patientsApi.register({
        identifierType: idType,
        ...(idType === 'NATIONAL_ID' ? { nationalId } : { passportNumber, adultAttested: true }),
        fullName,
        phone: mobile,
        address: address.trim() || undefined,
        governorate: governorate.trim() || undefined,
        acknowledgeDuplicateWarning: different,
      });
      openFile(patient.id);
    } catch (err) {
      if (onAuthLost(err)) return;
      const dup = duplicateOf(err);
      if (dup) {
        setDuplicate(dup);
        setDifferent(false);
        return;
      }
      const code = codeOf(err);
      if (code === 'MINOR_NOT_SUPPORTED_IN_BETA') setFailure('patients.form.minor');
      else if (code === 'NATIONAL_ID_INVALID') setErrors({ nid: 'patients.search.idInvalid' });
      else if (code === 'ADULT_ATTESTATION_REQUIRED') setErrors({ adult: 'patients.form.adultRequired' });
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

  const describe = (id: string, key?: MessageKey) => (key ? { 'aria-invalid': true, 'aria-describedby': `${id}-err` } : {});
  const err = (id: string, key?: MessageKey) =>
    key ? (
      <span id={`${id}-err`} className="field-error">
        {t(key)}
      </span>
    ) : null;
  const preview = decoded ? sexKey(decoded.sex) : null;

  return (
    <Dialog open onClose={close} busy={busy} variant="sheet" title={t('patients.form.title')}>
      <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error span-2" role="alert">
            {t(failure)}
          </p>
        )}

        <fieldset className="checks span-2">
          <legend id={ids.type}>{t('patients.form.idType')}</legend>
          <label className="check">
            <input type="radio" name={ids.type} checked={idType === 'NATIONAL_ID'} onChange={() => chooseType('NATIONAL_ID')} />
            {t('patients.form.idNational')}
          </label>
          <label className="check">
            <input type="radio" name={ids.type} checked={idType === 'PASSPORT'} onChange={() => chooseType('PASSPORT')} />
            {t('patients.form.idPassport')}
          </label>
        </fieldset>

        {idType === 'NATIONAL_ID' ? (
          <div className="field span-2">
            <label className="field-label" htmlFor={ids.nid}>
              {t('patients.form.nationalId')}
            </label>
            <input
              id={ids.nid}
              className="input"
              dir="ltr"
              inputMode="numeric"
              autoComplete="off"
              value={nid}
              maxLength={20}
              onChange={(e) => editIdentity(setNid, e.target.value)}
              {...describe(ids.nid, errors.nid)}
            />
            <span className="field-hint">{t('patients.form.nationalIdHint')}</span>
            {decoded && preview && (
              <span className="field-hint nid-preview">
                <T k="patients.form.preview" vars={{ date: decoded.birthDate, sex: t(preview) }} />
              </span>
            )}
            {minor && <p className="notice notice-warn nid-minor">{t('patients.form.minor')}</p>}
            {err(ids.nid, errors.nid)}
          </div>
        ) : (
          <>
            <div className="field span-2">
              <label className="field-label" htmlFor={ids.passport}>
                {t('patients.form.passport')}
              </label>
              <input
                id={ids.passport}
                className="input"
                dir="ltr"
                autoCapitalize="characters"
                autoComplete="off"
                spellCheck={false}
                value={passport}
                maxLength={30}
                onChange={(e) => editIdentity(setPassport, e.target.value)}
                {...describe(ids.passport, errors.passport)}
              />
              {err(ids.passport, errors.passport)}
            </div>
            <div className="span-2">
              <label className="check">
                <input type="checkbox" checked={adult} onChange={(e) => setAdult(e.target.checked)} aria-invalid={errors.adult ? true : undefined} />
                {t('patients.form.adult')}
              </label>
              {errors.adult && <span className="field-error">{t(errors.adult)}</span>}
            </div>
          </>
        )}

        <div className="field span-2">
          <label className="field-label" htmlFor={ids.name}>
            {t('patients.form.name')}
          </label>
          <input id={ids.name} className="input" value={name} maxLength={200} onChange={(e) => editIdentity(setName, e.target.value)} {...describe(ids.name, errors.name)} />
          {err(ids.name, errors.name)}
        </div>
        <div className="field span-2">
          <label className="field-label" htmlFor={ids.phone}>
            {t('patients.form.phone')}
          </label>
          <input
            id={ids.phone}
            className="input"
            dir="ltr"
            inputMode="tel"
            value={phone}
            maxLength={20}
            onChange={(e) => editIdentity(setPhone, e.target.value)}
            {...describe(ids.phone, errors.phone)}
          />
          {err(ids.phone, errors.phone)}
        </div>
        <div className="field">
          <label className="field-label" htmlFor={ids.address}>
            {t('patients.form.address')}
          </label>
          <input id={ids.address} className="input" value={address} maxLength={500} onChange={(e) => setAddress(e.target.value)} />
        </div>
        <div className="field">
          <label className="field-label" htmlFor={ids.gov}>
            {t('patients.form.governorate')}
          </label>
          <input id={ids.gov} className="input" value={governorate} maxLength={50} onChange={(e) => setGovernorate(e.target.value)} />
        </div>

        {duplicate?.kind === 'exists' && (
          <div className="notice notice-warn span-2 duplicate-box" role="alert">
            <div>
              <p>{t('patients.form.exists', { fileNo: duplicate.match.fileNo })}</p>
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => openFile(duplicate.match.id)}>
                {t('patients.form.openFile')}
              </button>
            </div>
          </div>
        )}
        {duplicate?.kind === 'possible' && (
          <div className="notice notice-warn span-2 duplicate-box" role="alert">
            <div>
              <p>{t('patients.form.possible')}</p>
              <ul className="candidates">
                {duplicate.candidates.map((c) => (
                  <li key={c.id}>
                    <Link className="row-link" to={`/staff/patients/${c.id}`} onClick={() => onClose()}>
                      <span>{c.fullName}</span>
                    </Link>
                    <span className="cell-sub">
                      {[t('patients.form.candidate', { fileNo: c.fileNo }), c.age === null ? null : t('patients.age', { age: c.age })]
                        .filter(Boolean)
                        .join(' · ')}
                      {c.phoneLast4 && (
                        <>
                          {' · '}
                          <bdi dir="ltr">{`•••• ${c.phoneLast4}`}</bdi>
                        </>
                      )}
                    </span>
                  </li>
                ))}
              </ul>
              <label className="check">
                <input type="checkbox" checked={different} onChange={(e) => setDifferent(e.target.checked)} />
                {t('patients.form.different')}
              </label>
            </div>
          </div>
        )}

        <div className="dialog-actions span-2">
          <button type="button" className="btn btn-secondary" onClick={close} disabled={busy}>
            {t('admin.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || minor} aria-busy={busy || undefined}>
            {busy ? t('patients.form.submitting') : t('patients.form.submit')}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
