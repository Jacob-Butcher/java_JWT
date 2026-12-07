package com.agentlab.toolgateway.execution;

/** 可安全返回给 MCP 客户端的工具执行错误。 */
public class ToolExecutionException extends RuntimeException {

    public ToolExecutionException(String message) {
        super(message);
    }

    public ToolExecutionException(String message, Throwable cause) {
        super(message, cause);
    }
}
