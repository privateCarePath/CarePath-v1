package com.carepath.mail;

/**
 * The provider didn't take an email. The message is a short reason that is safe to log, such as
 * {@code http-429}. It never holds the address, the key or the provider's own words, and there is no
 * cause, because either may quote them.
 */
public class MailNotSentException extends RuntimeException {

    public MailNotSentException(String reason) {
        super(reason);
    }
}
