import { useEffect, useId, useRef, useState } from 'react';
import { portalAccessApi, type GivenAccess } from '../../api/portalAccess';
import { Dialog } from '../../components/admin/Dialog';
import { IconLink } from '../../components/admin/Icons';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { useAuthLost } from './shared';

const CODES = ['PORTAL_CARD_CHECK_NEEDED', 'PORTAL_NEEDS_NATIONAL_ID'] as const;

function errorKey(err: unknown): MessageKey {
  const code = codeOf(err);
  return (CODES as readonly string[]).includes(code) ? (`patients.portal.error.${code}` as MessageKey) : genericErrorKey(err);
}

/**
 * The doctor's step: a one-time link, shown to the patient in the room. Opening the dialog makes
 * nothing, since a new link cancels the last one. The answer is the same whether or not the patient
 * already has an account: they add the clinic themselves by signing in. The link lives only in this
 * dialog: closing it drops the link.
 */
export function GiveLinkDialog({ patientId, onClose }: { patientId: number; onClose: (changed: boolean) => void }) {
  const { t } = useI18n();
  const onAuthLost = useAuthLost();
  const [given, setGiven] = useState<GivenAccess | null>(null);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [tried, setTried] = useState(false);

  async function show() {
    if (busy) return;
    setFailure(null);
    setBusy(true);
    setTried(true);
    try {
      setGiven(await portalAccessApi.giveLink(patientId));
    } catch (err) {
      if (onAuthLost(err)) return;
      setFailure(errorKey(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open busy={busy} onClose={() => !busy && onClose(tried)} title={t('patients.portal.give')}>
      {given ? (
        <GivenLink given={given} onDone={() => onClose(true)} />
      ) : (
        <div className="portal-dialog">
          {failure && (
            <p className="form-error" role="alert">
              {t(failure)}
            </p>
          )}
          <p>{t('patients.portal.giveBefore')}</p>
          <div className="dialog-actions">
            <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => onClose(tried)}>
              {t('patients.visits.cancel')}
            </button>
            <button type="button" className="btn btn-primary" disabled={busy} aria-busy={busy || undefined} onClick={() => void show()}>
              {t('patients.portal.showLink')}
            </button>
          </div>
        </div>
      )}
    </Dialog>
  );
}

function GivenLink({ given, onDone }: { given: GivenAccess; onDone: () => void }) {
  const { t, locale } = useI18n();
  const link = given.setupLink;
  const intro = useRef<HTMLParagraphElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const caption = useId();
  const [qr, setQr] = useState(true);
  const [copy, setCopy] = useState<'idle' | 'done' | 'failed'>('idle');

  // The button that had the focus is gone: move to what to do with the link, which also reads it out.
  useEffect(() => intro.current?.focus(), []);

  useEffect(() => {
    let cancelled = false;
    import('qrcode')
      .then((QRCode) => {
        if (cancelled || !canvas.current) return;
        return QRCode.toCanvas(canvas.current, link, { width: 220, margin: 1 });
      })
      // The link below still works, so a code that can't be drawn just goes.
      .catch(() => !cancelled && setQr(false));
    return () => {
      cancelled = true;
    };
  }, [link]);

  async function copyLink() {
    try {
      await navigator.clipboard.writeText(link);
      setCopy('done');
    } catch {
      setCopy('failed');
      input.current?.select();
    }
  }

  return (
    <div className="portal-dialog">
      <p ref={intro} tabIndex={-1}>
        {t('patients.portal.linkOnce')}
      </p>
      {qr && (
        <figure className="invite-qr">
          <canvas ref={canvas} role="img" aria-labelledby={caption} />
          <figcaption id={caption} className="text-muted">
            {t('patients.portal.scan')}
          </figcaption>
        </figure>
      )}
      <p className="notice notice-warn">{t('patients.portal.linkHow')}</p>
      <label className="field">
        <span className="field-label">{t('patients.portal.linkLabel')}</span>
        <input ref={input} className="input invite-url num" dir="ltr" readOnly value={link} onFocus={(e) => e.currentTarget.select()} />
      </label>
      <p className="invite-validity">{t('patients.portal.linkUntil', { date: formatDate(given.expiresAt, locale) })}</p>
      <div className="invite-actions">
        <button type="button" className="btn btn-secondary" onClick={() => void copyLink()}>
          <IconLink />
          {t('admin.invite.copy')}
        </button>
      </div>
      <p role="status" className="invite-status">
        {copy === 'done' ? t('admin.invite.copied') : copy === 'failed' ? t('admin.invite.copyFailed') : ''}
      </p>
      <div className="dialog-actions">
        <button type="button" className="btn btn-primary" onClick={onDone}>
          {t('admin.invite.done')}
        </button>
      </div>
    </div>
  );
}
