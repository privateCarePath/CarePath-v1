package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.allergy.AllergyEntry;
import com.carepath.allergy.AllergyRecord;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** What the bound clinic wrote about allergies. Tenant-scoped and append-only. */
public interface AllergyEntryRepository extends TenantScopedRepository<AllergyEntry, Long> {

    /** Every entry of these files with what ended it: one query, so the two are from the same moment. */
    @Query("select new com.carepath.allergy.AllergyRecord(e, x) from AllergyEntry e "
            + "left join AllergyEntryEnd x on x.entryId = e.id where e.patientId in :patientIds")
    List<AllergyRecord> findRecords(@Param("patientIds") Collection<Long> patientIds);
}
