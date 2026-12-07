package ru.net.messenger.config;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JwtAuthFilterTest {

    @Mock JwtService jwtService;
    @Mock FilterChain filterChain;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilterInternal_validBearerToken_setsAuthentication() throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter(jwtService);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer valid-jwt");
        MockHttpServletResponse res = new MockHttpServletResponse();

        Claims claims = mock(Claims.class);
        when(claims.get("userId", Long.class)).thenReturn(42L);
        when(jwtService.parseValidClaims("valid-jwt")).thenReturn(claims);

        filter.doFilter(req, res, filterChain);

        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(42L, SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        verify(filterChain).doFilter(req, res);
    }

    @Test
    void doFilterInternal_missingOrInvalidHeader_leavesContextEmpty() throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter(jwtService);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Basic abc");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(jwtService);
        verify(filterChain).doFilter(req, res);
    }

    @Test
    void doFilterInternal_invalidToken_leavesContextEmpty() throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter(jwtService);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer bad-jwt");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(jwtService.parseValidClaims("bad-jwt")).thenReturn(null);

        filter.doFilter(req, res, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(req, res);
    }
}
