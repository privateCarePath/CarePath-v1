import { useState } from 'react';
import { clinicAdminApi } from '../../api/clinicAdmin';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import type { StaffPerson } from './people';

const REASONS: MessageKey[] = ['staffAdmin.remove.left', 'staffAdmin.remove.roleChanged', 'staffAdmin.remove.notTheirs'];

/**
 * Removes a person from the clinic with one reason, in one request: the server takes every role
 * and their open invite, or nothing. Its LAST_ADMIN refusal is explained here and the person stays
 * listed; the server is the only judge of whether another admin remains.
 */
export function RemoveStaffDialog({
  person,
  onClose,
  onAuthLost,
}: {
  person: StaffPerson | null;
  onClose: (changed: boolean) => void;
  onAuthLost: (err: unknown) => boolean;
}) {
  const { t } = useI18n();
  const [preset, setPreset] = useState<MessageKey | 'other' | null>(null);
  const [other, setOther] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  /** Someone else changed this person meanwhile: the list reloads when the dialog closes. */
  const [stale, setStale] = useState(false);

  const reason = preset === 'other' ? other.trim() : preset ? t(preset) : '';

  function close() {
    if (busy) return;
    setPreset(null);
    setOther('');
    setFailure(null);
    setStale(false);
    onClose(stale);
  }

  async function remove() {
    if (busy || !person || !reason) return;
    setBusy(true);
    setFailure(null);
    try {
      await clinicAdminApi.removePerson(person.grants[0].personId, reason);
      setBusy(false);
      setPreset(null);
      setOther('');
      onClose(true);
      return;
    } catch (err) {
      if (onAuthLost(err)) return;
      const code = codeOf(err);
      if (code === 'STAFF_ROLE_NOT_ACTIVE' || code === 'STAFF_ROLE_NOT_FOUND') setStale(true);
      setFailure(
        code === 'LAST_ADMIN'
          ? 'staffAdmin.remove.lastAdmin'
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
