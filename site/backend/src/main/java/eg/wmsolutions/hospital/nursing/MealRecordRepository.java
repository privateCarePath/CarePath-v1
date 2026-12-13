package eg.wmsolutions.hospital.nursing;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MealRecordRepository extends JpaRepository<MealRecord, UUID> {
    List<MealRecord> findByHospitalIdAndAdmissionIdInAndMealDate(UUID hospitalId, Collection<UUID> admissionIds, LocalDate date);

    boolean existsByHospitalIdAndAdmissionIdAndMealDateAndMeal(UUID hospitalId, UUID admissionId, LocalDate date, Meal meal);
}
