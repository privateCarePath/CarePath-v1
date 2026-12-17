import { useId, useState, type FormEvent, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { licenceTakenBy, platformApi, type ClinicStatus, type ClinicType, type InviteLink } from '../../api/platform';
import { Dialog } from '../../components/admin/Dialog';
import { InviteLinkPanel } from '../../components/admin/InviteLinkPanel';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, fieldErrorsOf, genericErrorKey } from '../../lib/apiErrors';
import { normalizeEmail, normalizePhone } from '../../lib/normalize';
import { usePlatformSession } from '../../state/platformSession';

const PHONE = /^0\d{8,10}$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

type FieldName = 'name' | 'address' | 'phone' | 'licence' | 'adminName' | 'adminEmail' | 'specialty';
type Errors = Partial<Record<FieldName, MessageKey>>;

/** Server field names, as the backend reports them, mapped to this form's fields. */
const SERVER_FIELDS: Record<string, FieldName> = {
  name: 'name',
  address: 'address',
  phone: 'phone',
  license_number: 'licence',
  full_name: 'adminName',
  email: 'adminEmail',
  specialty: 'specialty',
};

function TextField({
  label,
  hint,
  error,
  errorContent,
  children,
}: {
  label: string;
  hint?: string;
  error?: MessageKey;
  /** Shown in place of the error's text when the message needs more than a string, such as a link. */
  errorContent?: ReactNode;
  children: (props: { id: string; 'aria-invalid'?: boolean; 'aria-describedby'?: string }) => ReactNode;
}) {
  const { t } = useI18n();
  const id = useId();
  const described = [hint && `${id}-hint`, error && `${id}-err`].filter(Boolean).join(' ') || undefined;
  return (
    <div className="field">
      <label className="field-label" htmlFor={id}>
        {label}
      </label>
      {children({ id, 'aria-invalid': error ? true : undefined, 'aria-describedby': described })}
      {hint && (
        <span id={`${id}-hint`} className="field-hint">
          {hint}
        </span>
      )}
      {error && (
        <span id={`${id}-err`} className="field-error">
          {errorContent ?? t(error)}
        </span>
      )}
    </div>
  );
}

/**
 * Adds a clinic (PENDING) with its first admin, and shows the admin's invite link once. The link
 * only works after the clinic is verified; the panel says so.
 */
