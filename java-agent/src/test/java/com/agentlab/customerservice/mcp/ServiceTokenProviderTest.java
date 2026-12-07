package com.agentlab.customerservice.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentlab.customerservice.config.AgentLabProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class ServiceTokenProviderTest {

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> form = new AtomicReference<>();
    private final AtomicInteger expiresIn = new AtomicInteger(3600);
    private final AtomicInteger counter = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/token", this::handle);
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void requestsClientCredentialsAndCachesToken() {
        ServiceTokenProvider provider = provider(Instant.parse("2026-01-01T00:00:00Z"));

        assertThat(provider.getToken()).isEqualTo("token-1");
        assertThat(provider.getToken()).isEqualTo("token-1");

        assertThat(requests).hasValue(1);
        assertThat(form.get()).contains("grant_type=client_credentials").contains("scope=tools%3Aread");
        assertThat(authorization.get())
                .isEqualTo(
                        "Basic "
                                + Base64.getEncoder()
                                        .encodeToString(
                                                "service-client:service-secret"
                                                        .getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void refreshesTokenWhenPastExpirySkew() {
        expiresIn.set(10);
        ServiceTokenProvider provider = provider(Instant.parse("2026-01-01T00:00:00Z"));

        assertThat(provider.getToken()).isEqualTo("token-1");
        assertThat(provider.getToken()).isEqualTo("token-2");
        assertThat(requests).hasValue(2);
    }

    @Test
    void rejectsMissingConfiguration() {
        AgentLabProperties.Mcp.Auth auth =
                new AgentLabProperties.Mcp.Auth("http://token", "client", " ", "tools:read");

        assertThatThrownBy(
                        () ->
                                new ServiceTokenProvider(
                                        RestClient.create(),
                                        auth,
                                        Clock.fixed(
                                                Instant.parse("2026-01-01T00:00:00Z"),
                                                ZoneOffset.UTC)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("client-secret");
    }

    private ServiceTokenProvider provider(Instant now) {
        AgentLabProperties.Mcp.Auth auth =
                new AgentLabProperties.Mcp.Auth(
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/token",
                        "service-client",
                        "service-secret",
                        "tools:read");
        return new ServiceTokenProvider(
                RestClient.create(), auth, Clock.fixed(now, ZoneOffset.UTC));
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
        form.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String body =
                "{\"access_token\":\"token-"
                        + counter.incrementAndGet()
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":"
                        + expiresIn.get()
                        + ",\"scope\":\"tools:read\"}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
