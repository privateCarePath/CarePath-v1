import { useCallback, useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { appointmentsApi, type Appointment, type AppointmentDoctor } from '../../api/appointments';
import { DataTable, type Column } from '../../components/admin/DataTable';
import { IconPlus } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { formatDate, formatDateTime, formatDay, formatTime } from '../../lib/dates';
import { useStaffSession } from '../../state/staffSession';
import { useAuthLost } from '../patients/shared';
import { ArrivalDialog } from './ArrivalDialog';
import { ArriveDialog } from './ArriveDialog';
import { BookDialog } from './BookDialog';
import { ChangeDialog } from './ChangeDialog';
import { NowAndNext } from './NowAndNext';
import { hasLeft, inOrder, isOpen, nextStep, refusal, STATUS, statusOf, type Step } from './shared';
import { useDay } from './useDay';

const ORDER_KEY = 'carepath.today.order';
const DOCTOR_KEY = 'carepath.today.doctor';
/** The next step's button stands where the last one was: a second press this soon was meant for the first. */
const SAME_PRESS = 700;

/** One's own list first, then the one looked at last on this device. */
function firstDoctor(doctors: AppointmentDoctor[], own: number | null): number | null {
  const last = Number(localStorage.getItem(DOCTOR_KEY));
  const pick = doctors.find((d) => d.id === own) ?? doctors.find((d) => d.id === last) ?? doctors[0];
  return pick?.id ?? null;
}

/** By the clock on the wall: a list from yesterday says so. */
const sameDate = (a: number, b: number) => formatDate(a, 'en') === formatDate(b, 'en');

type Opened = { kind: 'book' | 'arrival' } | { kind: 'arrive' | 'change'; row: Appointment };

/**
 * A doctor's day: who is inside and who is next, then the list of who is booked and who is here, with one button for
 * the next step.
 * Reception and nurses choose the doctor; a doctor who is nothing else has only their own list. Those who are
 * finished stay below, so a slip can be put right.
 */
export function TodayPage() {
  const { t, locale } = useI18n();
  const { userId, doctorBlocked, refreshLicence } = useStaffSession();
  const onAuthLost = useAuthLost();
  const ids = { doctor: useId(), day: useId(), order: useId(), row: useId() };

  const [doctors, setDoctors] = useState<AppointmentDoctor[] | null>(null);
  const [doctorsFailed, setDoctorsFailed] = useState(false);
  const [doctorId, setDoctorId] = useState<number | null>(null);
  /** Null is today, also once the clinic's day turns while the page is open. */
  const [day, setDay] = useState<string | null>(null);
  /** A date while it is being typed: half of one is no day to ask for. */
  const [typed, setTyped] = useState<string | null>(null);
  const [byTime, setByTime] = useState(() => localStorage.getItem(ORDER_KEY) === 'time');
  const [opened, setOpened] = useState<Opened | null>(null);
  const [said, setSaid] = useState<{ bad?: boolean; text: ReactNode } | null>(null);
  const [busy, setBusy] = useState<number | null>(null);
  const saidLine = useRef<HTMLDivElement>(null);
  const settledAt = useRef(0);
  const { data, at, old, failure, reload } = useDay(doctorId, day);

  const own = doctorId === userId;
  // It may be verified while they wait for just that.
  useEffect(() => {
    if (own && doctorBlocked) void refreshLicence();
  }, [own, doctorBlocked, at, refreshLicence]);

  const lost = useRef(onAuthLost);
  lost.current = onAuthLost;
  const loadDoctors = useCallback(async () => {
    setDoctorsFailed(false);
    try {
      const found = await appointmentsApi.doctors();
      setDoctors(found);
      setDoctorId((now) => (found.some((d) => d.id === now) ? now : firstDoctor(found, userId)));
    } catch (err) {
      if (!lost.current(err)) setDoctorsFailed(true);
    }
  }, [userId]);
  useEffect(() => void loadDoctors(), [loadDoctors]);

  /** What happened, in a line that is read out; it takes the focus of a button that is gone. */
  function say(text: ReactNode, bad = false) {
    setSaid({ bad, text });
    setTimeout(() => {
      if (document.activeElement === document.body) saidLine.current?.focus();
    });
  }

  function chooseDoctor(id: number) {
    localStorage.setItem(DOCTOR_KEY, String(id));
    setDoctorId(id);
    setSaid(null);
  }

  function chooseDay(value: string) {
    if (!/^20[2-9]\d-/.test(value)) return setTyped(value);
    setTyped(null);
    setSaid(null);
    setDay(value === data?.today ? null : value);
  }

  const nameOf = (row: Appointment) => row.fullName ?? t('patients.noId.unidentified');

  async function take(row: Appointment, step: Step, patientId?: number) {
    if (justPressed()) return;
    if (step.to === 'WAITING' && row.patientId === null && patientId === undefined) {
      return setOpened({ kind: 'arrive', row });
    }
    await press(row, () => appointmentsApi.step(row, step.to, patientId));
  }

  async function callNext(next: Appointment) {
    if (doctorId === null || justPressed()) return;
    await press(next, () => appointmentsApi.callNext(doctorId));
  }

  /** Whoever it was for: a step moves the cards and the lines, so another patient's button can be under the finger. */
  const justPressed = () => Date.now() - settledAt.current < SAME_PRESS;

  async function press(row: Appointment, change: () => Promise<Appointment>) {
    setOpened(null);
    setBusy(row.id);
    try {
      const now = await change();
      say(<T k="today.said" vars={{ name: nameOf(now), status: t(statusOf(now)) }} />);
    } catch (err) {
      if (onAuthLost(err)) return setBusy(null);
      if (own && codeOf(err) === 'APPOINTMENT_DOCTOR_UNVERIFIED') void refreshLicence();
      say(t(refusal(err)), true);
    }
    await reload();
    settledAt.current = Date.now();
    setBusy(null);
  }

  function placed(k: 'today.booked' | 'today.moved', row: Appointment) {
    setOpened(null);
    say(<T k={k} vars={{ name: nameOf(row), number: row.number, day: formatDay(row.day, locale) }} />);
    void reload();
    // Moving the last patient of a doctor who left takes that doctor off the list.
    if (k === 'today.moved') void loadDoctors();
  }

  // The doctors are read again after a move; the page stands without that.
  if (doctorsFailed && doctors === null) return <ErrorRetry onRetry={() => void loadDoctors()} />;
  if (doctors === null) return <Skeleton />;
  if (doctors.length === 0) {
    return (
      <>
        <PageHead title={t('today.title')} />
        <Empty title={t('today.noDoctors')} body={t('today.noDoctorsBody')} />
      </>
    );
  }

  const today = data?.today;
  const isToday = day === null || day === today;
  const rows = inOrder(data?.appointments ?? [], byTime);
  const open = rows.filter((r) => isOpen(r.status));
  const over = rows.filter((r) => !isOpen(r.status));
  const doctor = doctors.find((d) => d.id === doctorId);
  const count = (status: Appointment['status']) => rows.filter((r) => r.status === status).length;
  const inside = rows.filter((r) => r.status === 'WITH_DOCTOR');

  const columns: Column<Appointment>[] = [
    { key: 'number', label: t('today.col.number'), className: 'col-strong', render: (r) => <bdi dir="ltr">{r.number}</bdi> },
    {
      key: 'patient',
      label: t('today.col.patient'),
      render: (r) => {
        const name = (
          <bdi className="appointment-name" id={`${ids.row}-${r.id}`}>
            {nameOf(r)}
          </bdi>
        );
        return (
          <div>
            {r.patientId === null ? (
              <strong>{name}</strong>
            ) : (
              <Link className="row-link" to={`/staff/patients/${r.patientId}`}>
                {name}
              </Link>
            )}
            <span className="cell-sub">
              {r.fileNo === null ? t('today.noFile') : t('today.fileNo', { n: r.fileNo })}
              {r.phone && (
                <>
                  {' · '}
                  <a href={`tel:${r.phone}`} dir="ltr">
                    {r.phone}
                  </a>
                </>
              )}
              {r.phoneLast4 && (
                <>
                  {' · '}
                  <bdi dir="ltr">{`•••• ${r.phoneLast4}`}</bdi>
                </>
              )}
            </span>
            {r.note && (
              <span className="cell-sub">
                <bdi>{r.note}</bdi>
              </span>
            )}
          </div>
        );
      },
    },
    { key: 'time', label: t('today.col.time'), render: (r) => (r.time ? <bdi dir="ltr">{r.time}</bdi> : '—') },
    {
      key: 'status',
      label: t('today.col.status'),
      render: (r) => (
        <div>
          <span className={`tag-status tag-status-${STATUS[r.status].tone}`}>{t(statusOf(r))}</span>
          {r.status === 'WAITING' && r.arrivedAt && (
            <span className="cell-sub">{t('today.since', { time: formatTime(r.arrivedAt, locale) })}</span>
          )}
          {r.withoutVisit && <span className="cell-sub">{t('today.withoutVisit')}</span>}
        </div>
      ),
    },
    {
      key: 'next',
      label: t('today.col.next'),
      className: 'col-end',
      render: (r) => {
        // The card above has everything that can be done with whoever is inside.
        if (isToday && r.status === 'WITH_DOCTOR') return '—';
        const step = today === undefined ? null : nextStep(r, today);
        // Named with the patient, so the buttons can be told apart by ear.
        const button = (key: string, label: MessageKey, look: string, press: () => void) => (
          <button
            type="button"
            id={`${ids.row}-${r.id}-${key}`}
            className={`btn btn-sm ${look}`}
            aria-labelledby={`${ids.row}-${r.id}-${key} ${ids.row}-${r.id}`}
            disabled={busy !== null}
            onClick={press}
          >
            {t(label)}
          </button>
        );
        return (
          <span className="row-actions">
            {step && button('next', step.label, isOpen(r.status) ? 'btn-primary' : 'btn-secondary', () => void take(r, step))}
            {r.status !== 'DONE' && r.status !== 'CANCELLED' &&
              button('change', 'today.change', 'btn-secondary', () => setOpened({ kind: 'change', row: r }))}
          </span>
        );
      },
    },
  ];

  return (
    <>
      <PageHead
        title={t(isToday ? 'today.title' : 'today.otherDay')}
        intro={data && [doctor?.name, formatDay(data.day, locale)].filter(Boolean).join(' · ')}
        action={
          data && (
            <>
              {isToday && (
                <button type="button" className="btn btn-primary" onClick={() => setOpened({ kind: 'arrival' })}>
                  {t('today.patientArrived')}
                </button>
              )}
              <button type="button" className={isToday ? 'btn btn-secondary' : 'btn btn-primary'} onClick={() => setOpened({ kind: 'book' })}>
                <IconPlus />
                <span>{t('today.book')}</span>
              </button>
            </>
          )
        }
      />

      <div className="today-bar">
        {doctors.length > 1 && (
          <div className="field">
            <label className="field-label" htmlFor={ids.doctor}>
              {t('today.doctor')}
            </label>
            <select id={ids.doctor} className="input" value={doctorId ?? ''} onChange={(e) => chooseDoctor(Number(e.target.value))}>
              {doctors.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.active ? d.name : t('today.doctorLeft', { name: d.name })}
                </option>
              ))}
            </select>
          </div>
        )}
        <div className="field">
          <label className="field-label" htmlFor={ids.day}>
            {t('today.day')}
          </label>
          <input
            id={ids.day}
            className="input"
            type="date"
            dir="ltr"
            value={typed ?? day ?? today ?? ''}
            onChange={(e) => chooseDay(e.target.value)}
            onBlur={() => setTyped(null)}
          />
        </div>
        <div className="field">
          <label className="field-label" htmlFor={ids.order}>
            {t('today.order')}
          </label>
          <select
            id={ids.order}
            className="input"
            value={byTime ? 'time' : 'number'}
            onChange={(e) => {
              localStorage.setItem(ORDER_KEY, e.target.value);
              setByTime(e.target.value === 'time');
            }}
          >
            <option value="number">{t('today.byNumber')}</option>
            <option value="time">{t('today.byTime')}</option>
          </select>
        </div>
        {!isToday && (
          <button type="button" className="btn btn-secondary" onClick={() => setDay(null)}>
            {t('today.backToToday')}
          </button>
        )}
      </div>

      <div ref={saidLine} tabIndex={-1} className="today-said" role={said?.bad ? 'alert' : 'status'}>
        {said && <p className={said.bad ? 'form-error' : 'notice notice-accent'}>{said.text}</p>}
      </div>

      <section className="list-region">
        {failure !== null && data === null && (
          <ErrorRetry
            onRetry={() => void reload()}
            message={codeOf(failure).startsWith('APPOINTMENT_') || codeOf(failure) === 'DESK_GRANT_REQUIRED' ? t(refusal(failure)) : undefined}
          />
        )}
        {data !== null && old && (
          <p className="notice notice-warn" role="status">
            {t('today.stale', { time: sameDate(at, Date.now()) ? formatTime(at, locale) : formatDateTime(at, locale) })}
          </p>
        )}
        {failure === null && data === null && <Skeleton />}
        {data && !old && isToday && rows.length > 0 && (
          <p className="today-counts">
            {t('today.counts', { waiting: count('WAITING'), inside: inside.length, done: count('DONE'), left: rows.filter(hasLeft).length })}
          </p>
        )}
        {data && isToday && open.length > 0 && (
          <NowAndNext
            inside={inside}
            next={rows.find((r) => r.id === data.next) ?? null}
            known={!old && (data.next !== null || count('WAITING') === 0)}
            old={old}
            own={own}
            blocked={own && doctorBlocked}
            busy={busy !== null}
            onStep={(row, step) => void take(row, step)}
            onCall={(next) => void callNext(next)}
          />
        )}
        {data && !old && open.length === 0 && <Empty title={t('today.empty')} body={t('today.emptyBody')} />}
        {open.length > 0 && (
          <DataTable columns={columns} rows={open} rowKey={(r) => r.id} caption={t('today.caption')} />
        )}
        {over.length > 0 && (
          <div className="today-over">
            <h2 className="review-section-title">{t('today.over')}</h2>
            <DataTable columns={columns} rows={over} rowKey={(r) => r.id} caption={t('today.over')} />
          </div>
        )}
      </section>

      {opened?.kind === 'book' && today !== undefined && (
        <BookDialog
          start={{ doctorId: doctor?.active ? doctor.id : null, day: day !== null && day > today ? day : today, time: '' }}
          doctors={doctors}
          today={today}
          onBooked={(row) => placed('today.booked', row)}
          onClose={() => setOpened(null)}
        />
      )}
      {opened?.kind === 'arrival' && (
        <ArrivalDialog
          startWith={doctor?.active ? doctor.id : null}
          doctors={doctors}
          onAsked={() => void reload()}
          onClose={(arrived) => {
            setOpened(null);
            if (arrived === null) return;
            const name = doctors.find((d) => d.id === arrived.doctorId)?.name ?? '';
            say(<T k="today.arrivedAs" vars={{ name: nameOf(arrived), doctor: name, number: arrived.number }} />);
          }}
        />
      )}
      {opened?.kind === 'arrive' && (
        <ArriveDialog
          row={opened.row}
          onFile={(patientId) => void take(opened.row, { label: 'today.arrived', to: 'WAITING' }, patientId)}
          onClose={() => setOpened(null)}
        />
      )}
      {opened?.kind === 'change' && today !== undefined && (
        <ChangeDialog
          row={opened.row}
          doctors={doctors}
          today={today}
          onStep={(step) => void take(opened.row, step)}
          onSwapFile={() => setOpened({ kind: 'arrive', row: opened.row })}
          onMoved={(row) => placed('today.moved', row)}
          onOvertaken={(why) => {
            setOpened(null);
            say(t(why), true);
            void reload();
          }}
          onClose={() => setOpened(null)}
        />
      )}
    </>
  );
}
