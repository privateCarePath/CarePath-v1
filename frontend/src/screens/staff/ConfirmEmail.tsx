import { useEffect, useRef, useState, type FormEvent } from 'react';
import { myAccountApi } from '../../api/myAccount';
import { CODE_LENGTH } from '../../components/CodeField';
import { Field } from '../../components/auth';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { toWesternDigits } from '../../lib/normalize';

const SEND_FAILED: Record<string, MessageKey> = {
  EMAIL_NOT_SENT: 'account.email.notSent',
  // Not the general "wait a minute": the three codes come back together after an hour.
  RATE_LIMITED: 'account.email.tooMany',
};

/**
 * Shows that the email is theirs, with a code sent to it (SER-1, 2). The box is there before a code is sent:
 * a phone may reload the page while the person looks at their mail, and the code in it still works.
 */
export function ConfirmEmail({ email, onAuthLost, onConfirmed }: {
  email: string;
  onAuthLost: (err: unknown) => boolean;
  onConfirmed: () => void;
}) {
  const { t } = useI18n();
  const box = useRef<HTMLInputElement>(null);
  const line = useRef<HTMLParagraphElement>(null);
  const [code, setCode] = useState('');
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<MessageKey | null>(null);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState<'send' | 'confirm' | null>(null);
  const [done, setDone] = useState(false);

  // The button that had the focus is gone with the panel.
  useEffect(() => {
    if (done) line.current?.focus();
  }, [done]);

  function refuse(why: MessageKey) {
    setError(why);
    box.current?.focus();
  }

  async function send() {
    if (busy) return;
    setBusy('send');
    setFailure(null);
    setError(null);
    try {
      await myAccountApi.sendEmailCode();
      setSent(true);
      setCode('');
      box.current?.focus();
    } catch (err) {
      if (!onAuthLost(err)) setFailure(SEND_FAILED[codeOf(err)] ?? genericErrorKey(err));
    } finally {
      setBusy(null);
    }
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setFailure(null);
    setError(null);
    if (code.length < CODE_LENGTH) return refuse(code ? 'account.email.wrong' : 'form.required');
    setBusy('confirm');
    try {
      await myAccountApi.confirmEmail(code);
      setDone(true);
      onConfirmed();
    } catch (err) {
      if (onAuthLost(err)) return;
      if (codeOf(err) === 'EMAIL_CODE_WRONG') refuse('account.email.wrong');
      else setFailure(genericErrorKey(err));
    } finally {
      setBusy(null);
    }
  }

  return (
    <>
      {/* Here from the start, so a screen reader speaks it when it is filled. */}
      <p ref={line} role="status" tabIndex={-1} className={done ? 'notice notice-accent' : 'email-line'}>
        {done ? t('account.email.done') : ''}
      </p>
      {!done && (
        <section className="panel" aria-labelledby="account-email">
          <h2 id="account-email" className="panel-title">
            {t('account.email.title')}
          </h2>
          <p className="account-changed">
            <T k="account.email.text" vars={{ email: <bdi dir="ltr">{email}</bdi> }} />
          </p>
          <form onSubmit={submit} noValidate className="account-form" aria-busy={busy !== null || undefined}>
            {failure && (
              <p className="form-error" role="alert">
                {t(failure)}
              </p>
            )}
            {/* Not disabled while they work, so the focus stays; a second tap does nothing. */}
            <button
              type="button"
              className={`btn ${sent ? 'btn-secondary' : 'btn-primary'} account-submit`}
              aria-busy={busy === 'send' || undefined}
              onClick={() => void send()}
            >
              {t(sent ? 'account.email.sendAgain' : 'account.email.send')}
            </button>
            <Field
              label={t('account.email.code')}
              error={error && t(error)}
              inputClassName="auth-input--code"
              input={{
                ref: box,
                name: 'code',
                value: code,
                onChange: (e) => setCode(toWesternDigits(e.target.value).replace(/\D/g, '').slice(0, CODE_LENGTH)),
                inputMode: 'numeric',
                autoComplete: 'one-time-code',
                dir: 'ltr',
                readOnly: busy === 'confirm',
              }}
            />
            <button
              type="submit"
              className={`btn ${sent ? 'btn-primary' : 'btn-secondary'} account-submit`}
              aria-busy={busy === 'confirm' || undefined}
            >
              {t('account.email.confirm')}
            </button>
          </form>
          <p className="text-muted account-note account-email-help">{t('account.email.notMine')}</p>
        </section>
      )}
    </>
  );
}
