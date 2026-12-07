package com.agentlab.toolgateway.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TemplateRendererTest {

    private final TemplateRenderer renderer = new TemplateRenderer(new ObjectMapper());

    @Test
    void rendersAndEncodesPathArguments() {
        assertThat(renderer.renderPath("/users/{{ id }}", Map.of("id", "a b/c")))
                .isEqualTo("/users/a%20b%2Fc");
    }

    @Test
    void rendersRawArguments() {
        assertThat(renderer.renderRaw("Bearer {{token}}", Map.of("token", "abc")))
                .isEqualTo("Bearer abc");
    }

    @Test
    void rendersNestedArguments() {
        assertThat(renderer.renderRaw("{{user.name}}", Map.of("user", Map.of("name", "Ada"))))
                .isEqualTo("Ada");
    }

    @Test
    void rendersBodyRecursively() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var input = new java.util.LinkedHashMap<String, Object>();
        input.put("message", "{{msg}}");
        input.put("count", 2);
        input.put("list", List.of("{{msg}}"));
        Object body = renderer.renderBody(input, Map.of("msg", "hi"));
        assertThat(mapper.readTree(renderer.toJson(body)))
                .isEqualTo(mapper.readTree("{\"message\":\"hi\",\"count\":2,\"list\":[\"hi\"]}"));
    }

    @Test
    void rejectsMissingArgument() {
        assertThatThrownBy(() -> renderer.renderRaw("{{missing}}", Map.of()))
                .isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("missing");
    }
}
