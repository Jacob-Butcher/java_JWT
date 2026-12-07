package com.agentlab.toolgateway.admin;

import com.agentlab.toolgateway.registry.ToolConfigException;
import com.agentlab.toolgateway.registry.ToolDefinition;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 只读工具列表与配置热重载。 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final ToolCatalog catalog;

    public AdminController(ToolCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/tools")
    public List<Map<String, Object>> tools() {
        return catalog.definitions().stream().map(AdminController::describe).toList();
    }

    @PostMapping("/reload")
    public Map<String, Object> reload() {
        ToolCatalog.ReloadResult result = catalog.reload();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", "ok");
        response.put("total", result.total());
        response.put("removed", result.removed());
        return response;
    }

    @ExceptionHandler(ToolConfigException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> configError(ToolConfigException exception) {
        return Map.of("detail", exception.getMessage());
    }

    private static Map<String, Object> describe(ToolDefinition definition) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", definition.name());
        item.put("description", definition.description());
        item.put("method", definition.request().method());
        item.put("host", hostOf(definition.request().url()));
        item.put("readOnly", definition.readOnly());
        return item;
    }

    private static String hostOf(String url) {
        try {
            return URI.create(url.replaceAll("\\{\\{[^}]+}}", "x")).getHost();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
