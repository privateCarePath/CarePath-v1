import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, errorText } from '../api/client';
import type { Bed, BedStatus, Ward } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { can } from '../config/screens';
import { formatDateTime } from '../utils/format';
import { t, type MessageKey } from '../i18n/messages';

const ORDER: BedStatus[] = ['FREE', 'OCCUPIED', 'CLEANING', 'RESERVED'];

export function BedBoardPage() {
  const { me } = useAuth();
  const [wards, setWards] = useState<Ward[] | null>(null);
  const [error, setError] = useState(false);
  const [actionError, setActionError] = useState('');
  const [open, setOpen] = useState<Bed | null>(null);

  const load = useCallback(() => {
    setError(false);
    api<Ward[]>('GET', '/api/v1/wards').then(setWards).catch(() => setError(true));
  }, []);
  useEffect(load, [load]);

  if (!me) return null;
  const canHousekeep = can(me.permissions, 'BEDS', 'EDIT');
  const canAdmit = can(me.permissions, 'ADT', 'EDIT');
  const canTransfer = can(me.permissions, 'TRANSFER', 'EDIT');

  async function markClean(bed: Bed) {
    setActionError('');
    try {
      await api('PATCH', `/api/v1/beds/${bed.id}/status`, { status: 'FREE' });
      load();
    } catch (err) {
      setActionError(errorText(err, t('common.saveError')));
    }
  }

  const counts = ORDER.map((s) => [s, wards?.reduce((n, w) => n + w.beds.filter((b) => b.status === s).length, 0) ?? 0] as const);

  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">{t('beds.title')}</h1>
        <button type="button" className="cp-link" onClick={load}>{t('beds.refresh')}</button>
      </div>
      {wards && (
        <ul className="cp-counts" aria-label={t('beds.summary')}>
          {counts.map(([s, n]) => <li key={s} className={'cp-count is-' + s.toLowerCase()}><strong>{n}</strong> {t(('bed.' + s) as MessageKey)}</li>)}
        </ul>
      )}
      {error && (
        <div className="cp-alert" role="alert">
          {t('beds.error')} <button type="button" className="cp-link" onClick={load}>{t('beds.retry')}</button>
        </div>
      )}
      <div aria-live="polite">{actionError && <p className="cp-alert" role="alert">{actionError}</p>}</div>
      {!error && wards === null && <p role="status">{t('loading')}</p>}
      {wards?.length === 0 && <p className="cp-muted">{t('beds.empty')}</p>}
      {wards?.map((w) => (
        <section key={w.id} className="cp-ward" aria-label={w.name}>
          <h2 className="cp-h2">{w.name}{w.floor ? ' · ' + w.floor : ''}</h2>
          <ul className="cp-beds">
            {w.beds.map((b) => (
              <li key={b.id} className={'cp-bed is-' + b.status.toLowerCase()}>
                <div className="cp-bed-head">
                  <span className="cp-bed-code">سرير <bdi dir="ltr">{b.code}</bdi></span>
                  <span className="cp-tag">{t(('bed.' + b.status) as MessageKey)}</span>
                </div>
                {b.patientName && (
                  <button type="button" className="cp-bed-patient" onClick={() => setOpen(b)} aria-haspopup="dialog">
                    {b.patientName}<span className="cp-muted"> · ملف <bdi dir="ltr">{b.patientMrn}</bdi></span>
                  </button>
                )}
                {b.status === 'CLEANING' && canHousekeep && (
                  <button type="button" className="cp-link" onClick={() => void markClean(b)}>{t('beds.cleaned')}</button>
                )}
                {b.status === 'FREE' && canAdmit && (
                  <Link className="cp-link" to={'/admissions/new?bed=' + b.id}>{t('beds.admitHere')}</Link>
                )}
              </li>
            ))}
          </ul>
        </section>
      ))}

      {open && (
        <div className="cp-sheet" role="dialog" aria-modal="false" aria-labelledby="sheet-h">
          <h2 className="cp-h2" id="sheet-h">{open.patientName}</h2>
          <p>{t('inpatients.bed')} <bdi dir="ltr">{open.code}</bdi> · ملف <bdi dir="ltr">{open.patientMrn}</bdi></p>
          <p className="cp-muted">{t('inpatients.since')} {formatDateTime(open.admittedAt)}</p>
          <div className="cp-actions">
            {canTransfer && open.admissionId && (
              <Link className="cp-btn" to={'/transfers?admission=' + open.admissionId}>{t('beds.moveBed')}</Link>
            )}
            <button type="button" className="cp-btn cp-btn-secondary" onClick={() => setOpen(null)}>{t('common.close')}</button>
          </div>
        </div>
      )}
    </section>
  );
}
