package com.agentlab.tokenservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.security.oauth2.authorizationserver.issuer=http://localhost:9000",
            "auth.user=demo",
            "auth.password=demo",
            "auth.tenant-id=t1",
            "auth.audience=agentlab-mcp",
            "auth.mcp-client-id=mcp-client",
            "auth.mcp-redirect-uris=http://127.0.0.1:8080/callback",
            "auth.service-client-id=service-client",
            "auth.service-client-secret=service-secret"
        })
class AuthorizationServerIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort int port;

    @Autowired JwtDecoder decoder;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @Test
    void exposesDiscoveryAndJwks() throws Exception {
        HttpResponse<String> metadata = get("/.well-known/oauth-authorization-server");
        assertThat(metadata.statusCode()).isEqualTo(200);
        JsonNode json = MAPPER.readTree(metadata.body());
        assertThat(json.path("issuer").asText()).isEqualTo("http://localhost:9000");
        assertThat(json.path("token_endpoint").asText()).contains("/oauth2/token");
        assertThat(json.path("authorization_endpoint").asText()).contains("/oauth2/authorize");
        assertThat(json.path("jwks_uri").asText()).contains("/oauth2/jwks");

        HttpResponse<String> jwks = get("/oauth2/jwks");
        assertThat(jwks.statusCode()).isEqualTo(200);
        JsonNode keys = MAPPER.readTree(jwks.body()).path("keys");
        assertThat(keys).isNotEmpty();
        assertThat(keys.get(0).path("kty").asText()).isEqualTo("RSA");
        assertThat(keys.get(0).has("d")).isFalse();
    }

    @Test
    void issuesClientCredentialsToken() throws Exception {
        HttpResponse<String> response =
                postForm(
                        "/oauth2/token",
                        "grant_type=client_credentials&scope=tools%3Aread",
                        basic("service-client", "service-secret"));
        assertThat(response.statusCode()).isEqualTo(200);

        JsonNode json = MAPPER.readTree(response.body());
        assertThat(json.path("token_type").asText()).isEqualTo("Bearer");
        String token = json.path("access_token").asText();
        assertThat(token).isNotBlank();

        Jwt jwt = decoder.decode(token);
        assertThat(jwt.getIssuer()).hasToString("http://localhost:9000");
        assertThat(jwt.getAudience()).containsExactly("agentlab-mcp");
        assertThat(jwt.getClaimAsString("scope")).contains("tools:read");
        assertThat(jwt.getSubject()).isEqualTo("service-client");
    }

    @Test
    void rejectsWrongClientSecret() throws Exception {
        HttpResponse<String> response =
                postForm(
                        "/oauth2/token",
                        "grant_type=client_credentials&scope=tools%3Aread",
                        basic("service-client", "wrong"));
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void authorizationEndpointRedirectsToLogin() throws Exception {
        String query =
                "response_type=code"
                        + "&client_id=mcp-client"
                        + "&redirect_uri="
                        + URLEncoder.encode("http://127.0.0.1:8080/callback", StandardCharsets.UTF_8)
                        + "&scope="
                        + URLEncoder.encode("openid tools:read", StandardCharsets.UTF_8)
                        + "&state=xyz"
                        + "&code_challenge="
                        + "A".repeat(43)
                        + "&code_challenge_method=S256";
        HttpResponse<String> response = get("/oauth2/authorize?" + query);
        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location").orElse("")).contains("login");
    }

    @Test
    void loginPageAndHealthArePublic() throws Exception {
        assertThat(get("/login").statusCode()).isEqualTo(200);
        assertThat(get("/health").statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> postForm(String path, String body, String authorization)
            throws Exception {
        HttpResponse<String> response =
                http.send(
                        HttpRequest.newBuilder(URI.create(url(path)))
                                .header("Content-Type", "application/x-www-form-urlencoded")
                                .header("Authorization", authorization)
                                .POST(
                                        HttpRequest.BodyPublishers.ofString(
                                                body, StandardCharsets.UTF_8))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        return response;
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(url(path))).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String basic(String user, String password) {
        String value = user + ":" + password;
        return "Basic "
                + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
