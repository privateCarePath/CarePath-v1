import { useEffect, useRef, useState } from 'react';
import { clinicAdminApi } from '../../api/clinicAdmin';
import type { InviteLink } from '../../api/platform';
import { Dialog } from '../../components/admin/Dialog';
import { InviteLinkPanel } from '../../components/admin/InviteLinkPanel';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { useAuthLost } from '../patients/shared';

/**
 * A link for someone who forgot their password. It asks first: a new link cancels the one before, and
 * the person sees who made it (STP-5, STP-6). The link lives only here: closing drops it.
 */
export function NewPasswordLinkDialog({
  personId,
  fullName,
  clinicName,
  onClose,
}: {
  personId: number;
  fullName: string;
  clinicName: string;
  /** True when the person is not on the staff any more. */
  onClose: (stale: boolean) => void;
}) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const [link, setLink] = useState<InviteLink | null>(null);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [stale, setStale] = useState(false);
  const ready = useRef<HTMLDivElement>(null);

  // The button that had the focus is gone: move to the link.
  useEffect(() => {
    if (link) ready.current?.focus();
  }, [link]);

  async function create() {
    if (busy) return;
    setBusy(true);
    setFailure(null);
    try {
      setLink(await clinicAdminApi.passwordLink(personId));
    } catch (err) {
      if (onAuthLost(err)) return;
      const gone = codeOf(err) === 'STAFF_ROLE_NOT_FOUND';
      setStale(gone);
      setFailure(gone ? 'staffAdmin.changed' : genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  const close = () => !busy && onClose(stale);

  return (
    <Dialog
      open
      busy={busy}
      onClose={close}
      title={link ? t('staffMember.link.ready') : t('staffMember.link.title', { name: fullName })}
    >
      {link ? (
        <div ref={ready} tabIndex={-1}>
          <InviteLinkPanel purpose="password" link={link} clinicName={clinicName} onClose={close} showTitle={false} />
        </div>
      ) : (
        <>
          <p className="dialog-body">{t('staffMember.link.body')}</p>
          {failure && (
            <p className="form-error" role="alert">
              {t(failure)}
            </p>
          )}
          <div className="dialog-actions">
            <button type="button" className="btn btn-secondary" disabled={busy} onClick={close}>
              {t('patients.visits.cancel')}
            </button>
            <button type="button" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined} onClick={() => void create()}>
              {t('staffMember.link.create')}
            </button>
          </div>
        </>
      )}
    </Dialog>
  );
}
