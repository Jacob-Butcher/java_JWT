package com.agentlab.toolgateway.registry;

import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/** 当前生效的工具定义；reload 时整体替换。 */
@Component
public class ToolRegistry {

    private final ToolConfigLoader loader;
    private final AtomicReference<List<ToolDefinition>> definitions =
            new AtomicReference<>(List.of());

    public ToolRegistry(ToolConfigLoader loader) {
        this.loader = loader;
    }

    @PostConstruct
    public void loadOnStartup() {
        definitions.set(loader.load());
    }

    public List<ToolDefinition> definitions() {
        return definitions.get();
    }

    public void replace(List<ToolDefinition> newDefinitions) {
        definitions.set(List.copyOf(newDefinitions));
    }
}
