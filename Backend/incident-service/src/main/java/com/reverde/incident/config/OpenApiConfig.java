package com.reverde.incident.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {

        return new OpenAPI()
                .info(new Info()
                        .title("Reverde | Fire Incidents")
                        .version("1.0.0")
                        .description(
                                "Manage forest fire incidents, "
                                        + "incident status transitions, "
                                        + "and associated damage assessments. "
                                        + "Creation and forest-zone changes validate the zone via OpenFeign and Eureka. "
                                        + "Read-only /api/incidents contracts provide id, status and forestZoneId to Biodiversity and Recovery. "
                                        + "Through the API gateway every route except /hello needs a login token (POST /auth/login); "
                                        + "the gateway passes the user as X-User-Id, X-User-Name and X-User-Role. REPORTER: own reports only; "
                                        + "OFFICER and ADMIN: everything. Calls from other services (no user headers) work as before."
                        ));
    }
}
