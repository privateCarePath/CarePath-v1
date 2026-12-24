package com.carepath.support;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.carepath.mail.Mail;
import com.carepath.mail.MailNotSentException;
import com.carepath.mail.MailSender;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Email that is set up, and keeps what it was asked to send. Import {@link Config}; call {@link #reset} first. */
public class RecordingMail implements MailSender {

    public record Sent(String to, Mail mail) {
    }

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private volatile boolean enabled;
    private volatile Runnable before;

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        RecordingMail recordingMail() {
            return new RecordingMail();
        }
    }

    public void reset() {
        sent.clear();
        enabled = true;
        before = () -> { };
    }

    public void turnOff() {
        enabled = false;
    }

    /** Runs before each email is taken: it can wait, or throw {@link MailNotSentException}. */
    public void before(Runnable step) {
        before = step;
    }

    /** What went to this address, oldest first. */
    public List<Mail> to(String address) {
        return sent.stream().filter(s -> s.to().equals(address)).map(Sent::mail).toList();
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public void send(String to, Mail mail) {
        if (!enabled) {
            throw new MailNotSentException("not-set-up");
        }
        before.run();
        sent.add(new Sent(to, mail));
    }
}
