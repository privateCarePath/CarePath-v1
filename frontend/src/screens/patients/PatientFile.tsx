import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { patientsApi, type FileRef, type IdentifierType, type Patient, type PatientSummary } from '../../api/patients';
import { IconArrowBack } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { useStaffSession } from '../../state/staffSession';
import { AddIdDialog } from './AddIdDialog';
import { AllergiesPanel } from './AllergiesPanel';
import { EditDetailsDialog } from './EditDetailsDialog';
import { LinkFileDialog } from './LinkFileDialog';
import { PatientName } from './PatientName';
import { PortalAccessPanel, PortalAwaitsId } from './PortalAccessPanel';
import { RecordSharePanel } from './RecordSharePanel';
import { sexKey, useAuthLost } from './shared';
import { UndoLinkDialog } from './UndoLinkDialog';
import { useAllergies } from './useAllergies';
import { VisitsPanel } from './VisitsPanel';

const TAGS: Record<IdentifierType, MessageKey> = {
  NATIONAL_ID: 'patients.file.tagNationalId',
  PASSPORT: 'patients.file.tagPassport',
  NONE: 'patients.noId.tag',
};

type Load = { state: 'loading' } | { state: 'notFound' } | { state: 'failed' } | { state: 'ready'; patient: Patient };

/**
 * One patient's file at this clinic: who they are, the two notes the design asks for (only this
 * clinic's records show; opening the file is logged under your name), the allergies, Details with Edit,
 * and the Visits area. A national-ID patient shows the tag, never the number. A file opened without an ID says
 * so and takes the ID here, or a doctor links it to the patient's own file; each of the two files then
 * leads to the other.
 */
