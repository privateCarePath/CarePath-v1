import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { Reported } from './VisitReport';
import type { ReportedVersion } from './visitShared';

export interface ReportHeadProps {
  id: string;
  version: ReportedVersion;
  when: Intl.DateTimeFormat;
  /** Shown first, where the page isn't about one patient: the file number. */
  file?: string;
  /** What the page calls a voided version. */
  voidedLabel?: MessageKey;
}

/**
 * Which report a dialog is about: the version's dates and tags, and the patient's words. A correction
 * shows the visit's date too: the patient's "that day" is the visit's.
 */
export function ReportHead({ id, version, when, file, voidedLabel = 'patients.visits.review.voided' }: ReportHeadProps) {
  const { t } = useI18n();
  return (
    <div id={id} className="span-2">
      <div className="visit-meta">
        {file && (
          <>
            <strong>{file}</strong>{' '}
          </>
        )}
        <time dateTime={version.visitDatetime} className="visit-when">
          {when.format(new Date(version.visitDatetime))}
        </time>{' '}
        {version.correctedAt !== null && (
          <>
            <span className="tag tag-accent">{t('patients.visits.correctionLabel')}</span>{' '}
            <time dateTime={version.correctedAt} className="text-muted">
              {when.format(new Date(version.correctedAt))}
            </time>{' '}
          </>
        )}
        {version.voided && <span className="tag tag-outline">{t(voidedLabel)}</span>}
      </div>{' '}
      <Reported reason={version.reason} detail={version.detail} />
    </div>
  );
}
