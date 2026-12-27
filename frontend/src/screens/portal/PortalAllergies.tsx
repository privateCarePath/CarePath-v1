import { useEffect, useState } from 'react';
import { portalApi, type PortalAllergies as ClinicAllergies } from '../../api/portal';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDate } from '../../lib/dates';
import { usePortalSession } from '../../state/portalSession';
import { readErrorKey } from './shared';

type Load = { state: 'loading' } | { state: 'failed'; why: MessageKey } | { state: 'ready'; clinics: ClinicAllergies[] };

/** What each linked clinic has written about the patient's allergies. A failed read says that it isn't "none". */
export function PortalAllergies() {
  const { t } = useI18n();
  const { guard } = usePortalSession();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    setLoad({ state: 'loading' });
    guard(() => portalApi.allergies()).then(
      (clinics) => current && setLoad({ state: 'ready', clinics }),
      (err: unknown) => current && setLoad({ state: 'failed', why: readErrorKey(err, 'allergies.notLoaded') }),
    );
    return () => {
      current = false;
    };
  }, [guard, attempt]);

  // Every clinic was unlinked since the page was opened: an empty block could be read as "none".
  if (load.state === 'ready' && load.clinics.length === 0) return null;
  return (
    <section className="panel" aria-labelledby="portal-allergies">
      <h2 id="portal-allergies" className="panel-title">
        {t('portal.allergies.title')}
      </h2>
      {load.state === 'loading' && <Skeleton rows={1} />}
      {load.state === 'failed' && <ErrorRetry message={t(load.why)} onRetry={() => setAttempt((n) => n + 1)} />}
      {load.state === 'ready' && (
        <>
          <ul className="visit-list">
            {load.clinics.map((clinic, i) => (
              <li key={i}>
                <article className="visit">
                  <p className="portal-visit-label">
                    <bdi>{clinic.clinic}</bdi>
                  </p>
                  <Answer of={clinic} />
                </article>
              </li>
            ))}
          </ul>
          <p className="portal-allergies-wrong">{t('portal.allergies.wrong')}</p>
        </>
      )}
    </section>
  );
}

function Answer({ of }: { of: ClinicAllergies }) {
  const { t } = useI18n();
  if (of.state === 'NOT_RECORDED') return <p className="portal-allergy text-muted">{t('portal.allergies.nothing')}</p>;
  if (of.state === 'NONE_KNOWN') {
    return (
      <p className="portal-allergy">
        <strong>{t('allergies.noneKnown')}</strong>
        <Written at={of.noneKnownAt} />
      </p>
    );
  }
  return of.allergies.map((line, i) => (
    <p key={i} className="portal-allergy">
      <span className="allergy-words">
        <strong>
          <bdi>{line.substance}</bdi>
        </strong>
        {line.reaction && (
          <>
            {' · '}
            <bdi>{line.reaction}</bdi>
          </>
        )}
      </span>
      <Written at={line.recordedAt} />
    </p>
  ));
}

function Written({ at }: { at: string | null }) {
  const { t, locale } = useI18n();
  if (!at) return null;
  return <span className="text-muted portal-allergy-date">{t('portal.allergies.written', { date: formatDate(at, locale) })}</span>;
}
