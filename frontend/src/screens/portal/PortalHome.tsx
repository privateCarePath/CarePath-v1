import { Fragment, useCallback, useEffect, useState } from 'react';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDate } from '../../lib/dates';
import { usePortalSession } from '../../state/portalSession';
import { PortalAllergies } from './PortalAllergies';
import { PortalVisits } from './PortalVisits';

/** What the patient sees first: who they are, their identity check, the clinics linked to them, their allergies and their visits. */
export function PortalHome() {
  const { t, locale } = useI18n();
  const { profile, loadProfile } = usePortalSession();
  const [failed, setFailed] = useState(false);

  const load = useCallback(() => {
    setFailed(false);
    loadProfile().catch(() => setFailed(true));
  }, [loadProfile]);
  useEffect(load, [load]);

  if (failed) return <ErrorRetry onRetry={load} />;
  if (!profile) return <Skeleton rows={2} />;

  /** A sentence with one name in it, isolated so a name in the other script keeps its place. */
  const withName = (key: MessageKey, name: string, vars: Record<string, string> = {}) => {
    const [before, after] = t(key, vars).split('{name}');
    return (
      <Fragment>
        {before}
        <bdi>{name}</bdi>
        {after}
      </Fragment>
    );
  };

  return (
    <>
      <PageHead title={profile.fullName ? withName('portal.home.title', profile.fullName) : t('portal.home.welcome')} />
      {profile.identityVerified && (
        <p className="portal-identity">
          {profile.identityVerifiedAt && profile.identityVerifiedClinic
            ? withName('portal.home.identity', profile.identityVerifiedClinic, {
                date: formatDate(profile.identityVerifiedAt, locale),
              })
            : t('portal.home.identityOnly')}
        </p>
      )}
      <div className="portal-home">
        <section className="panel" aria-labelledby="portal-clinics">
          <h2 id="portal-clinics" className="panel-title">
            {t('portal.home.clinics')}
          </h2>
          {profile.clinics.length === 0 ? (
            <p className="text-muted">{t('portal.home.noClinics')}</p>
          ) : (
            <ul className="portal-clinics">
              {profile.clinics.map((c) => (
                <li key={c.id}>
                  <bdi>{c.name}</bdi>
                </li>
              ))}
            </ul>
          )}
        </section>
        {profile.clinics.length > 0 && <PortalAllergies />}
        <section className="panel" aria-labelledby="portal-visits">
          <h2 id="portal-visits" className="panel-title">
            {t('portal.home.visits')}
          </h2>
          <PortalVisits />
        </section>
      </div>
    </>
  );
}
