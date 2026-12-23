import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { portalAccessApi } from '../../api/portalAccess';
import { Dialog } from '../../components/admin/Dialog';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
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
 * The desk's step: the number on the card in front of them. It ends with whether the card matched,
 * never with a link, because reception may not read what the link opens. The number lives only in
 * this dialog: closing it, or a match, drops it.
 */
export function CheckCardDialog({ patientId, onClose }: { patientId: number; onClose: (changed: boolean) => void }) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const field = useId();
  const [nid, setNid] = useState('');
  const [matches, setMatches] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [tried, setTried] = useState(false);
  const result = useRef<HTMLParagraphElement>(null);

  // The form, and the focus in it, is gone: move to the answer, which also reads it out.
  useEffect(() => {
    if (matches) result.current?.focus();
  }, [matches]);

  async function send() {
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
      await portalAccessApi.checkCard(patientId, number);
      setMatches(true);
      setNid('');
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(errorKey(err));
    } finally {
      setBusy(false);
    }
  }

  const alert = failure && (
    <p className="form-error" role="alert">
      {t(failure)}
    </p>
  );

  let body;
  if (matches) {
    body = (
      <div className="portal-dialog">
        <p ref={result} tabIndex={-1}>
          {t('patients.portal.cardMatches')}
        </p>
        <div className="dialog-actions">
          <button type="button" className="btn btn-primary" onClick={() => onClose(true)}>
            {t('admin.invite.done')}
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
    <Dialog open busy={busy} onClose={() => !busy && onClose(tried)} title={t('patients.portal.checkCard')}>
      {body}
    </Dialog>
  );
}
