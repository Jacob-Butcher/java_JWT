package com.agentlab.toolgateway.execution;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentlab.toolgateway.config.GatewayProperties;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class TargetUrlValidatorTest {

    private static TargetUrlValidator validator(
            List<String> allowedHosts, boolean allowPrivateHosts) {
        GatewayProperties properties =
                new GatewayProperties(
                        "tools.yaml",
                        "",
                        allowedHosts,
                        allowPrivateHosts,
                        Duration.ofSeconds(10),
                        1024,
                        List.of("Authorization"),
                        "/mcp",
                        null);
        return new TargetUrlValidator(properties);
    }

    @Test
    void allowsExactHost() {
        assertThatCode(
                        () ->
                                validator(List.of("api.example.com"), false)
                                        .validate(URI.create("https://api.example.com/x")))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsUnlistedHost() {
        assertThatThrownBy(
                        () ->
                                validator(List.of("api.example.com"), false)
                                        .validate(URI.create("https://evil.example.net/x")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void rejectsNonHttpScheme() {
        assertThatThrownBy(
                        () ->
                                validator(List.of("api.example.com"), false)
                                        .validate(URI.create("ftp://api.example.com/x")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("http");
    }

    @Test
    void rejectsEmptyAllowlist() {
        assertThatThrownBy(
                        () ->
                                validator(List.of(), false)
                                        .validate(URI.create("https://api.example.com/x")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("allowed-hosts");
    }

    @Test
    void wildcardAllowsMatchingHostWhenPrivateResolutionAllowed() {
        assertThatCode(
                        () ->
                                validator(List.of("*.example.com"), true)
                                        .validate(URI.create("https://a.example.com/x")))
                .doesNotThrowAnyException();
    }

    @Test
    void wildcardUnknownHostFailsClosed() {
        assertThatThrownBy(
                        () ->
                                validator(List.of("*.invalid"), false)
                                        .validate(URI.create("https://app.invalid/x")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("cannot resolve");
    }

    @Test
    void exactLocalhostIsAllowedWhenListed() {
        assertThatCode(
                        () ->
                                validator(List.of("localhost"), false)
                                        .validate(URI.create("http://localhost:8080/x")))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsUserInfo() {
        assertThatThrownBy(
                        () ->
                                validator(List.of("api.example.com"), false)
                                        .validate(URI.create("https://user:pass@api.example.com/x")))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("userinfo");
    }
}
