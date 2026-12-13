package eg.wmsolutions.hospital.nursing;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NursingNoteRepository extends JpaRepository<NursingNote, UUID> {
    List<NursingNote> findTop50ByHospitalIdAndAdmissionIdOrderByCreatedAtDesc(UUID hospitalId, UUID admissionId);
}
