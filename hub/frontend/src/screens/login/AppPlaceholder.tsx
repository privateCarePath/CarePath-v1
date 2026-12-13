import { AuthFrame, BRAND, SecondaryButton, Title } from '../../components/auth';
import { T, useI18n } from '../../i18n/I18n';
import { useConsume, useSignOut } from '../../state/flow';

/**
 * Stand-in for `next: done | setup | account_state`. Those screens (account state, first sign-in
 * setup, the workspace) belong to the main CarePath page and are not part of the Auth design.
 */
export function AppPlaceholder() {
  const { t } = useI18n();
  const signOut = useSignOut();
  useConsume(['preAuthToken', 'openingFacility']);
  return (
    <AuthFrame variant="center">
      <Title k="auth.app.title" />
      <p className="auth-p">
        <T k="auth.app.body" vars={{ brand: BRAND }} />
      </p>
      <SecondaryButton onClick={signOut}>
        {t('auth.app.signOut')}
      </SecondaryButton>
    </AuthFrame>
  );
}
