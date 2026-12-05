package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.entity.ContentFilterAction;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A compiled set of content-filter (DLP) rules applied to a request body before it is forwarded,
 * or to response events of an external provider (redaction only). Scans message content — text
 * parts, tool results, system prompts, legacy prompts — by walking every string value under
 * {@code messages}, {@code system}, {@code prompt} and {@code input}, skipping structural keys
 * (role, type, ids, model, media data). Pure: no Spring, no logging; callers log and count hits
 * by rule code, never the matched text.
 */
public final class ContentFilter {

    /** Keys whose string values are structure, not content. */
    private static final Set<String> STRUCTURAL_KEYS = Set.of("role", "type", "id", "name", "tool_call_id",
            "tool_use_id", "model", "media_type", "data", "url", "image_url", "cache_control", "signature",
            "finish_reason", "stop_reason", "object");

    /** Top-level request fields that carry content. */
    private static final Set<String> CONTENT_ROOTS = Set.of("messages", "system", "prompt", "input");

    /**
     * One compiled rule.
     *
     * @param code        rule id (logs, metrics, the block error)
     * @param pattern     what to find
     * @param action      block or redact
     * @param placeholder replacement for a redacted match
     * @param validator   extra check on a match (Luhn, CIDR membership), or {@code null}
     */
    public record Rule(String code, Pattern pattern, ContentFilterAction action, String placeholder,
                       @Nullable Predicate<String> validator) {

        boolean matches(String match) {
            return validator == null || validator.test(match);
        }
    }

    /**
     * What the filter did.
     *
     * @param blockedBy the BLOCK rule that matched, or {@code null}
     * @param hits      redactions (or the block) per rule code
     * @param changed   whether any text was replaced
     */
    public record Outcome(@Nullable String blockedBy, Map<String, Integer> hits, boolean changed) {

        /**
         * @return total number of hits
         */
        public int totalHits() {
            return hits.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private final List<Rule> rules;

    /**
     * @param rules the rules, applied in order
     */
    public ContentFilter(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    /**
     * @return whether there is nothing to apply
     */
    public boolean isEmpty() {
        return rules.isEmpty();
    }

    /**
     * Applies the rules to a request body in place: on a BLOCK match nothing is changed and the
     * rule is reported; otherwise every REDACT match is replaced.
     *
     * @param body the parsed request body
     * @return the outcome
     */
    public Outcome filterRequest(ObjectNode body) {
        List<StringRef> strings = new ArrayList<>();
        for (String root : CONTENT_ROOTS) {
            JsonNode node = body.get(root);
            if (node != null) {
                collect(body, root, node, strings);
            }
        }
        for (Rule rule : rules) {
            if (rule.action() != ContentFilterAction.BLOCK) {
                continue;
            }
            for (StringRef ref : strings) {
                Matcher m = rule.pattern().matcher(ref.value());
                while (m.find()) {
                    if (rule.matches(m.group())) {
                        return new Outcome(rule.code(), Map.of(rule.code(), 1), false);
                    }
                }
            }
        }
        return redact(strings, false);
    }

    /**
     * Redacts every string in a response event (all rules act as redactions here).
     *
     * @param event a parsed response JSON (an SSE data payload or a whole body)
     * @return the outcome; {@code event} is changed in place
     */
    public Outcome filterResponse(JsonNode event) {
        List<StringRef> strings = new ArrayList<>();
        if (event instanceof ObjectNode object) {
            object.properties().forEach(e -> {
                if (!STRUCTURAL_KEYS.contains(e.getKey())) {
                    collect(object, e.getKey(), e.getValue(), strings);
                }
            });
        }
        return redact(strings, true);
    }

    /**
     * Redacts a plain string (all rules act as redactions).
     *
     * @param text the text
     * @return the redacted text
     */
    public String redactText(String text) {
        String current = text;
        for (Rule rule : rules) {
            current = replace(rule, current, new int[1]);
        }
        return current;
    }

    private Outcome redact(List<StringRef> strings, boolean everyRuleRedacts) {
        Map<String, Integer> hits = new LinkedHashMap<>();
        boolean changed = false;
        for (StringRef ref : strings) {
            String current = ref.value();
            for (Rule rule : rules) {
                if (!everyRuleRedacts && rule.action() != ContentFilterAction.REDACT) {
                    continue;
                }
                int[] count = new int[1];
                current = replace(rule, current, count);
                if (count[0] > 0) {
                    hits.merge(rule.code(), count[0], Integer::sum);
                }
            }
            if (!current.equals(ref.value())) {
                ref.set(current);
                changed = true;
            }
        }
        return new Outcome(null, hits, changed);
    }

    private static String replace(Rule rule, String text, int[] count) {
        Matcher m = rule.pattern().matcher(text);
        StringBuilder out = null;
        int last = 0;
        while (m.find()) {
            if (!rule.matches(m.group())) {
                continue;
            }
            if (out == null) {
                out = new StringBuilder(text.length());
            }
            out.append(text, last, m.start()).append(rule.placeholder());
            last = m.end();
            count[0]++;
        }
        if (out == null) {
            return text;
        }
        return out.append(text, last, text.length()).toString();
    }

    /** A string value and how to write it back. */
    private record StringRef(String value, java.util.function.Consumer<String> setter) {
        void set(String replacement) {
            setter.accept(replacement);
        }
    }

    private static void collect(JsonNode parent, Object key, JsonNode node, List<StringRef> out) {
        if (node.isString()) {
            if (parent instanceof ObjectNode o && key instanceof String k) {
                out.add(new StringRef(node.stringValue(), v -> o.put(k, v)));
            } else if (parent instanceof ArrayNode a && key instanceof Integer i) {
                out.add(new StringRef(node.stringValue(), v -> a.set(i, a.stringNode(v))));
            }
        } else if (node instanceof ObjectNode object) {
            object.properties().forEach(e -> {
                if (!STRUCTURAL_KEYS.contains(e.getKey())) {
                    collect(object, e.getKey(), e.getValue(), out);
                }
            });
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                collect(array, i, array.get(i), out);
            }
        }
    }
}
