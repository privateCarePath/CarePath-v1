import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { patientsApi, type Patient } from '../../api/patients';
import { visitsApi, type Amendment, type Visit } from '../../api/visits';
import { IconArrowBack } from '../../components/admin/Icons';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { codeOf } from '../../lib/apiErrors';
import { formatDate, formatDateTime } from '../../lib/dates';
import { useStaffSession } from '../../state/staffSession';
import { useAuthLost } from './shared';
import { printable } from './visitShared';

type Load =
  | { state: 'loading' }
  | { state: 'failed' }
  | { state: 'cannot' }
  | { state: 'ready'; patient: Patient; visit: Visit; wording: Visit | Amendment };

const ID = /^[1-9]\d{0,14}$/;
/** A page older than this reads the visit again before it prints. */
const FRESH_MS = 60_000;

/**
 * One visit as a paper for the patient (doctors only). It reads the file and its visits again, so the
 * paper has the wording that stands now; a page left open reads them once more on Print. A linked
 * emergency file's visit prints from the patient's own file, with their name. The browser prints it: the print rules in admin.css leave out
 * the header and the buttons. The page's title must never get the patient's name, because browsers
 * suggest the title as a file name.
 */
export function VisitPrintPage() {
  const { t } = useI18n();
  const { id = '', visitId = '' } = useParams();
  const navigate = useNavigate();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const latestRead = useRef(0);
  const readAt = useRef(0);
  const printWhenRead = useRef(false);

  const fetchVisit = useCallback(async () => {
    const read = ++latestRead.current;
    if (!ID.test(id) || !ID.test(visitId)) {
      setLoad({ state: 'cannot' });
      return;
    }
    setLoad({ state: 'loading' });
    let next: Load;
    try {
      const [patient, visits] = await Promise.all([patientsApi.get(Number(id)), visitsApi.list(Number(id))]);
      if (patient.linkedTo) {
        if (read === latestRead.current) {
          navigate(`/staff/patients/${patient.linkedTo.id}/visits/${visitId}/print`, { replace: true });
        }
        return;
      }
      const visit = visits.find((v) => v.id === Number(visitId));
      const wording = visit && printable(visit);
      next = wording ? { state: 'ready', patient, visit, wording } : { state: 'cannot' };
    } catch (err) {
      if (read !== latestRead.current || onAuthLost(err)) return;
      next = { state: codeOf(err) === 'PATIENT_NOT_FOUND' ? 'cannot' : 'failed' };
    }
    if (read !== latestRead.current) return;
    readAt.current = Date.now();
    setLoad(next);
  }, [id, visitId, navigate, onAuthLost]);

  useEffect(() => {
    void fetchVisit();
    return () => void latestRead.current++;
  }, [fetchVisit]);

  useEffect(() => {
    if (load.state === 'loading') return;
    const print = printWhenRead.current && load.state === 'ready';
    printWhenRead.current = false;
    if (print) window.print();
  }, [load]);

  function onPrint() {
    if (Date.now() - readAt.current < FRESH_MS) {
      window.print();
      return;
    }
    printWhenRead.current = true;
    void fetchVisit();
  }

  return (
    <>
      <div className="page-head print-tools">
        <Link to={ID.test(id) ? `/staff/patients/${id}` : '/staff/patients'} className="back-link">
          <IconArrowBack />
          <span>{t('visitPrint.back')}</span>
        </Link>
        {load.state === 'ready' && (
          <button type="button" className="btn btn-primary" onClick={onPrint}>
            {t('patients.visits.print')}
          </button>
        )}
      </div>
      {load.state === 'loading' && <Skeleton rows={3} />}
      {load.state === 'failed' && <ErrorRetry onRetry={() => void fetchVisit()} />}
      {load.state === 'cannot' && (
        <div className="empty">
          <h1 className="empty-title">{t('visitPrint.cannot')}</h1>
          <p className="text-muted">{t('visitPrint.cannotBody')}</p>
        </div>
      )}
      {load.state === 'ready' && <Sheet patient={load.patient} visit={load.visit} wording={load.wording} />}
    </>
  );
}

