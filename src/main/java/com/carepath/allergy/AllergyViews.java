package com.carepath.allergy;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.carepath.allergy.AllergyPicture.Past;
import com.carepath.domain.AppUser;
import com.carepath.repository.AppUserRepository;
import com.carepath.web.dto.AllergyListResponse;
import com.carepath.web.dto.AllergyListResponse.Earlier;
import com.carepath.web.dto.AllergyListResponse.Line;
import com.carepath.web.dto.PatientFileRef;

import org.springframework.stereotype.Component;

/** Turns what the rows say into the answer the staff pages read, names included. */
@Component
class AllergyViews {

    /** Earlier entries sent, the newest ones. */
    static final int EARLIER = 100;

    private final AppUserRepository users;

    AllergyViews(AppUserRepository users) {
        this.users = users;
    }

    /** @param emergency the emergency files some of the rows come from, by patient id */
    AllergyListResponse response(AllergyPicture<AllergyRecord> picture, Map<Long, PatientFileRef> emergency) {
        var earlier = picture.earlier().stream().limit(EARLIER).toList();
        Map<Long, String> names = names(Stream.of(picture.allergies().stream(), Stream.ofNullable(picture.noneKnown()),
                earlier.stream().map(Past::row)).flatMap(rows -> rows));
        AllergyRecord noneKnown = picture.noneKnown();
        return new AllergyListResponse(picture.state(),
                picture.allergies().stream().map(row -> line(row, names, emergency)).toList(),
                noneKnown == null ? null : line(noneKnown, names, emergency),
                earlier.stream().map(past -> earlier(past, names, emergency)).toList(), picture.earlier().size());
    }

    private static Line line(AllergyRecord row, Map<Long, String> names, Map<Long, PatientFileRef> emergency) {
        AllergyEntry e = row.entry();
        return new Line(e.getId(), e.getSubstance(), e.getReaction(), names.get(e.getRecordedBy()), e.getRecordedAs(),
                e.getCreatedAt(), emergency.get(e.getPatientId()));
    }

    private static Earlier earlier(Past<AllergyRecord> past, Map<Long, String> names,
                                   Map<Long, PatientFileRef> emergency) {
        AllergyEntry e = past.row().entry();
        AllergyEntryEnd end = past.row().end();
        return new Earlier(e.getId(), e.getKind(), e.getSubstance(), e.getReaction(), names.get(e.getRecordedBy()),
                e.getRecordedAs(), e.getCreatedAt(), emergency.get(e.getPatientId()), past.ending(),
                end == null ? null : names.get(end.getEndedBy()), end == null ? null : end.getCreatedAt(),
                end == null ? null : end.getReason());
    }

    private Map<Long, String> names(Stream<AllergyRecord> rows) {
        Set<Long> ids = rows.flatMap(row -> Stream.of(row.entry().getRecordedBy(),
                        row.end() == null ? null : row.end().getEndedBy()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        return users.findAllById(ids).stream().filter(user -> user.getFullName() != null)
                .collect(Collectors.toMap(AppUser::getId, AppUser::getFullName));
    }
}
