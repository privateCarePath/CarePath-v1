import { useEffect, useRef } from 'react';
import { useI18n } from '../i18n/I18n';
import { toWesternDigits } from '../lib/normalize';
import { Field } from './auth';

export const CODE_LENGTH = 6;

/**
 * One input, not six boxes: works on basic browsers, takes paste and SMS autofill.
 * Accepts ٠–٩ and maps them to 0–9. Calls onComplete once the code reaches 6 digits.
 */
export function CodeField({
  value,
  onChange,
  onComplete,
  invalid,
  disabled,
  focusKey,
}: {
  value: string;
  onChange(value: string): void;
  onComplete?(value: string): void;
  invalid?: boolean;
  disabled?: boolean;
  /** Changing this refocuses the input (after a failed attempt). */
  focusKey?: unknown;
}) {
  const { t } = useI18n();
  const ref = useRef<HTMLInputElement>(null);

  useEffect(() => {
    ref.current?.focus();
  }, [focusKey]);

  return (
    <Field
      label={t('recovery.code.label')}
      invalid={invalid}
      inputClassName="auth-input--code"
      input={{
        ref,
        name: 'code',
        value,
        dir: 'ltr',
        inputMode: 'numeric',
        autoComplete: 'one-time-code',
        readOnly: disabled,
        onChange: (e) => {
          const digits = toWesternDigits(e.target.value).replace(/\D/g, '').slice(0, CODE_LENGTH);
          onChange(digits);
          if (digits.length === CODE_LENGTH && digits !== value) onComplete?.(digits);
        },
      }}
    />
  );
}
