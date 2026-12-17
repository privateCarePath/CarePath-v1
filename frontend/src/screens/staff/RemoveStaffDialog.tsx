import { useState } from 'react';
import { clinicAdminApi } from '../../api/clinicAdmin';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import type { StaffPerson } from './people';

const REASONS: MessageKey[] = ['staffAdmin.remove.left', 'staffAdmin.remove.roleChanged', 'staffAdmin.remove.notTheirs'];

/**
 * Removes a person from the clinic: revokes each of their roles with one reason. The ADMIN grant
 * goes last, so an admin removing themselves keeps the rights to finish the job. The server's
 * LAST_ADMIN refusal is explained here and the person stays listed.
 */
export function RemoveStaffDialog({
  person,
  otherAdmins,
  onClose,
  onAuthLost,
}: {
  person: StaffPerson | null;
  /** How many other people hold ADMIN. With none, removing an admin is refused before any call:
   *  revoking their other roles first and then hitting LAST_ADMIN would leave them half removed. */
  otherAdmins: number;
  onClose: (changed: boolean) => void;
  onAuthLost: (err: unknown) => boolean;
}) {
  const { t } = useI18n();
  const [preset, setPreset] = useState<MessageKey | 'other' | null>(null);
  const [other, setOther] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [changed, setChanged] = useState(false);

  const reason = preset === 'other' ? other.trim() : preset ? t(preset) : '';

  function close() {
    if (busy) return;
    const didChange = changed;
    setPreset(null);
    setOther('');
    setFailure(null);
    setChanged(false);
    onClose(didChange);
  }

  async function remove() {
    if (busy || !person || !reason) return;
    if (person.roles.includes('ADMIN') && otherAdmins === 0) {
      setFailure('staffAdmin.remove.lastAdmin');
      return;
    }
    setBusy(true);
    setFailure(null);
    const grants = [...person.grants].sort((a, b) => Number(a.staffType === 'ADMIN') - Number(b.staffType === 'ADMIN'));
    let done = 0;
    try {
      for (const grant of grants) {
        await clinicAdminApi.revoke(grant.staffRoleId, reason);
        done += 1;
      }
      setBusy(false);
      setPreset(null);
      setOther('');
      setChanged(false);
      onClose(true);
      return;
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (done > 0) setChanged(true);
      setFailure(
        code === 'LAST_ADMIN'
          ? 'staffAdmin.remove.lastAdmin'
          : done > 0
            ? 'staffAdmin.remove.partial'
            : code === 'STAFF_ROLE_NOT_ACTIVE' || code === 'STAFF_ROLE_NOT_FOUND'
              ? 'staffAdmin.changed'
              : genericErrorKey(err),
      );
    }
    setBusy(false);
  }

  return (
    <Dialog
      open={person !== null}
      onClose={close}
      busy={busy}
      title={person ? t('staffAdmin.remove.title', { name: person.fullName }) : ''}
    >
      <p className="dialog-body">{t('staffAdmin.remove.body')}</p>
      {failure && (
        <p className="form-error" role="alert">
          {t(failure)}
        </p>
      )}
      <fieldset className="reasons">
        <legend>{t('staffAdmin.remove.reasons')}</legend>
        {REASONS.map((key) => (
          <label key={key} className="check">
            <input type="radio" name="remove-reason" checked={preset === key} onChange={() => setPreset(key)} />
            {t(key)}
          </label>
        ))}
        <label className="check">
          <input type="radio" name="remove-reason" checked={preset === 'other'} onChange={() => setPreset('other')} />
          {t('staffAdmin.remove.other')}
        </label>
      </fieldset>
      {preset === 'other' && (
        <label className="field">
          <span className="field-label">{t('staffAdmin.remove.otherLabel')}</span>
          <textarea className="input" value={other} maxLength={2000} onChange={(e) => setOther(e.target.value)} />
        </label>
      )}
      <div className="dialog-actions">
        <button type="button" className="btn btn-secondary" onClick={close} disabled={busy}>
          {t('admin.cancel')}
        </button>
        <button
          type="button"
          className="btn btn-danger"
          disabled={busy || !reason}
          aria-busy={busy || undefined}
          onClick={() => void remove()}
        >
          {t('staffAdmin.remove.confirm')}
        </button>
      </div>
    </Dialog>
  );
}
