import { useEffect, useRef, useState } from 'react';
import type { AllergyEnding, AllergyLine, AllergyList, EarlierAllergy } from '../../api/allergies';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { useStaffSession } from '../../state/staffSession';
import { AllergyAnswer, AllergyWords, Byline } from './AllergyAnswer';
import { AllergyDialog } from './AllergyDialog';
import { NoneKnownDialog } from './NoneKnownDialog';
import { RemoveAllergyDialog } from './RemoveAllergyDialog';
import type { Allergies } from './useAllergies';

const ENDINGS: Record<AllergyEnding, MessageKey> = {
  CORRECTED: 'allergies.ending.CORRECTED',
  REMOVED: 'allergies.ending.REMOVED',
  OUTDATED: 'allergies.ending.OUTDATED',
};

type Open = { window: 'add' | 'noneKnown' } | { window: 'correct' | 'remove'; line: AllergyLine };

/**
 * A patient's allergies, at the top of the file. Doctors and nurses read and add them; a doctor whose
 * licence is verified corrects and removes. Anyone else sees one line, and nothing is read for them. A linked
 * emergency file (`closed`) shows the same list without buttons: new lines go into the patient's own file.
 */
export function AllergiesPanel({
  patientId,
  allergies,
  canRead,
  closed,
  onFileChanged,
}: {
  patientId: number;
  allergies: Allergies;
  canRead: boolean;
  closed: boolean;
  /** The file was linked to another since it was read. */
  onFileChanged: () => void;
}) {
  const { t } = useI18n();
  const { staffTypes, doctorBlocked } = useStaffSession();
  const [open, setOpen] = useState<Open | null>(null);
  const list = typeof allergies.load === 'string' ? null : allergies.load;
  /** Why the list was read again under someone's hands, and the list it is about once that one is here. */
  const [stale, setStale] = useState<{ reason: MessageKey; list: AllergyList | null } | null>(null);
  if (stale && !stale.list && list) setStale({ ...stale, list });

  const answer = useRef<HTMLDivElement>(null);
  const wasOpen = useRef(false);
  useEffect(() => {
    // The window gives the focus back to the button it came from. A change can take that button away.
    if (wasOpen.current && !open && document.activeElement === document.body) answer.current?.focus();
    wasOpen.current = open !== null;
  }, [open]);
  const canChange = canRead && !closed && staffTypes.includes('DOCTOR') && !doctorBlocked;

  const show = (next: Open) => {
    setStale(null);
    setOpen(next);
  };
  const close = () => setOpen(null);
  const saved = (next: AllergyList) => {
    setOpen(null);
    allergies.set(next);
  };
  const readAgain = (reason: MessageKey) => {
    setOpen(null);
    setStale({ reason, list: null });
    void allergies.reload();
  };

  const tryAgain = () => {
    answer.current?.focus();
    void allergies.reload();
  };

  const lineButtons = (line: AllergyLine, wordsId: string) => (
    <div className="allergy-actions">
      {line.substance !== null && (
        <button
          type="button"
          id={`${wordsId}-correct`}
          aria-labelledby={`${wordsId}-correct ${wordsId}`}
          className="btn btn-secondary btn-sm"
          onClick={() => show({ window: 'correct', line })}
        >
          {t('allergies.correct')}
        </button>
      )}
      <button
        type="button"
        id={`${wordsId}-remove`}
        aria-labelledby={`${wordsId}-remove ${wordsId}`}
        className="btn btn-secondary btn-sm"
        onClick={() => show({ window: 'remove', line })}
      >
        {t('allergies.remove')}
      </button>
    </div>
  );

  return (
    <section className="panel allergies" aria-labelledby="patient-allergies-title">
      <div className="panel-head">
        <h2 id="patient-allergies-title" className="panel-title">
          {t('allergies.title')}
        </h2>
        {canRead && !closed && list && (
          <div className="allergy-actions">
            {list.state === 'NOT_RECORDED' && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => show({ window: 'noneKnown' })}>
                {t('allergies.noneKnown')}
              </button>
            )}
            <button type="button" className="btn btn-primary btn-sm" onClick={() => show({ window: 'add' })}>
              {t('allergies.add')}
            </button>
          </div>
        )}
      </div>

      {canRead ? (
        <>
          {/* Only over the new list: it says that this is one. Read once more, it goes. */}
          {stale && list && stale.list === list && (
            <p className="allergy-stale" role="alert">
              {t(stale.reason)}
            </p>
          )}
          {/* What a change left is read out. The warning is an alert of its own, not to be said twice. */}
          <div ref={answer} tabIndex={-1} className="allergy-now" aria-live={allergies.load === 'failed' ? 'off' : 'polite'}>
            <AllergyAnswer load={allergies.load} onRetry={tryAgain} actions={canChange ? lineButtons : undefined} />
          </div>
          {list && list.earlier.length > 0 && (
            <details className="allergy-earlier">
              <summary>{t('allergies.earlier', { count: list.earlierTotal })}</summary>
              {list.earlierTotal > list.earlier.length && <p className="text-muted">{t('allergies.newest', { count: list.earlier.length })}</p>}
              <ul className="allergy-list">
                {list.earlier.map((entry) => (
                  <Earlier key={entry.id} entry={entry} />
                ))}
              </ul>
            </details>
          )}
        </>
      ) : (
        <p className="text-muted allergy-keepers">{t('allergies.keepers')}</p>
      )}

      {open?.window === 'add' && (
        <AllergyDialog patientId={patientId} onClose={close} onSaved={saved} onListed={() => void allergies.refresh()} onStale={readAgain} onFileChanged={onFileChanged} />
      )}
      {open?.window === 'correct' && (
        <AllergyDialog patientId={patientId} line={open.line} onClose={close} onSaved={saved} onListed={() => void allergies.refresh()} onStale={readAgain} onFileChanged={onFileChanged} />
      )}
      {open?.window === 'remove' && <RemoveAllergyDialog line={open.line} onClose={close} onRemoved={saved} onStale={readAgain} />}
      {open?.window === 'noneKnown' && <NoneKnownDialog patientId={patientId} onClose={close} onSaved={saved} onStale={readAgain} onFileChanged={onFileChanged} />}
    </section>
  );
}

function Earlier({ entry }: { entry: EarlierAllergy }) {
  const { t } = useI18n();
  return (
    <li className="allergy-past">
      <div className="allergy-line">
        <AllergyWords line={entry} />
        <Byline name={entry.recordedBy} job={entry.recordedAs} at={entry.recordedAt} />
        {entry.fromFile && <span className="tag tag-neutral">{t('patients.link.from', { fileNo: entry.fromFile.fileNo })}</span>}
      </div>
      <div className="allergy-line">
        <span className="tag tag-outline">{t(ENDINGS[entry.ending])}</span>
        {entry.endedAt && <Byline name={entry.endedBy} at={entry.endedAt} />}
      </div>
      {entry.reason && (
        <p className="visit-reason">
          <span className="text-muted">{t('allergies.reason')}: </span>
          <bdi>{entry.reason}</bdi>
        </p>
      )}
    </li>
  );
}
