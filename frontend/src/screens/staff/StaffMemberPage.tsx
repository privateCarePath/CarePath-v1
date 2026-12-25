import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { Link, Navigate, useNavigate, useParams } from 'react-router-dom';
import { clinicAdminApi, type StaffMember } from '../../api/clinicAdmin';
import { IconArrowBack } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { codeOf } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { useStaffSession } from '../../state/staffSession';
import { useAuthLost } from '../patients/shared';
import { NewPasswordLinkDialog } from './NewPasswordLinkDialog';
import { sortRoles } from './people';
import { RemoveStaffDialog } from './RemoveStaffDialog';
import { LIST_CHANGED } from './StaffAdmin';

const LIST = '/staff/team';

/**
 * One staff member, for the clinic's administrators: who they are, since when, how many visits they
 * recorded, a new password link and removal. While the clinic waits for review it isn't there.
 */
export function StaffMemberPage() {
  const { personId = '' } = useParams();
  const { clinicPending } = useStaffSession();
  if (clinicPending || !/^[1-9]\d{0,14}$/.test(personId)) return <Navigate to={LIST} replace />;
  // A page of its own per person: a late answer about one never lands under another.
  return <Member key={personId} personId={Number(personId)} />;
}

function Member({ personId }: { personId: number }) {
  const { t, locale } = useI18n();
  const navigate = useNavigate();
  const onAuthLost = useAuthLost();
  const { session } = useStaffSession();
  const [member, setMember] = useState<StaffMember | null>(null);
  const [failed, setFailed] = useState(false);
  const [open, setOpen] = useState<'link' | 'remove' | null>(null);

  const load = useCallback(async () => {
    setFailed(false);
    try {
      setMember(await clinicAdminApi.person(personId));
    } catch (err) {
      if (onAuthLost(err)) return;
      if (codeOf(err) === 'STAFF_ROLE_NOT_FOUND') navigate(LIST, { replace: true, state: LIST_CHANGED });
      else setFailed(true);
    }
  }, [personId, navigate, onAuthLost]);

  useEffect(() => void load(), [load]);

  const back = (
    <Link to={LIST} className="back-link">
      <IconArrowBack />
      <span>{t('staffAdmin.title')}</span>
    </Link>
  );
  if (!member) {
    return (
      <>
        <div className="page-head">{back}</div>
        {failed ? <ErrorRetry onRetry={() => void load()} /> : <Skeleton rows={3} />}
      </>
    );
  }

  const roles = sortRoles(member.roles.map((r) => r.staffType));
  const specialty = member.roles.find((r) => r.specialty)?.specialty;
  const joined = member.roles.map((r) => r.joinedAt).sort()[0];
  const details: [string, ReactNode][] = [
    [t('staffAdmin.form.email'), <bdi dir="ltr">{member.email}</bdi>],
    ...(specialty ? [[t('staffAdmin.form.specialty'), <bdi>{specialty}</bdi>] as [string, ReactNode]] : []),
    ...(member.licenceStatus
      ? [[t('staffMember.licence'), t(`staffMember.licence.${member.licenceStatus}`)] as [string, ReactNode]]
      : []),
    [t('staffAdmin.col.joined'), formatDate(joined, locale)],
    ...(roles.includes('DOCTOR') || member.visitsRecorded > 0
      ? [
          [
            t('staffMember.visits'),
            member.lastVisitAt
              ? t('staffMember.visitsValue', { n: member.visitsRecorded, date: formatDate(member.lastVisitAt, locale) })
              : t('staffMember.noVisits'),
          ] as [string, ReactNode],
        ]
      : []),
  ];

  return (
    <>
      <PageHead
        above={back}
        title={<bdi>{member.fullName}</bdi>}
        intro={roles.map((r) => t(`role.${r}`)).join(' · ')}
        action={
          member.self ? (
            <Link to="/staff/account" className="btn btn-secondary">
              {t('staffMember.ownPassword')}
            </Link>
          ) : (
            <>
              <button type="button" className="btn btn-secondary" onClick={() => setOpen('link')}>
                {t('staffMember.link')}
              </button>
              <button type="button" className="btn btn-danger-outline" onClick={() => setOpen('remove')}>
                {t('staffAdmin.remove')}
              </button>
            </>
          )
        }
      />
      <div className="page-panels">
        <section className="panel" aria-label={member.fullName}>
          <dl className="detail-grid">
            {details.map(([label, value]) => (
              <div key={label} className="detail-row">
                <dt>{label}</dt>
                <dd>{value}</dd>
              </div>
            ))}
          </dl>
        </section>
      </div>

      {open === 'link' && (
        <NewPasswordLinkDialog
          personId={personId}
          fullName={member.fullName}
          clinicName={session?.facility.name ?? ''}
          onClose={(stale) => {
            setOpen(null);
            if (stale) void load();
          }}
        />
      )}
      <RemoveStaffDialog
        person={open === 'remove' ? member : null}
        onAuthLost={onAuthLost}
        onClose={(changed) => {
          setOpen(null);
          if (changed) navigate(LIST, { replace: true });
        }}
      />
    </>
  );
}
