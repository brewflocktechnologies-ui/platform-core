package com.brewflock.platformservice.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AllowHeaderFilterTest {

    private static final String ALLOW = "Allow";

    private final AllowHeaderFilter filter = new AllowHeaderFilter();

    private static FilterChain settingHeader(String name, String value) {
        return (request, response) -> ((HttpServletResponse) response).setHeader(name, value);
    }

    private static FilterChain addingHeader(String name, String value) {
        return (request, response) -> ((HttpServletResponse) response).addHeader(name, value);
    }

    private MockHttpServletResponse run(String method, FilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest(method, "/allocation/queue"), response, chain);
        return response;
    }

    @Test
    void nonOptionsRequestsAreLeftUntouched() throws Exception {
        MockHttpServletResponse response = run("GET", settingHeader(ALLOW, "GET, TRACE"));

        assertThat(response.getHeader(ALLOW)).isEqualTo("GET, TRACE");
    }

    @Test
    void traceAndTrackAreRemovedWhenTheAllowHeaderIsSet() throws Exception {
        MockHttpServletResponse response = run("OPTIONS", settingHeader(ALLOW, "GET, TRACE, POST,  track"));

        assertThat(response.getHeader(ALLOW)).isEqualTo("GET, POST");
    }

    @Test
    void traceIsRemovedWhenTheAllowHeaderIsAdded() throws Exception {
        MockHttpServletResponse response = run("OPTIONS", addingHeader(ALLOW, "GET,TRACE,HEAD"));

        assertThat(response.getHeader(ALLOW)).isEqualTo("GET, HEAD");
    }

    @Test
    void otherHeadersAreNotModified() throws Exception {
        MockHttpServletResponse response = run("OPTIONS", settingHeader("X-Test", "TRACE"));

        assertThat(response.getHeader("X-Test")).isEqualTo("TRACE");
    }

    @Test
    void aNullAllowValueIsPassedThrough() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);

        filter.doFilter(new MockHttpServletRequest("OPTIONS", "/allocation/queue"), response,
                settingHeader(ALLOW, null));

        verify(response).setHeader(ALLOW, null);
    }
}