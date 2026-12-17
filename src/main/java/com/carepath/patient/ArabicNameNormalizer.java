package com.carepath.patient;

import java.text.Normalizer;
import java.util.Locale;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Canonicalises a personal name so that the same human, written the way Arabic is
 * actually written, produces the same string every time.
 *
 * <h2>Why this exists</h2>
 * Arabic has several ways to write the same name and no convention that everyone
 * follows. {@code أحمد} and {@code احمد} differ only by whether the typist bothered
 * with the hamza; {@code محمد} and {@code محمّد} by whether the shadda was typed;
 * {@code فاطمة} and {@code فاطمه} by whether the taa marbuta was spelled as a plain
 * haa, which on an Egyptian keyboard is the more common of the two. To a byte
 * comparison these are different names. To a receptionist and to the patient they
 * are the same name, so the record is not found and a second one is created, and
 * there is no merge path to undo it.
 *
 * <p>This class is the single definition of "the same name" for the whole system.
 * Both places that need it — the duplicate check on registration and the search
 * query — go through it, so they cannot drift apart, and
 * {@code patient.normalized_full_name} stores its output so the database can be
 * queried on the same form.
 *
 * <h2>What it is not</h2>
 * The normalised form is a <em>match key</em>, never a display value. The name the
 * patient gave is stored untouched in {@code patient.full_name} and is what every
 * response, document and screen shows. Nothing here is reversible and nothing here
 * is meant to be read by a human.
 *
 * <h2>The rules, in the order they are applied</h2>
 * <ol>
 *   <li><b>NFKC.</b> Collapses the compatibility forms — the Arabic Presentation
 *       Forms blocks, in which the same letter has a separate code point per
 *       joining shape, and the lam-alef ligatures — onto the ordinary letters.
 *       Everything below is written against that one representation.</li>
 *   <li><b>Invisible characters.</b> Tatweel/kashida ({@code U+0640}), which is
 *       decoration that stretches a joining stroke and carries no sound, plus the
 *       zero-width and bidirectional formatting marks that ride along in text
 *       pasted out of a browser or a PDF. All carry no phonetic content, so they
 *       are deleted rather than turned into a space.</li>
 *   <li><b>Harakat.</b> The vowel and gemination marks {@code U+064B–U+065F} and
 *       the superscript alef {@code U+0670}. Optional in ordinary writing, so their
 *       presence says something about the typist, not about the name — this is
 *       what makes {@code محمّد} and {@code محمد} the same.</li>
 *   <li><b>Alef.</b> {@code أ إ آ ٱ → ا}. The hamza on an alef is routinely dropped
 *       when typing.</li>
 *   <li><b>Alef maqsura.</b> {@code ى → ي}. Egyptian typing uses the two
 *       interchangeably in final position ({@code على} / {@code علي}).</li>
 *   <li><b>Taa marbuta.</b> {@code ة → ه}. {@code فاطمة} / {@code فاطمه}.</li>
 *   <li><b>Hamza carriers.</b> {@code ؤ → و}, {@code ئ → ي}, and the standalone
 *       hamza {@code ء} is deleted — it has no carrier to fold onto.</li>
 *   <li><b>Digits.</b> Arabic-Indic {@code ٠-٩} and Extended Arabic-Indic
 *       {@code ۰-۹} to {@code 0-9}. Digits have no business in a name, but when one
 *       appears it should not depend on which digit block the keyboard produced.</li>
 *   <li><b>Whitespace and case.</b> Trim, collapse runs of whitespace to a single
 *       space, lowercase in {@link Locale#ROOT}. This is the behaviour that was
 *       here before, kept intact: it is what a Latin-script name relies on, and no
 *       rule above touches Latin letters at all.</li>
 *   <li><b>Compound prefix.</b> {@code عبد الله → عبدالله}. Last, because it
 *       compares whole tokens and so needs the collapse above to have run. See
 *       {@link #foldCompoundPrefixes}.</li>
 * </ol>
 *
 * <h2>The compound fold is part of the key</h2>
 * {@code عبد الرحمن} and {@code عبدالرحمن} are the same name written with and
 * without the internal space, and both spellings are ordinary in Egypt. Step 10 of
 * {@link #normalize} folds them together — narrowly: only the space after the exact
 * token {@code عبد}, and only before a token beginning with the definite article
 * {@code ال}. See {@link #foldCompoundPrefixes} for why both conditions are needed.
 *
 * <p>Left off, a {@code عبد-} name typed with the space is not found when typed
 * without it: a trigram index accelerates {@code LIKE '%…%'} but the match is
 * still an exact substring test, and the space breaks the substring. The
 * receptionist is told the patient is not registered and creates a second record.
 *
 * <h2>One key, not two</h2>
 * The fold is applied <em>inside</em> {@link #normalize}, so it lands in the single
 * value stored in {@code patient.normalized_full_name} and both duplicate detection
 * and search read the same key. A search-only second key would reintroduce exactly
 * the drift this class exists to prevent — two definitions of "the same name",
 * disagreeing the moment one is edited.
 *
 * <p>The consequence is that the switch is a <em>deployment</em> decision, not a
 * runtime one: flipping it invalidates every stored key, which must then be
 * recomputed. The service, not the entity, derives the key, so the setting is an
 * injected dependency (ID-R14) rather than process-wide state.
 */
@Component
@EnableConfigurationProperties(PatientNameMatchProperties.class)
public class ArabicNameNormalizer {

    /** Tatweel plus the zero-width and bidi formatting marks. Deleted outright. */
    private static final String INVISIBLE = "[\\u0640\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069\\uFEFF]";

    /** Harakat: fathatan through the shadda/sukun run, plus the superscript alef. */
    private static final String HARAKAT = "[\\u064B-\\u065F\\u0670]";

    /** Alef with hamza above/below, madda, and wasla. */
    private static final String ALEF_FORMS = "[\\u0622\\u0623\\u0625\\u0671]";

    /** Anything Java calls whitespace, after NFKC has folded NBSP onto a space. */
    private static final String WHITESPACE = "\\s+";

    /**
     * The one compound prefix this system folds. {@code عبد} ("servant of") is
     * followed by one of the names of God and is written either joined or split; it
     * is by far the most common compound in Egyptian names.
     */
    private static final String ABD = "عبد";

    /**
     * The definite article the second half of a {@code عبد-} compound begins with —
     * {@code عبد الله}, {@code عبد الرحمن}, {@code عبد العزيز}. Requiring it is what
     * keeps the fold off {@code عبد محمد}, where {@code عبد} is a complete given name
     * and the token after it is a different person's name entirely.
     */
    private static final String AL = "ال";

    private final boolean foldCompoundPrefixes;


    /** The compound fold (ID-R14) is configuration, read once; there is no process-wide switch. */
    public ArabicNameNormalizer(PatientNameMatchProperties properties) {
        this.foldCompoundPrefixes = properties.isFoldCompoundPrefixes();
    }


    /** Whether the compound fold is currently applied. For logging and tests. */
    public boolean isCompoundFoldEnabled() {
        return foldCompoundPrefixes;
    }

    /**
     * The match key for a name. Never null: a null or blank input normalises to the
     * empty string rather than throwing, because this runs on the registration path
     * and a validation failure belongs to the validator, not to a normaliser.
     */
    public String normalize(String name) {
        if (name == null) {
            return "";
        }
        String value = Normalizer.normalize(name, Normalizer.Form.NFKC);
        value = value.replaceAll(INVISIBLE, "");
        value = value.replaceAll(HARAKAT, "");
        value = value.replaceAll(ALEF_FORMS, "ا");
        value = value.replace('ى', 'ي');   // alef maqsura -> yaa
        value = value.replace('ة', 'ه');   // taa marbuta  -> haa
        value = value.replace('ؤ', 'و');   // hamza on waw -> waw
        value = value.replace('ئ', 'ي');   // hamza on yaa -> yaa
        value = value.replace("ء", "");         // standalone hamza, no carrier
        value = foldArabicIndicDigits(value);
        value = value.trim().replaceAll(WHITESPACE, " ").toLowerCase(Locale.ROOT);
        // Last, and only once the name is a clean sequence of space-separated tokens:
        // the fold compares whole tokens, so it has to run after the collapse.
        return foldCompoundPrefixes ? foldCompoundPrefixes(value) : value;
    }

    /**
     * Joins the compound prefix {@code عبد} to the name that follows it, so that
     * {@code عبد الرحمن} and {@code عبدالرحمن} produce the same key.
     *
     * <p><strong>Narrow on purpose, twice over.</strong> Only the space after the
     * exact token {@code عبد} is removed — no other space in the name moves — and
     * only when the token that follows begins with the definite article {@code ال}.
     * That second condition is what distinguishes the compound from the ordinary
     * given name: {@code عبد الرحمن} is one name written in two words, while in
     * {@code عبد محمد} the {@code عبد} is somebody's whole first name and
     * {@code محمد} is their father's. Collapsing spaces generally would equate
     * {@code محمد علي} with {@code محمدعلي} — two people, one key — and with no merge
     * path a wrong match that a receptionist accepts is not recoverable.
     *
     * <p>Expects a name that has already been through the earlier steps of
     * {@link #normalize(String)} — it compares against the folded spelling of
     * {@code عبد} and against space-separated tokens, and does no folding of its own.
     * {@code normalize} calls it last; it is public so the rule can be tested on its
     * own and so a caller can fold a key that was derived without it.
     *
     * <p>Enabled by default; see {@code PatientNameMatchProperties} for the switch
     * and why turning it off requires re-deriving every stored key.
     */
    public String foldCompoundPrefixes(String normalized) {
        if (normalized == null || normalized.isEmpty() || !normalized.contains(ABD)) {
            return normalized == null ? "" : normalized;
        }
        String[] tokens = normalized.split(" ");
        StringBuilder folded = new StringBuilder(normalized.length());
        for (int i = 0; i < tokens.length; i++) {
            boolean joinsToPrevious = i > 0 && ABD.equals(tokens[i - 1]) && tokens[i].startsWith(AL);
            if (i > 0 && !joinsToPrevious) {
                folded.append(' ');
            }
            folded.append(tokens[i]);
        }
        return folded.toString();
    }

    /**
     * Both Arabic-Indic digit blocks onto ASCII. Done by code point arithmetic
     * rather than ten replacements per block, which is the same mapping stated once.
     */
    private static String foldArabicIndicDigits(String value) {
        StringBuilder folded = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            char latin = c;
            if (c >= '٠' && c <= '٩') {
                latin = (char) ('0' + (c - '٠'));
            } else if (c >= '۰' && c <= '۹') {
                latin = (char) ('0' + (c - '۰'));
            }
            if (latin != c && folded == null) {
                folded = new StringBuilder(value.length()).append(value, 0, i);
            }
            if (folded != null) {
                folded.append(latin);
            }
        }
        return folded == null ? value : folded.toString();
    }
}
