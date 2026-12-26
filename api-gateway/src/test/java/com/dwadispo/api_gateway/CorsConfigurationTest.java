package com.dwadispo.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.web.filter.CorsFilter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorsConfigurationTest {
    private final CorsConfiguration configuration = new CorsConfiguration();

    private MockHttpServletRequest request(String method, String origin) {
        var request = new MockHttpServletRequest(method, "/api/auth/me");
        request.setServerName("gateway.local");
        if (origin != null) request.addHeader("Origin", origin);
        return request;
    }

    @Test
    void preflightAllowsBearerAndJsonWithoutAuthenticationOrRouting() throws Exception {
        var request = request("OPTIONS", "http://localhost:4200");
        request.addHeader("Access-Control-Request-Method", "POST");
        request.addHeader("Access-Control-Request-Headers", "authorization,content-type");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter("http://localhost:4200").doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("http://localhost:4200");
        assertThat(response.getHeader("Access-Control-Allow-Headers")).containsIgnoringCase("authorization").containsIgnoringCase("content-type");
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isNull();
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void defaultsDenyCrossOriginAndUnknownOriginsAreRejected() throws Exception {
        for (String origins : new String[] {"", "https://staging.example"}) {
            var response = new MockHttpServletResponse();
            filter(origins).doFilter(request("GET", "http://localhost:4200"), response, new MockFilterChain());
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
        }
    }

    @Test
    void unapprovedMethodsAndHeadersAreRejected() throws Exception {
        for (String[] values : new String[][] {{"TRACE", "authorization"}, {"POST", "x-internal-token"}}) {
            var request = request("OPTIONS", "https://staging.example");
            request.addHeader("Access-Control-Request-Method", values[0]);
            request.addHeader("Access-Control-Request-Headers", values[1]);
            var response = new MockHttpServletResponse();
            filter("https://staging.example").doFilter(request, response, new MockFilterChain());
            assertThat(response.getStatus()).isEqualTo(403);
        }
    }

    @Test
    void bearerAndDownstreamErrorsKeepCorsHeaders() throws Exception {
        var request = request("GET", "https://staging.example");
        request.addHeader("Authorization", "Bearer test-placeholder");
        var response = new MockHttpServletResponse();
        filter(" https://staging.example , https://other.example ").doFilter(request, response, (req, res) -> {
            assertThat(((MockHttpServletRequest) req).getHeader("Authorization")).isEqualTo("Bearer test-placeholder");
            ((MockHttpServletResponse) res).setStatus(401);
        });
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://staging.example");
        assertThat(response.getHeaders("Vary")).contains("Origin");
    }

    @Test
    void sameOriginAndHealthChecksAndOrdinaryOptionsContinue() throws Exception {
        for (String method : new String[] {"GET", "OPTIONS"}) {
            for (String origin : new String[] {null, "http://gateway.local"}) {
                var request = request(method, origin);
                request.setRequestURI("/actuator/health/readiness");
                var chain = new MockFilterChain();
                filter("").doFilter(request, new MockHttpServletResponse(), chain);
                assertThat(chain.getRequest()).isSameAs(request);
            }
        }
    }

    @Test
    void wildcardConfigurationFailsClosed() {
        for (String origin : new String[] {"*", "https://*.example", "null"}) {
            assertThatThrownBy(() -> filter(origin)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private CorsFilter filter(String origins) {
        return configuration.corsFilter(origins).getFilter();
    }
}
