package com.agentlab.toolgateway.admin;

import com.agentlab.toolgateway.execution.HttpToolExecutor;
import com.agentlab.toolgateway.mcp.ToolSpecFactory;
import com.agentlab.toolgateway.registry.ToolConfigLoader;
import com.agentlab.toolgateway.registry.ToolDefinition;
import com.agentlab.toolgateway.registry.ToolRegistry;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 管理工具注册：启动时注册，reload 时增删。 */
@Service
public class ToolCatalog {

    private final ToolConfigLoader loader;
    private final ToolRegistry registry;
    private final HttpToolExecutor executor;
    private final McpSyncServer server;

    public ToolCatalog(
            ToolConfigLoader loader,
            ToolRegistry registry,
            HttpToolExecutor executor,
            McpSyncServer server) {
        this.loader = loader;
        this.registry = registry;
        this.executor = executor;
        this.server = server;
    }

    public List<ToolDefinition> definitions() {
        return registry.definitions();
    }

    public synchronized ReloadResult reload() {
        // 先完整加载/校验，失败时保留旧配置。
        List<ToolDefinition> newDefinitions = loader.load();
        List<McpServerFeatures.SyncToolSpecification> newSpecs =
                newDefinitions.stream()
                        .map(definition -> ToolSpecFactory.create(definition, executor))
                        .toList();

        Map<String, ToolDefinition> oldDefinitions = new LinkedHashMap<>();
        for (ToolDefinition definition : registry.definitions()) {
            oldDefinitions.put(definition.name(), definition);
        }
        Set<String> newNames =
                newDefinitions.stream().map(ToolDefinition::name).collect(Collectors.toSet());

        int removed = 0;
        for (String name : oldDefinitions.keySet()) {
            if (!newNames.contains(name)) {
                server.removeTool(name);
                removed++;
            }
        }
        for (int index = 0; index < newDefinitions.size(); index++) {
            ToolDefinition definition = newDefinitions.get(index);
            if (oldDefinitions.containsKey(definition.name())) {
                server.removeTool(definition.name());
            }
            server.addTool(newSpecs.get(index));
        }
        registry.replace(newDefinitions);
        return new ReloadResult(newDefinitions.size(), removed);
    }

    public record ReloadResult(int total, int removed) {}
}
