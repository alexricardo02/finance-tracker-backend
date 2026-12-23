package com.example.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

	private static final Pattern IPV4 = Pattern.compile("((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}");
	private static final Pattern IPV6_CHARACTERS = Pattern.compile("(?=.*:)[0-9a-fA-F:.]{2,45}");

	@Autowired
	private ProxyManager<byte[]> proxyManager;

	@Value("${app.rate-limit.trusted-proxies:1}")
	private int trustedProxies = 1;

	@Value("${app.rate-limit.proxy-secret:}")
	private String proxySecret = "";
	
	private Supplier<BucketConfiguration> getConfigSupplierForForgotPassword() {
	    return () -> {
	        Bandwidth limit = Bandwidth.builder().capacity(3).refillGreedy(3, Duration.ofHours(1)).build();
	        return BucketConfiguration.builder().addLimit(limit).build();
	    };
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
	        throws ServletException, IOException {

	    String uri = request.getRequestURI();
	    String method = request.getMethod();

	    Supplier<BucketConfiguration> configSupplier = null;
	    String prefix = "";
	    String rateLimitId = null;

	    if (method.equals("POST")) {
	        if (uri.equals("/api/users/login")) {
	            configSupplier = getConfigSupplierForLogin();
	            prefix = "login_limit:";
	            rateLimitId = getClientIP(request);
	        } else if (uri.equals("/api/users/register")) {
	            configSupplier = getConfigSupplierForRegister();
	            prefix = "register_limit:";
	            rateLimitId = getClientIP(request);
	        } else if (uri.equals("/api/users/refresh")) {
	            // Without this, /refresh could be hit without any limit
	            configSupplier = getConfigSupplierForRefresh();
	            prefix = "refresh_limit:";
	            rateLimitId = getClientIP(request);
	        } else if (uri.equals("/api/users/forgot-password")) {
	            configSupplier = getConfigSupplierForForgotPassword();
	            prefix = "forgot_password_limit:";
	            rateLimitId = getClientIP(request);
	        }
	        
	    }

	    boolean isMutationEndpoint = (uri.startsWith("/api/incomes") || uri.startsWith("/api/expenses")
				|| uri.startsWith("/api/categories") || uri.startsWith("/api/settings")
				|| uri.startsWith("/api/imports"))
				&& (method.equals("POST") || method.equals("PUT") || method.equals("DELETE"));

		if (isMutationEndpoint) {
			String username = getAuthenticatedUsername();
			if (username != null) {
				if (!checkAndConsume(response, "mutation_limit:", username, getConfigSupplierForMutations())) {
					return;
				}
			}
		}

		if (configSupplier != null) {
			if (!checkAndConsume(response, prefix, rateLimitId, configSupplier)) {
				return;
			}
		}

	    filterChain.doFilter(request, response);
	}

	private boolean checkAndConsume(HttpServletResponse response, String prefix, String id,
	        Supplier<BucketConfiguration> configSupplier) throws IOException {
	    byte[] key = (prefix + id).getBytes();
	    Bucket bucket = proxyManager.builder().build(key, configSupplier);

	    var probe = bucket.tryConsumeAndReturnRemaining(1);
	    if (!probe.isConsumed()) {
	        long waitSeconds = Math.max(1, probe.getNanosToWaitForRefill() / 1_000_000_000);
	        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
	        response.setHeader("Retry-After", String.valueOf(waitSeconds));
	        response.setContentType("application/json");
	        response.getWriter().write("{\"error\": \"Too many requests. Please slow down.\", \"retryAfterSeconds\": " + waitSeconds + "}");
	        return false;
	    }
	    return true;
	}

	private Supplier<BucketConfiguration> getConfigSupplierForRefresh() {
	    return () -> {
	        Bandwidth limit = Bandwidth.builder().capacity(20).refillGreedy(20, Duration.ofMinutes(1)).build();
	        return BucketConfiguration.builder().addLimit(limit).build();
	    };
	}

	private String getAuthenticatedUsername() {
		var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
		return (auth != null && auth.isAuthenticated()) ? auth.getName() : null;
	}

	private Supplier<BucketConfiguration> getConfigSupplierForMutations() {
		return () -> {
			Bandwidth limit = Bandwidth.builder().capacity(60).refillGreedy(60, Duration.ofMinutes(1)).build();
			return BucketConfiguration.builder().addLimit(limit).build();
		};
	}

	private Supplier<BucketConfiguration> getConfigSupplierForLogin() {
		return () -> {
			Bandwidth limit = Bandwidth.builder().capacity(5).refillGreedy(5, Duration.ofMinutes(1)).build();
			return BucketConfiguration.builder().addLimit(limit).build();
		};
	}

	private Supplier<BucketConfiguration> getConfigSupplierForRegister() {
		return () -> {
			Bandwidth limit = Bandwidth.builder().capacity(3) // 3
					.refillGreedy(3, Duration.ofHours(1)).build();
			return BucketConfiguration.builder().addLimit(limit).build();
		};
	}

	// Clients can send any X-Forwarded-For, so only the entries appended by our own proxies can be trusted:
	// the client address is the one just before them. ForwardedHeaderFilter removes the header and exposes the
	// spoofable leftmost entry as the remote address, so both values are read from the original request.
	private String getClientIP(HttpServletRequest request) {
		HttpServletRequest original = unwrap(request);
		String clientBehindFrontend = getClientIpFromFrontendProxy(original);
		if (clientBehindFrontend != null) {
			return clientBehindFrontend;
		}
		String forwardedFor = original.getHeader("X-Forwarded-For");
		if (trustedProxies <= 0 || forwardedFor == null || forwardedFor.isBlank()) {
			return original.getRemoteAddr();
		}
		String[] hops = forwardedFor.split(",");
		return hops[Math.max(0, hops.length - trustedProxies)].trim();
	}

	// Requests from the web app all arrive from the frontend's servers, so it reports the user's address in a
	// header. The backend URL is public, so that header only counts together with the shared secret.
	private String getClientIpFromFrontendProxy(HttpServletRequest request) {
		if (proxySecret.isBlank()) {
			return null;
		}
		String sentSecret = request.getHeader("X-Proxy-Secret");
		if (sentSecret == null || !MessageDigest.isEqual(
				proxySecret.getBytes(StandardCharsets.UTF_8), sentSecret.getBytes(StandardCharsets.UTF_8))) {
			return null;
		}
		return normalizeIp(request.getHeader("X-Client-IP"));
	}

	// Returns null unless the value is an IP literal. The check comes first because InetAddress would look
	// anything else up in DNS.
	private static String normalizeIp(String value) {
		if (value == null || !(IPV4.matcher(value).matches() || IPV6_CHARACTERS.matcher(value).matches())) {
			return null;
		}
		try {
			return InetAddress.getByName(value).getHostAddress();
		} catch (UnknownHostException e) {
			return null;
		}
	}

	private HttpServletRequest unwrap(HttpServletRequest request) {
		ServletRequest current = request;
		while (current instanceof ServletRequestWrapper wrapper) {
			current = wrapper.getRequest();
		}
		return (HttpServletRequest) current;
	}

}
