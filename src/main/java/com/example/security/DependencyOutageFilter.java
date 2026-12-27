package com.example.security;

import com.example.exceptions.DependencyOutage;
import com.example.exceptions.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// GlobalExceptionHandler only sees what controllers throw. The token, rate limit and idempotency filters
// also need Redis or the database, and they run before any controller.
@Component
public class DependencyOutageFilter extends OncePerRequestFilter {

    private final ObjectMapper objectMapper;

    public DependencyOutageFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (RuntimeException | ServletException e) {
            if (response.isCommitted() || !DependencyOutage.isCauseOf(e)) {
                throw e;
            }
            logger.error("Request refused with 503: a dependency is unavailable", e);
            writeUnavailable(response);
        }
    }

    // Written here because sendError would go through /error, which requires authentication and answers 401.
    // Only the body is reset: the CORS headers are already set and the browser needs them.
    private void writeUnavailable(HttpServletResponse response) throws IOException {
        ResponseEntity<ErrorResponse> unavailable = DependencyOutage.response();
        response.resetBuffer();
        response.setStatus(unavailable.getStatusCode().value());
        response.setHeader(HttpHeaders.RETRY_AFTER, unavailable.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        byte[] body = objectMapper.writeValueAsBytes(unavailable.getBody());
        try {
            response.getOutputStream().write(body);
        } catch (IllegalStateException writerInUse) {
            // The failed filter had already asked for the writer, and a response offers only one of the two
            response.getWriter().write(new String(body, StandardCharsets.UTF_8));
        }
    }
}
