package com.reverde.auth.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI authOpenApi() {
        return new OpenAPI()
                .info(new Info().title("Reverde | Accounts").version("1.0.0").description(
                        "Accounts and login for ReVerde. POST /login returns a token (JWT). Send it as "
                                + "'Authorization: Bearer <token>'; the API gateway checks it on /incidents/** and passes "
                                + "the user to incident-service as X-User-Id, X-User-Name and X-User-Role."))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
