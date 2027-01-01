import { useEffect, useId, useRef, useState } from 'react';
import { Dialog } from '../../components/admin/Dialog';
import { Skeleton } from '../../components/admin/StateViews';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { useCountdown } from '../../lib/useCountdown';

/** As long as the server lets a code work. Counted from its answer, so the laptop's clock doesn't matter. */
const CODE_SECONDS = 5 * 60;

export type Asking =
  | { step: 'making' }
  /** `before`: the end of the share that was open when the code was made. The same end later isn't a yes to this code. */
  | { step: 'code'; link: string; at: number; before?: string | null }
  | { step: 'over'; stillOpen: boolean }
  | { step: 'failed'; why: MessageKey };

interface Props {
  asking: Asking;
  trial: boolean;
  trouble: boolean;
  onAgain: () => void;
  onClose: () => void;
}

/** The code the patient scans. Its link is drawn and written nowhere: it is for the patient's phone only. */
export function AskRecordDialog({ asking, trial, trouble, onAgain, onClose }: Props) {
  const { t } = useI18n();
  const again = asking.step === 'over' || asking.step === 'failed';
  return (
    <Dialog open onClose={onClose} title={t('patients.share.title')}>
      <div className="portal-dialog">
        {trial && (
          <p>
            <span className="tag tag-accent-2">{t('share.trial')}</span>
          </p>
        )}
        {asking.step === 'making' && <Skeleton rows={2} />}
        {asking.step === 'code' && <Code key={asking.at} link={asking.link} at={asking.at} trouble={trouble} />}
        {asking.step === 'over' && <p role="status">{t(asking.stillOpen ? 'patients.share.overStillOpen' : 'patients.share.over')}</p>}
        {asking.step === 'failed' && (
          <p className="form-error" role="alert">
            {t(asking.why)}
          </p>
        )}
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" onClick={onClose}>
            {t('patients.visits.cancel')}
          </button>
          {again && (
            <button type="button" className="btn btn-primary" onClick={onAgain}>
              {t('patients.share.again')}
            </button>
          )}
        </div>
      </div>
    </Dialog>
  );
}

function Code({ link, at, trouble }: { link: string; at: number; trouble: boolean }) {
  const { t } = useI18n();
  const canvas = useRef<HTMLCanvasElement>(null);
  const caption = useId();
  const [drawn, setDrawn] = useState(true);
  const left = useCountdown({ seconds: CODE_SECONDS, at });

  useEffect(() => {
    let current = true;
    import('qrcode')
      .then((QRCode) => {
        if (current && canvas.current) return QRCode.toCanvas(canvas.current, link, { width: 260, margin: 1 });
      })
      .catch(() => current && setDrawn(false));
    return () => {
      current = false;
    };
  }, [link]);

  if (!drawn) {
    return (
      <p className="form-error" role="alert">
        {t('patients.share.notDrawn')}
      </p>
    );
  }
  return (
    <>
      <figure className="invite-qr">
        <figcaption id={caption}>{t('patients.share.scan')}</figcaption>
        <canvas ref={canvas} role="img" aria-labelledby={caption} />
      </figure>
      {/* Not read out each second. */}
      <p className="share-time" data-testid="code-time">
        <T k="patients.share.timeLeft" vars={{ time: `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}` }} />
      </p>
      <p role="status" className="share-waiting">
        {t(trouble ? 'patients.share.trouble' : 'patients.share.waiting')}
      </p>
      <p className="text-muted">{t('patients.share.decides')}</p>
    </>
  );
}
