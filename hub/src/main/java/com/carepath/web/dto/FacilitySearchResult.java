package com.carepath.web.dto;

import com.carepath.domain.Facility;

/** A public facility search hit: these four fields and nothing else. */
public record FacilitySearchResult(Long id, String name, String type, String address) {

    public static FacilitySearchResult from(Facility facility) {
        return new FacilitySearchResult(facility.getId(), facility.getName(), facility.getType(), facility.getAddress());
    }
}
