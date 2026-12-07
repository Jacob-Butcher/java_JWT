package com.agentlab.toolgateway;

import com.agentlab.toolgateway.config.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** Java 通用 Tool Gateway 入口。 */
@SpringBootApplication
@EnableConfigurationProperties(GatewayProperties.class)
public class ToolGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(ToolGatewayApplication.class, args);
    }
}
