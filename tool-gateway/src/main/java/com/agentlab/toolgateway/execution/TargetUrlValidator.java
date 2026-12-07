package com.agentlab.toolgateway.execution;

import com.agentlab.toolgateway.config.GatewayProperties;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** 目标 URL 安全校验：scheme、Host 白名单、私网地址。 */
@Component
public class TargetUrlValidator {

    private final List<String> allowedHosts;
    private final boolean allowPrivateHosts;

    public TargetUrlValidator(GatewayProperties properties) {
        this.allowedHosts = properties.allowedHosts();
        this.allowPrivateHosts = Boolean.TRUE.equals(properties.allowPrivateHosts());
    }

    public void validate(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null
                || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new ToolExecutionException("only http/https URLs are allowed");
        }
        if (uri.getUserInfo() != null) {
            throw new ToolExecutionException("userinfo is not allowed in target URL");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new ToolExecutionException("target URL must contain a host");
        }
        int port = uri.getPort();
        if (allowedHosts.isEmpty()) {
            throw new ToolExecutionException("gateway.allowed-hosts is empty; refusing to call " + host);
        }
        Match match = match(host, port);
        if (match == Match.NONE) {
            throw new ToolExecutionException("host is not allowed: " + host);
        }
        if (match == Match.WILDCARD && !allowPrivateHosts) {
            rejectPrivateAddresses(host);
        }
    }

    private Match match(String host, int port) {
        String lowerHost = host.toLowerCase(Locale.ROOT);
        String authority = port > 0 ? lowerHost + ":" + port : lowerHost;
        for (String raw : allowedHosts) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String pattern = raw.trim().toLowerCase(Locale.ROOT);
            if (pattern.startsWith("*.")) {
                String suffix = pattern.substring(1);
                if (lowerHost.endsWith(suffix) || lowerHost.equals(pattern.substring(2))) {
                    return Match.WILDCARD;
                }
            } else if (pattern.contains(":")) {
                if (authority.equals(pattern)) {
                    return Match.EXACT;
                }
            } else if (lowerHost.equals(pattern)) {
                return Match.EXACT;
            }
        }
        return Match.NONE;
    }

    private void rejectPrivateAddresses(String host) {
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (isPrivate(address)) {
                    throw new ToolExecutionException(
                            "target host resolves to a private address and is not explicitly allowed: "
                                    + host);
                }
            }
        } catch (UnknownHostException e) {
            // 通配 Host 无法解析时失败关闭，避免 DNS rebinding 绕过私网检查。
            throw new ToolExecutionException("cannot resolve target host: " + host);
        }
    }

    private boolean isPrivate(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        if (address instanceof Inet6Address && address.getAddress().length == 16) {
            // IPv6 unique local addresses: fc00::/7
            return (address.getAddress()[0] & 0xFE) == 0xFC;
        }
        return false;
    }

    private enum Match {
        NONE,
        EXACT,
        WILDCARD
    }
}
