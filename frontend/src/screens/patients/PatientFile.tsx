import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { patientsApi, type Patient } from '../../api/patients';
import { IconArrowBack } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { Empty, ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { EditDetailsDialog } from './EditDetailsDialog';
import { sexKey, useAuthLost } from './shared';

type Load = { state: 'loading' } | { state: 'notFound' } | { state: 'failed' } | { state: 'ready'; patient: Patient };

/**
 * One patient's file at this clinic: who they are, the two notes the design asks for (only this
 * clinic's records show; opening the file is logged under your name), Details with Edit, and an
 * empty Visits area. A national-ID patient shows the tag, never the number.
 */
export function PatientFile() {
  const { t } = useI18n();
  const { id } = useParams();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [editing, setEditing] = useState(false);

  const fetchPatient = useCallback(async () => {
    const patientId = Number(id);
    if (!Number.isInteger(patientId) || patientId <= 0) {
      setLoad({ state: 'notFound' });
      return;
    }
    setLoad({ state: 'loading' });
    try {
      setLoad({ state: 'ready', patient: await patientsApi.get(patientId) });
    } catch (err) {
      if (onAuthLost(err)) return;
      setLoad(codeOf(err) === 'PATIENT_NOT_FOUND' ? { state: 'notFound' } : { state: 'failed' });
    }
  }, [id, onAuthLost]);

  useEffect(() => {
    void fetchPatient();
  }, [fetchPatient]);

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
  const sex = sexKey(p.gender);
  const summary = [
    sex ? t(sex) : null,
    p.age === null ? null : t('patients.age', { age: p.age }),
    t('patients.file.fileNo', { fileNo: p.fileNo }),
  ].filter(Boolean);
  const none = t('patients.file.none');
  /** Free text the staff typed: isolated, so a Latin address reads right on an Arabic page. */
  const text = (v: string | null) => (v ? <bdi>{v}</bdi> : none);
  const marital = p.maritalStatus ? t(`patients.marital.${p.maritalStatus}` as MessageKey) : none;
  const details: [MessageKey, ReactNode][] = [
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
        title={p.fullName}
        meta={
          <span className="tag tag-neutral">
            {p.identifierType === 'NATIONAL_ID' ? t('patients.file.tagNationalId') : t('patients.file.tagPassport')}
          </span>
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

      <div className="file-notes">
        <p>{t('patients.file.clinicOnly')}</p>
        <p>{t('patients.file.logged')}</p>
      </div>

      <div className="file-layout">
        <section className="panel" aria-labelledby="patient-details-title">
          <div className="panel-head">
            <h2 id="patient-details-title" className="panel-title">
              {t('patients.file.details')}
            </h2>
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => setEditing(true)}>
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

        <section className="panel" aria-labelledby="patient-visits-title">
          <h2 id="patient-visits-title" className="panel-title">
            {t('patients.file.visits')}
          </h2>
          <Empty title={t('patients.file.visitsEmpty')} body={t('patients.file.visitsBody')} />
        </section>
      </div>

      {editing && (
        <EditDetailsDialog
          patient={p}
          onClose={() => setEditing(false)}
          onSaved={(saved) => {
            setLoad({ state: 'ready', patient: saved });
            setEditing(false);
          }}
        />
      )}
    </>
  );
}
