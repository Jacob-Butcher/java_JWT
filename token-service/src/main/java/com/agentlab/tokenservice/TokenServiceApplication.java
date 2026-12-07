package com.agentlab.tokenservice;

import com.agentlab.tokenservice.config.AuthServerProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** Spring Authorization Server:OAuth 2.1 / OIDC,为 MCP Gateway 签发用户与服务 token。 */
@SpringBootApplication
@EnableConfigurationProperties(AuthServerProperties.class)
public class TokenServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(TokenServiceApplication.class, args);
    }
}
