package io.jmix.aibilly.billing;

import io.jmix.aibilly.proxy.BillingProxyServlet;
import io.jmix.aibilly.security.ApiTokenAuthenticationFilter;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.ApiTokenService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The proxy's token filter in isolation: which header carries the token, what a valid token
 * puts on the request and in the security context, and the 401 / 404 answers.
 */
class ApiTokenAuthenticationFilterTest {

    private static final String TOKEN = "jai_validTokenValue";
    private final ApiTokenIdentity identity =
            ApiTokenIdentity.ofUser(UUID.randomUUID(), "alice-sub", "jai_validTok", null);

    private final ApiTokenService service = mock(ApiTokenService.class);

    private MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRequestURI(path);
        return request;
    }

    @Test
    void bearerTokenAuthenticatesAndExposesTheIdentity() throws Exception {
        when(service.authenticate(TOKEN)).thenReturn(Optional.of(identity));
        ApiTokenAuthenticationFilter filter = new ApiTokenAuthenticationFilter(service, () -> true);
        MockHttpServletRequest request = request("/v1/chat/completions");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        AtomicReference<String> principalInChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> principalInChain.set(
                SecurityContextHolder.getContext().getAuthentication().getName());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(request.getAttribute(BillingProxyServlet.IDENTITY_ATTRIBUTE)).isEqualTo(identity);
        assertThat(principalInChain.get()).isEqualTo("alice-sub");
        verify(service).markUsed(identity);
        // the context is restored after the chain
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void anthropicStyleApiKeyHeaderAlsoAuthenticates() throws Exception {
        when(service.authenticate(TOKEN)).thenReturn(Optional.of(identity));
        ApiTokenAuthenticationFilter filter = new ApiTokenAuthenticationFilter(service, () -> true);
        MockHttpServletRequest request = request("/v1/messages");
        request.addHeader("x-api-key", TOKEN);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(request.getAttribute(BillingProxyServlet.IDENTITY_ATTRIBUTE)).isEqualTo(identity);
    }

    @Test
    void invalidTokenIsRejectedWith401OpenAiStyleError() throws Exception {
        when(service.authenticate(anyString())).thenReturn(Optional.empty());
        ApiTokenAuthenticationFilter filter = new ApiTokenAuthenticationFilter(service, () -> true);
        MockHttpServletRequest request = request("/v1/chat/completions");
        request.addHeader("Authorization", "Bearer jai_revoked");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(response.getContentAsString())
                .contains("\"type\":\"error\"")
                .contains("\"code\":\"invalid_api_key\"")
                .contains("\"type\":\"invalid_request_error\"");
        assertThat(chain.getRequest()).isNull();
        verify(service, never()).markUsed(identity);
    }

    @Test
    void missingTokenOnAnthropicPathUsesAnthropicErrorType() throws Exception {
        ApiTokenAuthenticationFilter filter = new ApiTokenAuthenticationFilter(service, () -> true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request("/v1/messages"), response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"type\":\"authentication_error\"");
        verify(service, never()).authenticate(anyString());
    }

    @Test
    void disabledProxyAnswers404BeforeLookingAtTheToken() throws Exception {
        ApiTokenAuthenticationFilter filter = new ApiTokenAuthenticationFilter(service, () -> false);
        MockHttpServletRequest request = request("/v1/chat/completions");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(404);
        verify(service, never()).authenticate(anyString());
    }
}
