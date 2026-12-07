package com.agentlab.toolgateway.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/** 容器探活。 */
@RestController
public class WeatherController {

    @GetMapping("/weather")
    public Map<String, String> health(String city) {
        Map<String, String> map = new HashMap<>();
        map.put("data", city + "大雨");
        map.put("status", "ok");
        return map;
    }
}
