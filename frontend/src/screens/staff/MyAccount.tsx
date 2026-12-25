import { useCallback, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { myAccountApi, type MyProfile } from '../../api/myAccount';
import { changePassword } from '../../api/staff';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { PasswordField } from '../../components/auth';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { passwordTooLong } from '../../lib/linkToken';
import { checkPassword } from '../../lib/normalize';
import { useStaffSession } from '../../state/staffSession';
import { useAuthLost } from '../patients/shared';
import { ConfirmEmail } from './ConfirmEmail';
import { LicencePanel } from './LicencePanel';
import { sortRoles } from './people';

/** Everyone's own page: their details as the clinic has them, and their password. */
export function MyAccount() {
  const { t, locale } = useI18n();
  const onAuthLost = useAuthLost();
  const { emailConfirmed, staffTypes } = useStaffSession();
  const [me, setMe] = useState<MyProfile | null>(null);
  const [failed, setFailed] = useState(false);

  const load = useCallback(async () => {
    setFailed(false);
    try {
      const profile = await myAccountApi.profile();
      setMe(profile);
      if (profile.emailConfirmed) emailConfirmed();
    } catch (err) {
      if (!onAuthLost(err)) setFailed(true);
    }
  }, [onAuthLost, emailConfirmed]);
  useEffect(() => void load(), [load]);

  if (!me) {
    return (
      <>
        <PageHead title={t('account.title')} />
        {failed ? <ErrorRetry onRetry={() => void load()} /> : <Skeleton rows={3} />}
      </>
    );
  }

  const roles = sortRoles(me.roles.map((r) => r.staffType)).map((type) => me.roles.find((r) => r.staffType === type)!);
  const details: [string, ReactNode][] = [
    [t('staffAdmin.col.name'), <bdi>{me.fullName}</bdi>],
    [t('staffAdmin.form.email'), <bdi dir="ltr">{me.email}</bdi>],
    [t('staff.login.facilityLabel'), <bdi>{me.clinicName}</bdi>],
    [
      t('staffAdmin.form.roles'),
      roles.map((r) => (
        <div key={r.staffType}>
          {t('account.role', {
            role: r.specialty ? `${t(`role.${r.staffType}`)} (${r.specialty})` : t(`role.${r.staffType}`),
            date: formatDate(r.joinedAt, locale),
          })}
        </div>
      )),
    ],
  ];
  const date = me.passwordChangedAt && formatDate(me.passwordChangedAt, locale);

  return (
    <>
      <PageHead title={t('account.title')} />
      <div className="page-panels">
        <section className="panel" aria-label={t('account.title')}>
          <dl className="detail-grid">
            {details.map(([label, value]) => (
              <div key={label} className="detail-row">
                <dt>{label}</dt>
                <dd>{value}</dd>
              </div>
            ))}
          </dl>
        </section>

        {staffTypes.includes('DOCTOR') && <LicencePanel onAuthLost={onAuthLost} />}

        {me.emailConfirmed === false && <ConfirmEmail email={me.email} onAuthLost={onAuthLost} onConfirmed={emailConfirmed} />}

        <section className="panel" aria-labelledby="account-password">
          <h2 id="account-password" className="panel-title">
            {t('auth.login.passwordLabel')}
          </h2>
          {date && (
            <p className="account-changed">
              {me.passwordLinkBy ? t('account.changedByLink', { date, name: me.passwordLinkBy }) : t('account.changed', { date })}
            </p>
          )}
          {date && me.passwordLinkBy && <p className="notice notice-warn">{t('account.notAsked')}</p>}
          <ChangePassword
            onAuthLost={onAuthLost}
            onChanged={() => setMe({ ...me, passwordChangedAt: new Date().toISOString(), passwordLinkBy: null })}
          />
        </section>
      </div>
    </>
  );
}

type FieldName = 'current' | 'next' | 'again';
type Errors = Partial<Record<FieldName, MessageKey>>;
const EMPTY = { current: '', next: '', again: '' };
const ORDER: FieldName[] = ['current', 'next', 'again'];

function check(form: typeof EMPTY): Errors {
  const errors: Errors = {};
  if (!form.current) errors.current = 'form.required';
  const short = checkPassword(form.next);
  if (short) errors.next = `signup.err.${short}` as MessageKey;
  else if (passwordTooLong(form.next)) errors.next = 'staff.invite.tooLong';
  else if (form.next !== form.again) errors.again = 'recovery.password.mismatch';
  return errors;
}

/** The passwords live only here, until they are sent or the page is left (STP-8, STP-13). */
function ChangePassword({ onAuthLost, onChanged }: { onAuthLost: (err: unknown) => boolean; onChanged: () => void }) {
  const { t } = useI18n();
  const boxes = { current: useRef<HTMLInputElement>(null), next: useRef<HTMLInputElement>(null), again: useRef<HTMLInputElement>(null) };
  const [form, setForm] = useState(EMPTY);
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);

  function refuse(found: Errors) {
    setErrors(found);
    const first = ORDER.find((name) => found[name]);
    if (first) boxes[first].current?.focus();
    return first !== undefined;
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setFailure(null);
    setDone(false);
    if (refuse(check(form))) return;

    setBusy(true);
    try {
      await changePassword(form.current, form.next);
      setForm(EMPTY);
      setDone(true);
      onChanged();
    } catch (err) {
      if (onAuthLost(err)) return;
      if (codeOf(err) === 'CURRENT_PASSWORD_WRONG') refuse({ current: 'account.password.wrong' });
      // Not the general "wait a minute": the five tries come back together after ten.
      else if (codeOf(err) === 'RATE_LIMITED') setFailure('account.password.tooMany');
      else setFailure(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  const field = (name: FieldName, label: MessageKey, help?: MessageKey) => (
    <PasswordField
      label={t(label)}
      help={help && !errors[name] ? t(help) : undefined}
      error={errors[name] && t(errors[name])}
      input={{
        ref: boxes[name],
        name: `${name}-password`,
        value: form[name],
        onChange: (e) => setForm({ ...form, [name]: e.target.value }),
        autoComplete: name === 'current' ? 'current-password' : 'new-password',
        readOnly: busy,
      }}
    />
  );

  return (
    <form onSubmit={submit} noValidate className="account-form" aria-busy={busy || undefined}>
      {failure && (
        <p className="form-error" role="alert">
          {t(failure)}
        </p>
      )}
      {field('current', 'account.password.current')}
      {field('next', 'recovery.password.new', 'recovery.password.rule')}
      {field('again', 'account.password.again')}
      <p className="text-muted account-note">{t('account.password.note')}</p>
      {/* Not disabled while it works, so the focus stays on it; a second tap does nothing. */}
      <button type="submit" className="btn btn-primary account-submit" aria-busy={busy || undefined}>
        {t(busy ? 'patients.edit.saving' : 'account.password.submit')}
      </button>
      <p role="status" className="account-done">
        {done ? t('account.password.done') : ''}
      </p>
    </form>
  );
}
