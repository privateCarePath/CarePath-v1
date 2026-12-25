import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { licenceApi, SYNDICATES, type MyLicence, type Syndicate } from '../../api/licence';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Field } from '../../components/auth';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { toWesternDigits } from '../../lib/normalize';
import { useStaffSession } from '../../state/staffSession';

/** The server's own rule (LIC-7): 3 to 12 letters or digits, so a national ID is never sent. */
const NUMBER = /^(?:[ -]*[0-9A-Za-z]){3,12}[ -]*$/;

/**
 * A doctor's licence check: the number they send, and what CarePath decided. A number that waits can be
 * changed; a verified one can't.
 */
export function LicencePanel({ onAuthLost }: { onAuthLost: (err: unknown) => boolean }) {
  const { t, locale } = useI18n();
  const { licence, licenceIs } = useStaffSession();
  const line = useRef<HTMLParagraphElement>(null);
  const change = useRef<HTMLButtonElement>(null);
  const [mine, setMine] = useState<MyLicence | null>(null);
  const [failed, setFailed] = useState(false);
  const [changing, setChanging] = useState(false);
  /** What had the focus is gone: where it goes once the panel shows again. */
  const [focus, setFocus] = useState<'line' | 'change' | null>(null);

  useEffect(() => {
    if (!focus) return;
    (focus === 'line' ? line : change).current?.focus();
    setFocus(null);
  }, [focus]);

  const show = useCallback(
    (licence: MyLicence) => {
      setMine(licence);
      setChanging(false);
      licenceIs(licence.status);
    },
    [licenceIs],
  );

  const load = useCallback(async () => {
    setFailed(false);
    try {
      show(await licenceApi.mine());
      return true;
    } catch (err) {
      if (!onAuthLost(err)) setFailed(true);
      return false;
    }
  }, [show, onAuthLost]);
  useEffect(() => void load(), [load]);

  const settled = mine && (mine.status === 'VERIFIED' || (mine.status === 'PENDING' && !changing));

  // The strip above asks again on each page change, so it can know of a decision first. Not over an open form.
  const shown = settled ? mine.status : null;
  useEffect(() => {
    if (shown && licence && licence !== shown) void load();
  }, [shown, licence, load]);

  const day = (at: string | null) => (at ? formatDate(at, locale) : '');
  const verdict = mine && (
    <p ref={line} tabIndex={-1} className="account-changed">
      {mine.status === 'NOT_SENT' && t('licence.note')}
      {mine.status === 'PENDING' && t('licence.waiting', { date: day(mine.sentAt) })}
      {mine.status === 'VERIFIED' && t('licence.verified', { date: day(mine.decidedAt) })}
      {mine.status === 'REJECTED' && <T k="licence.rejected" vars={{ reason: <bdi>{mine.reason}</bdi> }} />}
      {mine.status === 'WITHDRAWN' && <T k="licence.withdrawn" vars={{ reason: <bdi>{mine.reason}</bdi> }} />}
    </p>
  );

  return (
    <section className="panel" aria-labelledby="account-licence">
      <h2 id="account-licence" className="panel-title">
        {t('licence.title')}
      </h2>
      {verdict}
      {!mine && (failed ? <ErrorRetry onRetry={() => void load()} /> : <Skeleton rows={2} />)}
      {settled && (
        <>
          <dl className="detail-grid">
            <div className="detail-row">
              <dt>{t('licence.syndicate')}</dt>
              <dd>{mine.syndicate && t(`syndicate.${mine.syndicate}`)}</dd>
            </div>
            <div className="detail-row">
              <dt>{t('licence.number')}</dt>
              <dd>
                <bdi dir="ltr">{mine.number}</bdi>
              </dd>
            </div>
          </dl>
          {mine.status === 'PENDING' && (
            <button ref={change} type="button" className="btn btn-secondary licence-change" onClick={() => setChanging(true)}>
              {t('licence.change')}
            </button>
          )}
        </>
      )}
      {mine && !settled && (
        <SendLicence
          mine={mine}
          onAuthLost={onAuthLost}
          onSent={(licence) => {
            show(licence);
            setFocus('line');
          }}
          onVerified={async () => {
            const shown = await load();
            if (shown) setFocus('line');
            return shown;
          }}
          onCancel={
            changing
              ? () => {
                  setChanging(false);
                  setFocus('change');
                }
              : undefined
          }
        />
      )}
    </section>
  );
}

function SendLicence({ mine, onAuthLost, onSent, onVerified, onCancel }: {
  /** What was sent last fills the form. */
  mine: MyLicence;
  onAuthLost: (err: unknown) => boolean;
  onSent: (licence: MyLicence) => void;
  /** The operator verified the last number while this one was typed. False when that couldn't be read. */
  onVerified: () => Promise<boolean>;
  onCancel?: () => void;
}) {
  const { t } = useI18n();
  const box = useRef<HTMLInputElement>(null);
  const [syndicate, setSyndicate] = useState<Syndicate>(mine.syndicate ?? 'DOCTORS');
  const [number, setNumber] = useState(mine.number ?? '');
  const [error, setError] = useState<MessageKey | null>(null);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  // Opened with "Change the number", which is gone now.
  const opened = onCancel !== undefined;
  useEffect(() => {
    if (opened) box.current?.focus();
  }, [opened]);

  function refuse() {
    setError('licence.badNumber');
    box.current?.focus();
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setError(null);
    setFailure(null);
    const typed = toWesternDigits(number).trim();
    if (!NUMBER.test(typed)) return refuse();
    setBusy(true);
    try {
      onSent(await licenceApi.send(syndicate, typed));
    } catch (err) {
      if (onAuthLost(err)) return;
      setBusy(false);
      const code = codeOf(err);
      if (code === 'LICENCE_VERIFIED' && (await onVerified())) return;
      if (code === 'VALIDATION_ERROR') refuse();
      // Not the general "wait a minute": the five tries come back together after an hour.
      else setFailure(code === 'RATE_LIMITED' ? 'licence.tooMany' : genericErrorKey(err));
    }
  }

  return (
    <form onSubmit={submit} noValidate className="account-form" aria-busy={busy || undefined}>
      {failure && (
        <p className="form-error" role="alert">
          {t(failure)}
        </p>
      )}
      <fieldset className="checks">
        <legend>{t('licence.syndicate')}</legend>
        {SYNDICATES.map((value) => (
          <label key={value} className="check">
            <input type="radio" name="syndicate" checked={syndicate === value} onChange={() => setSyndicate(value)} />
            {t(`syndicate.${value}`)}
          </label>
        ))}
      </fieldset>
      <Field
        label={t('licence.number')}
        help={error ? undefined : t('licence.numberHint')}
        error={error && t(error)}
        input={{
          ref: box,
          name: 'licence-number',
          value: number,
          onChange: (e) => setNumber(e.target.value),
          autoComplete: 'off',
          dir: 'ltr',
          maxLength: 40,
          readOnly: busy,
        }}
      />
      <div className="licence-actions">
        {/* Not disabled while it works, so the focus stays on it; a second tap does nothing. */}
        <button type="submit" className="btn btn-primary" aria-busy={busy || undefined}>
          {t(busy ? 'signup.review.sending' : 'licence.send')}
        </button>
        {onCancel && (
          <button type="button" className="btn btn-secondary" onClick={() => !busy && onCancel()}>
            {t('patients.visits.cancel')}
          </button>
        )}
      </div>
    </form>
  );
}
