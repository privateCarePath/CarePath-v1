import { useEffect, useRef, useState } from 'react';
import type { InviteLink } from '../../api/platform';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatDate } from '../../lib/dates';
import { IconLink, IconMessageOff, IconQr, IconWhatsApp } from './Icons';

type Words = Record<'title' | 'notSent' | 'label' | 'qrLabel' | 'message', MessageKey>;

const WORDS: Record<'invite' | 'password', Words> = {
  invite: {
    title: 'admin.invite.title',
    notSent: 'admin.invite.notSent',
    label: 'admin.invite.linkLabel',
    qrLabel: 'admin.invite.qrLabel',
    message: 'admin.invite.message',
  },
  password: {
    title: 'staffMember.link.ready',
    notSent: 'staffMember.link.notSent',
    label: 'staffMember.link.label',
    qrLabel: 'staffMember.link.qrLabel',
    message: 'staffMember.link.message',
  },
};

/**
 * Shows a freshly issued link once: an invite, or a new password for someone who has joined. Messages are not switched on yet, so the admin sends
 * it themselves: copy, WhatsApp (wa.me, which opens their own WhatsApp with the text filled in),
 * or a QR code for someone standing at the desk.
 *
 * The link is a one-time secret. It lives in this component's props only: nothing here writes it
 * to storage, the page URL or the console, and closing the panel drops it.
 */
export function InviteLinkPanel({
  link,
  clinicName,
  onClose,
  showTitle = true,
  purpose = 'invite',
}: {
  link: InviteLink;
  clinicName: string;
  onClose: () => void;
  /** False inside a dialog whose own title already says it. */
  showTitle?: boolean;
  /** Chooses the words. */
  purpose?: 'invite' | 'password';
}) {
  const { t, locale } = useI18n();
  const words = WORDS[purpose];
  const [copy, setCopy] = useState<'idle' | 'done' | 'failed'>('idle');
  const [qr, setQr] = useState(false);
  const canvas = useRef<HTMLCanvasElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const date = formatDate(link.expiresAt, locale);

  useEffect(() => {
    if (!qr || !canvas.current) return;
    let cancelled = false;
    void import('qrcode').then((QRCode) => {
      if (cancelled || !canvas.current) return;
      return QRCode.toCanvas(canvas.current, link.inviteUrl, { width: 220, margin: 1 });
    });
    return () => {
      cancelled = true;
    };
  }, [qr, link.inviteUrl]);

  async function copyLink() {
    try {
      await navigator.clipboard.writeText(link.inviteUrl);
      setCopy('done');
    } catch {
      setCopy('failed');
      input.current?.select();
    }
  }

  const message = t(words.message, { clinic: clinicName, date, url: link.inviteUrl });
  const whatsapp = `https://wa.me/?text=${encodeURIComponent(message)}`;

  return (
    <section className="invite-panel" aria-label={t(words.title)}>
      {showTitle && <h2 className="invite-panel-title">{t(words.title)}</h2>}

      <div className="notice notice-accent">
        <IconMessageOff />
        <p>{t(words.notSent)}</p>
      </div>

      <label className="field">
        <span className="field-label">{t(words.label)}</span>
        <input ref={input} className="input invite-url num" dir="ltr" readOnly value={link.inviteUrl} onFocus={(e) => e.currentTarget.select()} />
      </label>
      <p className="invite-validity">{t('admin.invite.validity', { date })}</p>

      <div className="invite-actions">
        <button type="button" className="btn btn-primary" onClick={() => void copyLink()}>
          <IconLink />
          {t('admin.invite.copy')}
        </button>
        <a className="btn btn-secondary" href={whatsapp} target="_blank" rel="noopener noreferrer">
          <IconWhatsApp />
          {t('admin.invite.whatsapp')}
        </a>
        <button type="button" className="btn btn-secondary" aria-expanded={qr} onClick={() => setQr((v) => !v)}>
          <IconQr />
          {qr ? t('admin.invite.hideQr') : t('admin.invite.showQr')}
        </button>
      </div>

      <p role="status" className="invite-status">
        {copy === 'done' ? t('admin.invite.copied') : copy === 'failed' ? t('admin.invite.copyFailed') : ''}
      </p>

      {qr && (
        <figure className="invite-qr">
          <canvas ref={canvas} role="img" aria-label={t(words.qrLabel)} />
          <figcaption className="text-muted">{t('admin.invite.qrHelp')}</figcaption>
        </figure>
      )}

      <p className="text-muted invite-once">{t('admin.invite.onceOnly')}</p>
      <div className="dialog-actions">
        <button type="button" className="btn btn-primary" onClick={onClose}>
          {t('admin.invite.done')}
        </button>
      </div>
    </section>
  );
}
