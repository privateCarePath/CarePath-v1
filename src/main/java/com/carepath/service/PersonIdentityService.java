package com.carepath.service;

import java.util.Locale;

import com.carepath.domain.Person;
import com.carepath.repository.PersonRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates and describes {@link Person} rows.
 *
 * <p>A1 needs only {@link #createWithoutNationalId}: clinic onboarding (D10) knows
 * a name and an email, never a national ID. Legacy {@code findOrCreate},
 * {@code attachNationalId} and the parser return in A4 with the first caller that
 * holds a national ID.
 *
 * <p><strong>D13:</strong> nothing here matches an existing person by email. Each
 * call creates a new person; identity is resolved later by national ID only.
 */
@Service
public class PersonIdentityService {

    private final PersonRepository persons;

    public PersonIdentityService(PersonRepository persons) {
        this.persons = persons;
    }

    /**
     * Creates a person with no national ID. The email is stored trimmed and
     * lower-cased (R6).
     */
    @Transactional
    public Person createWithoutNationalId(String fullName, String email) {
        String name = trimToNull(fullName);
        if (name == null) {
            throw new IllegalArgumentException("A person needs a full name");
        }
        Person person = new Person();
        person.setFullName(name);
        person.setEmail(normalizeEmail(email));
        return persons.save(person);
    }

    /**
     * A display-only rendition of a national ID: every character but the last four
     * replaced. Values of four characters or fewer are masked entirely, so a short
     * or malformed value never shows most of itself.
     */
    public static String mask(String nationalId) {
        String trimmed = trimToNull(nationalId);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.length() <= 4) {
            return "•".repeat(trimmed.length());
        }
        return "•".repeat(trimmed.length() - 4) + trimmed.substring(trimmed.length() - 4);
    }

    /** Trimmed and lower-cased (R6), or {@code null} for a blank value. */
    public static String normalizeEmail(String email) {
        String trimmed = trimToNull(email);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
