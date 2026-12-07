package com.agentlab.toolgateway.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

/** 渲染 {{arg}} 模板；URL 路径/query 做编码，body 递归渲染。 */
@Component
public class TemplateRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}");

    private final ObjectMapper objectMapper;

    public TemplateRenderer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String renderPath(String template, Map<String, Object> args) {
        return render(template, args, true);
    }

    public String renderQuery(String template, Map<String, Object> args) {
        return render(template, args, true);
    }

    public String renderRaw(String template, Map<String, Object> args) {
        return render(template, args, false);
    }

    public Object renderBody(Object body, Map<String, Object> args) {
        if (body == null) {
            return null;
        }
        if (body instanceof String text) {
            return renderRaw(text, args);
        }
        if (body instanceof Map<?, ?> map) {
            Map<String, Object> rendered = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                rendered.put(
                        renderRaw(String.valueOf(entry.getKey()), args),
                        renderBody(entry.getValue(), args));
            }
            return rendered;
        }
        if (body instanceof List<?> list) {
            List<Object> rendered = new ArrayList<>(list.size());
            for (Object item : list) {
                rendered.add(renderBody(item, args));
            }
            return rendered;
        }
        return body;
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new ToolExecutionException("failed to render request body as JSON", e);
        }
    }

    private String render(String template, Map<String, Object> args, boolean encode) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = lookup(args, name);
            if (value == null) {
                throw new ToolExecutionException("missing required argument: " + name);
            }
            String text = scalar(value);
            matcher.appendReplacement(
                    result,
                    Matcher.quoteReplacement(
                            encode
                                    ? UriUtils.encodePathSegment(text, StandardCharsets.UTF_8)
                                    : text));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private Object lookup(Map<String, Object> args, String name) {
        if (args == null) {
            return null;
        }
        if (args.containsKey(name)) {
            return args.get(name);
        }
        Object current = args;
        for (String segment : name.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment);
        }
        return current;
    }

    private String scalar(Object value) {
        if (value instanceof String text) {
            return text;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return String.valueOf(value);
        }
    }
}
