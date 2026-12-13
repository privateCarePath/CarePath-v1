import type { Admission } from '../api/types';
import { formatDateTime } from '../utils/format';

export function PatientHeader({ admission, onChange }: { admission: Admission; onChange?: () => void }) {
  return (
    <div className="cp-patient-head">
      <div className="cp-stack-tight">
        <strong className="cp-patient-name">{admission.patient?.fullName}</strong>
        <span className="cp-muted">
          ملف <bdi dir="ltr">{admission.patient?.mrn}</bdi>
          {admission.patient?.age != null && <> · {admission.patient.age} سنة</>}
          {' · '}سرير <bdi dir="ltr">{admission.bed?.code}</bdi> {admission.bed?.wardName}
          {' · '}{admission.attendingDoctor}
          {' · '}دخل {formatDateTime(admission.admittedAt)}
        </span>
      </div>
      {onChange && <button type="button" className="cp-link" onClick={onChange}>مريض تاني</button>}
    </div>
  );
}
