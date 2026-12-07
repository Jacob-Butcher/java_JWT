package com.agentlab.toolgateway.registry;

/** 工具配置非法。 */
public class ToolConfigException extends RuntimeException {

    public ToolConfigException(String message) {
        super(message);
    }

    public ToolConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
