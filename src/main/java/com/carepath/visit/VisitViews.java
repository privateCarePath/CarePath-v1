package com.carepath.visit;

import java.util.List;
import java.util.Map;

import com.carepath.domain.AppUser;
import com.carepath.domain.Department;
import com.carepath.web.dto.Amendment;
import com.carepath.web.dto.PatientFileRef;
import com.carepath.web.dto.VisitResponse;
import com.carepath.web.dto.VisitReviewView;
import com.carepath.web.dto.VisitVoidView;

/** Turns visit rows into API views, with the doctor and department names joined in. */
final class VisitViews {

    static final VisitNesting.Shape<Visit> SHAPE =
            new VisitNesting.Shape<>(Visit::getId, Visit::getAmendsVisitId, Visit::getCreatedAt);

    private VisitViews() {
    }

    /** The doctors and departments the rows name, by id. */
    record Names(Map<Long, AppUser> doctors, Map<Long, Department> departments) {

        String doctor(Long id) {
            AppUser user = doctors.get(id);
            return user == null ? null : user.getFullName();
        }

        String department(Long id) {
            Department department = id == null ? null : departments.get(id);
            return department == null ? null : department.getName();
        }
    }

    /**
     * The patient's reviews and the voids of the rows, by visit id, and the linked files that some of the
     * rows come from, by patient id.
     */
    record Marks(Map<Long, VisitReviewView> reviews, Map<Long, VisitVoidView> voids,
                 Map<Long, PatientFileRef> linkedFiles) {

        /** For a row just written, which has none. */
        static final Marks NONE = new Marks(Map.of(), Map.of(), Map.of());
    }

    static VisitResponse response(Visit v, List<Amendment> amendments, Names names) {
        return response(v, amendments, names, Marks.NONE);
    }

    static VisitResponse response(Visit v, List<Amendment> amendments, Names names, Marks marks) {
        return new VisitResponse(v.getId(), v.getPatientId(), v.getDoctorId(), names.doctor(v.getDoctorId()),
                v.getDoctorSpecialtySnapshot(), v.getDepartmentId(), names.department(v.getDepartmentId()),
                v.getVisitDatetime(), v.getDiagnosis(), v.getNotes(), v.getAmendsVisitId(), v.getAmendmentReason(),
                v.isPatientVisible(), v.getCreatedAt(), amendments, marks.reviews().get(v.getId()),
                marks.voids().get(v.getId()), marks.linkedFiles().get(v.getPatientId()));
    }

    static Amendment amendment(Visit v, Names names) {
        return amendment(v, names, Marks.NONE);
    }

    static Amendment amendment(Visit v, Names names, Marks marks) {
        return new Amendment(v.getId(), v.getDoctorId(), names.doctor(v.getDoctorId()), v.getDoctorSpecialtySnapshot(),
                v.getDepartmentId(), names.department(v.getDepartmentId()), v.getVisitDatetime(), v.getDiagnosis(),
                v.getNotes(), v.getAmendmentReason(), v.getCreatedAt(), marks.reviews().get(v.getId()),
                marks.voids().get(v.getId()));
    }
}
