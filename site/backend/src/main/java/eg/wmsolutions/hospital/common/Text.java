package eg.wmsolutions.hospital.common;

/** Small input clean-ups shared by services. */
public final class Text {
    private Text() {
    }

    /** Trims, and turns blank into null. */
    public static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Arabic-Indic and Persian digits typed on Arabic keyboards become 0-9, and the Arabic decimal sign (٫) a dot. */
    public static String latinDigits(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            if (c >= '٠' && c <= '٩') {
                sb.append((char) ('0' + (c - '٠')));
            } else if (c == '\u066B') {
                sb.append('.');
            } else if (c >= '۰' && c <= '۹') {
                sb.append((char) ('0' + (c - '۰')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Escapes LIKE wildcards with '!' so user text is matched literally. */
    public static String likeEscape(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
