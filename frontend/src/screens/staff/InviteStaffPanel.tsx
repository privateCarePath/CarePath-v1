import { useId, useState, type FormEvent } from 'react';
import { clinicAdminApi } from '../../api/clinicAdmin';
import type { InviteLink } from '../../api/platform';
import { Dialog } from '../../components/admin/Dialog';
import { InviteLinkPanel } from '../../components/admin/InviteLinkPanel';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import type { StaffType } from '../../lib/jwt';
import { normalizeEmail } from '../../lib/normalize';
import { useStaffSession } from '../../state/staffSession';
import { ROLE_ORDER } from './StaffLayout';

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

type Errors = Partial<Record<'name' | 'email' | 'roles' | 'specialty', MessageKey>>;

/** The side sheet that invites one person with one or more roles, then shows their link once. */
export function InviteStaffPanel({
  open,
  clinicName,
  onClose,
  onAuthLost,
}: {
  open: boolean;
  clinicName: string;
  onClose: (invited: boolean) => void;
  onAuthLost: (err: unknown) => boolean;
}) {
  const { t } = useI18n();
  const { clinicPending } = useStaffSession();
  const ids = { name: useId(), email: useId(), specialty: useId() };
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [roles, setRoles] = useState<StaffType[]>([]);
  const [specialty, setSpecialty] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [link, setLink] = useState<InviteLink | null>(null);

  function close() {
    if (busy) return;
    const invited = link !== null;
    setName('');
    setEmail('');
    setRoles([]);
    setSpecialty('');
    setErrors({});
    setFailure(null);
    setLink(null); // the link goes with the panel
    onClose(invited);
  }

  function toggle(role: StaffType, on: boolean) {
    setRoles((current) => ROLE_ORDER.filter((r) => (r === role ? on : current.includes(r))));
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const found: Errors = {};
    const mail = normalizeEmail(email);
    if (!name.trim()) found.name = 'form.required';
    if (!mail) found.email = 'form.required';
    else if (!EMAIL.test(mail)) found.email = 'form.email';
    if (roles.length === 0) found.roles = 'staffAdmin.form.noRole';
    if (roles.includes('DOCTOR') && !specialty.trim()) found.specialty = 'form.specialty';
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) return;

    setBusy(true);
    try {
      const out = await clinicAdminApi.invite({ fullName: name, email: mail, staffTypes: roles, specialty });
      setLink(out.invite);
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'EMAIL_TAKEN') setErrors({ email: 'form.emailTaken' });
      else if (code === 'DOCTOR_SPECIALTY_REQUIRED') setErrors({ specialty: 'form.specialty' });
      else if (code === 'VALIDATION_ERROR') setFailure('form.checkFields');
      else setFailure(genericErrorKey(err));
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

  return (
    <Dialog
      open={open}
      onClose={close}
      busy={busy}
      variant="sheet"
      title={link ? t('staffAdmin.form.doneTitle') : t('staffAdmin.form.title')}
    >
      {link ? (
        <>
          {clinicPending && (
            <div className="notice notice-warn invite-pending-note">
              <p>{t(roles.includes('ADMIN') ? 'staffAdmin.form.pendingNoteAdmin' : 'staffAdmin.form.pendingNote')}</p>
            </div>
          )}
          <InviteLinkPanel link={link} clinicName={clinicName} onClose={close} showTitle={false} />
        </>
      ) : (
        <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
          <p className="dialog-body span-2">{t('staffAdmin.form.intro')}</p>
          {failure && (
            <p className="form-error span-2" role="alert">
              {t(failure)}
            </p>
          )}
          <div className="field span-2">
            <label className="field-label" htmlFor={ids.name}>
              {t('staffAdmin.form.name')}
            </label>
            <input id={ids.name} className="input" value={name} maxLength={200} onChange={(e) => setName(e.target.value)} {...describe(ids.name, errors.name)} />
            {err(ids.name, errors.name)}
          </div>
          <div className="field span-2">
            <label className="field-label" htmlFor={ids.email}>
              {t('staffAdmin.form.email')}
            </label>
            <input
              id={ids.email}
              className="input"
              type="email"
              dir="ltr"
              autoCapitalize="off"
              spellCheck={false}
              value={email}
              maxLength={255}
              onChange={(e) => setEmail(e.target.value)}
              {...describe(ids.email, errors.email)}
            />
            <span className="field-hint">{t('staffAdmin.form.emailHint')}</span>
            {err(ids.email, errors.email)}
          </div>
          <fieldset className="checks span-2" aria-invalid={errors.roles ? true : undefined}>
            <legend>{t('staffAdmin.form.roles')}</legend>
            {ROLE_ORDER.map((role) => (
              <label key={role} className="check">
                <input type="checkbox" checked={roles.includes(role)} onChange={(e) => toggle(role, e.target.checked)} />
                {t(`role.${role}`)}
              </label>
            ))}
          </fieldset>
          <span className="field-hint span-2">{t('staffAdmin.form.rolesHint')}</span>
          {errors.roles && <span className="field-error span-2">{t(errors.roles)}</span>}
          {roles.includes('DOCTOR') && (
            <div className="field span-2">
              <label className="field-label" htmlFor={ids.specialty}>
                {t('staffAdmin.form.specialty')}
              </label>
              <input
                id={ids.specialty}
                className="input"
                value={specialty}
                maxLength={100}
                onChange={(e) => setSpecialty(e.target.value)}
                {...describe(ids.specialty, errors.specialty)}
              />
              {err(ids.specialty, errors.specialty)}
            </div>
          )}
          <div className="dialog-actions span-2">
            <button type="button" className="btn btn-secondary" onClick={close} disabled={busy}>
              {t('admin.cancel')}
            </button>
            <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined}>
              {busy ? t('staffAdmin.form.submitting') : t('staffAdmin.form.submit')}
            </button>
          </div>
        </form>
      )}
    </Dialog>
  );
}
