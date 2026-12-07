package com.agentlab.toolgateway.registry;

import com.agentlab.toolgateway.config.GatewayProperties;
import com.agentlab.toolgateway.execution.TargetUrlValidator;
import com.agentlab.toolgateway.execution.ToolExecutionException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 加载并校验 tools.yaml。 */
@Component
public class ToolConfigLoader {

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern ENV = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[^}]+}}");
    private static final Set<String> METHODS =
            Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
    private static final Set<String> RESTRICTED_HEADERS =
            Set.of("host", "content-length", "connection", "transfer-encoding");

    private final GatewayProperties properties;
    private final TargetUrlValidator urlValidator;

    public ToolConfigLoader(GatewayProperties properties, TargetUrlValidator urlValidator) {
        this.properties = properties;
        this.urlValidator = urlValidator;
    }

    public List<ToolDefinition> load() {
        Path path = Path.of(properties.toolsFile());
        if (!Files.isRegularFile(path)) {
            throw new ToolConfigException(
                    "tools file not found: " + path.toAbsolutePath());
        }
        try (InputStream input = Files.newInputStream(path)) {
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            Object root = yaml.load(input);
            if (root == null) {
                return List.of();
            }
            Map<String, Object> rootMap = asMap(resolveEnv(root), "root");
            Object toolsValue = rootMap.get("tools");
            if (toolsValue == null) {
                return List.of();
            }
            if (!(toolsValue instanceof List<?> tools)) {
                throw new ToolConfigException("'tools' must be a list");
            }
            List<ToolDefinition> definitions = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (int index = 0; index < tools.size(); index++) {
                Map<String, Object> raw = asMap(resolveEnv(tools.get(index)), "tools[" + index + "]");
                ToolDefinition definition = parseTool(raw, index);
                if (!names.add(definition.name())) {
                    throw new ToolConfigException("duplicate tool name: " + definition.name());
                }
                definitions.add(definition);
            }
            return List.copyOf(definitions);
        } catch (ToolConfigException e) {
            throw e;
        } catch (Exception e) {
            throw new ToolConfigException(
                    "failed to load tools file " + path.toAbsolutePath() + ": " + e.getMessage(), e);
        }
    }

    private ToolDefinition parseTool(Map<String, Object> raw, int index) {
        String where = "tools[" + index + "]";
        String name = requiredString(raw, "name", where);
        if (!NAME.matcher(name).matches()) {
            throw new ToolConfigException(where + ".name must match [A-Za-z0-9_-]{1,64}");
        }
        String description = optionalString(raw, "description", name);

        Map<String, Object> inputSchema = defaultSchema();
        Object schemaValue = raw.get("inputSchema");
        if (schemaValue != null) {
            inputSchema = asMap(resolveEnv(schemaValue), where + ".inputSchema");
        }

        Map<String, Object> request = asMap(raw.get("request"), where + ".request");
        String method = requiredString(request, "method", where + ".request").toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) {
            throw new ToolConfigException(where + ".request.method is not allowed: " + method);
        }
        String url = requiredString(request, "url", where + ".request");
        validateUrlShape(url, where);
        Object body = request.get("body");
        if (body != null && ("GET".equals(method) || "HEAD".equals(method))) {
            throw new ToolConfigException(where + ".request.body is not allowed for " + method);
        }
        Map<String, String> query = stringMap(request.get("query"), where + ".request.query");
        Map<String, String> headers = stringMap(request.get("headers"), where + ".request.headers");
        for (String header : headers.keySet()) {
            if (RESTRICTED_HEADERS.contains(header.toLowerCase(Locale.ROOT))) {
                throw new ToolConfigException(
                        where + ".request.headers must not set restricted header: " + header);
            }
        }
        int defaultSeconds = (int) Math.max(1, properties.defaultTimeout().toSeconds());
        int timeout = optionalInt(request.get("timeoutSeconds"), defaultSeconds, where);
        if (timeout < 1 || timeout > 300) {
            throw new ToolConfigException(where + ".request.timeoutSeconds must be between 1 and 300");
        }

        List<String> requiredScopes =
                stringList(raw.get("requiredScopes"), where + ".requiredScopes");
        List<String> requiredRoles =
                stringList(raw.get("requiredRoles"), where + ".requiredRoles");
        ToolDefinition.Response response = parseResponse(raw.get("response"), where);
        return new ToolDefinition(
                name,
                description,
                inputSchema,
                requiredScopes,
                requiredRoles,
                new ToolDefinition.Request(method, url, query, headers, body, timeout),
                response);
    }

    private List<String> stringList(Object value, String where) {
        if (value == null) {
            return List.of();
        }
        Object resolved = resolveEnv(value);
        if (!(resolved instanceof List<?> items)) {
            throw new ToolConfigException(where + " must be a list");
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            String text = item == null ? null : String.valueOf(item).trim();
            if (text == null || text.isEmpty()) {
                throw new ToolConfigException(where + " must not contain blank values");
            }
            result.add(text);
        }
        return List.copyOf(result);
    }

    private ToolDefinition.Response parseResponse(Object value, String where) {
        if (value == null) {
            return null;
        }
        Map<String, Object> map = asMap(resolveEnv(value), where + ".response");
        String jsonPath = optionalString(map, "jsonPath", null);
        return jsonPath == null || jsonPath.isBlank()
                ? null
                : new ToolDefinition.Response(jsonPath);
    }

    private void validateUrlShape(String url, String where) {
        String probe = PLACEHOLDER.matcher(url).replaceAll("x");
        try {
            URI uri = URI.create(probe);
            urlValidator.validate(uri);
        } catch (ToolExecutionException e) {
            throw new ToolConfigException(where + ".request.url is invalid: " + e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new ToolConfigException(where + ".request.url is invalid: " + e.getMessage(), e);
        }
    }

    private Map<String, Object> defaultSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        return schema;
    }

    private Map<String, Object> asMap(Object value, String where) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new ToolConfigException(where + " must be an object");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private Map<String, String> stringMap(Object value, String where) {
        if (value == null) {
            return Map.of();
        }
        Map<String, Object> map = asMap(resolveEnv(value), where);
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            result.put(entry.getKey(), String.valueOf(entry.getValue()));
        }
        return Map.copyOf(result);
    }

    private String requiredString(Map<String, Object> map, String key, String where) {
        Object value = map.get(key);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new ToolConfigException(where + "." + key + " is required");
        }
        return String.valueOf(value);
    }

    private String optionalString(Map<String, Object> map, String key, String fallback) {
        Object value = map.get(key);
        return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value);
    }

    private int optionalInt(Object value, int fallback, String where) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            throw new ToolConfigException(where + " timeout must be an integer");
        }
    }

    private Object resolveEnv(Object value) {
        if (value instanceof String text) {
            return resolveEnvString(text);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                resolved.put(String.valueOf(entry.getKey()), resolveEnv(entry.getValue()));
            }
            return resolved;
        }
        if (value instanceof List<?> list) {
            List<Object> resolved = new ArrayList<>(list.size());
            for (Object item : list) {
                resolved.add(resolveEnv(item));
            }
            return resolved;
        }
        return value;
    }

    private String resolveEnvString(String text) {
        Matcher matcher = ENV.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String value = System.getenv(name);
            if (value == null) {
                value = System.getProperty(name);
            }
            if (value == null) {
                throw new ToolConfigException("missing environment variable: " + name);
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
