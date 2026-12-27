package com.carepath.allergy;

import static com.carepath.allergy.AllergyEnding.CORRECTED;
import static com.carepath.allergy.AllergyEnding.OUTDATED;
import static com.carepath.allergy.AllergyEnding.REMOVED;
import static com.carepath.allergy.AllergyKind.ALLERGY;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.carepath.allergy.AllergyPicture.Past;
import com.carepath.allergy.AllergyPicture.Shape;
import org.junit.jupiter.api.Test;

/** What a patient's file says about allergies, from its rows alone (ALG-6, ALG-7). */
class AllergyPictureTest {

    private record Row(long id, AllergyKind kind, AllergyEnding ended) {
    }

    private static final Shape<Row> SHAPE = new Shape<>(Row::id, Row::kind, Row::ended);

    @Test
    void nothing_isNotRecorded() {
        assertThat(picture()).isEqualTo(new AllergyPicture<>(AllergyState.NOT_RECORDED, List.of(), null, List.of()));
    }

    @Test
    void standingAllergies_areListed_oldestFirst() {
        AllergyPicture<Row> picture = picture(allergy(2, null), allergy(1, null));

        assertThat(picture.state()).isEqualTo(AllergyState.LISTED);
        assertThat(picture.allergies()).extracting(Row::id).containsExactly(1L, 2L);
        assertThat(picture.earlier()).isEmpty();
    }

    @Test
    void noneKnown_alone() {
        AllergyPicture<Row> picture = picture(noneKnown(1, null));

        assertThat(picture.state()).isEqualTo(AllergyState.NONE_KNOWN);
        assertThat(picture.noneKnown().id()).isEqualTo(1);
        assertThat(picture.earlier()).isEmpty();
    }

    @Test
    void noneKnown_thenAnAllergy_thenItsRemoval_isNotRecorded() {
        AllergyPicture<Row> picture = picture(noneKnown(1, null), allergy(2, REMOVED));

        assertThat(picture.state()).isEqualTo(AllergyState.NOT_RECORDED);
        assertThat(picture.noneKnown()).isNull();
        assertThat(picture.earlier()).containsExactly(new Past<>(allergy(2, REMOVED), REMOVED),
                new Past<>(noneKnown(1, null), OUTDATED));
    }

    @Test
    void noneKnown_afterARemovedAllergy_counts() {
        AllergyPicture<Row> picture = picture(allergy(1, REMOVED), noneKnown(2, null));

        assertThat(picture.state()).isEqualTo(AllergyState.NONE_KNOWN);
        assertThat(picture.earlier()).containsExactly(new Past<>(allergy(1, REMOVED), REMOVED));
    }

    /** As when two files are linked: the answer in one is newer than the allergy in the other. */
    @Test
    void aStandingAllergy_winsOverANewerNoneKnown() {
        AllergyPicture<Row> picture = picture(allergy(1, null), noneKnown(2, null));

        assertThat(picture.state()).isEqualTo(AllergyState.LISTED);
        assertThat(picture.noneKnown()).isNull();
        assertThat(picture.earlier()).containsExactly(new Past<>(noneKnown(2, null), OUTDATED));
    }

    @Test
    void ofTwoAnswers_theNewestCounts() {
        AllergyPicture<Row> picture = picture(noneKnown(1, null), noneKnown(2, null), noneKnown(3, REMOVED));

        assertThat(picture.noneKnown().id()).isEqualTo(2);
        assertThat(picture.earlier()).containsExactly(new Past<>(noneKnown(3, REMOVED), REMOVED),
                new Past<>(noneKnown(1, null), OUTDATED));
    }

    @Test
    void aCorrection_leavesOneLine() {
        AllergyPicture<Row> picture = picture(allergy(1, CORRECTED), allergy(2, null));

        assertThat(picture.allergies()).extracting(Row::id).containsExactly(2L);
        assertThat(picture.earlier()).containsExactly(new Past<>(allergy(1, CORRECTED), CORRECTED));
    }

    private static AllergyPicture<Row> picture(Row... rows) {
        return AllergyPicture.of(List.of(rows), SHAPE);
    }

    private static Row allergy(long id, AllergyEnding ended) {
        return new Row(id, ALLERGY, ended);
    }

    private static Row noneKnown(long id, AllergyEnding ended) {
        return new Row(id, AllergyKind.NONE_KNOWN, ended);
    }
}
