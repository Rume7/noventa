package com.noventa.adapter.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI metadata. springdoc serves it only when api docs are enabled (local profile). */
@Configuration
class ApiDocsConfig {
  static final String BEARER = "bearer-jwt";

  @Bean
  OpenAPI noventaOpenApi(ObjectProvider<BuildProperties> build) {
    BuildProperties properties = build.getIfAvailable();
    return new OpenAPI()
        .info(
            new Info()
                .title("Noventa")
                .version(properties == null ? "dev" : properties.getVersion())
                .description(
                    "Noventa event server. POST /api/events appends one validated event to the"
                        + " event log; GET /api/events/stats returns aggregate counts. Every"
                        + " request needs a Keycloak access token: use Authorize and paste one."
                        + " Every other request answers 404 or 405."))
        .components(
            new Components()
                .addSecuritySchemes(
                    BEARER,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description(
                            "Access token from the noventa realm. Roles: event-writer posts"
                                + " events; analyst or admin reads stats.")));
  }
}
