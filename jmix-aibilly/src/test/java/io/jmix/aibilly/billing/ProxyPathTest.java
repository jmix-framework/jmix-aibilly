package io.jmix.aibilly.billing;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.proxy.ProxyEndpoint;
import io.jmix.aibilly.proxy.ProxyErrors;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code jmix.aibilly.proxy.path}: normalized, and request paths under any root resolve to the
 * upstream's {@code /v1/...} endpoints.
 */
class ProxyPathTest {

    @Test
    void theRootIsNormalized() {
        assertThat(proxy("v1/").getPath()).isEqualTo("/v1");
        assertThat(proxy("/llm/api//").getPath()).isEqualTo("/llm/api");
        assertThatThrownBy(() -> proxy("/")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> proxy(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requestPathsUnderACustomRootResolveToUpstreamEndpoints() {
        assertThat(ProxyEndpoint.fromProxyPath("/llm/chat/completions", "/llm")).isEqualTo(ProxyEndpoint.CHAT_COMPLETIONS);
        assertThat(ProxyEndpoint.fromProxyPath("/llm/messages", "/llm")).isEqualTo(ProxyEndpoint.MESSAGES);
        assertThat(ProxyEndpoint.fromProxyPath("/llm/models/", "/llm")).isEqualTo(ProxyEndpoint.MODELS);
        assertThat(ProxyEndpoint.fromProxyPath("/llmx/models", "/llm")).isNull();
        assertThat(ProxyEndpoint.fromProxyPath("/v1/models", "/llm")).isNull();
        assertThat(ProxyEndpoint.fromSubPath("/completions")).isEqualTo(ProxyEndpoint.COMPLETIONS);
        assertThat(ProxyEndpoint.fromSubPath(null)).isNull();
        assertThat(ProxyEndpoint.MESSAGES.path()).isEqualTo("/v1/messages");
        assertThat(ProxyErrors.styleOf("/llm/messages", "/llm")).isEqualTo(ProxyEndpoint.ApiStyle.ANTHROPIC);
    }

    private static AibillyProperties.Proxy proxy(String path) {
        return new AibillyProperties.Proxy(path, DataSize.ofMegabytes(1), "", AibillyProperties.Proxy.DEFAULT_END_USER_HEADER);
    }
}
