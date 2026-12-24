package com.carepath.mail;

/** One email, as text and as HTML. It holds a code or a link, so {@link #toString()} shows nothing. */
public record Mail(String subject, String text, String html) {

    @Override
    public String toString() {
        return "Mail[REDACTED]";
    }
}
