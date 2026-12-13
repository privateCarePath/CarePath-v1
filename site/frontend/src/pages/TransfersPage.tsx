import { useEffect, useState, type FormEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api, ApiError, errorText } from '../api/client';
import type { Admission, AdmissionDetail } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { FreeBedPicker } from '../components/FreeBedPicker';
import { InpatientList } from '../components/InpatientList';
import { can } from '../config/screens';
import { t } from '../i18n/messages';

export function TransfersPage() {
  const { me } = useAuth();
  const [params] = useSearchParams();
  const [filter, setFilter] = useState('');
  const [selected, setSelected] = useState<Admission | null>(null);
  const [bed, setBed] = useState<{ id: string; label: string } | null>(null);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState('');
  const [listKey, setListKey] = useState(0);
  const [bedReload, setBedReload] = useState(0);

  const preselect = params.get('admission');
  useEffect(() => {
    if (preselect) api<AdmissionDetail>('GET', '/api/v1/admissions/' + preselect).then((d) => setSelected(d.admission)).catch(() => undefined);
  }, [preselect]);

  if (!me) return null;
  const canEdit = can(me.permissions, 'TRANSFER', 'EDIT');

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!selected || !bed || reason.trim().length < 3) return;
    setBusy(true);
    setError('');
    try {
      const moved = await api<Admission>('POST', `/api/v1/admissions/${selected.id}/transfers`, { bedId: bed.id, reason: reason.trim() });
      setDone(t('transfer.done', { name: moved.patient?.fullName ?? '', from: selected.bed?.code ?? '', to: moved.bed?.code ?? '' }));
      setSelected(null); setBed(null); setReason(''); setListKey((k) => k + 1);
    } catch (err) {
      setError(errorText(err, t('common.saveError')));
      if (err instanceof ApiError && err.code === 'BED_NOT_FREE') { setBed(null); setBedReload((n) => n + 1); }
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="cp-page">
      <h1 className="cp-h1">{t('transfer.title')}</h1>
      <p className="cp-muted">{canEdit ? t('transfer.sub') : t('transfer.readOnly')}</p>
      <div aria-live="polite">{done && <p className="cp-success" role="status">{done}</p>}</div>

      {canEdit && selected ? (
        <form onSubmit={submit} noValidate className="cp-stack">
          <div className="cp-chosen">
            <span><strong>{selected.patient?.fullName}</strong> · {t('transfer.now')} <bdi dir="ltr">{selected.bed?.code}</bdi> ({selected.bed?.wardName})</span>
            <button type="button" className="cp-link" onClick={() => { setSelected(null); setBed(null); }}>{t('common.change')}</button>
          </div>
          <h2 className="cp-h2">{t('transfer.to')}</h2>
          {bed ? (
            <div className="cp-chosen">
              <span>{t('inpatients.bed')} <bdi>{bed.label}</bdi></span>
              <button type="button" className="cp-link" onClick={() => setBed(null)}>{t('common.change')}</button>
            </div>
          ) : (
            <FreeBedPicker value={null} exclude={selected.bed?.id} reloadKey={bedReload} onChange={(id, label) => setBed({ id, label })} />
          )}
          <label htmlFor="t-reason" className="cp-label">{t('transfer.reason')}</label>
          <textarea id="t-reason" className="cp-input cp-textarea" rows={2} maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} />
          <p className="cp-muted">{t('transfer.cleaningNote')}</p>
          {error && <p className="cp-alert" role="alert">{error}</p>}
          <button type="submit" className="cp-btn cp-btn-block" disabled={busy || !bed || reason.trim().length < 3}>
            {busy ? t('common.saving') : t('transfer.confirm')}
          </button>
        </form>
      ) : (
        <>
          <label htmlFor="t-filter" className="cp-label">{t('transfer.find')}</label>
          <input id="t-filter" className="cp-input" value={filter} onChange={(e) => setFilter(e.target.value)} placeholder={t('transfer.findHint')} />
          <InpatientList key={listKey} filter={filter} onSelect={canEdit ? (a) => { setSelected(a); setDone(''); } : undefined} />
        </>
      )}
    </section>
  );
}
