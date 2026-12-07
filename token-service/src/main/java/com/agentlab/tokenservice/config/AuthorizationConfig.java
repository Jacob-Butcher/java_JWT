package com.agentlab.tokenservice.config;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

/** 用户、OAuth 客户端与 token claims。 */
@Configuration
public class AuthorizationConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(
            AuthServerProperties properties, PasswordEncoder passwordEncoder) {
        // 演示用户；生产替换为数据库/LDAP/SSO。
        var user =
                User.withUsername(properties.user())
                        .password(encode(properties.password(), passwordEncoder))
                        .roles("SUPPORT")
                        .build();
        return new InMemoryUserDetailsManager(user);
    }

    @Bean
    public RegisteredClientRepository registeredClientRepository(
            AuthServerProperties properties, PasswordEncoder passwordEncoder) {
        RegisteredClient mcpClient =
                RegisteredClient.withId(UUID.randomUUID().toString())
                        .clientId(properties.mcpClientId())
                        // public client + PKCE:MCP 客户端不持有 client_secret
                        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                        .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                        .redirectUris(uris -> uris.addAll(properties.mcpRedirectUris()))
                        .scope(OidcScopes.OPENID)
                        .scope(OidcScopes.PROFILE)
                        .scope("tools:read")
                        .scope("tickets:write")
                        .clientSettings(
                                ClientSettings.builder()
                                        .requireProofKey(true)
                                        .requireAuthorizationConsent(false)
                                        .build())
                        .tokenSettings(
                                TokenSettings.builder()
                                        .accessTokenTimeToLive(Duration.ofMinutes(15))
                                        .refreshTokenTimeToLive(Duration.ofDays(7))
                                        .reuseRefreshTokens(false)
                                        .build())
                        .build();

        RegisteredClient serviceClient =
                RegisteredClient.withId(UUID.randomUUID().toString())
                        .clientId(properties.serviceClientId())
                        .clientSecret(
                                encode(properties.serviceClientSecret(), passwordEncoder))
                        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                        .scope("tools:read")
                        .tokenSettings(
                                TokenSettings.builder()
                                        .accessTokenTimeToLive(Duration.ofMinutes(15))
                                        .build())
                        .build();

        return new InMemoryRegisteredClientRepository(mcpClient, serviceClient);
    }

    @Bean
    public OAuth2TokenCustomizer<JwtEncodingContext> tokenCustomizer(
            AuthServerProperties properties) {
        return context -> {
            if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
                return;
            }
            context.getClaims().audience(List.of(properties.audience()));
            if (context.getPrincipal() != null) {
                List<String> roles =
                        context.getPrincipal().getAuthorities().stream()
                                .map(GrantedAuthority::getAuthority)
                                .filter(authority -> authority.startsWith("ROLE_"))
                                .map(authority -> authority.substring("ROLE_".length()))
                                .toList();
                context.getClaims().claim("roles", roles);
                if (!roles.isEmpty()) {
                    context.getClaims().claim("tenant_id", properties.tenantId());
                }
            }
        };
    }

    private static String encode(String raw, PasswordEncoder encoder) {
        // 已带 {bcrypt}/{noop} 前缀的值保持不变，避免二次编码。
        return raw != null && raw.startsWith("{") ? raw : encoder.encode(raw);
    }
}
