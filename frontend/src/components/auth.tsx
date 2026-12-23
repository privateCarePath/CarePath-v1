import { useEffect, useId, useRef, useState, type InputHTMLAttributes, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { T, useI18n } from '../i18n/I18n';
import type { MessageKey } from '../i18n/messages';

export const BRAND = 'CarePath';

export function AuthFrame({
  children,
  variant,
  busy,
}: {
  children: ReactNode;
  variant?: 'login' | 'center';
  busy?: boolean;
}) {
  return (
    <main className="auth-page">
      <div className={`auth-frame${variant ? ` auth-frame--${variant}` : ''}`} aria-busy={busy || undefined}>
        {children}
      </div>
    </main>
  );
}

export function BrandBar() {
  const { locale, setLocale, t } = useI18n();
  const target = locale === 'ar' ? 'en' : 'ar';
  return (
    <div className="auth-brand">
      <bdi dir="ltr" className="auth-brand__name">
        {BRAND}
      </bdi>
      <button type="button" className="auth-linkbtn" lang={target} onClick={() => setLocale(target)}>
        {t('auth.brand.langToggle')}
      </button>
    </div>
  );
}

/** "→ رجوع" in Arabic, "← Back" in English: the arrow always points toward the reading start. */
export function BackLink({ to, label = 'auth.back' }: { to: string; label?: MessageKey }) {
  const { dir, t } = useI18n();
  return (
    <Link to={to} className="auth-back">
      <span aria-hidden="true">{dir === 'rtl' ? '→' : '←'}</span> {t(label)}
    </Link>
  );
}

export function StepBar({ back, step, total = 5 }: { back?: ReactNode; step: number; total?: number }) {
  return (
    <div className="auth-stepbar">
      {back}
      <span className="auth-stepbar__step">
        <T k="signup.step" vars={{ n: step, total }} />
      </span>
    </div>
  );
}

/** `focus` is for a view that replaced another on the same page, so a screen reader starts at its title. */
export function Title({ k, login, focus }: { k: MessageKey; login?: boolean; focus?: boolean }) {
  const { t } = useI18n();
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (focus) heading.current?.focus();
  }, [focus]);
  return (
    <h1 ref={heading} tabIndex={focus ? -1 : undefined} className={`auth-title${login ? ' auth-title--login' : ''}`}>
      {t(k)}
    </h1>
  );
}

export function Alert({ children, small, id }: { children: ReactNode; small?: boolean; id?: string }) {
  return (
    <div role="alert" id={id} className={`auth-alert${small ? ' auth-alert--sm' : ''}`}>
      {children}
    </div>
  );
}

type InputProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'id' | 'className'>;

interface FieldProps {
  label: ReactNode;
  /** Shown beside the label, e.g. the show/hide toggle. */
  labelAside?: ReactNode;
  help?: ReactNode;
  error?: ReactNode;
  /** Marks the input invalid without a message of its own (L1c: one shared alert for both fields). */
  invalid?: boolean;
  ok?: ReactNode;
  /** Live line under the input (L1b normalized preview). */
  live?: ReactNode;
  inputClassName?: string;
  input: InputProps & { ref?: React.Ref<HTMLInputElement> };
}

export function Field({ label, labelAside, help, error, invalid, ok, live, inputClassName, input }: FieldProps) {
  const id = useId();
  const helpId = `${id}-help`;
  const msgId = `${id}-msg`;
  const liveId = `${id}-live`;
  const describedBy = [help && helpId, (error || ok) && msgId, live && liveId].filter(Boolean).join(' ') || undefined;
  return (
    <div className="auth-field">
      {labelAside ? (
        <div className="auth-field__head">
          <label htmlFor={id}>{label}</label>
          {labelAside}
        </div>
      ) : (
        <label htmlFor={id}>{label}</label>
      )}
      <input
        id={id}
        className={`input auth-input${inputClassName ? ` ${inputClassName}` : ''}`}
        aria-invalid={error || invalid ? true : undefined}
        aria-describedby={describedBy}
        {...input}
      />
      {help && (
        <div id={helpId} className="auth-help">
          {help}
        </div>
      )}
      {error ? (
        <div id={msgId} className="auth-help auth-help--error">
          {error}
        </div>
      ) : ok ? (
        <div id={msgId} className="auth-help auth-help--ok">
          {ok}
        </div>
      ) : null}
      <div id={liveId} aria-live="polite">
        {live}
      </div>
    </div>
  );
}

export function PasswordField({
  label,
  help,
  error,
  invalid,
  ok,
  input,
}: Omit<FieldProps, 'labelAside' | 'inputClassName' | 'live'>) {
  const { t } = useI18n();
  const [shown, setShown] = useState(false);
  return (
    <Field
      label={label}
      help={help}
      error={error}
      invalid={invalid}
      ok={ok}
      inputClassName="auth-input--password"
      labelAside={
        <button type="button" className="auth-linkbtn" aria-pressed={shown} onClick={() => setShown((s) => !s)}>
          {shown ? t('auth.login.hidePassword') : t('auth.login.showPassword')}
        </button>
      }
      input={{ ...input, type: shown ? 'text' : 'password' }}
    />
  );
}

export function PrimaryButton({
  children,
  busy,
  ...rest
}: React.ButtonHTMLAttributes<HTMLButtonElement> & { busy?: boolean }) {
  return (
    <button
      type="submit"
      className="btn btn-primary auth-btn"
      aria-busy={busy || undefined}
      {...rest}
      disabled={rest.disabled || busy}
    >
      {children}
    </button>
  );
}

export function SecondaryButton({
  ghost,
  ...rest
}: React.ButtonHTMLAttributes<HTMLButtonElement> & { ghost?: boolean }) {
  return <button type="button" className={`btn ${ghost ? 'btn-ghost' : 'btn-secondary'} auth-btn`} {...rest} />;
}

export function ButtonLink({ to, primary, children }: { to: string; primary?: boolean; children: ReactNode }) {
  return (
    <Link to={to} className={`btn ${primary ? 'btn-primary' : 'btn-secondary'} auth-btn`}>
      {children}
    </Link>
  );
}
