import { useId, type InputHTMLAttributes, type ReactNode } from 'react';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';

/** A labelled text input; `hint` and `error` are announced with it, and `children` sit between the input and the error. */
export function TextField({
  label,
  error,
  hint,
  half = false,
  children,
  ...input
}: { label: MessageKey; error?: MessageKey; hint?: MessageKey; half?: boolean; children?: ReactNode } & Omit<
  InputHTMLAttributes<HTMLInputElement>,
  'id' | 'className'
>) {
  const { t } = useI18n();
  const id = useId();
  return (
    <div className={half ? 'field' : 'field span-2'}>
      <label className="field-label" htmlFor={id}>
        {t(label)}
      </label>
      <input
        id={id}
        className="input"
        aria-invalid={error ? true : undefined}
        aria-describedby={[hint && `${id}-hint`, error && `${id}-err`].filter(Boolean).join(' ') || undefined}
        {...input}
      />
      {hint && (
        <span id={`${id}-hint`} className="field-hint">
          {t(hint)}
        </span>
      )}
      {children}
      {error && (
        <span id={`${id}-err`} className="field-error">
          {t(error)}
        </span>
      )}
    </div>
  );
}
