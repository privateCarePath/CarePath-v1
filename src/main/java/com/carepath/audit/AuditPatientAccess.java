package com.carepath.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a service method whose successful return reads or writes patient data.
 * {@link PatientAccessAuditAspect} then writes one {@code access_log} row per
 * patient, in the method's own transaction (the method must be
 * {@code @Transactional} and not read-only).
 *
 * <p>{@link #patient()} is a SpEL expression over {@code #result} and the method's
 * named arguments, resolving to one id or a collection of ids, for example
 * {@code "#result.id()"} or {@code "#result.items().![id()]"}. A null or empty
 * result writes nothing; an exception writes nothing.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuditPatientAccess {

    AuditAction action();

    String patient();
}
