import { useState, type FormEvent } from 'react';
import { clinicAdminApi, type FormerPerson } from '../../api/clinicAdmin';
import type { InviteLink } from '../../api/platform';
import { Dialog } from '../../components/admin/Dialog';
import { InviteLinkPanel } from '../../components/admin/InviteLinkPanel';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import type { StaffType } from '../../lib/jwt';
import { roleErrors, RoleFields, type RoleErrors } from './RoleFields';

/**
 * Invites someone who used to work here, with the login they had: their name and email stay, so past
 * visits keep their name, and only the roles are chosen (STP-10, STP-12). Then their link shows once.
 */
export function InviteAgainPanel({
  person,
  clinicName,
  onClose,
  onAuthLost,
}: {
  person: FormerPerson;
  clinicName: string;
  onClose: (changed: boolean) => void;
  onAuthLost: (err: unknown) => boolean;
}) {
  const { t } = useI18n();
  const [roles, setRoles] = useState<StaffType[]>([]);
  const [specialty, setSpecialty] = useState('');
  const [errors, setErrors] = useState<RoleErrors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  /** Someone else changed this person meanwhile: the list reloads when the panel closes. */
  const [stale, setStale] = useState(false);
  const [link, setLink] = useState<InviteLink | null>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const found = roleErrors(roles, specialty);
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) return;

    setBusy(true);
    try {
      setLink(await clinicAdminApi.inviteAgain(person.personId, { staffTypes: roles, specialty }));
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'STAFF_STILL_HERE' || code === 'STAFF_ROLE_NOT_FOUND') {
        setStale(true);
        setFailure('staffAdmin.changed');
      } else setFailure(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  const close = () => !busy && onClose(link !== null || stale);

  return (
    <Dialog
      open
      onClose={close}
      busy={busy}
      variant="sheet"
      title={link ? t('staffAdmin.form.doneTitle') : t('staffAdmin.former.invite')}
    >
      {link ? (
        <InviteLinkPanel link={link} clinicName={clinicName} onClose={close} showTitle={false} />
      ) : (
        <form onSubmit={submit} noValidate className="form-grid" aria-busy={busy || undefined}>
          <p className="dialog-body span-2">{t('staffAdmin.form.intro')}</p>
          {failure && (
            <p className="form-error span-2" role="alert">
              {t(failure)}
            </p>
          )}
          <dl className="detail-grid span-2">
            <dt>{t('staffAdmin.form.name')}</dt>
            <dd>
              <bdi>{person.fullName}</bdi>
            </dd>
            <dt>{t('staffAdmin.form.email')}</dt>
            <dd>
              <bdi dir="ltr">{person.email}</bdi>
            </dd>
          </dl>
          <RoleFields
            roles={roles}
            specialty={specialty}
            errors={errors}
            specialtyHint={person.roles.includes('DOCTOR') ? t('staffAdmin.former.specialtyHint') : undefined}
            onRoles={setRoles}
            onSpecialty={setSpecialty}
          />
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
