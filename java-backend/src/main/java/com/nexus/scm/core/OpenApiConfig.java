package com.nexus.scm.core;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    public OpenAPI nexusOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Nexus SCM Cloud API (Java 21 / Spring Boot 3.4)")
                        .version("1.0.0")
                        .description("Multi-tenant Omnichannel Supply Chain Management SaaS Backend with Transactional Outbox, Apache Kafka, SSE Live Ops, RF Pack-Ship Station, DOM Split, FEFO Lots, Blind Cycle Counts, and Kahn DAG Workflow Engine."))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth").addList("apiKeyAuth"))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT"))
                        .addSecuritySchemes("apiKeyAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-API-Key")));
    }
}
