package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.carepath.domain.Person;
import com.carepath.repository.PersonRepository;
import org.junit.jupiter.api.Test;

class PersonIdentityServiceTest {

    private final PersonRepository persons = mock(PersonRepository.class);
    private final PersonIdentityService service = new PersonIdentityService(persons);

    @Test
    void maskKeepsTheLastFourDigits() {
        assertThat(PersonIdentityService.mask("29001011234567")).isEqualTo("••••••••••4567");
        assertThat(PersonIdentityService.mask("  29001011234567 ")).isEqualTo("••••••••••4567");
    }

    @Test
    void maskHidesShortValuesEntirely() {
        assertThat(PersonIdentityService.mask("1234")).isEqualTo("••••");
        assertThat(PersonIdentityService.mask("   ")).isNull();
        assertThat(PersonIdentityService.mask(null)).isNull();
    }

    @Test
    void createWithoutNationalId_storesNoIdentityAndALowerCaseEmail() {
        when(persons.save(any(Person.class))).thenAnswer(inv -> inv.getArgument(0));

        Person person = service.createWithoutNationalId("  Mona Ali ", " Mona@Example.TEST ");

        assertThat(person.getFullName()).isEqualTo("Mona Ali");
        assertThat(person.getEmail()).isEqualTo("mona@example.test");
        assertThat(person.getNationalIdHash()).isNull();
        assertThat(person.getNationalIdEnc()).isNull();
        assertThat(person.getNationalIdMasked()).isNull();
    }

    @Test
    void createWithoutNationalId_requiresAName() {
        assertThatThrownBy(() -> service.createWithoutNationalId(" ", "a@b.test"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
