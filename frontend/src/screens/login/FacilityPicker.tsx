import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { api, type Facility } from '../../api';
import { Alert, AuthFrame, PrimaryButton, SecondaryButton, Title } from '../../components/auth';
import { T, useI18n } from '../../i18n/I18n';
import { useFlow, useSignOut } from '../../state/flow';

type Load = { state: 'loading' } | { state: 'error' } | { state: 'ready'; facilities: Facility[] };

function mostRecent(list: Facility[]): Facility | undefined {
  return [...list]
    .filter((f) => f.last_used_at)
    .sort((a, b) => (b.last_used_at ?? '').localeCompare(a.last_used_at ?? ''))[0];
}

/** L2a list · L2b opening · L2c load error. Shown only when the account has 2+ active memberships. */
export function FacilityPicker() {
  const { t } = useI18n();
  const { flow, update } = useFlow();
  const signOut = useSignOut();
  const navigate = useNavigate();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [selected, setSelected] = useState<string>();
  const [opening, setOpening] = useState<Facility>();
  const token = flow.preAuthToken;

  const fetchList = useCallback(async () => {
    if (!token) return;
    setLoad({ state: 'loading' });
    try {
      const facilities = await api.facilities(token);
      setLoad({ state: 'ready', facilities });
      setSelected((mostRecent(facilities) ?? facilities[0])?.facility_id);
    } catch {
      setLoad({ state: 'error' });
    }
  }, [token]);

  useEffect(() => {
    void fetchList();
  }, [fetchList]);

  if (!token) return <Navigate to="/login" replace />;

  if (opening) {
    return (
      <AuthFrame variant="center" busy>
        <div className="auth-eyebrow">{t('auth.facility.opening')}</div>
        <h1 className="auth-title">{opening.name}</h1>
        <div className="auth-skel" aria-hidden="true" />
      </AuthFrame>
    );
  }

  const facilities = load.state === 'ready' ? load.facilities : [];
  const chosen = facilities.find((f) => f.facility_id === selected);
  const lastUsed = mostRecent(facilities)?.facility_id;

  async function enter(e: FormEvent) {
    e.preventDefault();
    if (!chosen || !token) return;
    setOpening(chosen);
    update({ openingFacility: chosen.name });
    try {
      await api.selectFacility(token, chosen.facility_id);
      navigate('/app', { replace: true });
    } catch {
      setOpening(undefined);
      setLoad({ state: 'error' });
    }
  }

  return (
    <AuthFrame busy={load.state === 'loading'}>
      <Title k="auth.facility.title" />
      {load.state === 'error' ? (
        <>
          <Alert>{t('auth.facility.loadError')}</Alert>
          <PrimaryButton type="button" onClick={() => void fetchList()}>
            {t('auth.facility.retry')}
          </PrimaryButton>
          <SecondaryButton onClick={signOut}>{t('auth.facility.signOut')}</SecondaryButton>
        </>
      ) : load.state === 'loading' ? (
        <div className="auth-skel" aria-hidden="true" />
      ) : (
        <form onSubmit={enter} className="auth-form">
          <fieldset className="auth-facilities">
            <legend className="visually-hidden">{t('auth.facility.title')}</legend>
            {facilities.map((f) => (
              <label key={f.facility_id} className="card auth-facility">
                <input
                  type="radio"
                  name="facility"
                  value={f.facility_id}
                  checked={selected === f.facility_id}
                  onChange={() => setSelected(f.facility_id)}
                />
                <span className="auth-facility__row">
                  <span className="auth-facility__name">{f.name}</span>
                  {f.facility_id === lastUsed && <span className="tag tag-accent">{t('auth.facility.lastUsed')}</span>}
                </span>
                <span className="auth-facility__meta">
                  {t(`facility.type.${f.type}`)} · {t(`role.${f.role}`)}
                </span>
              </label>
            ))}
          </fieldset>
          <PrimaryButton disabled={!chosen}>
            {chosen ? <T k="auth.facility.enter" vars={{ name: chosen.name }} /> : t('auth.login.submit')}
          </PrimaryButton>
          <div className="auth-note">{t('auth.facility.switchLater')}</div>
        </form>
      )}
    </AuthFrame>
  );
}
