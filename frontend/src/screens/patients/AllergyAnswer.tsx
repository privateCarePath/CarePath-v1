import { Fragment, useRef, type ReactNode, type RefObject } from 'react';
import type { AllergyLine } from '../../api/allergies';
import { IconCheck, IconQuestion, IconWarning } from '../../components/admin/Icons';
import { Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import { jobNames } from '../../lib/jobs';
import type { AllergyLoad } from './useAllergies';

/** Who, in which job, and when: each isolated, so a name in one script keeps its place in the other. */
export function Byline({ name, job, at }: { name: string | null; job?: string; at: string }) {
  const { t, locale } = useI18n();
  const parts = [name, job && jobNames([job], t, locale), formatDate(at, locale)].filter(Boolean);
  return (
    <span className="text-muted allergy-byline">
      {parts.map((part, i) => (
        <Fragment key={i}>
          {i > 0 && ' · '}
          <bdi>{part}</bdi>
        </Fragment>
      ))}
    </span>
  );
}

/** What a line says: the substance and what happens, or that none is known. `id` is for the buttons named after it. */
export function AllergyWords({ line, id }: { line: AllergyLine; id?: string }) {
  const { t } = useI18n();
  if (line.substance === null) return <strong id={id}>{t('allergies.noneKnown')}</strong>;
  return (
    <span className="allergy-words">
      <strong id={id}>
        <bdi>{line.substance}</bdi>
      </strong>
      {line.reaction && (
        <>
          {' · '}
          <bdi>{line.reaction}</bdi>
        </>
      )}
    </span>
  );
}

type ActionsOf = (line: AllergyLine, wordsId: string) => ReactNode;

/**
 * What the file says about allergies: those listed, none known, nothing written, or that it couldn't be read.
 * What changes is read out, and `box` can take the focus when a button is gone. The warning is an alert of its
 * own, not to be said twice. `actions` adds the buttons of a line, where there are any.
 */
export function AllergyAnswer({
  load,
  onRetry,
  actions,
  box,
}: {
  load: AllergyLoad;
  onRetry: () => void;
  actions?: ActionsOf;
  box?: RefObject<HTMLDivElement>;
}) {
  const own = useRef<HTMLDivElement>(null);
  const here = box ?? own;
  const tryAgain = () => {
    here.current?.focus();
    onRetry();
  };
  return (
    <div ref={here} tabIndex={-1} className="allergy-now" aria-live={load === 'failed' ? 'off' : 'polite'}>
      <Answer load={load} onRetry={tryAgain} actions={actions} />
    </div>
  );
}

/** Each answer has an icon and words, not only a colour. */
function Answer({ load, onRetry, actions }: { load: AllergyLoad; onRetry: () => void; actions?: ActionsOf }) {
  const { t } = useI18n();
  if (load === 'loading') return <Skeleton rows={1} />;
  if (load === 'failed') {
    return (
      <div className="notice notice-warn allergy-answer" role="alert">
        <IconWarning />
        <p>{t('allergies.notLoaded')}</p>
        <button type="button" className="btn btn-secondary btn-sm" onClick={onRetry}>
          {t('admin.retry')}
        </button>
      </div>
    );
  }

  const row = (line: AllergyLine) => (
    <>
      <div className="allergy-line">
        <AllergyWords line={line} id={actions && `allergy-${line.id}`} />
        <Byline name={line.recordedBy} job={line.recordedAs} at={line.recordedAt} />
        {line.fromFile && <span className="tag tag-neutral">{t('patients.link.from', { fileNo: line.fromFile.fileNo })}</span>}
      </div>
      {actions?.(line, `allergy-${line.id}`)}
    </>
  );

  if (load.state === 'LISTED') {
    return (
      <div className="notice notice-warn allergy-answer">
        <IconWarning />
        <ul className="allergy-list">
          {load.allergies.map((line) => (
            <li key={line.id} className="allergy-row">
              {row(line)}
            </li>
          ))}
        </ul>
      </div>
    );
  }
  if (load.state === 'NONE_KNOWN' && load.noneKnown) {
    return (
      <div className="notice notice-accent allergy-answer">
        <IconCheck />
        <div className="allergy-row">{row(load.noneKnown)}</div>
      </div>
    );
  }
  return (
    <div className="notice allergy-answer allergy-unknown">
      <IconQuestion />
      <p>{t('allergies.notWritten')}</p>
    </div>
  );
}
