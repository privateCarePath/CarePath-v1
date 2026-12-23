import { useId, useRef, useState, type FormEvent } from 'react';
import { portalAccessApi, type AccountChoice, type GivenAccess } from '../../api/portalAccess';
import { Dialog } from '../../components/admin/Dialog';
import { IconLink } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { checkNationalId, normalizeDigitsField } from '../../lib/normalize';
import { useAuthLost } from './shared';

const CODES = [
  'NATIONAL_ID_MISMATCH',
  'NATIONAL_ID_IN_USE',
  'NATIONAL_ID_INVALID',
  'IDENTITY_CHECK_RATE_LIMITED',
  'PORTAL_NEEDS_NATIONAL_ID',
] as const;

function errorKey(err: unknown): MessageKey {
  const code = codeOf(err);
  return (CODES as readonly string[]).includes(code) ? (`patients.portal.error.${code}` as MessageKey) : genericErrorKey(err);
}

/**
 * The desk types the number on the card in front of them. Then either the patient recognises the
 * account they already have and it is linked, or the dialog shows a one-time setup link. The
 * number and the link live only in this dialog: closing it drops both.
 */
export function GiveAccessDialog({
  patientId,
  title,
  linkedHere,
  onClose,
}: {
  patientId: number;
  /** The words on the button that opened it. */
  title: string;
  /** Already linked here, so a new link is for a forgotten password and ends the other clinics' links. */
  linkedHere: boolean;
  onClose: (changed: boolean) => void;
}) {
  const { t, locale } = useI18n();
  const onAuthLost = useAuthLost();
  const field = useId();
  const linkInput = useRef<HTMLInputElement>(null);
  const [nid, setNid] = useState('');
  const [given, setGiven] = useState<GivenAccess | null>(null);
  const [warn, setWarn] = useState(linkedHere);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [tried, setTried] = useState(false);
  const [copy, setCopy] = useState<'idle' | 'done' | 'failed'>('idle');

  async function send(choice?: AccountChoice) {
    if (busy) return;
    const number = normalizeDigitsField(nid);
    setFailure(null);
    if (checkNationalId(number) !== null) {
      setFailure('patients.portal.error.NATIONAL_ID_INVALID');
      return;
    }
    setBusy(true);
    setTried(true);
    try {
      const result = await portalAccessApi.give(patientId, number, choice);
      if (result.outcome !== 'CONFIRM_ACCOUNT') setNid('');
      if (choice === 'NEW_SETUP_LINK') setWarn(true);
      setGiven(result);
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(errorKey(err));
      setGiven(null);
    } finally {
      setBusy(false);
    }
  }

  async function copyLink(link: string) {
    try {
      await navigator.clipboard.writeText(link);
      setCopy('done');
    } catch {
      setCopy('failed');
      linkInput.current?.select();
    }
  }

  const alert = failure && (
    <p className="form-error" role="alert">
      {t(failure)}
    </p>
  );
  const warning = warn && <p className="notice notice-warn">{t('patients.portal.newLinkWarning')}</p>;
  const done = (
    <div className="dialog-actions">
      <button type="button" className="btn btn-primary" onClick={() => onClose(true)}>
        {t('admin.invite.done')}
      </button>
    </div>
  );

  let body;
  if (given?.outcome === 'LINKED') {
    body = (
      <div className="portal-dialog">
        <p role="status">{t('patients.portal.linked')}</p>
        {done}
      </div>
    );
  } else if (given?.outcome === 'SETUP_LINK' && given.setupLink) {
    const link = given.setupLink;
    body = (
      <div className="portal-dialog">
        <p>{t('patients.portal.linkOnce')}</p>
        {warning}
        <label className="field">
          <span className="field-label">{t('patients.portal.linkLabel')}</span>
          <input ref={linkInput} className="input invite-url num" dir="ltr" readOnly value={link} onFocus={(e) => e.currentTarget.select()} />
        </label>
        {given.expiresAt && (
          <p className="invite-validity">{t('patients.portal.linkUntil', { date: formatDate(given.expiresAt, locale) })}</p>
        )}
        <div className="invite-actions">
          <button type="button" className="btn btn-secondary" onClick={() => void copyLink(link)}>
            <IconLink />
            {t('admin.invite.copy')}
          </button>
        </div>
        <p role="status" className="invite-status">
          {copy === 'done' ? t('admin.invite.copied') : copy === 'failed' ? t('admin.invite.copyFailed') : ''}
        </p>
        {done}
      </div>
    );
  } else if (given?.outcome === 'CONFIRM_ACCOUNT') {
    body = (
      <div className="portal-dialog" aria-busy={busy || undefined}>
        <p>{t('patients.portal.confirm')}</p>
        <p className="portal-email">
          <bdi dir="ltr">{given.maskedEmail}</bdi>
        </p>
        <p className="text-muted">{t('patients.portal.confirmHelp')}</p>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => void send('NEW_SETUP_LINK')}>
            {t('patients.portal.confirmNo')}
          </button>
          <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void send('LINK_EXISTING')}>
            {t('patients.portal.confirmYes')}
          </button>
        </div>
      </div>
    );
  } else {
    body = (
      <form
        className="portal-dialog"
        noValidate
        aria-busy={busy || undefined}
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          void send();
        }}
      >
        {alert}
        <p className="text-muted">{t('patients.portal.cardHelp')}</p>
        {warning}
        <div className="field">
          <label className="field-label" htmlFor={field}>
            {t('patients.portal.cardNumber')}
          </label>
          <input
            id={field}
            className="input"
            type="text"
            inputMode="numeric"
            autoComplete="off"
            dir="ltr"
            maxLength={20}
            value={nid}
            onChange={(e) => setNid(e.target.value)}
          />
        </div>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => onClose(tried)}>
            {t('patients.visits.cancel')}
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy || nid.trim() === ''} aria-busy={busy || undefined}>
            {busy ? t('patients.portal.checking') : t('patients.portal.check')}
          </button>
        </div>
      </form>
    );
  }

  return (
    <Dialog
      open
      busy={busy}
      onClose={() => !busy && onClose(tried)}
      title={title}
    >
      {body}
    </Dialog>
  );
}
