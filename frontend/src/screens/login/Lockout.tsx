import { Link } from 'react-router-dom';
import { AuthFrame, BackLink, ButtonLink, Title } from '../../components/auth';
import { useI18n } from '../../i18n/I18n';
import { formatCountdown } from '../../lib/normalize';
import { useCountdown } from '../../lib/useCountdown';
import { useFlow } from '../../state/flow';

/** L4a counting down · L4b timer done. No API call: renders the retry_after carried from L1. */
export function Lockout() {
  const { t } = useI18n();
  const { flow } = useFlow();
  const left = useCountdown(flow.lock ? { seconds: flow.lock.retryAfter, at: flow.lock.at } : undefined);

  if (left <= 0) {
    return (
      <AuthFrame>
        <BackLink to="/login" label="auth.backToLogin" />
        <Title k="auth.lock.readyTitle" />
        {/* Announced once, when the timer reaches zero. */}
        <p className="auth-p" role="status">
          {t('auth.lock.readyBody')}
        </p>
        <ButtonLink to="/login" primary>
          {t('auth.lock.backToLogin')}
        </ButtonLink>
        <Link to="/recover" className="auth-p--xs">
          {t('auth.lock.forgotLink')}
        </Link>
      </AuthFrame>
    );
  }

  return (
    <AuthFrame>
      <BackLink to="/login" label="auth.backToLogin" />
      <Title k="auth.lock.title" />
      <p className="auth-p">{t('auth.lock.body')}</p>
      <div className="auth-group auth-group--tight">
        <span className="auth-eyebrow">{t('auth.lock.retryIn')}</span>
        <bdi dir="ltr" role="timer" aria-live="off" className="auth-timer">
          {formatCountdown(left)}
        </bdi>
      </div>
      <div className="auth-group auth-group--gap10" style={{ marginTop: 8 }}>
        <h2 className="auth-h2 auth-h2--lg">{t('auth.lock.helpTitle')}</h2>
        <p className="auth-p auth-p--sm">{t('auth.lock.helpBody')}</p>
        <ButtonLink to="/recover">{t('auth.lock.helpCta')}</ButtonLink>
      </div>
    </AuthFrame>
  );
}
