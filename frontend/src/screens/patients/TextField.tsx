import { useId, type InputHTMLAttributes, type ReactNode } from 'react';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';

/** A labelled text input; `error` is announced with it, and `children` sit between the input and the error. */
export function TextField({
  label,
  error,
  half = false,
  children,
  ...input
}: { label: MessageKey; error?: MessageKey; half?: boolean; children?: ReactNode } & Omit<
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
        aria-describedby={error ? `${id}-err` : undefined}
        {...input}
      />
      {children}
      {error && (
        <span id={`${id}-err`} className="field-error">
          {t(error)}
        </span>
      )}
    </div>
  );
}
