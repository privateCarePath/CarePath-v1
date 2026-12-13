package eg.wmsolutions.hospital.clinical;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoundNoteRepository extends JpaRepository<RoundNote, UUID> {
    List<RoundNote> findByHospitalIdAndAdmissionIdOrderByCreatedAtDesc(UUID hospitalId, UUID admissionId);
}
