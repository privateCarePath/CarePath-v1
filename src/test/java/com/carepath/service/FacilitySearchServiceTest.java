package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import com.carepath.domain.Facility;
import com.carepath.repository.FacilityRepository;
import com.carepath.web.dto.FacilitySearchRequest;
import com.carepath.web.dto.FacilitySearchResult;
import org.junit.jupiter.api.Test;

/** Ported from legacy; every repository read lists PENDING and VERIFIED only (A2). */
class FacilitySearchServiceTest {

    private static final List<String> LISTED = List.of("PENDING", "VERIFIED");

    private final FacilityRepository facilities = mock(FacilityRepository.class);
    private final FacilitySearchService service = new FacilitySearchService(facilities);

    private static Facility facility(long id, String name, String type, String address, Double lat, Double lng) {
        Facility f = new Facility();
        f.setId(id);
        f.setName(name);
        f.setType(type);
        f.setAddress(address);
        f.setLat(lat);
        f.setLng(lng);
        f.setVerificationStatus("VERIFIED");
        return f;
    }

    @Test
    void nameSearchTakesPriority_andMapsToSafeProjection() {
        when(facilities.findTop20ByVerificationStatusInAndNameContainingIgnoreCaseOrderByNameAsc(LISTED, "alpha"))
                .thenReturn(List.of(facility(1, "Alpha Clinic", "CLINIC", "1 St", 1.0, 2.0)));

        List<FacilitySearchResult> results = service.search(
                new FacilitySearchRequest("alpha", 10.0, 20.0, 5.0, "some address"));

        assertThat(results).containsExactly(new FacilitySearchResult(1L, "Alpha Clinic", "CLINIC", "1 St", "VERIFIED"));
    }

    @Test
    void radiusSearch_filtersOutOfRange_sortsNearestFirst_andCapsAt20() {
        List<Facility> candidates = new ArrayList<>();
        candidates.add(facility(3, "Far", "HOSPITAL", "far", 34.2, 37.2));
        candidates.add(facility(2, "Mid", "CLINIC", "mid", 33.6, 36.4));
        candidates.add(facility(1, "Close", "CLINIC", "near", 33.505, 36.295));
        for (int i = 0; i < 30; i++) {
            candidates.add(facility(100 + i, "Ring " + i, "CLINIC", "ring", 33.55, 36.35));
        }
        when(facilities.findByVerificationStatusInAndLatBetweenAndLngBetween(eq(LISTED), anyDouble(), anyDouble(),
                anyDouble(), anyDouble())).thenReturn(candidates);

        List<FacilitySearchResult> results = service.search(new FacilitySearchRequest(null, 33.5, 36.3, 25.0, null));

        assertThat(results).hasSize(20);
        assertThat(results.get(0).name()).isEqualTo("Close");
        assertThat(results).extracting(FacilitySearchResult::name).doesNotContain("Far");
    }

    @Test
    void radiusSearch_ignoresFacilitiesMissingCoordinates() {
        when(facilities.findByVerificationStatusInAndLatBetweenAndLngBetween(eq(LISTED), anyDouble(), anyDouble(),
                anyDouble(), anyDouble())).thenReturn(List.of(facility(1, "NoCoords", "CLINIC", "unknown", null, null)));

        assertThat(service.search(new FacilitySearchRequest(null, 33.5, 36.3, 25.0, null))).isEmpty();
    }

    @Test
    void addressSearch_isUsedWhenNoNameOrCoordinates() {
        when(facilities.findTop20ByVerificationStatusInAndAddressContainingIgnoreCaseOrderByNameAsc(LISTED, "damascus"))
                .thenReturn(List.of(facility(5, "Citycare", "HOSPITAL", "Damascus", null, null)));

        List<FacilitySearchResult> results = service.search(new FacilitySearchRequest(null, null, null, null, "damascus"));

        assertThat(results).extracting(FacilitySearchResult::id).containsExactly(5L);
    }

    @Test
    void emptyRequest_returnsNoResults() {
        assertThat(service.search(new FacilitySearchRequest(null, null, null, null, null))).isEmpty();
    }
}
