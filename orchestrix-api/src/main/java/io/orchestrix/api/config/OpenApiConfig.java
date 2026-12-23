package io.orchestrix.api.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

        @Bean
        public OpenAPI orchestrixOpenAPI() {
                return new OpenAPI()
                                .components(new Components().addSecuritySchemes("apiKey",
                                                new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                                                .in(SecurityScheme.In.HEADER).name("X-API-Key")))
                                .addSecurityItem(new SecurityRequirement().addList("apiKey"))
                                .info(new Info()
                                                .title("Orchestrix API")
                                                .description("Distributed Job and Workflow Orchestration Platform REST API")
                                                .version("1.0.0")
                                                .contact(new Contact()
                                                                .name("Orchestrix Engineering"))
                                                .license(new License()
                                                                .name("MIT")));
        }
}
