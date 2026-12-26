package com.example.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

// The documentation is off by default, so this is the one IT that needs a second ApplicationContext. It is
// closed at the end because its RabbitMQ listener would take messages that other ITs wait for.
@TestPropertySource(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@DirtiesContext
class ApiDocumentationIT extends AbstractApiIntegrationTest {

    @Test
    void openApiDocs_noToken_returns200() {
        assertThat(call(HttpMethod.GET, "/v3/api-docs", null, null).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void openApiDocs_declareBearerAuth() {
        assertThat(json(call(HttpMethod.GET, "/v3/api-docs", null, null))
                .at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer");
    }
}