/** The paper. A table, because its foot is what browsers repeat at the end of every printed page. */
function Sheet({ patient, visit, wording }: { patient: Patient; visit: Visit; wording: Visit | Amendment }) {
  const { t, locale } = useI18n();
  const { session } = useStaffSession();
  const clinic = session?.facility;
  /** Who saw the patient; if the first version was withdrawn, who wrote the one that stands. */
  const seenBy = visit.voided ? wording : visit;
  const doctor = [seenBy.doctorName, seenBy.doctorSpecialty, 'departmentName' in seenBy ? seenBy.departmentName : null];
  const when = formatDateTime(visit.visitDatetime, locale);
  const fileNo = t('patients.file.fileNo', { fileNo: patient.fileNo });
  const name = patient.fullName === null ? t('visitPrint.noName') : <bdi>{patient.fullName}</bdi>;

  return (
    <article className="visit-sheet" aria-labelledby="visit-sheet-title">
      <table role="presentation">
        <tbody>
          <tr>
            <td>
              <header className="sheet-head">
                <div>
                  <p className="sheet-clinic">
                    <bdi>{clinic?.name}</bdi>
                  </p>
                  {clinic?.address && (
                    <p>
                      <bdi>{clinic.address}</bdi>
                    </p>
                  )}
                </div>
                <div className="sheet-what">
                  <h1 id="visit-sheet-title">{t('visitPrint.title')}</h1>
                  <p>
                    <time dateTime={visit.visitDatetime}>{when}</time>
                  </p>
                </div>
              </header>

              <p className="sheet-patient">
                <strong>{name}</strong>
                {patient.birthDate && <> · {t('visitPrint.born', { date: formatDate(patient.birthDate, locale) })}</>}
                {' · '}
                {fileNo}
              </p>
              <p>
                <Parts parts={doctor} />
              </p>

              <Written label={t('patients.visits.diagnosis')} text={wording.diagnosis} />
              <Written label={t('patients.visits.notes')} text={wording.notes} />

              {wording.amendmentReason !== null && (
                <p className="sheet-remark">
                  {t('visitPrint.corrected', { date: formatDateTime(wording.createdAt, locale) })}
                  {wording.doctorName && (
                    <>
                      {' · '}
                      <bdi>{wording.doctorName}</bdi>
                    </>
                  )}
                  <br />
                  {t('visitPrint.replaces')}
                </p>
              )}
              {wording.review?.state === 'DISPUTED' && !wording.review.linkUndone && (
                <p className="sheet-remark">{t('visitPrint.reported')}</p>
              )}

              <div className="sheet-end">
                <p className="sheet-signature">{t('visitPrint.signature')}:</p>
                <p className="sheet-foot">
                  <span>{t('visitPrint.only')}</span>
                  <span>{t('visitPrint.printed', { date: formatDate(new Date().toISOString(), locale) })}</span>
                </p>
              </div>
            </td>
          </tr>
        </tbody>
        {/* On paper only: a sheet that comes loose still says whose it is. */}
        <tfoot aria-hidden="true">
          <tr>
            <td>
              {name} · {fileNo} · {when}
            </td>
          </tr>
        </tfoot>
      </table>
    </article>
  );
}

/** Names from the clinic, each isolated, so one in the other script keeps its place. */
function Parts({ parts }: { parts: (string | null)[] }) {
  return parts
    .filter((part): part is string => Boolean(part))
    .map((part, i) => (
      <span key={i}>
        {i > 0 && ' · '}
        <bdi>{part}</bdi>
      </span>
    ));
}

/** What the doctor typed: a block for each line, so that each has its own direction. */
function Written({ label, text }: { label: string; text: string | null }) {
  if (!text) return null;
  return (
    <section>
      <h2>{label}</h2>
      <div className="sheet-text">
        {text.split(/\r\n?|\n/).map((line, i) => (
          <div key={i} dir="auto">
            {line || <br />}
          </div>
        ))}
      </div>
    </section>
  );
}
