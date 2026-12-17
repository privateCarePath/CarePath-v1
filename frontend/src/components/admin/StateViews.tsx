import type { ReactNode } from 'react';
import { useI18n } from '../../i18n/I18n';

/** Grey rows in the shape of the list while it loads. */
export function Skeleton({ rows = 4 }: { rows?: number }) {
  const { t } = useI18n();
  return (
    <div className="skeleton" role="status" aria-live="polite">
      <span className="visually-hidden">{t('admin.loading')}</span>
      {Array.from({ length: rows }, (_, i) => (
        <div key={i} className="skeleton-row" aria-hidden="true">
          <span className="skeleton-bar skeleton-bar-wide" />
          <span className="skeleton-bar" />
          <span className="skeleton-bar" />
        </div>
      ))}
    </div>
  );
}

export function Empty({ title, body, action }: { title: string; body?: string; action?: ReactNode }) {
  return (
    <div className="empty">
      <p className="empty-title">{title}</p>
      {body && <p className="text-muted">{body}</p>}
      {action}
    </div>
  );
}

export function ErrorRetry({ onRetry, message }: { onRetry: () => void; message?: string }) {
  const { t } = useI18n();
  return (
    <div className="error-retry" role="alert">
      <p>{message ?? t('admin.loadError')}</p>
      <button type="button" className="btn btn-secondary" onClick={onRetry}>
        {t('admin.retry')}
      </button>
    </div>
  );
}
