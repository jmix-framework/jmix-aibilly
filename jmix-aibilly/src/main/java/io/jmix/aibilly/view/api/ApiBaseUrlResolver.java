package io.jmix.aibilly.view.api;

import com.vaadin.flow.server.VaadinServletRequest;
import io.jmix.aibilly.AibillyProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * The public origin API clients should call, as shown in the API cabinet:
 * {@code jmix.aibilly.proxy.public-base-url} when configured, otherwise derived from the
 * browser's current request (honouring {@code X-Forwarded-*} in prod, see
 * {@code server.forward-headers-strategy}).
 */
@Component("aibilly_ApiBaseUrlResolver")
public class ApiBaseUrlResolver {

    private final AibillyProperties properties;

    public ApiBaseUrlResolver(AibillyProperties properties) {
        this.properties = properties;
    }

    /**
     * @return the origin without a trailing slash, e.g. {@code https://ai.example.com}
     */
    public String origin() {
        String configured = properties.getPublicBaseUrl();
        if (StringUtils.hasText(configured)) {
            return configured.endsWith("/") ? configured.substring(0, configured.length() - 1) : configured;
        }
        HttpServletRequest request = VaadinServletRequest.getCurrent();
        if (request == null) {
            return "";
        }
        String scheme = request.getScheme();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port) + request.getContextPath();
    }

    /**
     * @return the OpenAI-compatible base URL, {@code <origin><jmix.aibilly.proxy.path>}
     */
    public String openAiBaseUrl() {
        return origin() + properties.getProxyPath();
    }

    /**
     * @return whether the proxy is switched on in this deployment
     */
    public boolean apiEnabled() {
        return properties.isEnabled();
    }
}
