package com.carepath.audit;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.Ordered;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.Order;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.TypedValue;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.stereotype.Component;

/**
 * Writes the access-log rows for {@link AuditPatientAccess} methods once they have
 * returned. Ordered last, so it runs inside the transaction advisor (see
 * {@code TransactionConfig}): the row commits or rolls back with the action, and a
 * row that cannot be written fails the action (AUD-R2, roadmap Unknown #19).
 */
@Aspect
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class PatientAccessAuditAspect {

    private final AccessLogWriter writer;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNames = new DefaultParameterNameDiscoverer();
    private final Map<String, Expression> expressions = new ConcurrentHashMap<>();

    public PatientAccessAuditAspect(AccessLogWriter writer) {
        this.writer = writer;
    }

    @AfterReturning(pointcut = "@annotation(audit)", returning = "result")
    public void recordAccess(JoinPoint joinPoint, AuditPatientAccess audit, Object result) {
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        MethodBasedEvaluationContext context =
                new MethodBasedEvaluationContext(TypedValue.NULL, method, joinPoint.getArgs(), parameterNames);
        context.setVariable("result", result);
        Object value = expressions.computeIfAbsent(audit.patient(), parser::parseExpression).getValue(context);
        List<Long> patientIds = toPatientIds(value);
        if (!patientIds.isEmpty()) {
            writer.recordStaffAccess(audit.action(), patientIds);
        }
    }

    private static List<Long> toPatientIds(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Number number) {
            return List.of(number.longValue());
        }
        if (value instanceof Iterable<?> iterable) {
            List<Long> ids = new ArrayList<>();
            for (Object element : iterable) {
                if (!(element instanceof Number number)) {
                    throw new IllegalStateException("Audit patient expression yielded a non-numeric element");
                }
                ids.add(number.longValue());
            }
            return ids;
        }
        throw new IllegalStateException(
                "Audit patient expression resolved to an unsupported type: " + value.getClass().getName());
    }
}
