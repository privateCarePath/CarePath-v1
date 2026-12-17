package com.carepath.patient;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for {@link ArabicNameNormalizer}, one fold rule at a time.
 *
 * <p>These are written as "these two spellings are the same name" rather than
 * "this input produces this exact string", because that is the property the rest of
 * the system depends on: search and duplicate detection both compare two normalised
 * names to each other, and neither ever inspects the key itself. Asserting the
 * literal output would pin details — which of two equivalent letters is the target
 * of a fold — that no caller can observe.
 */
class ArabicNameNormalizerTest {

    private static final ArabicNameNormalizer NORMALIZER = new ArabicNameNormalizer(properties(true));

    private static PatientNameMatchProperties properties(boolean fold) {
        PatientNameMatchProperties properties = new PatientNameMatchProperties();
        properties.setFoldCompoundPrefixes(fold);
        return properties;
    }

    // ------------------------------------------------------------------
    // One rule at a time
    // ------------------------------------------------------------------

    /**
     * Every alef form folds onto the bare alef. This is the pair from the bug
     * report: {@code أحمد} and {@code احمد} are the same man, and a receptionist
     * types whichever their keyboard and habits produce.
     */
    @ParameterizedTest
    @ValueSource(strings = {"أحمد", "احمد", "آحمد", "إحمد", "ٱحمد"})
    void everyAlefFormNormalisesToTheSameName(String spelling) {
        assertThat(NORMALIZER.normalize(spelling))
                .isEqualTo(NORMALIZER.normalize("احمد"));
    }

    /** Harakat are optional in writing, so they cannot be part of the identity. */
    @ParameterizedTest
    @CsvSource({
            "محمّد, محمد",          // shadda
            "مُحمد, محمد",          // damma
            "مَحمَد, محمد",          // fatha
            "محمدٌ, محمد",          // dammatan
            "رحمٰن, رحمن",           // superscript alef
    })
    void harakatAreNotPartOfTheName(String withMarks, String withoutMarks) {
        assertThat(NORMALIZER.normalize(withMarks))
                .isEqualTo(NORMALIZER.normalize(withoutMarks));
    }

    /** Taa marbuta and a plain haa are the same ending. {@code فاطمة} / {@code فاطمه}. */
    @Test
    void taaMarbutaFoldsOntoHaa() {
        assertThat(NORMALIZER.normalize("فاطمة"))
                .isEqualTo(NORMALIZER.normalize("فاطمه"));
    }

    /** Alef maqsura and yaa in final position. {@code على} / {@code علي}. */
    @Test
    void alefMaqsuraFoldsOntoYaa() {
        assertThat(NORMALIZER.normalize("على"))
                .isEqualTo(NORMALIZER.normalize("علي"));
    }

    /** The hamza carriers fold onto their carrier letter, and a bare hamza is dropped. */
    @ParameterizedTest
    @CsvSource({
            "رؤوف, رووف",
            "هنائي, هنايي",
            "أسماء, اسما",
    })
    void hamzaCarriersFoldOntoTheirCarrier(String withHamza, String withoutHamza) {
        assertThat(NORMALIZER.normalize(withHamza))
                .isEqualTo(NORMALIZER.normalize(withoutHamza));
    }

    /** Tatweel stretches a joining stroke and says nothing about the name. */
    @Test
    void tatweelIsStripped() {
        assertThat(NORMALIZER.normalize("محـــمد"))
                .isEqualTo(NORMALIZER.normalize("محمد"));
    }

    /** Both Arabic-Indic digit blocks land on ASCII, so a stray number is one value. */
    @Test
    void arabicIndicDigitsFoldToLatin() {
        assertThat(NORMALIZER.normalize("محمد ٢٠٢٤")).isEqualTo(NORMALIZER.normalize("محمد 2024"));
        assertThat(NORMALIZER.normalize("محمد ۲۰۲۴")).isEqualTo(NORMALIZER.normalize("محمد 2024"));
    }

    /**
     * NFKC folds the presentation forms — the code points that encode a letter's
     * joining shape separately — onto the ordinary letters, which is what lets every
     * rule above be written once against one representation.
     */
    @Test
    void presentationFormsFoldOntoOrdinaryLetters() {
        // The initial/medial/final presentation forms of the letters in محمد — the
        // shapes a copy-paste out of a PDF or a legacy system can produce.
        assertThat(NORMALIZER.normalize("ﻣﺤﻤﺪ"))
                .isEqualTo(NORMALIZER.normalize("محمد"));
        // And the lam-alef ligature, which is one code point standing for two letters.
        assertThat(NORMALIZER.normalize("ﻻمين"))
                .isEqualTo(NORMALIZER.normalize("لامين"));
    }

