package com.agentlab.customerservice.mcp;

import com.agentlab.customerservice.config.AgentLabProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 用 client_credentials 从 Auth Server 获取访问 Gateway 的 token。
 *
 * <p>MCP 传输层每次请求都会调用 {@link #getToken()}，这里负责缓存与提前刷新，
 * 避免每个 tool 调用都打一次 token 端点，也避免 token 过期导致 MCP 401。
 */
@Component
public class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);
    private static final Duration REFRESH_SKEW = Duration.ofSeconds(30);

    private final RestClient restClient;
    private final AgentLabProperties.Mcp.Auth auth;
    private final Clock clock;

    private volatile CachedToken cached;

    @Autowired
    public ServiceTokenProvider(AgentLabProperties properties) {
        this(RestClient.create(), properties.mcp().auth(), Clock.systemUTC());
    }

    ServiceTokenProvider(RestClient restClient, AgentLabProperties.Mcp.Auth auth, Clock clock) {
        this.restClient = restClient;
        this.auth = auth;
        this.clock = clock;
        validate(auth);
    }

    /** 返回可用 token；临近过期时同步刷新。 */
    public String getToken() {
        CachedToken current = cached;
        if (current != null && clock.instant().isBefore(current.refreshAt())) {
            return current.token();
        }
        return refresh();
    }

    private synchronized String refresh() {
        CachedToken current = cached;
        if (current != null && clock.instant().isBefore(current.refreshAt())) {
            return current.token();
        }
        TokenResponse response = requestToken();
        if (response == null
                || response.accessToken() == null
                || response.accessToken().isBlank()) {
            throw new IllegalStateException("token endpoint returned no access_token");
        }
        long expiresIn = response.expiresIn() == null ? 300 : response.expiresIn();
        long refreshAfter = Math.max(0, expiresIn - REFRESH_SKEW.toSeconds());
        cached =
                new CachedToken(
                        response.accessToken(), clock.instant().plusSeconds(refreshAfter));
        log.info("obtained MCP access token (expiresIn={}s)", expiresIn);
        return response.accessToken();
    }

    private TokenResponse requestToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        if (auth.scope() != null && !auth.scope().isBlank()) {
            form.add("scope", auth.scope());
        }
        try {
            return restClient
                    .post()
                    .uri(auth.tokenUri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .headers(headers -> headers.setBasicAuth(auth.clientId(), auth.clientSecret()))
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (RestClientResponseException e) {
            // 不记录响应体：token 端点可能回显请求细节。
            throw new IllegalStateException(
                    "failed to obtain MCP token: HTTP " + e.getStatusCode().value(), e);
        } catch (RuntimeException e) {
            throw new IllegalStateException("failed to obtain MCP token: " + e.getMessage(), e);
        }
    }

    private static void validate(AgentLabProperties.Mcp.Auth auth) {
        if (auth == null
                || blank(auth.tokenUri())
                || blank(auth.clientId())
                || blank(auth.clientSecret())) {
            throw new IllegalStateException(
                    "agentlab.mcp.auth.token-uri/client-id/client-secret 未配置");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private record CachedToken(String token, Instant refreshAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("expires_in") Long expiresIn) {}
}
