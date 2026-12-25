import type { ClinicStatus, FirstAdminStatus } from '../../api/platform';
import type { LicenceState } from '../../api/platformDoctors';
import { useI18n } from '../../i18n/I18n';

const STATUS_TONE: Record<ClinicStatus, string> = {
  PENDING: 'tag-status-pending',
  VERIFIED: 'tag-status-ok',
  REJECTED: 'tag-status-bad',
  SUSPENDED: 'tag-status-muted',
};

export function ClinicStatusTag({ status }: { status: ClinicStatus }) {
  const { t } = useI18n();
  return <span className={`tag-status ${STATUS_TONE[status]}`}>{t(`platform.status.${status}`)}</span>;
}

const LICENCE_TONE: Record<LicenceState, string> = {
  PENDING: 'tag-status-pending',
  VERIFIED: 'tag-status-ok',
  REJECTED: 'tag-status-bad',
  WITHDRAWN: 'tag-status-bad',
  REPLACED: 'tag-status-muted',
};

export function LicenceStateTag({ state }: { state: LicenceState }) {
  const { t } = useI18n();
  return <span className={`tag-status ${LICENCE_TONE[state]}`}>{t(`doctors.status.${state}`)}</span>;
}

const ADMIN_TONE: Record<FirstAdminStatus, string> = {
  INVITED: 'tag-status-pending',
  INVITE_EXPIRED: 'tag-status-bad',
  JOINED: 'tag-status-ok',
  NONE: 'tag-status-muted',
};

export function FirstAdminTag({ status }: { status: FirstAdminStatus }) {
  const { t } = useI18n();
  return <span className={`tag-status ${ADMIN_TONE[status]}`}>{t(`platform.admin.${status}`)}</span>;
}
