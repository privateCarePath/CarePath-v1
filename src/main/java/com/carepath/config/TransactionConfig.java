package com.carepath.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * Transactions as Spring Boot configures them (class proxies), with one change: the
 * transaction advisor is ordered ahead of the default, so aspects left at the lowest
 * precedence — the access-log audit aspect — run inside the method's transaction and
 * write in it.
 */
@Configuration
@EnableTransactionManagement(proxyTargetClass = true, order = Ordered.LOWEST_PRECEDENCE - 100)
public class TransactionConfig {
}
