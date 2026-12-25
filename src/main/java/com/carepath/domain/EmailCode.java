package com.carepath.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/**
 * The last code sent to confirm a login's email (SER-2). Only its hash is kept. Its id is the login's, so it
 * says itself whether it is new: an id alone would look like a row that exists.
 */
@Entity
@Table(name = "email_code")
public class EmailCode implements Persistable<Long> {

    /** This many wrong tries end a code. */
    private static final int MAX_TRIES = 5;

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "code_hash", nullable = false, length = 72)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "tries", nullable = false)
    private int tries;

    @Transient
    private boolean fresh;

    protected EmailCode() {
    }

    public EmailCode(Long userId) {
        this.userId = userId;
        this.fresh = true;
    }

    @Override
    public Long getId() {
        return userId;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostPersist
    void stored() {
        fresh = false;
    }

    /** Replaces the code before it, and its wrong tries. */
    public void renew(String newCodeHash, OffsetDateTime until) {
        this.codeHash = newCodeHash;
        this.expiresAt = until;
        this.tries = 0;
    }

    public boolean isOpen(OffsetDateTime now) {
        return tries < MAX_TRIES && expiresAt.isAfter(now);
    }

    public void countWrongTry() {
        tries++;
    }

    public String getCodeHash() {
        return codeHash;
    }

    @Override
    public String toString() {
        return "EmailCode[userId=" + userId + "]";
    }
}
