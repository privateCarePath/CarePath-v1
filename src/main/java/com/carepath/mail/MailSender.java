package com.carepath.mail;

/** Sends one email to one person. Another provider means another implementation, chosen in {@code MailConfig}. */
public interface MailSender {

    /** False when no provider is set up: then nothing is sent, and the screens don't offer what needs it. */
    boolean enabled();

    /**
     * Waits until the provider takes the email, or a few seconds at most.
     *
     * @throws MailNotSentException when it didn't
     */
    void send(String to, Mail mail);
}
