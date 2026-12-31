package com.carepath.share;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * On a controller of the feature: with sharing off, its addresses don't exist. A check inside would come after the
 * caller's role and the request's body, whose refusals would tell that there is something here.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Conditional(OnlyWhenSharing.IsNotOff.class)
public @interface OnlyWhenSharing {

    class IsNotOff implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !RecordSharing.of(context.getEnvironment()).isOff();
        }
    }
}
