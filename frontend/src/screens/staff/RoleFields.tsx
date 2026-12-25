import { useId } from 'react';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import type { StaffType } from '../../lib/jwt';
import { ROLE_ORDER } from './StaffLayout';

export interface RoleErrors {
  roles?: MessageKey;
  specialty?: MessageKey;
}

/** What is wrong with the roles chosen: at least one, and a doctor has a specialty. */
export function roleErrors(roles: StaffType[], specialty: string): RoleErrors {
  return {
    ...(roles.length === 0 && { roles: 'staffAdmin.form.noRole' as const }),
    ...(roles.includes('DOCTOR') && !specialty.trim() && { specialty: 'form.specialty' as const }),
  };
}

/** The roles as checkboxes, and the specialty once Doctor is ticked. Part of a `.form-grid`. */
export function RoleFields({
  roles,
  specialty,
  errors,
  specialtyHint,
  onRoles,
  onSpecialty,
}: {
  roles: StaffType[];
  specialty: string;
  errors: RoleErrors;
  specialtyHint?: string;
  onRoles: (roles: StaffType[]) => void;
  onSpecialty: (specialty: string) => void;
}) {
  const { t } = useI18n();
  const id = useId();
  const describedBy = [specialtyHint && `${id}-hint`, errors.specialty && `${id}-err`].filter(Boolean).join(' ');
  return (
    <>
      <fieldset className="checks span-2" aria-invalid={errors.roles ? true : undefined}>
        <legend>{t('staffAdmin.form.roles')}</legend>
        {ROLE_ORDER.map((role) => (
          <label key={role} className="check">
            <input
              type="checkbox"
              checked={roles.includes(role)}
              onChange={(e) => onRoles(ROLE_ORDER.filter((r) => (r === role ? e.target.checked : roles.includes(r))))}
            />
            {t(`role.${role}`)}
          </label>
        ))}
      </fieldset>
      <span className="field-hint span-2">{t('staffAdmin.form.rolesHint')}</span>
      {errors.roles && <span className="field-error span-2">{t(errors.roles)}</span>}
      {roles.includes('DOCTOR') && (
        <div className="field span-2">
          <label className="field-label" htmlFor={id}>
            {t('staffAdmin.form.specialty')}
          </label>
          <input
            id={id}
            className="input"
            value={specialty}
            maxLength={100}
            onChange={(e) => onSpecialty(e.target.value)}
            aria-invalid={errors.specialty ? true : undefined}
            aria-describedby={describedBy || undefined}
          />
          {specialtyHint && (
            <span id={`${id}-hint`} className="field-hint">
              {specialtyHint}
            </span>
          )}
          {errors.specialty && (
            <span id={`${id}-err`} className="field-error">
              {t(errors.specialty)}
            </span>
          )}
        </div>
      )}
    </>
  );
}
