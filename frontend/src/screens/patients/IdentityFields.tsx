import { useId } from 'react';
import type { IdType } from '../../api/patients';
import { T, useI18n } from '../../i18n/I18n';
import { sexKey } from './shared';
import { TextField } from './TextField';
import type { PersonState } from './usePerson';

/**
 * Who the patient is: national ID (birth date and sex read from the number) or passport (with the
 * 21-or-older tick), then name and mobile. An ID that says another sex than `sexOnFile` may be someone
 * else's, and the server would replace the sex without a word.
 */
export function IdentityFields({ person, sexOnFile = null }: { person: PersonState; sexOnFile?: string | null }) {
  const { t } = useI18n();
  const type = useId();
  const { form, change, errors, decoded, minor, minorMessage } = person;
  const preview = decoded ? sexKey(decoded.sex) : null;
  const onFile = sexKey(sexOnFile);
  const choice = (value: IdType, label: string) => (
    <label className="check">
      <input type="radio" name={type} checked={form.idType === value} onChange={() => change({ idType: value })} />
      {label}
    </label>
  );

  return (
    <>
      <fieldset className="checks span-2">
        <legend>{t('patients.form.idType')}</legend>
        {choice('NATIONAL_ID', t('patients.form.idNational'))}
        {choice('PASSPORT', t('patients.form.idPassport'))}
      </fieldset>

      {form.idType === 'NATIONAL_ID' ? (
        <TextField
          key="nid"
          label="patients.form.nationalId"
          error={errors.nid}
          dir="ltr"
          inputMode="numeric"
          autoComplete="off"
          value={form.nid}
          maxLength={20}
          onChange={(e) => change({ nid: e.target.value })}
        >
          <span className="field-hint">{t('patients.form.nationalIdHint')}</span>
          {decoded && preview && (
            <span className="field-hint nid-preview">
              <T k="patients.form.preview" vars={{ date: decoded.birthDate, sex: t(preview) }} />
            </span>
          )}
          {!minor && preview && onFile && preview !== onFile && (
            <p className="notice notice-warn nid-notice" role="alert">
              {t(preview === 'patients.sex.M' ? 'patients.noId.idMaleFileFemale' : 'patients.noId.idFemaleFileMale')}
            </p>
          )}
          {minor && <p className="notice notice-warn nid-notice">{t(minorMessage)}</p>}
        </TextField>
      ) : (
        <>
          <TextField
            key="passport"
            label="patients.form.passport"
            error={errors.passport}
            dir="ltr"
            autoCapitalize="characters"
            autoComplete="off"
            spellCheck={false}
            value={form.passport}
            maxLength={30}
            onChange={(e) => change({ passport: e.target.value })}
          />
          <div className="span-2">
            <label className="check">
              <input
                type="checkbox"
                checked={form.adult}
                onChange={(e) => change({ adult: e.target.checked })}
                aria-invalid={errors.adult ? true : undefined}
              />
              {t('patients.form.adult')}
            </label>
            {errors.adult && <span className="field-error">{t(errors.adult)}</span>}
          </div>
        </>
      )}

      <TextField
        label="patients.form.name"
        error={errors.name}
        value={form.name}
        maxLength={200}
        onChange={(e) => change({ name: e.target.value })}
      />
      <TextField
        label="patients.form.phone"
        error={errors.phone}
        dir="ltr"
        inputMode="tel"
        value={form.phone}
        maxLength={20}
        onChange={(e) => change({ phone: e.target.value })}
      />
    </>
  );
}
