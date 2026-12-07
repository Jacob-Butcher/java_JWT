package com.agentlab.toolgateway.config;

import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 网关出站 HTTP 客户端：禁止自动重定向，连接超时使用默认请求超时。 */
@Configuration
public class HttpClientConfig {

    @Bean
    public HttpClient httpClient(GatewayProperties properties) {
        return HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(properties.defaultTimeout())
                .build();
    }
}