    /** Zero-width and bidi marks ride along in pasted text and are invisible. */
    @Test
    void invisibleFormattingMarksAreStripped() {
        assertThat(NORMALIZER.normalize("‏محمد‎ ‍علي‬"))
                .isEqualTo(NORMALIZER.normalize("محمد علي"));
    }

    // ------------------------------------------------------------------
    // Latin names must be exactly as unaffected as they were before
    // ------------------------------------------------------------------

    /**
     * No Arabic rule touches a Latin-script name: what comes out is what the old
     * {@code trim + lowercase + collapse spaces} produced, character for character.
     * This is the regression guard for every non-Arabic patient in the system.
     */
    @ParameterizedTest
    @CsvSource({
            "'  John   Smith  ', 'john smith'",
            "'MARY-JANE  O''BRIEN', 'mary-jane o''brien'",
            "'Jean-Luc  Picard', 'jean-luc picard'",
            "'Ahmed Hassan', 'ahmed hassan'",
    })
    void latinNamesGetOnlyTheOldTrimLowercaseCollapse(String input, String expected) {
        assertThat(NORMALIZER.normalize(input)).isEqualTo(expected);
    }

    /**
     * A Latin name is unchanged by the Arabic rules in the strongest sense
     * available: the result equals what the previous implementation produced.
     */
    @Test
    void latinNameMatchesThePreviousImplementationExactly() {
        String input = "  Dr.  Mostafa   EL-Sayed  ";
        String previousImplementation = input.trim().toLowerCase().replaceAll("\\s+", " ");
        assertThat(NORMALIZER.normalize(input)).isEqualTo(previousImplementation);
    }

    /** A mixed name gets each script's treatment and neither interferes. */
    @Test
    void mixedArabicAndLatinNormalisesOnBothSides() {
        assertThat(NORMALIZER.normalize("Dr.  أحمد   Hassan"))
                .isEqualTo(NORMALIZER.normalize("dr. احمد hassan"));
        assertThat(NORMALIZER.normalize("فاطمة  SMITH"))
                .isEqualTo(NORMALIZER.normalize("فاطمه smith"));
    }

    // ------------------------------------------------------------------
    // Degenerate input
    // ------------------------------------------------------------------

    /**
     * Nothing here throws. Normalisation runs on the registration path, where
     * rejecting a blank name is the validator's job — a normaliser that threw would
     * turn a 400 into a 500 and would make the duplicate check the thing that
     * failed.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   ", "\t\n", "a", "م", "ء", "ـ", "ً", "-", "'"})
    void degenerateInputIsNeverAnException(String input) {
        assertThat(NORMALIZER.normalize(input)).isNotNull();
    }

    @Test
    void nullNormalisesToEmptyRatherThanThrowing() {
        assertThat(NORMALIZER.normalize(null)).isEmpty();
    }

    @Test
    void inputThatIsNothingButMarksNormalisesToEmpty() {
        // A standalone hamza and a lone tatweel both carry no letter at all.
        assertThat(NORMALIZER.normalize("ء")).isEmpty();
        assertThat(NORMALIZER.normalize("ـً")).isEmpty();
        assertThat(NORMALIZER.normalize("   ")).isEmpty();
    }

    @Test
    void singleCharacterNamesSurvive() {
        assertThat(NORMALIZER.normalize("م")).isEqualTo("م");
        assertThat(NORMALIZER.normalize("A")).isEqualTo("a");
        assertThat(NORMALIZER.normalize("أ")).isEqualTo("ا");
    }

    /** Applying the normaliser to its own output must change nothing. */
    @ParameterizedTest
    @ValueSource(strings = {"أحمد محمّد على", "فاطمة السيد", "John Smith", "عبد الرحمن", "", "ء"})
    void normalisationIsIdempotent(String input) {
        String once = NORMALIZER.normalize(input);
        assertThat(NORMALIZER.normalize(once)).isEqualTo(once);
    }

    // ------------------------------------------------------------------
    // The compound fold — part of the key
    // ------------------------------------------------------------------

