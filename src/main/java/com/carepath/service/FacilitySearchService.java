package com.carepath.service;

import java.util.Comparator;
import java.util.List;

import com.carepath.domain.Facility;
import com.carepath.domain.FacilityVerificationStatus;
import com.carepath.repository.FacilityRepository;
import com.carepath.web.dto.FacilitySearchRequest;
import com.carepath.web.dto.FacilitySearchResult;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The public facility directory the login form uses to find a {@code facility_id}
 * (§1.1), ported from legacy. Name first, then a radius around coordinates, then
 * address; returns {@code id, name, type, address} only.
 *
 * <p><strong>Changes from legacy:</strong> only VERIFIED and PENDING facilities
 * appear, each tagged with its status. A pending clinic's admins sign in to set up
 * their team before the review ends, so it must be findable; a rejected or
 * suspended clinic cannot be signed in to, so listing it would only leak that it
 * exists. At most 20 results come back. The repository is unscoped: this is a
 * public request with no tenant.
 */
@Service
public class FacilitySearchService {

    static final int MAX_RESULTS = 20;

    private static final List<String> LISTED = List.of(FacilityVerificationStatus.PENDING.name(),
            FacilityVerificationStatus.VERIFIED.name());
    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double DEFAULT_RADIUS_KM = 25.0;

    private final FacilityRepository facilities;

    public FacilitySearchService(FacilityRepository facilities) {
        this.facilities = facilities;
    }

    @Transactional(readOnly = true)
    public List<FacilitySearchResult> search(FacilitySearchRequest request) {
        if (hasText(request.name())) {
            return toResults(facilities.findTop20ByVerificationStatusInAndNameContainingIgnoreCaseOrderByNameAsc(
                    LISTED, request.name().trim()));
        }
        if (request.lat() != null && request.lng() != null) {
            return searchByRadius(request.lat(), request.lng(),
                    request.radiusKm() != null ? request.radiusKm() : DEFAULT_RADIUS_KM);
        }
        if (hasText(request.address())) {
            return toResults(facilities.findTop20ByVerificationStatusInAndAddressContainingIgnoreCaseOrderByNameAsc(
                    LISTED, request.address().trim()));
        }
        return List.of();
    }

    private List<FacilitySearchResult> searchByRadius(double lat, double lng, double radiusKm) {
        double latDelta = Math.toDegrees(radiusKm / EARTH_RADIUS_KM);
        double cosLat = Math.cos(Math.toRadians(lat));
        double lngDelta = cosLat > 1e-9 ? Math.toDegrees(radiusKm / (EARTH_RADIUS_KM * cosLat)) : 180.0;
        return facilities.findByVerificationStatusInAndLatBetweenAndLngBetween(LISTED,
                        lat - latDelta, lat + latDelta, lng - lngDelta, lng + lngDelta).stream()
                .filter(f -> f.getLat() != null && f.getLng() != null)
                .map(f -> new ScoredFacility(f, haversineKm(lat, lng, f.getLat(), f.getLng())))
                .filter(sf -> sf.distanceKm() <= radiusKm)
                .sorted(Comparator.comparingDouble(ScoredFacility::distanceKm))
                .limit(MAX_RESULTS)
                .map(sf -> FacilitySearchResult.from(sf.facility()))
                .toList();
    }

    private static List<FacilitySearchResult> toResults(List<Facility> found) {
        return found.stream().map(FacilitySearchResult::from).toList();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return EARTH_RADIUS_KM * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private record ScoredFacility(Facility facility, double distanceKm) {
    }
}
