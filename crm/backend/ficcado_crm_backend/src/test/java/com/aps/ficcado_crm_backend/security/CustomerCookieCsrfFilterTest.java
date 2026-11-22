package com.aps.ficcado_crm_backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CustomerCookieCsrfFilterTest {

    private CustomerCookieCsrfFilter csrfFilter;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        csrfFilter = new CustomerCookieCsrfFilter("http://localhost:3000", "http://localhost:3000");
        filterChain = mock(FilterChain.class);
    }

    @Test
    @DisplayName("1. GET request passes through without requiring custom header or origin check")
    void testGetRequest_PassesThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/customer/profile");
        MockHttpServletResponse response = new MockHttpServletResponse();

        csrfFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("2. State-changing request with cookie but missing custom header returns 403 Forbidden (VW-010)")
    void testPostRequest_WithCookie_MissingCustomHeader_Returns403() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/customer/auth/logout");
        request.setCookies(new Cookie("ficcado_customer_session", "valid-token"));
        request.addHeader("Origin", "http://localhost:3000");
        // Missing X-Requested-With
        MockHttpServletResponse response = new MockHttpServletResponse();

        csrfFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("CSRF_HEADER_MISSING");
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("3. State-changing request with cookie and untrusted origin returns 403 Forbidden (VW-010)")
    void testPostRequest_WithCookie_UntrustedOrigin_Returns403() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/customer/auth/logout");
        request.setCookies(new Cookie("ficcado_customer_session", "valid-token"));
        request.addHeader("X-Requested-With", "XMLHttpRequest");
        request.addHeader("Origin", "http://evil-attacker.com");
        MockHttpServletResponse response = new MockHttpServletResponse();

        csrfFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("CSRF_ORIGIN_INVALID");
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("4. State-changing request with cookie, X-Requested-With, and valid Origin succeeds (VW-010)")
    void testPostRequest_WithCookie_ValidHeaders_Succeeds() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/customer/auth/logout");
        request.setCookies(new Cookie("ficcado_customer_session", "valid-token"));
        request.addHeader("X-Requested-With", "XMLHttpRequest");
        request.addHeader("Origin", "http://localhost:3000");
        MockHttpServletResponse response = new MockHttpServletResponse();

        csrfFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("5. State-changing request from internal gateway with X-Gateway-Secret succeeds")
    void testPostRequest_WithGatewaySecret_Succeeds() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/customer/session/touch");
        request.setCookies(new Cookie("ficcado_customer_session", "valid-token"));
        request.addHeader("X-Gateway-Secret", "valid-gateway-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();

        csrfFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(filterChain).doFilter(request, response);
    }
}