    /**
     * The four {@code عبد-} compounds that actually turn up at an Egyptian desk,
     * each written both ways. These are the pairs the fold exists for: without it
     * search misses them outright, because a substring match has no tolerance for a
     * space that is not there.
     */
    @ParameterizedTest
    @CsvSource({
            "عبد الله, عبدالله",
            "عبد الرحمن, عبدالرحمن",
            "عبد العزيز, عبدالعزيز",
            "عبد الناصر, عبدالناصر",
    })
    void theTwoSpellingsOfACompoundNameAreOneKey(String split, String joined) {
        assertThat(NORMALIZER.normalize(split))
                .isEqualTo(NORMALIZER.normalize(joined));
    }

    /** And with the rest of the name attached, which is how they are actually filed. */
    @Test
    void compoundNamesFoldWithTheRestOfTheNameAttached() {
        assertThat(NORMALIZER.normalize("عبد الله محمود حسن"))
                .isEqualTo(NORMALIZER.normalize("عبدالله محمود حسن"));
    }

    /** The fold survives the other rules: a hamza'd, diacritic'd spelling folds too. */
    @Test
    void compoundFoldComposesWithTheOtherRules() {
        assertThat(NORMALIZER.normalize("عبد الرحمٰن"))
                .isEqualTo(NORMALIZER.normalize("عبدالرحمن"));
    }

    /**
     * The fold moves the space after {@code عبد} and NO other space in the name.
     * Without that, two people called {@code محمد علي} and {@code محمدعلي} would
     * share a key — over-matching, on a system with no merge path, is the more
     * expensive direction to be wrong in.
     */
    @Test
    void theFoldMovesNoOtherSpace() {
        assertThat(NORMALIZER.normalize("محمد علي"))
                .isNotEqualTo(NORMALIZER.normalize("محمدعلي"));
        assertThat(NORMALIZER.normalize("احمد حسن"))
                .isNotEqualTo(NORMALIZER.normalize("احمدحسن"));
    }

    /**
     * {@code عبد} followed by an ordinary given name is a first name and a father's
     * name, not a compound, so the definite article is required before the fold
     * applies. This is what keeps {@code عبده} and {@code عبد محمد} out of it.
     */
    @Test
    void theFoldRequiresTheDefiniteArticle() {
        assertThat(NORMALIZER.normalize("عبد محمد"))
                .isEqualTo("عبد محمد");
        assertThat(NORMALIZER.normalize("عبده حسن"))
                .isEqualTo("عبده حسن");
    }

    /** Two different compounds stay two different names — the fold closes only the spelling gap. */
    @Test
    void differentCompoundNamesStayDifferent() {
        assertThat(NORMALIZER.normalize("عبد الله محمود"))
                .isNotEqualTo(NORMALIZER.normalize("عبد الرحمن محمود"));
    }

    /** The fold is configuration (ID-R14): a normaliser built with it off keeps the space — the revert path. */
    @Test
    void theFoldCanBeTurnedOffForARevert() {
        ArabicNameNormalizer unfolded = new ArabicNameNormalizer(properties(false));
        assertThat(unfolded.isCompoundFoldEnabled()).isFalse();
        assertThat(unfolded.normalize("عبد الله")).isNotEqualTo(unfolded.normalize("عبدالله"));
        assertThat(NORMALIZER.isCompoundFoldEnabled()).isTrue();
        assertThat(NORMALIZER.normalize("عبد الله")).isEqualTo(NORMALIZER.normalize("عبدالله"));
    }

    /** Every rule but the fold is the same with the fold off. */
    @Test
    void turningTheFoldOffChangesNothingElse() {
        ArabicNameNormalizer unfolded = new ArabicNameNormalizer(properties(false));
        assertThat(unfolded.normalize("أحمد  فاطمة ٢٠")).isEqualTo(NORMALIZER.normalize("أحمد  فاطمة ٢٠"));
    }

    @Test
    void compoundFoldHandlesDegenerateInput() {
        assertThat(NORMALIZER.foldCompoundPrefixes("")).isEmpty();
        assertThat(NORMALIZER.foldCompoundPrefixes(null)).isEmpty();
        assertThat(NORMALIZER.normalize("عبد")).isEqualTo("عبد");
        assertThat(NORMALIZER.normalize("عبد ")).isEqualTo("عبد");
    }
}
