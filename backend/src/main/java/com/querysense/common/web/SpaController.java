package com.querysense.common.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@ConditionalOnResource(resources = "classpath:/static/index.html")
class SpaController {
    @GetMapping({"/login", "/register", "/workspace", "/history", "/schema", "/settings", "/account", "/status"})
    String app() {
        return "forward:/index.html";
    }
}
