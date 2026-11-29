package com.querysense.common.web;

import java.nio.charset.StandardCharsets;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.webmvc.ui.SwaggerIndexPageTransformer;
import org.springdoc.webmvc.ui.SwaggerIndexTransformer;
import org.springdoc.webmvc.ui.SwaggerWelcomeCommon;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.servlet.resource.TransformedResource;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "springdoc.swagger-ui.enabled", havingValue = "true")
class SwaggerWorkflowConfiguration {
    @Bean
    SwaggerIndexTransformer workflowTransformer(SwaggerUiConfigProperties config,
            SwaggerUiOAuthProperties oauth, SwaggerWelcomeCommon welcome, ObjectMapperProvider mapper)
            throws java.io.IOException {
        var standard = new SwaggerIndexPageTransformer(config, oauth, welcome, mapper);
        String script = new ClassPathResource("swagger/workflow.js").getContentAsString(StandardCharsets.UTF_8);
        return (request, resource, chain) -> {
            var transformed = standard.transform(request, resource, chain);
            if (!"swagger-initializer.js".equals(resource.getFilename())) {
                return transformed;
            }
            String initializer = transformed.getContentAsString(StandardCharsets.UTF_8);
            String customized = initializer.replace("SwaggerUIBundle({", """
                    SwaggerUIBundle({
                      requestInterceptor: querySenseWorkflow.request,
                      responseInterceptor: querySenseWorkflow.response,
                    """);
            return new TransformedResource(resource, (script + "\n;\n" + customized).getBytes(StandardCharsets.UTF_8));
        };
    }
}