export function PatientFile() {
  const { t } = useI18n();
  const { id } = useParams();
  const { staffTypes, isAdmin, doctorBlocked } = useStaffSession();
  /** A doctor with a verified licence: they link files, and ask for a record from other clinics. */
  const canLink = staffTypes.includes('DOCTOR') && !doctorBlocked;
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [open, setOpen] = useState<'edit' | 'addId' | 'link' | 'undo' | null>(null);
  /** The patient that adding the ID ran into, for the link question. */
  const [match, setMatch] = useState<PatientSummary | null>(null);
  /** Why the file was read again under someone's hands. */
  const [stale, setStale] = useState<MessageKey | null>(null);

  /** `quiet` keeps the page, and any window open on it, until the answer comes. */
  const fetchPatient = useCallback(async (quiet = false) => {
    const patientId = Number(id);
    if (!Number.isInteger(patientId) || patientId <= 0) {
      setLoad({ state: 'notFound' });
      return;
    }
    if (!quiet) setLoad({ state: 'loading' });
    try {
      setLoad({ state: 'ready', patient: await patientsApi.get(patientId) });
    } catch (err) {
      if (onAuthLost(err)) return;
      setLoad(codeOf(err) === 'PATIENT_NOT_FOUND' ? { state: 'notFound' } : { state: 'failed' });
    }
  }, [id, onAuthLost]);

  useEffect(() => {
    setStale(null);
    void fetchPatient();
  }, [fetchPatient]);

  const canReadAllergies = staffTypes.includes('DOCTOR') || staffTypes.includes('NURSE');
  const opened = load.state === 'ready' ? load.patient : null;
  // Linked files have one list, so linking, undoing it or adding the ID reads it again.
  const together = opened && [opened.identifierType, opened.linkedTo?.id, ...opened.linkedFiles.map((file) => file.id)].join('/');
  const allergies = useAllergies(canReadAllergies && opened ? opened.id : null, together ?? '');

  const saved = (patient: Patient) => {
    setOpen(null);
    setStale(null);
    setLoad({ state: 'ready', patient });
  };
  const askSamePerson = (found: PatientSummary | null) => {
    setMatch(found);
    setOpen('link');
  };
  const readAgain = (reason: MessageKey) => {
    setOpen(null);
    setStale(reason);
    void fetchPatient();
  };

  const back = (
    <Link to="/staff/patients" className="back-link">
      <IconArrowBack />
      <span>{t('patients.file.back')}</span>
    </Link>
  );

  if (load.state === 'loading') {
    return (
      <>
        <div className="page-head">{back}</div>
        <Skeleton rows={3} />
      </>
    );
  }
  if (load.state === 'failed') {
    return (
      <>
        <div className="page-head">{back}</div>
        <ErrorRetry onRetry={() => void fetchPatient()} />
      </>
    );
  }
  if (load.state === 'notFound') {
    return (
      <>
        <div className="page-head">{back}</div>
        <div className="empty">
          <h1 className="empty-title">{t('patients.file.notFound')}</h1>
          <p className="text-muted">{t('patients.file.notFoundBody')}</p>
        </div>
      </>
    );
  }

  const p = load.patient;
  const withoutId = p.identifierType === 'NONE';
  const sex = sexKey(p.gender);
  const summary = [
    sex ? t(sex) : null,
    p.age === null ? null : t('patients.age', { age: p.age }),
    t('patients.file.fileNo', { fileNo: p.fileNo }),
  ].filter(Boolean);
  const none = t('patients.file.none');
  const fileLink = (file: FileRef) => (
    <Link className="row-link" to={`/staff/patients/${file.id}`}>
      {t('patients.link.openMain', { fileNo: file.fileNo })}
    </Link>
  );
  /** Free text the staff typed: isolated, so a Latin address reads right on an Arabic page. */
  const text = (v: string | null) => (v ? <bdi>{v}</bdi> : none);
  const marital = p.maritalStatus ? t(`patients.marital.${p.maritalStatus}` as MessageKey) : none;
  const details: [MessageKey, ReactNode][] = [
    ...(withoutId ? ([['patients.field.description', text(p.description)]] as [MessageKey, ReactNode][]) : []),
    ['patients.field.phone', p.phone ? <bdi dir="ltr">{p.phone}</bdi> : none],
    ...(p.identifierType === 'PASSPORT'
      ? ([['patients.field.passport', p.passportNumber ? <bdi dir="ltr">{p.passportNumber}</bdi> : none]] as [MessageKey, ReactNode][])
      : []),
    ...(p.birthDate ? ([['patients.field.birthDate', <bdi dir="ltr">{p.birthDate}</bdi>]] as [MessageKey, ReactNode][]) : []),
    ['patients.field.address', text(p.address)],
    ['patients.field.governorate', text(p.governorate)],
    ['patients.field.occupation', text(p.occupation)],
    ['patients.field.maritalStatus', marital],
    ['patients.field.emergencyName', text(p.emergencyContactName)],
    ['patients.field.emergencyPhone', p.emergencyContactPhone ? <bdi dir="ltr">{p.emergencyContactPhone}</bdi> : none],
    ['patients.field.emergencyRelation', text(p.emergencyContactRelation)],
    ['patients.field.bloodType', p.bloodType ? <bdi dir="ltr">{p.bloodType}</bdi> : none],
  ];

  return (
    <>
      <PageHead
        above={back}
        title={<PatientName name={p.fullName} />}
        meta={
          p.linkedTo === null && <span className="tag tag-neutral">{t(TAGS[p.identifierType])}</span>
        }
        intro={
          <>
            {summary.join(' · ')}
            {p.phone && (
              <>
                {' · '}
                <bdi dir="ltr">{p.phone}</bdi>
              </>
            )}
          </>
        }
      />

      {stale && (
        <p className="notice notice-warn file-notice" role="alert">
          {t(stale)}
        </p>
      )}
      {withoutId && p.linkedTo === null && (
        <div className="notice notice-warn file-notice">
          <p>{t('patients.noId.notice')}</p>
          <div className="notice-actions">
            {canLink && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => askSamePerson(null)}>
                {t('patients.link.start')}
              </button>
            )}
            <button type="button" className="btn btn-primary btn-sm" onClick={() => setOpen('addId')}>
              {t('patients.noId.add')}
            </button>
          </div>
        </div>
      )}
      {p.linkedTo && (
        <div className="notice notice-accent file-notice">
          <p>{t('patients.link.linkedTo', { fileNo: p.linkedTo.fileNo })}</p>
          <div className="notice-actions">
            {fileLink(p.linkedTo)}
            {canLink && (
              <button type="button" className="btn-text-danger" onClick={() => setOpen('undo')}>
                {t('patients.link.undo')}
              </button>
            )}
          </div>
        </div>
      )}
      {p.linkedFiles.map((file) => (
        <div key={file.id} className="notice notice-accent file-notice">
          <p>{t('patients.link.linkedFile', { fileNo: file.fileNo })}</p>
          {fileLink(file)}
        </div>
      ))}
      <div className="file-notes">
        <p>{t('patients.file.clinicOnly')}</p>
        <p>{t('patients.file.logged')}</p>
        {isAdmin && (
          <p>
            <Link className="row-link" to={`/staff/access?file=${p.fileNo}`}>
              {t('patients.file.whoOpened')}
            </Link>
          </p>
        )}
      </div>

      <AllergiesPanel patientId={p.id} allergies={allergies} canRead={canReadAllergies} closed={p.linkedTo !== null} onFileChanged={() => void fetchPatient(true)} />

      <div className="file-layout">
        <section className="panel" aria-labelledby="patient-details-title">
          <div className="panel-head">
            <h2 id="patient-details-title" className="panel-title">
              {t('patients.file.details')}
            </h2>
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => setOpen('edit')}>
              {t('patients.file.edit')}
            </button>
          </div>
          <dl className="detail-grid">
            {details.map(([label, value]) => (
              <div key={label} className="detail-row">
                <dt>{t(label)}</dt>
                <dd>{value}</dd>
              </div>
            ))}
          </dl>
        </section>

        <div className="file-side">
          {p.linkedTo === null && withoutId && <PortalAwaitsId />}
          {!withoutId && <PortalAccessPanel patientId={p.id} hasIdCard={p.identifierType === 'NATIONAL_ID'} />}
          {canLink && p.identifierType === 'NATIONAL_ID' && p.linkedTo === null && <RecordSharePanel key={p.id} patientId={p.id} />}
          <VisitsPanel patientId={p.id} closed={p.linkedTo !== null} allergies={allergies} />
        </div>
      </div>

      {open === 'edit' && <EditDetailsDialog patient={p} onClose={() => setOpen(null)} onSaved={saved} onStale={readAgain} />}
      {open === 'addId' && <AddIdDialog file={p} onClose={() => setOpen(null)} onAdded={saved} onStale={readAgain} onSamePerson={canLink ? askSamePerson : undefined} />}
      {open === 'link' && <LinkFileDialog file={p} match={match} onClose={() => setOpen(null)} onLinked={saved} onStale={readAgain} />}
      {open === 'undo' && p.linkedTo && (
        <UndoLinkDialog file={p} main={p.linkedTo} onClose={() => setOpen(null)} onUndone={saved} onStale={readAgain} />
      )}
    </>
  );
}
