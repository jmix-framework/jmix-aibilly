package io.jmix.aibilly.billing;

import io.jmix.aibilly.service.gateway.BuiltInContentRules;
import io.jmix.aibilly.service.gateway.ContentFilter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The built-in content-filter rules on OpenAI- and Anthropic-shaped request bodies: blocking
 * secrets, redacting personal data and internal addresses, Luhn-checked card numbers, and leaving
 * structure (roles, ids, models) and harmless text alone.
 */
class ContentFilterTest {

    private static final JsonMapper MAPPER = JsonMapper.shared();
    private final ContentFilter filter = new ContentFilter(BuiltInContentRules.rules("*.internal.example,10.0.0.0/8,172.16.0.0/12"));

    private static ObjectNode body(String json) {
        return (ObjectNode) MAPPER.readTree(json);
    }

    private ContentFilter.Outcome userMessage(String text) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", "m");
        body.putArray("messages").addObject().put("role", "user").put("content", text);
        return filter.filterRequest(body);
    }

    @Test
    void blocksSecretsByRuleCode() {
        assertThat(userMessage("-----BEGIN OPENSSH PRIVATE KEY-----\nabc\n-----END OPENSSH PRIVATE KEY-----").blockedBy())
                .isEqualTo("secret.private-key");
        assertThat(userMessage("export AWS_ACCESS_KEY_ID=AKIAIOSFODNN7EXAMPLE").blockedBy()).isEqualTo("secret.aws-access-key");
        assertThat(userMessage("token ghp_" + "a".repeat(36)).blockedBy()).isEqualTo("secret.github-token");
        assertThat(userMessage("Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U")
                .blockedBy()).isEqualTo("secret.jwt");
        assertThat(userMessage("use jai_" + "x".repeat(43)).blockedBy()).isEqualTo("secret.gateway-token");
    }

    @Test
    void redactsPersonalDataAndInternalAddresses() {
        ObjectNode body = body("""
                {"model":"m","system":[{"type":"text","text":"Operator: anna@corp.example"}],
                 "messages":[{"role":"user","content":[
                   {"type":"text","text":"Паспорт 45 06 123456, СНИЛС 112-233-445 95, ИНН 7707083893, тел. 8 912 345-67-89"},
                   {"type":"tool_result","tool_use_id":"toolu_1","content":"db at db1.internal.example / 172.20.10.7, public 8.8.8.8"}]},
                   {"role":"assistant","content":"password = hunter2!"}]}""");

        ContentFilter.Outcome outcome = filter.filterRequest(body);

        String text = body.toString();
        assertThat(outcome.blockedBy()).isNull();
        assertThat(outcome.changed()).isTrue();
        assertThat(text).contains("[REDACTED:pii.email]", "[REDACTED:pii.ru-passport]", "[REDACTED:pii.ru-snils]",
                        "[REDACTED:pii.ru-inn]", "[REDACTED:pii.ru-phone]", "[REDACTED:net.internal-host]",
                        "[REDACTED:net.internal-ip]", "[REDACTED:secret.assignment]")
                .contains("8.8.8.8")                      // not in the internal networks
                .contains("\"tool_use_id\":\"toolu_1\"")  // structure untouched
                .doesNotContain("anna@corp", "123456", "hunter2", "db1.internal.example", "172.20.10.7");
        assertThat(outcome.hits()).containsKeys("pii.email", "net.internal-ip");
    }

    @Test
    void cardNumbersNeedAValidLuhnChecksum() {
        ContentFilter.Outcome valid = userMessage("card 4111 1111 1111 1111");
        ContentFilter.Outcome invalid = userMessage("order 4111 1111 1111 1112");
        assertThat(valid.hits()).containsKey("pii.card-number");
        assertThat(invalid.hits()).doesNotContainKey("pii.card-number");
    }

    @Test
    void ordinaryCodeAndTextPassUntouched() {
        ObjectNode body = body("""
                {"model":"gpt","messages":[{"role":"user","content":"for (int i = 0; i < 10; i++) { total += price[i]; } // v1.2.3"}]}""");
        String before = body.toString();

        ContentFilter.Outcome outcome = filter.filterRequest(body);

        assertThat(outcome.changed()).isFalse();
        assertThat(outcome.totalHits()).isZero();
        assertThat(body.toString()).isEqualTo(before);
    }

    @Test
    void responseFilterRedactsEvenBlockClassSecrets() {
        ObjectNode event = body("""
                {"id":"c1","choices":[{"delta":{"content":"key AKIAIOSFODNN7EXAMPLE and mail a.b@c.example"}}]}""");

        ContentFilter.Outcome outcome = filter.filterResponse(event);

        assertThat(outcome.blockedBy()).isNull();
        assertThat(event.toString()).contains("[REDACTED:secret.aws-access-key]", "[REDACTED:pii.email]", "\"id\":\"c1\"");
    }
}
