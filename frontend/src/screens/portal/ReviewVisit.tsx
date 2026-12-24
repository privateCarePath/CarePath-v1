import { useId, useState, type FormEvent } from 'react';
import { ApiError } from '../../api/http';
import { portalApi, type DisputeReason, type PortalReview } from '../../api/portal';
import { Dialog } from '../../components/admin/Dialog';
import { NoteBox } from '../../components/admin/NoteBox';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { usePortalSession } from '../../state/portalSession';
import { reviewErrorKey } from './shared';
import { REASON_KEYS } from './visitParts';

/** Why a visit has to be loaded again: corrected, already reviewed, or no longer there to review. */
export type Stale = 'changed' | 'reviewed' | 'gone';

interface Props {
  /** The version being checked: its own id, not the visit's. */
  versionId: number;
  onReviewed: (versionId: number, review: PortalReview) => void;
  onStale: (why: Stale) => void;
}

const DETAIL_MAX = 1000;

function staleOf(err: unknown): Stale | null {
  if (codeOf(err) === 'VISIT_CHANGED') return 'changed';
  if (codeOf(err) === 'VISIT_ALREADY_REVIEWED') return 'reviewed';
  return err instanceof ApiError && err.status === 404 ? 'gone' : null;
}

/** The two answers a patient can give about a version, each asked again in a dialog first. */
export function ReviewVisit(props: Props) {
  const { t } = useI18n();
  const [asking, setAsking] = useState<'confirm' | 'dispute' | null>(null);
  const close = () => setAsking(null);
  return (
    <div className="review-buttons">
      <button type="button" className="btn btn-primary" onClick={() => setAsking('confirm')}>
        {t('portal.review.right')}
      </button>
      <button type="button" className="btn btn-secondary" onClick={() => setAsking('dispute')}>
        {t('portal.review.wrong')}
      </button>
      {asking === 'confirm' && <ConfirmDialog {...props} onClose={close} />}
      {asking === 'dispute' && <DisputeDialog {...props} onClose={close} />}
    </div>
  );
}

/** Sends one check. A failure the patient can retry keeps the dialog, and what is typed in it. */
function useSend({ versionId, onReviewed, onStale, onClose }: Props & { onClose: () => void }) {
  const { guard } = usePortalSession();
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);

  async function send(call: () => Promise<PortalReview>) {
    if (busy) return;
    setBusy(true);
    setFailure(null);
    try {
      const review = await guard(call);
      onClose();
      onReviewed(versionId, review);
    } catch (err) {
      const stale = staleOf(err);
      if (stale) {
        onClose();
        onStale(stale);
        return;
      }
      setFailure(reviewErrorKey(err));
      setBusy(false);
    }
  }

  return { busy, failure, send };
}

function Actions({ busy, ready, label, onClose }: { busy: boolean; ready: boolean; label: MessageKey; onClose: () => void }) {
  const { t } = useI18n();
  return (
    <div className="dialog-actions">
      <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>
        {t('admin.cancel')}
      </button>
      <button type="submit" className="btn btn-primary" disabled={busy || !ready} aria-busy={busy || undefined}>
        {busy ? t('signup.review.sending') : t(label)}
      </button>
    </div>
  );
}

function ConfirmDialog(props: Props & { onClose: () => void }) {
  const { t } = useI18n();
  const { busy, failure, send } = useSend(props);

  function submit(e: FormEvent) {
    e.preventDefault();
    void send(() => portalApi.confirm(props.versionId));
  }

  return (
    <Dialog open onClose={() => !busy && props.onClose()} busy={busy} title={t('portal.review.confirmTitle')}>
      <form onSubmit={submit} className="portal-dialog" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error" role="alert">
            {t(failure)}
          </p>
        )}
        <p>{t('portal.review.once')}</p>
        <Actions busy={busy} ready label="portal.review.right" onClose={props.onClose} />
      </form>
    </Dialog>
  );
}

function DisputeDialog(props: Props & { onClose: () => void }) {
  const { t } = useI18n();
  const base = useId();
  const { busy, failure, send } = useSend(props);
  const [reason, setReason] = useState<DisputeReason | null>(null);
  const [detail, setDetail] = useState('');
  const words = detail.trim();
  const ready = reason !== null && (reason !== 'OTHER' || words !== '');

  function submit(e: FormEvent) {
    e.preventDefault();
    if (!reason || !ready) return;
    void send(() => portalApi.dispute(props.versionId, { reason, detail: words || undefined }));
  }

  return (
    <Dialog open onClose={() => !busy && props.onClose()} busy={busy} title={t('portal.review.disputeTitle')}>
      <form onSubmit={submit} noValidate className="portal-dialog" aria-busy={busy || undefined}>
        {failure && (
          <p className="form-error" role="alert">
            {t(failure)}
          </p>
        )}
        <p>{t('portal.review.once')}</p>
        <fieldset className="reasons">
          <legend>{t('portal.review.reasonLegend')}</legend>
          {(Object.keys(REASON_KEYS) as DisputeReason[]).map((r) => (
            <label key={r} className="check">
              <input type="radio" name={`${base}-reason`} checked={reason === r} onChange={() => setReason(r)} />
              {t(REASON_KEYS[r])}
            </label>
          ))}
        </fieldset>
        <div className="field">
          <label className="field-label" htmlFor={`${base}-detail`}>
            {t('portal.review.detail')}
          </label>
          <NoteBox
            id={`${base}-detail`}
            rows={3}
            maxLength={DETAIL_MAX}
            aria-describedby={`${base}-hint`}
            value={detail}
            onChange={(e) => setDetail(e.target.value)}
          />
          <span id={`${base}-hint`} className="field-hint">
            {t(reason === 'OTHER' ? 'portal.review.detailNeeded' : 'portal.review.detailOptional')}
          </span>
        </div>
        <Actions busy={busy} ready={ready} label="portal.review.send" onClose={props.onClose} />
      </form>
    </Dialog>
  );
}
