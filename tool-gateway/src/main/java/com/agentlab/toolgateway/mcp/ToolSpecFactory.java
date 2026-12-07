package com.agentlab.toolgateway.mcp;

import com.agentlab.toolgateway.execution.HttpToolExecutor;
import com.agentlab.toolgateway.execution.ProgressReporter;
import com.agentlab.toolgateway.registry.ToolDefinition;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;

/** 把配置定义转换为 MCP ToolSpecification。 */
public final class ToolSpecFactory {

    private ToolSpecFactory() {}

    public static McpServerFeatures.SyncToolSpecification create(
            ToolDefinition definition, HttpToolExecutor executor) {
        McpSchema.ToolAnnotations annotations =
                McpSchema.ToolAnnotations.builder()
                        .readOnlyHint(definition.readOnly())
                        .idempotentHint(definition.readOnly())
                        .openWorldHint(true)
                        .build();
        McpSchema.Tool tool =
                McpSchema.Tool.builder(definition.name(), definition.inputSchema())
                        .description(definition.description())
                        .annotations(annotations)
                        .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler(
                        (exchange, request) -> {
                            // tools/list 也可以按权限过滤，但 handler 校验才是最终边界。
                            if (!ToolAuthorization.authorized(
                                    definition, exchange.transportContext())) {
                                return McpSchema.CallToolResult.builder()
                                        .content(
                                                java.util.List.of(
                                                        new McpSchema.TextContent(
                                                                "forbidden: insufficient scope or role")))
                                        .isError(true)
                                        .build();
                            }
                            Object progressToken = request.progressToken();
                            ProgressReporter progress =
                                    progressToken == null
                                            ? ProgressReporter.NOOP
                                            : (value, message) ->
                                                    exchange.progressNotification(
                                                            McpSchema.ProgressNotification.builder(
                                                                            progressToken, value)
                                                                    .total(1.0)
                                                                    .message(message)
                                                                    .build());
                            return executor.execute(
                                    definition,
                                    request.arguments() == null
                                            ? java.util.Map.of()
                                            : request.arguments(),
                                    exchange.transportContext(),
                                    progress);
                        })
                .build();
    }
}
