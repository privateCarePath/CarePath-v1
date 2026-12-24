import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { clinicAdminApi, type FormerPerson, type PendingInvite, type RosterEntry } from '../../api/clinicAdmin';
import { ApiError } from '../../api/http';
import type { InviteLink } from '../../api/platform';
import { DataTable, type Column } from '../../components/admin/DataTable';
import { Dialog } from '../../components/admin/Dialog';
import { IconMessageOff, IconUserPlus } from '../../components/admin/Icons';
import { InviteLinkPanel } from '../../components/admin/InviteLinkPanel';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Tabs } from '../../components/admin/Tabs';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { genericErrorKey } from '../../lib/apiErrors';
import { formatDate, hoursLeft } from '../../lib/dates';
import { useStaffSession } from '../../state/staffSession';
import { InviteAgainPanel } from './InviteAgainPanel';
import { InviteStaffPanel } from './InviteStaffPanel';
import { groupInvites, groupRoster, sortRoles, type InvitedPerson, type StaffPerson } from './people';
import { RemoveStaffDialog } from './RemoveStaffDialog';

type Tab = 'active' | 'invites' | 'former';

/** What a page about someone who is not on the staff any more hands over when it leads back here. */
export const LIST_CHANGED = 'staff-list-changed';

/**
 * The clinic admin's Staff page: who is active, who is invited, who used to work here; invite, re-send,
 * cancel, remove, invite again. While the clinic waits for review only the first two are there, and a
 * name leads nowhere.
 */
