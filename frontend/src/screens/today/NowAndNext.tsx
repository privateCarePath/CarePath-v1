import { useId, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import type { Appointment } from '../../api/appointments';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { formatTime } from '../../lib/dates';
import { PatientName } from '../patients/PatientName';
import { STATUS, WHILE_INSIDE, type Step } from './shared';

/** Who is with the doctor and who is next, large enough to read without the list. A doctor has one patient at a time. */
export function NowAndNext({
  inside,
  next,
  old,
  known,
  own,
  blocked,
  busy,
  onStep,
  onCall,
}: {
  /** One, but for a day on which the version before this rule put in more. */
  inside: Appointment[];
  next: Appointment | null;
  /** An old list: that nobody is on it says nothing about now. */
  old: boolean;
  /** Whether no `next` means that nobody waits. */
  known: boolean;
  /** The doctor's own list, in words for them. */
  own: boolean;
  /** Their own licence isn't verified. Anyone else is told when they press. */
  blocked: boolean;
  busy: boolean;
  onStep: (row: Appointment, step: Step) => void;
  onCall: (next: Appointment) => void;
}) {
  const { t, locale } = useI18n();
  const id = useId();

  const card = (key: string, title: MessageKey, body: ReactNode) => (
    <section className="panel now-card" aria-labelledby={`${id}-${key}`}>
      <h2 id={`${id}-${key}`} className="now-title">
        {t(title)}
      </h2>
      {body}
    </section>
  );
  const patient = (row: Appointment, when: MessageKey, at: string | null, actions: ReactNode) => (
    <div key={row.id} className="now-patient">
      <p className="now-name">
        <span className="now-number">{row.number}</span>
        <span id={`${id}-${row.id}`} className="appointment-name">
          <PatientName name={row.fullName} />
        </span>
      </p>
      {at && <p className="now-when">{t(when, { time: formatTime(at, locale) })}</p>}
      {actions}
    </div>
  );
  // Named with the patient, so the buttons can be told apart by ear.
  const button = (row: Appointment, label: MessageKey, look: string, press: () => void, off = false) => (
    <button
      key={label}
      type="button"
      id={`${id}-${row.id}-${label}`}
      className={`btn ${look}`}
      aria-labelledby={`${id}-${row.id}-${label} ${id}-${row.id}`}
      disabled={busy || off}
      onClick={press}
    >
      {t(label)}
    </button>
  );

  return (
    <div className="now-and-next">
      {card(
        'now',
        own ? 'today.withYou' : STATUS.WITH_DOCTOR.label,
        inside.length === 0 ? (
          <p className="now-when">{t(old ? 'today.notKnown' : 'today.nobodyInside')}</p>
        ) : (
          inside.map((row) =>
            patient(
              row,
              'today.calledAt',
              row.calledAt,
              <div className="now-actions">
                <Link
                  id={`${id}-${row.id}-file`}
                  className="btn btn-primary"
                  aria-labelledby={`${id}-${row.id}-file ${id}-${row.id}`}
                  to={`/staff/patients/${row.patientId}`}
                >
                  {t('today.openFile')}
                </Link>
                {WHILE_INSIDE.map((step) => button(row, step.label, 'btn-secondary', () => onStep(row, step)))}
                {button(row, own ? 'today.doneNoVisit' : 'today.done', 'btn-secondary', () =>
                  onStep(row, { label: 'today.done', to: 'DONE' }),
                )}
              </div>,
            ),
          )
        ),
      )}
      {card(
        'next',
        'today.nextPatient',
        <>
          {next === null ? (
            <p className="now-when">{t(known ? 'today.error.NONE_WAITING' : 'today.notKnown')}</p>
          ) : (
            patient(
              next,
              'today.waitingSince',
              next.arrivedAt,
              !blocked && (
                <div className="now-actions">
                  {button(next, 'today.call', 'btn-primary', () => onCall(next), inside.length > 0)}
                </div>
              ),
            )
          )}
          {blocked && <p className="now-when">{t('today.error.UNVERIFIED')}</p>}
        </>,
      )}
    </div>
  );
}
