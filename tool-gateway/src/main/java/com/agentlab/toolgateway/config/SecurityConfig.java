package com.agentlab.toolgateway.config;

import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * /mcp 只接受 Auth Server 签发的 JWT。
 *
 * <p>校验 issuer 与 audience，避免其他系统签发的、或签给其他资源的 token 被复用。
 * enabled=false 时全部放行，仅用于本地调试与测试。
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, GatewayProperties properties)
            throws Exception {
        GatewayProperties.Auth auth = properties.auth();
        http.csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(
                        requests -> {
                            // /admin 由 AdminTokenFilter 单独校验；/health 用于探活。
                            requests.requestMatchers("/health", "/admin/**").permitAll();
                            if (auth.enabled()) {
                                requests.requestMatchers(properties.mcpEndpoint())
                                        .authenticated()
                                        .anyRequest()
                                        .authenticated();
                            } else {
                                requests.anyRequest().permitAll();
                            }
                        });
        if (auth.enabled()) {
            http.oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
        }
        return http.build();
    }

    @Bean
    public JwtDecoder jwtDecoder(GatewayProperties properties) {
        GatewayProperties.Auth auth = properties.auth();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(auth.jwkSetUri()).build();
        OAuth2TokenValidator<Jwt> issuer = JwtValidators.createDefaultWithIssuer(auth.issuerUri());
        OAuth2TokenValidator<Jwt> audience =
                jwt ->
                        jwt.getAudience().contains(auth.audience())
                                ? OAuth2TokenValidatorResult.success()
                                : OAuth2TokenValidatorResult.failure(
                                        new OAuth2Error(
                                                "invalid_token",
                                                "required audience is missing",
                                                null));
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(List.of(issuer, audience)));
        return decoder;
    }
}