export function StaffAdmin() {
  const { t, locale } = useI18n();
  const navigate = useNavigate();
  const { state } = useLocation();
  const { session, signOut, clinicPending } = useStaffSession();
  const me = session?.user?.id ?? null;
  const clinicName = session?.facility.name ?? '';

  const [tab, setTab] = useState<Tab>('active');
  const [roster, setRoster] = useState<RosterEntry[] | null>(null);
  const [pending, setPending] = useState<PendingInvite[] | null>(null);
  /** Null until it is read, and when only this list could not be. */
  const [former, setFormer] = useState<FormerPerson[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [inviting, setInviting] = useState(false);
  const [removing, setRemoving] = useState<StaffPerson | null>(null);
  const [again, setAgain] = useState<FormerPerson | null>(null);
  const [link, setLink] = useState<{ link: InviteLink } | null>(null);
  const [busyCard, setBusyCard] = useState<string | null>(null);
  const [notice, setNotice] = useState<MessageKey | null>(state === LIST_CHANGED ? 'staffAdmin.changed' : null);

  // Said once: a reload of this page doesn't say it again.
  useEffect(() => {
    if (state === LIST_CHANGED) navigate('.', { replace: true });
  }, [state, navigate]);

  /** A 401 that survived the refresh: the session is gone, so leave for the sign-in. */
  const onAuthLost = useCallback(
    (err: unknown) => {
      if (err instanceof ApiError && err.status === 401) {
        void signOut().then(() => navigate('/staff/login', { replace: true }));
        return true;
      }
      return false;
    },
    [signOut, navigate],
  );

  const load = useCallback(() => {
    setFailed(false);
    const readFormer = clinicPending
      ? null
      : clinicAdminApi.former().catch((err) => {
          if (err instanceof ApiError && err.status === 401) throw err;
          return null;
        });
    Promise.all([clinicAdminApi.roster(), clinicAdminApi.pending(), readFormer])
      .then(([r, p, f]) => {
        setRoster(r);
        setPending(p);
        setFormer(f);
      })
      .catch((err) => {
        if (!onAuthLost(err)) setFailed(true);
      });
  }, [onAuthLost, clinicPending]);

  useEffect(load, [load]);

  const people = useMemo(() => (roster ? groupRoster(roster) : []), [roster]);
  const invited = useMemo(() => (pending ? groupInvites(pending) : []), [pending]);
  const loaded = roster !== null && pending !== null;

  async function resend(person: InvitedPerson) {
    if (busyCard || person.userId === null) return;
    setBusyCard(person.key);
    setNotice(null);
    try {
      setLink({ link: await clinicAdminApi.reinvite(person.userId) });
    } catch (err) {
      if (!onAuthLost(err)) setNotice(genericErrorKey(err));
    } finally {
      setBusyCard(null);
    }
  }

  async function cancel(person: InvitedPerson) {
    if (busyCard) return;
    setBusyCard(person.key);
    setNotice(null);
    try {
      for (const grant of person.grants) await clinicAdminApi.cancel(grant.staffRoleId);
    } catch (err) {
      if (onAuthLost(err)) return;
      setNotice('staffAdmin.cancelFailed');
    } finally {
      setBusyCard(null);
      load();
    }
  }

  const roles = (list: StaffPerson['roles']) => list.map((r) => t(`role.${r}`)).join(' · ');

  const columns: Column<StaffPerson>[] = [
    {
      key: 'name',
      label: t('staffAdmin.col.name'),
      className: 'col-strong',
      render: (p) => (
        <>
          {clinicPending ? (
            <span>{p.fullName}</span>
          ) : (
            <Link className="row-link" to={`/staff/team/${p.personId}`}>
              {p.fullName}
            </Link>
          )}
          {p.userId !== null && p.userId === me && <span className="role-chip role-chip-admin you-chip">{t('staffAdmin.you')}</span>}
          {p.specialty && <span className="cell-sub">{p.specialty}</span>}
        </>
      ),
    },
    { key: 'roles', label: t('staffAdmin.col.roles'), render: (p) => <span>{roles(p.roles)}</span> },
    { key: 'joined', label: t('staffAdmin.col.joined'), className: 'col-muted', render: (p) => formatDate(p.joinedAt, locale) },
    {
      key: 'actions',
      label: t('staffAdmin.col.actions'),
      className: 'col-end',
      render: (p) => (
        <button type="button" className="btn btn-sm btn-danger-outline" onClick={() => setRemoving(p)}>
          {t('staffAdmin.remove')}
        </button>
      ),
    },
  ];

  const formerColumns: Column<FormerPerson>[] = [
    { key: 'name', label: t('staffAdmin.col.name'), className: 'col-strong', render: (p) => <span>{p.fullName}</span> },
    { key: 'email', label: t('staffAdmin.form.email'), render: (p) => <bdi dir="ltr">{p.email}</bdi> },
    { key: 'roles', label: t('staffAdmin.col.roles'), render: (p) => <span>{roles(sortRoles(p.roles))}</span> },
    {
      key: 'actions',
      label: t('staffAdmin.col.actions'),
      className: 'col-end',
      render: (p) => (
        <button type="button" className="btn btn-sm btn-secondary" onClick={() => setAgain(p)}>
          {t('staffAdmin.former.invite')}
        </button>
      ),
    },
  ];

  return (
    <>
      <PageHead
        title={t('staffAdmin.title')}
        intro={<T k="staffAdmin.intro" vars={{ clinic: clinicName }} />}
        action={
          <button type="button" className="btn btn-primary" onClick={() => setInviting(true)}>
            <IconUserPlus />
            {t('staffAdmin.invite')}
          </button>
        }
      />
      <div className="tabs-bar">
        <Tabs
          label={t('staffAdmin.tabs')}
          value={tab}
          onChange={(id) => setTab(id as Tab)}
          controls="staff-list"
          items={[
            { id: 'active', label: t('staffAdmin.tab.active'), count: loaded ? people.length : undefined },
            { id: 'invites', label: t('staffAdmin.tab.invites'), count: loaded ? invited.length : undefined },
            ...(clinicPending ? [] : [{ id: 'former', label: t('staffAdmin.tab.former'), count: former?.length }]),
          ]}
        />
      </div>

      <section id="staff-list" role="tabpanel" aria-labelledby={`tab-${tab}`} className="list-region">
        {notice && (
          <p className="form-error" role="alert">
            {t(notice)}
          </p>
        )}
        {failed ? (
          <ErrorRetry onRetry={load} />
        ) : !loaded ? (
          <Skeleton />
        ) : tab === 'active' ? (
          people.length === 0 ? (
            <Empty title={t('staffAdmin.emptyActive')} body={t('staffAdmin.emptyHint')} />
          ) : (
            <DataTable caption={t('staffAdmin.tab.active')} columns={columns} rows={people} rowKey={(p) => p.key} />
          )
        ) : tab === 'former' ? (
          <>
            <p className="page-intro">{t('staffAdmin.former.intro')}</p>
            {former === null ? (
              <ErrorRetry onRetry={load} />
            ) : former.length === 0 ? (
              <Empty title={t('staffAdmin.former.empty')} />
            ) : (
              <DataTable caption={t('staffAdmin.tab.former')} columns={formerColumns} rows={former} rowKey={(p) => p.personId} />
            )}
          </>
        ) : (
          <>
            <p className="page-intro">{t('staffAdmin.invitesIntro')}</p>
            <div className="notice notice-accent invites-notice">
              <IconMessageOff />
              <div>
                <p className="notice-title">{t('staffAdmin.notice.title')}</p>
                <p>{t('staffAdmin.notice.body')}</p>
              </div>
            </div>
            {invited.length === 0 ? (
              <Empty
                title={t('staffAdmin.emptyInvites')}
                body={t('staffAdmin.emptyHint')}
                action={
                  <button type="button" className="btn btn-primary" onClick={() => setInviting(true)}>
                    <IconUserPlus />
                    {t('staffAdmin.invite')}
                  </button>
                }
              />
            ) : (
              <div className="invite-list">
                {invited.map((p) => {
                  const hours = p.inviteExpiresAt ? hoursLeft(p.inviteExpiresAt) : 0;
                  const expired = hours === 0;
                  const cardBusy = busyCard === p.key;
                  return (
                    <article key={p.key} className="invite-card" aria-label={p.fullName}>
                      <div className="invite-card-head">
                        <span className="invite-card-name">{p.fullName}</span>
                        <span className={`tag-status ${expired ? 'tag-status-muted' : 'tag-status-pending'}`}>
                          {expired ? t('staffAdmin.card.expired') : t('staffAdmin.card.notAccepted')}
                        </span>
                      </div>
                      <p className="invite-card-meta">
                        <span className="invite-card-roles">{roles(p.roles)}</span>
                        {p.specialty && <> · {p.specialty}</>}
                        {p.email && (
                          <>
                            {' · '}
                            <bdi dir="ltr">{p.email}</bdi>
                          </>
                        )}
                      </p>
                      <p className="invite-card-meta">
                        {t('staffAdmin.card.sent', { date: formatDate(p.invitedAt, locale) })}
                        {' · '}
                        {expired ? t('staffAdmin.card.expiredNote') : <T k="staffAdmin.card.expiresIn" vars={{ hours }} />}
                      </p>
                      <div className="invite-card-actions">
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          disabled={busyCard !== null || p.userId === null}
                          aria-busy={cardBusy || undefined}
                          onClick={() => void resend(p)}
                        >
                          {t('staffAdmin.card.resend')}
                        </button>
                        <button type="button" className="btn-text-danger" disabled={busyCard !== null} onClick={() => void cancel(p)}>
                          {t('staffAdmin.card.cancel')}
                        </button>
                      </div>
                    </article>
                  );
                })}
              </div>
            )}
          </>
        )}
      </section>

      <InviteStaffPanel
        open={inviting}
        clinicName={clinicName}
        onAuthLost={onAuthLost}
        onClose={(changed) => {
          setInviting(false);
          if (changed) load();
        }}
      />
      <RemoveStaffDialog
        person={removing}
        onAuthLost={onAuthLost}
        onClose={(changed) => {
          setRemoving(null);
          if (changed) load();
        }}
      />
      {again && (
        <InviteAgainPanel
          person={again}
          clinicName={clinicName}
          onAuthLost={onAuthLost}
          onClose={(changed) => {
            setAgain(null);
            if (changed) load();
          }}
        />
      )}
      <Dialog
        open={link !== null}
        variant="sheet"
        title={t('admin.invite.title')}
        onClose={() => {
          setLink(null);
          load();
        }}
      >
        {link && (
          <InviteLinkPanel
            link={link.link}
            clinicName={clinicName}
            showTitle={false}
            onClose={() => {
              setLink(null);
              load();
            }}
          />
        )}
      </Dialog>
    </>
  );
}
