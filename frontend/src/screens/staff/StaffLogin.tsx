import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { searchFacilities, StaffApiError, type FacilitySearchResult } from '../../api/staff';
import { Alert, AuthFrame, BRAND, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { T, useI18n } from '../../i18n/I18n';
import { formatCountdown } from '../../lib/normalize';
import { useCountdown } from '../../lib/useCountdown';
import { recallLastClinic, useStaffSession } from '../../state/staffSession';

/*
 * Staff sign-in against the A2 backend (roadmap A9; legacy auth/Login.tsx and
 * onboarding/FacilityLogin.tsx). Facility first: a staff account is a role at a named clinic,
 * POST /auth/login requires facility_id, and the token that comes back is scoped to that one
 * facility. That is why the facility search is public. Track B (B1) replaces this with one
 * identifier field and the facility chosen after the password.
 */

type Failure = 'invalid' | 'notVerified' | 'challenge' | 'validation' | 'network' | 'server' | null;

const SEARCH_DEBOUNCE_MS = 220;
/** Used when a 429 arrives without Retry-After. */
const DEFAULT_PAUSE_SECONDS = 60;

export function StaffLogin() {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { signIn } = useStaffSession();
  const turnstile = useTurnstile('staff-login');

  const [query, setQuery] = useState('');
  const [results, setResults] = useState<FacilitySearchResult[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchFailed, setSearchFailed] = useState(false);
  // Opens with the last clinic used on this device, if any (disadvantage #6).
  const [facility, setFacility] = useState<FacilitySearchResult | null>(recallLastClinic);
  const [focusSearch, setFocusSearch] = useState(false);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure>(null);
  const [pause, setPause] = useState<{ seconds: number; at: number } | undefined>(undefined);
  const pauseLeft = useCountdown(pause);
  const paused = pauseLeft > 0;
  const passwordRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const term = query.trim();
    if (!term || facility) {
      setResults([]);
      setSearching(false);
      setSearchFailed(false);
      return;
    }
    setSearching(true);
    let current = true;
    const timer = setTimeout(() => {
      searchFacilities(term)
        .then((hits) => {
          if (!current) return;
          setResults(hits);
          setSearchFailed(false);
        })
        .catch(() => {
          if (!current) return;
          setResults([]);
          setSearchFailed(true);
        })
        .finally(() => {
          if (current) setSearching(false);
        });
    }, SEARCH_DEBOUNCE_MS);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [query, facility]);

  useEffect(() => {
    if (failure === 'invalid') passwordRef.current?.focus();
  }, [failure]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || paused || !facility || !turnstile.ready || !email.trim() || !password) return;
    setBusy(true);
    setFailure(null);
    try {
      await signIn(email.trim(), password, facility, turnstile.token);
      navigate('/staff', { replace: true });
    } catch (err) {
      const code = err instanceof StaffApiError ? err.code : 'NETWORK';
      if (code === 'INVALID_CREDENTIALS') {
        setPassword('');
        setFailure('invalid');
      } else if (code === 'ACCOUNT_LOCKED' || code === 'RATE_LIMITED') {
        const seconds = err instanceof StaffApiError && err.retryAfter ? err.retryAfter : DEFAULT_PAUSE_SECONDS;
        setPause({ seconds, at: Date.now() });
        setPassword('');
      } else if (code === 'FACILITY_NOT_VERIFIED') {
        setFailure('notVerified');
      } else if (code === 'CHALLENGE_FAILED' || code === 'CHALLENGE_UNAVAILABLE') {
        setFailure('challenge');
      } else if (code === 'VALIDATION_ERROR') {
        setFailure('validation');
      } else if (code === 'NETWORK') {
        setFailure('network');
      } else {
        setFailure('server');
      }
    } finally {
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  function changeFacility() {
    setFacility(null);
    setFocusSearch(true);
    setQuery('');
    setFailure(null);
  }

  const invalid = failure === 'invalid';

  return (
    <AuthFrame variant="login" busy={busy}>
      <BrandBar />
      <Title k="staff.login.title" login />
      <p className="auth-p">{t('staff.login.intro')}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {paused ? (
          <Alert>
            <span>{t('auth.error.lockedTitle')}</span>
            <span role="timer" aria-live="off">
              <T k="auth.error.locked" vars={{ time: formatCountdown(pauseLeft) }} />
            </span>
          </Alert>
        ) : invalid ? (
          <Alert id="staff-login-error">{t('staff.error.invalidCredentials')}</Alert>
        ) : failure === 'notVerified' ? (
          <Alert>{t('staff.error.facilityNotVerified', { brand: BRAND })}</Alert>
        ) : failure === 'challenge' || turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : failure === 'validation' ? (
          <Alert>{t('staff.error.validation')}</Alert>
        ) : failure === 'network' ? (
          <Alert>{t('auth.error.network')}</Alert>
        ) : failure === 'server' ? (
          <Alert>{t('staff.error.generic')}</Alert>
        ) : null}

        {facility ? (
          <div className="auth-field">
            <div className="auth-field__head">
              <span>{t('staff.login.facilityLabel')}</span>
              <button type="button" className="auth-linkbtn" onClick={changeFacility} disabled={busy}>
                {t('staff.login.change')}
              </button>
            </div>
            <div className="card auth-facility auth-facility--picked">
              <span className="auth-facility__name">{facility.name}</span>
              {facility.address && <span className="auth-facility__meta">{facility.address}</span>}
              {facility.verification_status === 'PENDING' && (
                <span className="tag tag-accent auth-facility__tag">{t('staff.login.pendingTag')}</span>
              )}
            </div>
          </div>
        ) : (
          <>
            <Field
              label={t('staff.login.facilityLabel')}
              help={query.trim() ? undefined : t('staff.login.chooseFacility')}
              live={
                query.trim() ? (
                  searching ? (
                    <div className="auth-help">{t('staff.login.searching')}</div>
                  ) : searchFailed ? (
                    <div className="auth-help auth-help--error">{t('staff.login.searchFailed')}</div>
                  ) : results.length === 0 ? (
                    <div className="auth-help">{t('staff.login.noMatch')}</div>
                  ) : undefined
                ) : undefined
              }
              input={{
                name: 'facility',
                value: query,
                onChange: (e) => {
                  setQuery(e.target.value);
                  setFailure(null);
                },
                placeholder: t('staff.login.facilityPlaceholder'),
                autoComplete: 'off',
                dir: 'auto',
                // Only after "Change", so a fresh page does not jump the focus.
                autoFocus: focusSearch,
              }}
            />
            {!searching && results.length > 0 && (
              <div className="auth-facilities">
                {results.map((f) => (
                  <button key={f.id} type="button" className="card auth-facility" onClick={() => setFacility(f)}>
                    <span className="auth-facility__name">{f.name}</span>
                    {f.address && <span className="auth-facility__meta">{f.address}</span>}
                    {f.verification_status === 'PENDING' && (
                      <span className="tag tag-accent auth-facility__tag">{t('staff.login.pendingTag')}</span>
                    )}
                  </button>
                ))}
              </div>
            )}
          </>
        )}

        <Field
          label={t('staff.login.emailLabel')}
          invalid={invalid}
          input={{
            name: 'email',
            type: 'email',
            value: email,
            onChange: (e) => setEmail(e.target.value),
            autoComplete: 'username',
            dir: 'ltr',
            autoCapitalize: 'off',
            spellCheck: false,
            readOnly: busy,
            'aria-describedby': invalid ? 'staff-login-error' : undefined,
          }}
        />

        <PasswordField
          label={t('auth.login.passwordLabel')}
          invalid={invalid}
          input={{
            ref: passwordRef,
            name: 'password',
            value: password,
            onChange: (e) => setPassword(e.target.value),
            autoComplete: 'current-password',
            readOnly: busy,
            'aria-describedby': invalid ? 'staff-login-error' : undefined,
          }}
        />

        {turnstile.widget}

        <PrimaryButton busy={busy} disabled={paused || !facility || !turnstile.ready}>
          {busy ? t('auth.login.submitting') : t('auth.login.submit')}
        </PrimaryButton>

        {busy ? (
          <div className="auth-note">{t('auth.login.slowNetwork')}</div>
        ) : (
          <p className="auth-note">{t('auth.login.lockNotice')}</p>
        )}
        <p className="auth-note">{t('staff.login.forgot')}</p>
      </form>
    </AuthFrame>
  );
}
