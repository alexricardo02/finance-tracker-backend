package com.example.security;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.distributed.proxy.RemoteBucketBuilder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import io.lettuce.core.RedisException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import java.io.PrintWriter;
import io.github.bucket4j.distributed.BucketProxy;
import java.io.StringWriter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {

    @Mock private ProxyManager<byte[]> proxyManager;
    @Mock private RemoteBucketBuilder<byte[]> bucketBuilder;
    @Mock private BucketProxy bucket;
    @Mock private HttpServletRequest request;
    @Mock private HttpServletResponse response;
    @Mock private FilterChain chain;

    @InjectMocks private RateLimitFilter filter;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

	private void stubBucket(boolean consumed) {
		when(proxyManager.builder()).thenReturn(bucketBuilder);
		// WHY: RemoteBucketBuilder has multiple build() overloads. We use explicit
		// class matchers
		// so the Java compiler knows exactly which method signature we are mocking.
		when(bucketBuilder.build(any(byte[].class), any(Supplier.class))).thenReturn(bucket);

		// WHY: Bucket4j v8+ tracks both 'nanosToWaitForRefill' and
		// 'nanosToWaitForReset'.
		// The rejected() factory requires 3 parameters to simulate this accurately.
		ConsumptionProbe probe = consumed ? ConsumptionProbe.consumed(0, 0)
				: ConsumptionProbe.rejected(0, 5_000_000_000L, 5_000_000_000L);
		when(bucket.tryConsumeAndReturnRemaining(1)).thenReturn(probe);
	}

    @Test
    void doFilter_loginWithinLimit_continuesChain() throws Exception {
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/users/login");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        stubBucket(true);

        filter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
    }

    @Test
    void doFilter_loginExceedsLimit_returns429_doesNotContinueChain() throws Exception {
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/users/login");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
        stubBucket(false);

        filter.doFilterInternal(request, response, chain);
        
        verify(response).setStatus(HttpStatus.TOO_MANY_REQUESTS.value());

        verify(response).setHeader(eq("Retry-After"), any());
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void doFilter_nonRateLimitedGetRequest_skipsBucketEntirely() throws Exception {
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/api/incomes");

        filter.doFilterInternal(request, response, chain);

        verifyNoInteractions(proxyManager);
        verify(chain).doFilter(request, response);
    }

    @Test
    void doFilter_authenticatedMutation_appliesPerUserBucket() throws Exception {
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/incomes");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("john", null, List.of()));
        stubBucket(true);

        filter.doFilterInternal(request, response, chain);

        verify(proxyManager).builder();
        verify(chain).doFilter(request, response);
    }

    @Test
    void doFilter_anonymousMutation_skipsPerUserBucket_stillContinues() throws Exception {
        // WHY: getAuthenticatedUsername() returns null pre-JwtRequestFilter auth setup;
        // filter must not NPE and must still let the request through to Spring Security.
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/incomes");

        filter.doFilterInternal(request, response, chain);

        verifyNoInteractions(proxyManager);
        verify(chain).doFilter(request, response);
    }

    private void loginWithForwardedFor(String forwardedFor, String expectedClient) throws Exception {
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/users/login");
        when(request.getHeader("X-Forwarded-For")).thenReturn(forwardedFor);
        stubBucket(true);

        filter.doFilterInternal(request, response, chain);

        verify(bucketBuilder).build(aryEq(("login_limit:" + expectedClient).getBytes()), any(Supplier.class));
    }

    @Test
    void doFilter_forwardedFor_usesEntryAddedByTrustedProxy() throws Exception {
        loginWithForwardedFor("10.9.9.9, 198.51.100.7", "198.51.100.7");
    }

    @Test
    void doFilter_forwardedForWithTwoTrustedProxies_skipsBothProxyHops() throws Exception {
        ReflectionTestUtils.setField(filter, "trustedProxies", 2);

        loginWithForwardedFor("10.9.9.9, 198.51.100.7, 203.0.113.1", "198.51.100.7");
    }

    @Test
    void doFilter_fewerHopsThanTrustedProxies_usesLeftmostEntry() throws Exception {
        ReflectionTestUtils.setField(filter, "trustedProxies", 2);

        loginWithForwardedFor("198.51.100.7", "198.51.100.7");
    }

    @Test
    void doFilter_noTrustedProxies_ignoresHeaderAndUsesPeerAddress() throws Exception {
        ReflectionTestUtils.setField(filter, "trustedProxies", 0);
        when(request.getRemoteAddr()).thenReturn("203.0.113.1");

        loginWithForwardedFor("10.9.9.9", "203.0.113.1");
    }

    @Test
    void doFilter_redisDown_doesNotLetTheRequestThrough() throws Exception {
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/users/login");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(proxyManager.builder()).thenThrow(new RedisException("Connection closed"));

        assertThatThrownBy(() -> filter.doFilterInternal(request, response, chain)).isInstanceOf(RedisException.class);

        verifyNoInteractions(chain);
    }

    private void loginThroughFrontendProxy(String configuredSecret, String sentSecret, String clientIp,
                                           String expectedClient) throws Exception {
        ReflectionTestUtils.setField(filter, "proxySecret", configuredSecret);
        lenient().when(request.getHeader("X-Proxy-Secret")).thenReturn(sentSecret);
        lenient().when(request.getHeader("X-Client-IP")).thenReturn(clientIp);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/users/login");
        lenient().when(request.getHeader("X-Forwarded-For")).thenReturn("198.51.100.7");
        stubBucket(true);

        filter.doFilterInternal(request, response, chain);

        verify(bucketBuilder).build(aryEq(("login_limit:" + expectedClient).getBytes()), any(Supplier.class));
    }

    @ParameterizedTest
    @CsvSource({
            "203.0.113.9, 203.0.113.9",
            "2001:db8::1, 2001:db8:0:0:0:0:0:1",
            // Two spellings of one address must share a bucket.
            "2001:0DB8:0:0:0:0:0:0001, 2001:db8:0:0:0:0:0:1",
            "::ffff:203.0.113.9, 203.0.113.9"})
    void doFilter_validProxySecret_usesTheClientIpHeader(String clientIp, String expected) throws Exception {
        loginThroughFrontendProxy("s3cret", "s3cret", clientIp, expected);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"wrong", "s3cre", "s3cret-and-more", ""})
    void doFilter_wrongOrMissingProxySecret_keepsTheForwardedForAddress(String sentSecret) throws Exception {
        loginThroughFrontendProxy("s3cret", sentSecret, "203.0.113.9", "198.51.100.7");
    }

    // Otherwise an empty header would match the empty default and anyone could forge an address.
    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void doFilter_noSecretConfigured_ignoresTheProxyHeaders(String secret) throws Exception {
        loginThroughFrontendProxy(secret, secret, "203.0.113.9", "198.51.100.7");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "localhost", "example.com", "999.1.1.1", "1.2.3", "203.0.113.9, 10.0.0.1", ":::", "2001:db8::zz"})
    void doFilter_validSecretWithAnInvalidIp_keepsTheForwardedForAddress(String clientIp) throws Exception {
        loginThroughFrontendProxy("s3cret", "s3cret", clientIp, "198.51.100.7");
    }
}