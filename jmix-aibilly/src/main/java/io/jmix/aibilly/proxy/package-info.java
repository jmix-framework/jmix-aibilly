/**
 * The metering LLM proxy: an OpenAI/Anthropic-compatible pass-through at {@code /v1/**} in front
 * of the upstream model server, served by its own async servlet (not Spring MVC, not Vaadin).
 * Authentication is {@code security.BillingProxySecurityConfiguration}; tokens, quotas and the
 * usage ledger are {@code service.billing}.
 */
@NullMarked
package io.jmix.aibilly.proxy;

import org.jspecify.annotations.NullMarked;
