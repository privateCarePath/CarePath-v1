import type { ScreenDef } from '../config/screens';
import { t } from '../i18n/messages';

export function ComingSoonPage({ screen }: { screen: ScreenDef }) {
  return (
    <section className="cp-page">
      <h1 className="cp-h1">{screen.nameAr}</h1>
      <p className="cp-muted">{t('soon.body', { milestone: screen.milestone })}</p>
    </section>
  );
}
