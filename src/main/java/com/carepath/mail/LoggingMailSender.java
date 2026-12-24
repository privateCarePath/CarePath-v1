package com.carepath.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Stands in while no provider is set up: it sends nothing, and logs that without the address. */
public class LoggingMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingMailSender.class);

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public void send(String to, Mail mail) {
        log.info("Email is not set up: nothing was sent");
        throw new MailNotSentException("not-set-up");
    }
}
