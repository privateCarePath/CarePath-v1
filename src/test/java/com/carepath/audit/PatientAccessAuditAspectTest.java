package com.carepath.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Collection;
import java.util.List;

import com.carepath.repository.AccessLogRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The aspect's wiring without a database: it fires only after the method returns,
 * resolves the annotation's SpEL against the result and the arguments, and hands
 * the action and patient ids to {@link AccessLogWriter}. Ported from the legacy
 * test, keeping the forms this plan uses.
 */
class PatientAccessAuditAspectTest {

    record Patient(Long id) {
    }

    record Page(List<Patient> items, boolean truncated) {
    }

    static class Sample {

        @AuditPatientAccess(action = AuditAction.REGISTER_PATIENT, patient = "#result.id()")
        Patient register(Long id) {
            return new Patient(id);
        }

        @AuditPatientAccess(action = AuditAction.SEARCH_RESULT_SHOWN, patient = "#result.items().![id()]")
        Page search(List<Patient> items) {
            return new Page(items, false);
        }

        @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "#patientId")
        Patient byArgument(Long patientId) {
            return null;
        }

        @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "#result?.id()")
        Patient nothing() {
            return null;
        }

        @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "#result.id()")
        Patient failing(Long id) {
            throw new IllegalStateException("boom");
        }

        @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "'not an id'")
        Patient wrongType() {
            return new Patient(1L);
        }
    }

    private AccessLogWriter writer;
    private Sample proxy;

    @BeforeEach
    void setUp() {
        writer = mock(AccessLogWriter.class);
        proxy = proxied(writer);
    }

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    private static Sample proxied(AccessLogWriter writer) {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Sample());
        factory.addAspect(new PatientAccessAuditAspect(writer));
        return factory.getProxy();
    }

    @SuppressWarnings("unchecked")
    private Collection<Long> recorded(AuditAction action) {
        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(writer).recordStaffAccess(eq(action), ids.capture());
        return ids.getValue();
    }

    @Test
    void register_takesThePatientIdFromTheResult() {
        proxy.register(7L);
        assertThat(recorded(AuditAction.REGISTER_PATIENT)).containsExactly(7L);
    }

    @Test
    void search_takesOneIdPerItemShown() {
        proxy.search(List.of(new Patient(3L), new Patient(4L)));
        assertThat(recorded(AuditAction.SEARCH_RESULT_SHOWN)).containsExactly(3L, 4L);
    }

    @Test
    void namedArgument_isResolved() {
        proxy.byArgument(9L);
        assertThat(recorded(AuditAction.VIEW_PROFILE)).containsExactly(9L);
    }

    @Test
    void searchWithNoItems_writesNoRow() {
        proxy.search(List.of());
        verify(writer, never()).recordStaffAccess(any(), anyCollection());
    }

    @Test
    void nullResult_writesNoRow() {
        proxy.nothing();
        verifyNoInteractions(writer);
    }

    @Test
    void anExceptionInTheMethod_writesNoRow() {
        assertThatThrownBy(() -> proxy.failing(1L)).hasMessage("boom");
        verifyNoInteractions(writer);
    }

    @Test
    void anExpressionOfTheWrongType_failsTheCall() {
        assertThatThrownBy(() -> proxy.wrongType()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingPrincipal_failsClosed() {
        Sample real = proxied(new AccessLogWriter(mock(AccessLogRepository.class)));
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> real.register(7L)).isInstanceOf(IllegalStateException.class);
    }
}
