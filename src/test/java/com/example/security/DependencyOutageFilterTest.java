package com.example.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.lettuce.core.RedisConnectionException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DependencyOutageFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final DependencyOutageFilter filter = new DependencyOutageFilter(objectMapper);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private void run(FilterChain chain) throws Exception {
        filter.doFilter(new MockHttpServletRequest("POST", "/api/users/login"), response, chain);
    }

    @Test
    void doFilter_outageInALaterFilter_writesTheErrorShapeWithoutNamingTheService() throws Exception {
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");

        run((request, res) -> {
            res.getWriter().write("half a body");
            throw new RedisConnectionException("Unable to connect to redis.internal:6379");
        });

        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
        assertThat(body.get("httpCode").asInt()).isEqualTo(503);
        assertThat(body.hasNonNull("timeStamp")).isTrue();
        assertThat(body.get("message").asText()).isNotBlank().doesNotContainIgnoringCase("redis");
        // Without the CORS header a browser would hide the 503 from the frontend.
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo("http://localhost:3000");
    }

    @Test
    void doFilter_outageWrappedInServletException_returns503() throws Exception {
        run((request, res) -> { throw new ServletException(new RedisConnectionException("down")); });

        assertThat(response.getStatus()).isEqualTo(503);
    }

    @Test
    void doFilter_anyOtherException_isLeftAlone() {
        assertThatThrownBy(() -> run((request, res) -> { throw new IllegalStateException("bug"); }))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void doFilter_responseAlreadySent_rethrows() {
        assertThatThrownBy(() -> run((request, res) -> {
            res.flushBuffer();
            throw new RedisConnectionException("down");
        })).isInstanceOf(RedisConnectionException.class);
    }
}
