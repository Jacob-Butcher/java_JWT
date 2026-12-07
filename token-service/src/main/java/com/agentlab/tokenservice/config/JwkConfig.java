package com.agentlab.tokenservice.config;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;

/** RSA 签名密钥与 JWKS。 */
@Configuration
public class JwkConfig {

    @Bean
    public RSAKey rsaKey(AuthServerProperties properties) throws Exception {
        if (properties.keyFile() != null && !properties.keyFile().isBlank()) {
            JWKSet set = JWKSet.parse(Files.readString(Path.of(properties.keyFile())));
            for (JWK jwk : set.getKeys()) {
                if (jwk instanceof RSAKey rsa && rsa.isPrivate()) {
                    return rsa;
                }
            }
            throw new IllegalStateException("key-file must contain an RSA private JWK");
        }
        // 本地开发：临时 key；生产请使用 key-file，或接入 KMS/HSM。
        return new RSAKeyGenerator(2048).keyID(properties.keyId()).generate();
    }

    @Bean
    public JWKSource<SecurityContext> jwkSource(RSAKey rsaKey) {
        return new ImmutableJWKSet<>(new JWKSet(rsaKey));
    }

    @Bean
    public JwtDecoder jwtDecoder(RSAKey rsaKey, AuthorizationServerSettings settings)
            throws Exception {
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withPublicKey(rsaKey.toRSAPublicKey()).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(settings.getIssuer()));
        return decoder;
    }
}
