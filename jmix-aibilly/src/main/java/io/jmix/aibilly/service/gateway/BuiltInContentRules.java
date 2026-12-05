package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.entity.ContentFilterAction;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The built-in content-filter rule set. BLOCK: private keys, cloud/VCS access tokens, JWTs and
 * this gateway's own tokens — secrets that must never leave. REDACT: other PEM blocks, generic
 * {@code password=/secret=/token=} assignments, e-mail addresses, Russian personal data (phone,
 * passport, SNILS, INN), card numbers (Luhn-checked), and internal host names / IPv4 addresses
 * from the configured list (host globs and CIDRs).
 */
public final class BuiltInContentRules {

    private BuiltInContentRules() {
    }

    /**
     * @param internalHostPatterns comma-separated host globs ({@code *.corp}) and IPv4 CIDRs
     * @return the built-in rules, BLOCK rules first
     */
    public static List<ContentFilter.Rule> rules(String internalHostPatterns) {
        List<ContentFilter.Rule> rules = new ArrayList<>();
        block(rules, "secret.private-key",
                "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z0-9 ]*PRIVATE KEY-----|\\z)");
        block(rules, "secret.aws-access-key", "\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b");
        block(rules, "secret.aws-secret-key",
                "(?i)aws_?secret_?access_?key\\s*[=:]\\s*[\"']?[A-Za-z0-9/+=]{40}");
        block(rules, "secret.github-token", "\\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{22,})\\b");
        block(rules, "secret.jwt", "\\beyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}");
        block(rules, "secret.gateway-token", "\\bjai_(?:app_)?[A-Za-z0-9_-]{32,}");

        redact(rules, "secret.pem-block", "-----BEGIN [A-Z0-9 ]+-----[\\s\\S]*?-----END [A-Z0-9 ]+-----");
        redact(rules, "secret.assignment",
                "(?i)\\b(?:password|passwd|pwd|secret|api[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret)"
                        + "\\b\\s*[=:]\\s*[\"']?[^\\s\"',;]{4,}");
        redact(rules, "pii.email", "\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");
        redact(rules, "pii.ru-phone", "(?<![\\d+])(?:\\+7|8)[\\s(-]*\\d{3}[\\s)-]*\\d{3}[\\s-]*\\d{2}[\\s-]*\\d{2}(?!\\d)");
        redact(rules, "pii.ru-passport", "(?<!\\d)\\d{2}\\s\\d{2}\\s\\d{6}(?!\\d)|(?<!\\d)\\d{4}\\s№?\\s?\\d{6}(?!\\d)");
        redact(rules, "pii.ru-snils", "(?<!\\d)\\d{3}-\\d{3}-\\d{3}[\\s-]\\d{2}(?!\\d)");
        redact(rules, "pii.ru-inn", "(?iu)(?:ИНН|INN)[\\s:№]*\\d{10}(?:\\d{2})?(?!\\d)");
        rules.add(new ContentFilter.Rule("pii.card-number",
                Pattern.compile("(?<![\\d-])(?:\\d[ -]?){12,18}\\d(?![\\d-])"), ContentFilterAction.REDACT,
                placeholder("pii.card-number"), BuiltInContentRules::luhn));

        List<String> hostGlobs = new ArrayList<>();
        List<int[]> cidrs = new ArrayList<>();
        for (String raw : internalHostPatterns.split(",")) {
            String entry = raw.trim().toLowerCase(Locale.ROOT);
            if (entry.isEmpty()) {
                continue;
            }
            int[] cidr = parseCidr(entry);
            if (cidr != null) {
                cidrs.add(cidr);
            } else {
                hostGlobs.add(globToRegex(entry));
            }
        }
        if (!hostGlobs.isEmpty()) {
            rules.add(new ContentFilter.Rule("net.internal-host",
                    Pattern.compile("(?i)(?<![A-Za-z0-9.-])(?:" + String.join("|", hostGlobs) + ")(?![A-Za-z0-9-])"),
                    ContentFilterAction.REDACT, placeholder("net.internal-host"), null));
        }
        if (!cidrs.isEmpty()) {
            rules.add(new ContentFilter.Rule("net.internal-ip",
                    Pattern.compile("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])"), ContentFilterAction.REDACT,
                    placeholder("net.internal-ip"), ip -> inAny(ip, cidrs)));
        }
        return rules;
    }

    /**
     * @param code a rule code
     * @return the default placeholder for it
     */
    public static String placeholder(String code) {
        return "[REDACTED:" + code + "]";
    }

    private static void block(List<ContentFilter.Rule> rules, String code, String regex) {
        rules.add(new ContentFilter.Rule(code, Pattern.compile(regex), ContentFilterAction.BLOCK, placeholder(code), null));
    }

    private static void redact(List<ContentFilter.Rule> rules, String code, String regex) {
        rules.add(new ContentFilter.Rule(code, Pattern.compile(regex), ContentFilterAction.REDACT, placeholder(code), null));
    }

    static boolean luhn(String candidate) {
        String digits = candidate.replaceAll("[ -]", "");
        if (digits.length() < 13 || digits.length() > 19) {
            return false;
        }
        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    private static String globToRegex(String glob) {
        StringBuilder regex = new StringBuilder();
        for (char c : glob.toCharArray()) {
            switch (c) {
                case '*' -> regex.append("[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*");
                case '?' -> regex.append("[A-Za-z0-9-]");
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return regex.toString();
    }

    private static int @Nullable [] parseCidr(String entry) {
        String[] parts = entry.split("/");
        if (!parts[0].matches("\\d{1,3}(?:\\.\\d{1,3}){3}") || parts.length > 2
                || parts.length == 2 && !parts[1].matches("\\d{1,2}")) {
            return null;
        }
        int ip = ipv4(parts[0]);
        int bits = parts.length > 1 ? Integer.parseInt(parts[1]) : 32;
        int mask = bits == 0 ? 0 : -1 << (32 - bits);
        return new int[]{ip & mask, mask};
    }

    private static boolean inAny(String ip, List<int[]> cidrs) {
        int value = ipv4(ip);
        if (value == -1 && !"255.255.255.255".equals(ip)) {
            return false;
        }
        return cidrs.stream().anyMatch(c -> (value & c[1]) == c[0]);
    }

    private static int ipv4(String text) {
        String[] octets = text.split("\\.");
        if (octets.length != 4) {
            return -1;
        }
        int value = 0;
        for (String octet : octets) {
            int o;
            try {
                o = Integer.parseInt(octet);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (o < 0 || o > 255) {
                return -1;
            }
            value = (value << 8) | o;
        }
        return value;
    }
}
