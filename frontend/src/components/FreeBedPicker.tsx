import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { Ward } from '../api/types';
import { t } from '../i18n/messages';

/** Free beds grouped by ward. Reloads when `reloadKey` changes (for example after a "bed taken" answer). */
export function FreeBedPicker({ value, onChange, exclude, reloadKey = 0 }: {
  value: string | null; onChange: (bedId: string, label: string) => void; exclude?: string | null; reloadKey?: number;
}) {
  const [wards, setWards] = useState<Ward[] | null>(null);
  const [error, setError] = useState(false);

  useEffect(() => {
    setError(false);
    api<Ward[]>('GET', '/api/v1/wards').then(setWards).catch(() => setError(true));
  }, [reloadKey]);

  if (error) return <p className="cp-alert" role="alert">{t('beds.error')}</p>;
  if (!wards) return <p role="status">{t('loading')}</p>;
  const free = wards
    .map((w) => ({ ...w, beds: w.beds.filter((b) => b.status === 'FREE' && b.id !== exclude) }))
    .filter((w) => w.beds.length > 0);
  if (free.length === 0) return <p className="cp-alert" role="alert">{t('bedpick.none')}</p>;
  return (
    <div className="cp-stack">
      {free.map((w) => (
        <fieldset key={w.id} className="cp-fieldset">
          <legend className="cp-label">{w.name}{w.floor ? ' · ' + w.floor : ''} <span className="cp-muted">({w.beds.length} {t('bedpick.free')})</span></legend>
          <div className="cp-bed-choices">
            {w.beds.map((b) => (
              <button key={b.id} type="button" aria-pressed={value === b.id}
                className={value === b.id ? 'cp-bed-choice is-selected' : 'cp-bed-choice'}
                onClick={() => onChange(b.id, b.code + ' · ' + w.name)}>
                <bdi dir="ltr">{b.code}</bdi>
                <span className="cp-muted">{t(b.bedClass === 'FIRST' ? 'bed.class.FIRST' : 'bed.class.OTHER')}</span>
              </button>
            ))}
          </div>
        </fieldset>
      ))}
    </div>
  );
}