export function AddClinicDialog({ open, onClose }: { open: boolean; onClose: (added: boolean) => void }) {
  const { t } = useI18n();
  const { guard } = usePlatformSession();
  const [type, setType] = useState<ClinicType>('CLINIC');
  const [name, setName] = useState('');
  const [address, setAddress] = useState('');
  const [phone, setPhone] = useState('');
  const [licence, setLicence] = useState('');
  const [adminName, setAdminName] = useState('');
  const [adminEmail, setAdminEmail] = useState('');
  const [alsoDoctor, setAlsoDoctor] = useState(false);
  const [specialty, setSpecialty] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [taken, setTaken] = useState<{ id: number; name: string; status: string } | null>(null);
  const [done, setDone] = useState<{ clinicId: number; name: string; invite: InviteLink } | null>(null);

  function reset() {
    setType('CLINIC');
    setName('');
    setAddress('');
    setPhone('');
    setLicence('');
    setAdminName('');
    setAdminEmail('');
    setAlsoDoctor(false);
    setSpecialty('');
    setErrors({});
    setFailure(null);
    setTaken(null);
    setDone(null);
  }

  function close() {
    if (busy) return;
    const added = done !== null;
    reset(); // the invite link goes with the panel
    onClose(added);
  }

  function validate(): Errors {
    const e: Errors = {};
    if (!name.trim()) e.name = 'form.required';
    const p = normalizePhone(phone);
    if (!p) e.phone = 'form.required';
    else if (!PHONE.test(p)) e.phone = 'form.phone';
    if (!licence.trim()) e.licence = 'form.required';
    else if (licence.trim().length > 100) e.licence = 'form.tooLong';
    if (!adminName.trim()) e.adminName = 'form.required';
    const mail = normalizeEmail(adminEmail);
    if (!mail) e.adminEmail = 'form.required';
    else if (!EMAIL.test(mail)) e.adminEmail = 'form.email';
    if (alsoDoctor && !specialty.trim()) e.specialty = 'form.specialty';
    return e;
  }

  async function submit(ev: FormEvent) {
    ev.preventDefault();
    if (busy) return;
    const found = validate();
    setErrors(found);
    setFailure(null);
    setTaken(null);
    if (Object.keys(found).length > 0) return;
    setBusy(true);
    try {
      const out = await guard(
        platformApi.onboard({
          type,
          name,
          address,
          phone: normalizePhone(phone),
          licenseNumber: licence,
          firstAdmin: { fullName: adminName, email: normalizeEmail(adminEmail), alsoDoctor, specialty },
        }),
      );
      setDone({ clinicId: out.clinicId, name: name.trim(), invite: out.invite });
    } catch (err) {
      const code = codeOf(err);
      const holder = licenceTakenBy(err);
      if (holder) {
        setTaken(holder);
        setErrors({ licence: 'platform.add.licenceTaken' });
      } else if (code === 'EMAIL_TAKEN') setErrors({ adminEmail: 'form.emailTaken' });
      else if (code === 'DOCTOR_SPECIALTY_REQUIRED') setErrors({ specialty: 'form.specialty' });
      else if (code === 'VALIDATION_ERROR') {
        const mapped: Errors = {};
        for (const key of Object.keys(fieldErrorsOf(err))) {
          const field = SERVER_FIELDS[key.split('.').pop() ?? key];
          if (field) mapped[field] = field === 'phone' ? 'form.phone' : field === 'adminEmail' ? 'form.email' : 'form.required';
        }
        setErrors(mapped);
        setFailure('form.checkFields');
      } else setFailure(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog
      open={open}
      onClose={close}
      busy={busy}
      variant="sheet"
      title={done ? t('platform.add.addedTitle') : t('platform.add.title')}
    >
      {done ? (
        <div className="invite-panel">
          <p className="dialog-body">
            <T k="platform.add.done" vars={{ name: done.name }} />
          </p>
          <div className="notice notice-warn">
            <p>{t('platform.add.afterVerify')}</p>
          </div>
          <InviteLinkPanel link={done.invite} clinicName={done.name} onClose={close} />
          <Link className="back-link" to={`/platform/clinics/${done.clinicId}`} onClick={() => reset()}>
            {t('platform.add.openReview')}
          </Link>
        </div>
      ) : (
        <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
          <p className="dialog-body span-2">{t('platform.add.intro')}</p>
          {failure && (
            <p className="form-error span-2" role="alert">
              {t(failure)}
            </p>
          )}
          <h3 className="form-section-title">{t('platform.add.sectionClinic')}</h3>
          <fieldset className="checks span-2">
            <legend>{t('platform.add.type')}</legend>
            {(['CLINIC', 'HOSPITAL'] as const).map((value) => (
              <label key={value} className="check">
                <input type="radio" name="clinic-type" checked={type === value} onChange={() => setType(value)} />
                {t(`platform.type.${value}`)}
              </label>
            ))}
          </fieldset>
          <div className="span-2">
            <TextField label={t('platform.add.name')} error={errors.name}>
              {(p) => <input {...p} className="input" value={name} maxLength={200} onChange={(e) => setName(e.target.value)} />}
            </TextField>
          </div>
          <TextField label={t('platform.add.phone')} hint={t('platform.add.phoneHint')} error={errors.phone}>
            {(p) => (
              <input
                {...p}
                className="input num"
                dir="ltr"
                inputMode="tel"
                autoComplete="off"
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
              />
            )}
          </TextField>
          <TextField
            label={t('platform.add.licence')}
            error={errors.licence}
            errorContent={
              errors.licence === 'platform.add.licenceTaken' && taken ? (
                <>
                  <T
                    k="platform.add.licenceTaken"
                    vars={{ name: taken.name, status: t(`platform.status.${taken.status as ClinicStatus}`) }}
                  />{' '}
                  <Link to={`/platform/clinics/${taken.id}`} onClick={close}>
                    {t('platform.add.openHolder')}
                  </Link>
                </>
              ) : undefined
            }
          >
            {(p) => <input {...p} className="input" dir="auto" value={licence} maxLength={100} onChange={(e) => setLicence(e.target.value)} />}
          </TextField>
          <div className="span-2">
            <TextField label={t('platform.add.address')} error={errors.address}>
              {(p) => <input {...p} className="input" value={address} maxLength={500} onChange={(e) => setAddress(e.target.value)} />}
            </TextField>
          </div>

          <h3 className="form-section-title">{t('platform.add.sectionAdmin')}</h3>
          <TextField label={t('platform.add.adminName')} error={errors.adminName}>
            {(p) => <input {...p} className="input" value={adminName} maxLength={200} onChange={(e) => setAdminName(e.target.value)} />}
          </TextField>
          <TextField label={t('platform.add.adminEmail')} error={errors.adminEmail}>
            {(p) => (
              <input
                {...p}
                className="input"
                type="email"
                dir="ltr"
                autoCapitalize="off"
                spellCheck={false}
                value={adminEmail}
                maxLength={255}
                onChange={(e) => setAdminEmail(e.target.value)}
              />
            )}
          </TextField>
          <label className="check span-2">
            <input type="checkbox" checked={alsoDoctor} onChange={(e) => setAlsoDoctor(e.target.checked)} />
            {t('platform.add.alsoDoctor')}
          </label>
          {alsoDoctor && (
            <div className="span-2">
              <TextField label={t('platform.add.specialty')} error={errors.specialty}>
                {(p) => <input {...p} className="input" value={specialty} maxLength={100} onChange={(e) => setSpecialty(e.target.value)} />}
              </TextField>
            </div>
          )}

          <div className="dialog-actions span-2">
            <button type="button" className="btn btn-secondary" onClick={close} disabled={busy}>
              {t('admin.cancel')}
            </button>
            <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
              {busy ? t('platform.add.submitting') : t('platform.add.submit')}
            </button>
          </div>
        </form>
      )}
    </Dialog>
  );
}
