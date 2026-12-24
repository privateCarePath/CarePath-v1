import { useEffect, useRef, useState } from 'react';
import { portalApi } from '../../api/portal';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { saveFile } from '../../lib/saveFile';
import { usePortalSession } from '../../state/portalSession';

type State = { step: 'idle' | 'busy' | 'done' } | { step: 'failed'; why: MessageKey };

function errorKey(err: unknown): MessageKey {
  switch (codeOf(err)) {
    case 'PORTAL_PDF_RATE_LIMITED':
      return 'portal.pdf.rateLimited';
    case 'PORTAL_PDF_BUSY':
      return 'portal.pdf.serverBusy';
    case 'PORTAL_PDF_IN_PROGRESS':
      return 'portal.pdf.inProgress';
    case 'PORTAL_HISTORY_TOO_LONG':
      return 'portal.pdf.tooLong';
    case 'NETWORK':
      return 'auth.error.network';
    default:
      return 'admin.error.generic';
  }
}

/** The patient's visits as one PDF, in the portal's language. */
export function HistoryDownload() {
  const { t, locale } = useI18n();
  const { guard } = usePortalSession();
  const [state, setState] = useState<State>({ step: 'idle' });
  const here = useRef(true);
  useEffect(() => {
    here.current = true;
    return () => {
      here.current = false;
    };
  }, []);

  const download = async () => {
    setState({ step: 'busy' });
    try {
      const { blob, name } = await guard(() => portalApi.historyPdf(locale));
      // Signed out or gone meanwhile: on a shared phone the next person would find the file.
      if (!here.current) return;
      saveFile(blob, name);
      setState({ step: 'done' });
    } catch (err) {
      if (here.current) setState({ step: 'failed', why: errorKey(err) });
    }
  };

  const busy = state.step === 'busy';
  return (
    <div className="portal-pdf">
      <button type="button" className="btn btn-secondary" disabled={busy} aria-busy={busy || undefined} onClick={() => void download()}>
        {t(busy ? 'portal.pdf.busy' : 'portal.pdf.download')}
      </button>
      <p className="text-muted">{t('portal.pdf.hint')}</p>
      <p role="status">{state.step === 'done' && t('portal.pdf.done')}</p>
      {state.step === 'failed' && (
        <p className="form-error" role="alert">
          {t(state.why)}
        </p>
      )}
    </div>
  );
}
