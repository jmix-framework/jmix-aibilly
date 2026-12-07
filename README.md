# jmix-aibilly

A [Jmix](https://www.jmix.io) 3.1 add-on that turns a Jmix application into a metering
gateway for large language models: an OpenAI- and Anthropic-compatible `/v1` endpoint in
front of one or more upstream model servers, with API tokens, quotas, prices, a usage ledger,
routing, a content filter and Micrometer metrics, plus the Flow UI views to run it.

- [What it does](#what-it-does)
- [Installation](#installation)
- [Configuration](#configuration)
- [Roles and personal tokens](#roles-and-personal-tokens)
- [Calling the proxy](#calling-the-proxy)
- [Spring AI and the Jmix AI Chat add-on](#spring-ai-and-the-jmix-ai-chat-add-on)
- [Observability](#observability)
- [Limitations](#limitations)
- [Building and publishing](#building-and-publishing)

## What it does

**Proxy.** An async servlet (outside Spring MVC and Vaadin) serves, under
`jmix.aibilly.proxy.path` (default `/v1`):

| Path | Method | Dialect | Metered |
|---|---|---|---|
| `/v1/chat/completions` | POST | OpenAI | yes |
| `/v1/completions` | POST | OpenAI | yes |
| `/v1/messages` | POST | Anthropic | yes |
| `/v1/models` | GET | OpenAI | no — answered by the gateway from the routes the caller may use |

Any other path below the root answers 404, a wrong method 405. Requests are relayed to the
upstream unbuffered (server-sent events are flushed chunk by chunk). The body is forwarded
byte for byte except for three rewrites: the requested model is replaced by the route's
upstream model name (when set), `max_tokens` / `max_completion_tokens` are capped at the
configured output limit, and streamed OpenAI requests get `stream_options.include_usage: true`
so usage can be metered. The caller's token is never forwarded; the upstream gets its own
credentials.

**Tokens.** Every request carries an API token as `Authorization: Bearer <token>` or
`x-api-key: <token>`:

- *personal tokens* (`jai_` + 43 base64url characters) are issued by users for themselves in
  the *API tokens* view, and work only while the user holds a personal-token grant (see
  [Roles and personal tokens](#roles-and-personal-tokens));
- *application tokens* (`jai_app_` + 43 characters) are issued by an administrator for a
  *billing application* — a non-human subject such as a backend service — and stop working
  when the application is deactivated.

Only a SHA-256 hash and a display prefix are stored; the plain value is shown once. Tokens can
have an expiry date and are revoked, never deleted. The prefixes are constants in
`ApiTokenCodec` (`SCHEME_PREFIX`, `APPLICATION_SCHEME_PREFIX`).

**Quotas and limits.** Per subject per UTC calendar month: a default token quota for users and
one for applications, per-user overrides, and per-application quotas (`0` = unlimited). Per
upstream provider: per-subject token and cost quotas and a monthly budget. Concurrency: per
subject, per route and global in-flight limits (429 with `Retry-After: 5`, never queued). A
maximum request size (413), an output-token cap, and a loop guard that cuts a streamed answer
which keeps repeating itself and finishes it properly (`finish_reason: "length"` /
`stop_reason: "max_tokens"`).

**Pricing and ledger.** Prices per million prompt / completion tokens: per model
(`BillingModelPrice`), else per provider, else the defaults. Every metered request, refused
ones included, writes one `ApiUsageRecord` — subject, token, provider, requested model,
endpoint, token counts, recorded cost, status, duration and flags (streamed, client cancelled,
output clamped, loop aborted, content-filter hits). No prompt or answer content is stored. The
cabinet and the admin report estimate costs at current prices; provider budgets and cost quotas
use the cost recorded at request time.

**Routing.** `UpstreamProvider` rows describe model servers (base URL, dialect `OPENAI` /
`ANTHROPIC` / `BOTH`, auth scheme `BEARER` / `X_API_KEY` / custom header, encrypted secret,
timeout, prices, budget, *external* flag). `ModelRoute` rows map the model id clients send to a
provider and an optional upstream model name; `*` is the catch-all. `UpstreamAccess` rows grant
or deny a user or application access to a provider or a single route, with optional quotas.
Local (non-external) providers are open to every subject; external ones need an explicit grant.

**Content filter.** For providers with the request filter on (always for external ones) every
text part, system prompt and tool result is scanned. Built-in rules block private keys, AWS
keys, GitHub tokens, JWTs and gateway tokens (400 `content_filter_blocked`, nothing forwarded)
and redact e-mail addresses, card numbers (Luhn-checked), secret assignments, internal host
names and IP addresses (`internalHostPatterns` setting) and a set of Russian personal-data
formats (phone, passport, SNILS, INN). Administrators add their own regex rules (block or
redact, optionally also applied to responses of external providers).

**Views.** Under the *AI billing* menu group:

| View | Route | For |
|---|---|---|
| API tokens | `aibilly/api-tokens` | users: own tokens, base URL and client snippet, issue / revoke |
| API usage & billing | `aibilly/api-usage` | users: monthly totals, quota, estimated cost, per-day and per-token tables |
| API usage: all subjects | `aibilly/api-billing` | administrators: usage of every subject, all tokens, personal-token grants |
| API billing settings | `aibilly/api-billing-settings` | administrators: prices, limits, quotas, applications and their tokens |
| API gateway | `aibilly/api-gateway` | administrators: providers, routes, access rows, content filter rules |

All views use `DefaultMainViewParent` as their layout, so they open inside the host
application's main view.

## Installation

Add the repository and the starter to the application's `build.gradle`:

```groovy
repositories {
    maven { url = 'https://nexus.jmix.io/repository/public' }
    maven { url = 'https://jmix-framework.github.io/jmix-aibilly/maven' }
    mavenCentral()
}

dependencies {
    implementation 'io.jmix.aibilly:jmix-aibilly-starter:0.1.1'
}
```

The add-on is built against Jmix BOM 3.1.0 (Spring Boot 4, Java 21). It brings
`jmix-appsettings` with it (for the runtime settings) and expects the usual Flow UI application
stack (`jmix-security-flowui-starter`, `jmix-flowui-starter`, EclipseLink).

Include the add-on's changelog in the application's root Liquibase changelog (Jmix Studio does
this when it installs an add-on; otherwise add the line yourself):

```xml
<include file="/io/jmix/aibilly/liquibase/changelog.xml"/>
```

It creates the `AIBILLY_*` tables. All entity names are prefixed `aibilly_`, view ids too.

The add-on ships a stylesheet (`@CssImport("./aibilly/aibilly.css")`), so the application's
frontend bundle is rebuilt the first time.

## Configuration

Deployment properties (`AibillyProperties`, prefix `jmix.aibilly`):

| Property | Default | Meaning |
|---|---|---|
| `jmix.aibilly.enabled` | `false` | Master switch. Off: every request under the proxy path answers 404 before any token is looked at; the cabinet shows a notice. |
| `jmix.aibilly.proxy.path` | `/v1` | App-relative root of the proxy endpoints. Must not overlap the application's own paths. |
| `jmix.aibilly.proxy.max-request-size` | `32MB` | Larger bodies answer 413 without contacting the upstream. |
| `jmix.aibilly.proxy.public-base-url` | blank | Public origin shown in the cabinet (`<origin><path>`); blank derives it from the browser request. |
| `jmix.aibilly.proxy.end-user-header` | `X-Aibilly-End-User` | Header in which an application token's caller names the end user of a request (see [End-user attribution](#end-user-attribution)). Never forwarded upstream; blank disables the header (the body fields still apply). |
| `jmix.aibilly.upstream.base-url` | blank | Bootstrap upstream origin **without** `/v1`, e.g. `https://api.openai.com` or `http://localhost:8000`. See below. |
| `jmix.aibilly.upstream.api-key` | blank | Key sent to the bootstrap upstream (`Authorization: Bearer`, plus `x-api-key` on `/v1/messages`). |
| `jmix.aibilly.upstream.request-timeout` | `15m` | Idle timeout towards any upstream (silence before headers or between reads); overridable per provider and in the settings. |
| `jmix.aibilly.upstream.connect-timeout` | `10s` | TCP connect timeout towards any upstream. |
| `jmix.aibilly.secret-key` | blank | Key that encrypts provider secrets at rest (any string; SHA-256 → AES-256-GCM). Required to store a secret on a provider. |
| `jmix.aibilly.alert-webhook-url` | blank | Optional URL that receives a JSON POST when a provider reaches 80 % and 100 % of its monthly budget. |
| `jmix.aibilly.personal-token-role` | `personal-api-tokens` | Role code that, among a user's authorities at sign-in, records the user's `IDP` personal-token grant. |

**Upstream bootstrap.** With the gateway enabled and `upstream.base-url` set, the first start
on an empty database creates the provider `local` (config-managed: its URL and key are always
read from `jmix.aibilly.upstream.*`) and the catch-all route `*` to it, so the gateway works with
a single upstream out of the box. Existing configuration is never touched. Without a base URL,
configure providers and routes in the *API gateway* view.

**Cipher key.** Set `jmix.aibilly.secret-key` (from an environment variable, never in source
control) before entering provider secrets. Changing it makes stored secrets unreadable: a
provider whose secret no longer decrypts is called without credentials and an error is logged;
re-enter the secrets.

```properties
jmix.aibilly.enabled=true
jmix.aibilly.upstream.base-url=https://api.openai.com
jmix.aibilly.upstream.api-key=${OPENAI_API_KEY}
jmix.aibilly.secret-key=${AIBILLY_SECRET_KEY}
```

**Runtime settings** (`BillingSettings`, edited in *API billing settings*): default prices and
currency, default monthly token quota for users and for applications, maximum output tokens
(default 16384), loop guard (on, last 400 characters repeated 3 times), concurrency limits
(see below), upstream timeout override, and the internal host patterns used by the
content filter (default `10.0.0.0/8,172.16.0.0/12,192.168.0.0/16`; add host globs such as
`*.corp.example`).

**Concurrency limits.** In-flight requests are limited at three levels; `0` means unlimited
everywhere, and a refused request answers 429 with `Retry-After`:

| Limit | Default | Where |
|---|---|---|
| Per user (personal tokens) | `1` | *API billing settings* → concurrent requests per user |
| Per application | `4` | the application's own *Concurrent requests* field; empty falls back to *API billing settings* → concurrent requests per application |
| Global, all subjects together | `8` | *API billing settings* → concurrent requests in total |
| Per route | none | the route's *Concurrent requests on the route* |

Applications get a higher default than users because one application usually serves many end
users at once. Size the global limit to what the upstreams can take; it caps every application
too.

## Roles and personal tokens

The add-on ships two resource roles (each with an empty row-level companion of the same code,
so identity providers can send the codes in token claims without warnings):

- **`aibilly-admin`** — *AI billing: administrator*: the admin views and their dialogs, full
  access to every add-on entity, and the specific policy `aibilly.administration`, which the
  services check for cross-subject reads, application tokens and grants.
- **`personal-api-tokens`** — *AI billing: personal API tokens*: the two cabinet views and a
  read-only view of the user's own tokens (owner, hash and application withheld).

Personal tokens are **opt-in**. The role only opens the views; issuing a token and every proxy
request check a stored `PersonalTokenGrant` instead, because a proxy request has no session.
A user is entitled while any grant exists:

- **`IDP` grant.** At every interactive sign-in (`InteractiveAuthenticationSuccessEvent`: the
  Jmix login view, form login, OIDC/SAML login) the add-on checks the user's authorities. If they
  contain the role `jmix.aibilly.personal-token-role` — assigned through identity-provider claims
  or a regular role assignment — the grant is recorded; otherwise it is removed. Taking the role
  away therefore takes effect at the user's next sign-in.
- **`ADMIN` grant.** An administrator grants or withdraws it in *API usage: all subjects* →
  *Personal API tokens*. Candidates are the users the application's `UserRepository` knows.
  Withdrawing stops the user's tokens on their next request. At sign-in, a user with an `ADMIN`
  grant but without the role gets `personal-api-tokens` added to the session, so the cabinet
  opens.

Tokens issued while entitled are kept when the grant goes and work again on a new grant.
Application tokens do not need grants. An administrator does not get personal tokens through
`aibilly-admin` or a blanket full-access role; they need a grant like everybody else. Until a
user has one, the *API tokens* view says so next to the disabled *New token* button, and offers
administrators a link to the screen where grants are given.

### Deleting a user's data

When the application deletes a user account, call
`BillingUserDataService.deleteDataOwnedBy(username)` (in the same transaction, e.g. from an
`EntityChangedEvent` listener on the user entity). It removes the user's usage records, personal
tokens, upstream access rules, quota override and grants. Application tokens and application
usage stay. It runs with the caller's permissions.

## Calling the proxy

```bash
# OpenAI dialect
curl http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer jai_..." \
  -H "Content-Type: application/json" \
  -d '{"model": "gpt-4o-mini", "messages": [{"role": "user", "content": "Hello"}]}'

# streamed
curl -N http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer jai_..." \
  -H "Content-Type: application/json" \
  -d '{"model": "gpt-4o-mini", "stream": true, "messages": [{"role": "user", "content": "Hello"}]}'

# Anthropic dialect
curl http://localhost:8080/v1/messages \
  -H "x-api-key: jai_..." \
  -H "anthropic-version: 2023-06-01" \
  -H "Content-Type: application/json" \
  -d '{"model": "claude-sonnet", "max_tokens": 256, "messages": [{"role": "user", "content": "Hello"}]}'

# models the token may use
curl http://localhost:8080/v1/models -H "Authorization: Bearer jai_..."
```

The model id is whatever a `ModelRoute` exposes (or anything, with a catch-all route).
Errors the gateway itself produces use the caller's dialect:
`{"type":"error","error":{"message":…,"type":…,"code":…,"param":null}}`. Upstream errors pass
through unchanged.

| Case | Status | `code` |
|---|---|---|
| Missing, unknown, revoked or expired token; personal token without a grant | 401 | `invalid_api_key` |
| Gateway disabled, unknown path | 404 | `not_found` |
| No route for the model | 404 | `model_not_found` |
| Provider not granted / explicitly denied | 403 | `model_access_denied` |
| Content filter block | 400 | `content_filter_blocked` |
| Monthly quota (subject or provider) | 429 | `insufficient_quota` |
| Provider budget | 429 | `budget_exceeded` |
| Concurrency limit | 429 + `Retry-After` | `concurrency_limit_exceeded` |
| Body too large | 413 | `request_too_large` |
| Upstream unreachable / idle timeout before headers | 502 / 504 | `upstream_unavailable` / `upstream_timeout` |

### End-user attribution

An application token bills everything to the application. To see which of the application's
own users caused the usage, name the end user on each request — optional, nothing changes for
requests that do not:

1. the header `X-Aibilly-End-User` (name set by `jmix.aibilly.proxy.end-user-header`), else
2. the OpenAI body field `user`, or, for `/v1/messages`, the Anthropic field `metadata.user_id`.

The value is trimmed and cut to 255 characters and stored in `ApiUsageRecord.endUser`
(column `END_USER`). *API usage: all subjects* shows it under *Application usage by end user*
when an application row is selected (`BillingReportService.endUsersForAdministration`).
Personal tokens ignore both sources: their subject already is the user. The end user is
informational only — there are no per-end-user quotas or limits — and it is never a metric
tag. The header is removed before the request goes upstream; the body fields are forwarded
unchanged.

```bash
curl http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer jai_app_..." \
  -H "X-Aibilly-End-User: alice@example.com" \
  -H "Content-Type: application/json" \
  -d '{"model": "gpt-4o-mini", "messages": [{"role": "user", "content": "Hello"}]}'
```

### Base URLs

Clients that take an OpenAI base URL use `http://host:port/v1`; Anthropic-style clients
(Anthropic SDKs, Claude Code) take the origin `http://host:port` and append `/v1/messages`
themselves, which only works with the default proxy path.

## Spring AI and the Jmix AI Chat add-on

Spring AI 2.0 (the version the Jmix 3.1 BOM brings) builds its OpenAI client on the official
OpenAI Java SDK, whose base URL **includes** the API version: it appends only
`/chat/completions`. Point it at the gateway's proxy path, not the bare origin, and give it an
**application token** — create a billing application in *API billing settings*, issue a token
for it, and configure the client application:

```properties
spring.ai.openai.base-url=http://localhost:8080/v1
spring.ai.openai.api-key=jai_app_...
spring.ai.openai.chat.options.model=gpt-4o-mini
```

With a non-default `jmix.aibilly.proxy.path`, use that path instead of `/v1`
(e.g. `http://localhost:8080/llm`).

To attribute requests to the application's own users (see
[End-user attribution](#end-user-attribution)), pass the end user per request, either as the
OpenAI `user` field or as the gateway header:

```java
// the OpenAI "user" field of the request body
ChatResponse response = chatModel.call(new Prompt("Hello",
        OpenAiChatOptions.builder()
                .user(currentAuthentication.getUser().getUsername())
                .build()));

// or the X-Aibilly-End-User header, sent with this request only
String answer = chatClient.prompt("Hello")
        .options(OpenAiChatOptions.builder()
                .customHeaders(Map.of("X-Aibilly-End-User", currentAuthentication.getUser().getUsername())))
        .call()
        .content();
```

Spring AI 2.0 no longer sends chat requests through a Spring `RestClient`, so a
`RestClientCustomizer` does not reach them; use the per-request options above
(`spring.ai.openai.custom-headers.*` sets fixed headers for every request, which suits a
constant value only).

The Jmix AI Chat add-on talks to models through Spring AI's OpenAI client, so the same
properties route its traffic through the gateway; usage then appears under the application in
the admin report, with its own quota and concurrency limit (default 4 in-flight requests per
application). Use a route name the gateway exposes as the model (or rely on the catch-all
route). Embeddings and other endpoints are not proxied.

## Observability

The add-on registers Micrometer meters on the application's `MeterRegistry` (or a private
`SimpleMeterRegistry` when there is none). To scrape them, add
`spring-boot-starter-actuator` and `micrometer-registry-prometheus` to the application, expose
`prometheus`, and protect `/actuator/**` with a security chain of your own — the add-on does not
configure actuator endpoints.

| Micrometer | Prometheus | Type | Tags |
|---|---|---|---|
| `aibilly.requests` | `aibilly_requests_total` | counter | upstream, route, subject_type, application, status, streamed |
| `aibilly.tokens` | `aibilly_tokens_total` | counter | upstream, route, subject_type, application, kind |
| `aibilly.cost` | `aibilly_cost_total` | counter | upstream, route, subject_type, application |
| `aibilly.request.duration` | `aibilly_request_duration_seconds` | histogram | upstream, route, streamed |
| `aibilly.time.to.first.token` | `aibilly_time_to_first_token_seconds` | histogram | upstream, route |
| `aibilly.inflight` | `aibilly_inflight` | gauge | upstream |
| `aibilly.quota.rejections` | `aibilly_quota_rejections_total` | counter | upstream, subject_type, kind |
| `aibilly.concurrency.rejections` | `aibilly_concurrency_rejections_total` | counter | scope |
| `aibilly.loop.aborts` | `aibilly_loop_aborts_total` | counter | upstream, route |
| `aibilly.content.filter.hits` | `aibilly_content_filter_hits_total` | counter | upstream, rule, action, direction |
| `aibilly.upstream.errors` | `aibilly_upstream_errors_total` | counter | upstream, kind |
| `aibilly.route.refusals` | `aibilly_route_refusals_total` | counter | upstream, reason |
| `aibilly.budget.utilization` | `aibilly_budget_utilization` | gauge | upstream |

Tag values are provider codes, route ids, application codes and status values — never a
username. `observability/alerts/aibilly.rules.yml` holds Prometheus alert rules (upstream down,
error rate, timeouts, budget 80 % / 100 %, quota and filter spikes, loop aborts, concurrency
rejections, latency) and `observability/grafana/aibilly-dashboard.json` a Grafana dashboard
with a Prometheus data source variable.

## Limitations

- **Single instance.** Concurrency counters and budget-alert marks are kept in memory; with
  several application instances each enforces its own limits.
- Only the four endpoints above are proxied (no embeddings, images, audio, files, responses API).
- Content filtering of streamed responses works per server-sent event; a match split across two
  events is not seen. The built-in personal-data rules include Russia-specific formats.
- A client that disconnects before the first byte is only noticed when the first chunk is
  written.
- Costs are estimates based on the configured prices, not provider invoices.
- The `IDP` grant follows the role only at interactive sign-ins; logins that do not publish
  `InteractiveAuthenticationSuccessEvent` do not update it.
- Deleting a user does not delete their tokens, grants or usage rows; remove them yourself if
  required.
- The add-on does not secure actuator endpoints or provide a main view; it relies on the host
  application for both.
- Anthropic-style clients need the default proxy path `/v1`.

## Building and publishing

```bash
./gradlew build                                  # compile, test (in-memory HSQL)
./gradlew publishToMavenLocal                    # ~/.m2
./gradlew publishAllPublicationsToPagesRepository  # build/pages-repo, push it to gh-pages under /maven
```

## License

Apache License 2.0, see [LICENSE](LICENSE).
