import { useI18n } from '../../i18n/I18n';

/** A patient's name, isolated from the text around it, or "Unidentified" while nobody knows it. */
export function PatientName({ name }: { name: string | null }) {
  const { t } = useI18n();
  return name === null ? <>{t('patients.noId.unidentified')}</> : <bdi>{name}</bdi>;
}
