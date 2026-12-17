package com.carepath.patient;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for how two patient names are judged to be the same name, bound from
 * {@code carepath.patient.name-match.*} (see {@code application.yml}).
 *
 * <p>There is exactly one setting here, and it is a switch rather than a tuning
 * knob: whether the compound-prefix fold in
 * {@link ArabicNameNormalizer#foldCompoundPrefixes} is part of the name key that
 * search and the duplicate warning both compare.
 */
@ConfigurationProperties(prefix = "carepath.patient.name-match")
public class PatientNameMatchProperties {

    /**
     * Whether {@code عبد الرحمن} and {@code عبدالرحمن} are treated as the same name.
     *
     * <p><strong>ON.</strong> Off, a {@code عبد-} name typed with the space is not
     * found when typed without it: a trigram-accelerated {@code LIKE} is still an
     * exact substring test and the space breaks the substring, so the receptionist
     * misses the record and creates the duplicate this system exists to prevent.
     *
     * <p>The fold is narrow: only the space after the token {@code عبد}, and only
     * before a token starting with the definite article {@code ال}. No other space
     * moves, so {@code محمد علي} and {@code محمدعلي} stay different names, and two
     * genuinely different {@code عبد-} names stay different.
     *
     * <p><strong>Turning this off is not a toggle.</strong> The fold is part of the
     * single key stored in {@code patient.normalized_full_name}, which is what makes
     * detection and search agree — a search-only second key would reintroduce the
     * drift the normaliser exists to prevent. So the stored keys are derived under
     * this setting, and changing it requires recomputing every stored key, or every
     * row's key will disagree with the one the application computes. The switch is kept as a revert path,
     * with that cost attached.
     */
    private boolean foldCompoundPrefixes = true;

    public boolean isFoldCompoundPrefixes() {
        return foldCompoundPrefixes;
    }

    public void setFoldCompoundPrefixes(boolean foldCompoundPrefixes) {
        this.foldCompoundPrefixes = foldCompoundPrefixes;
    }
}
