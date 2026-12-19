package com.noventa.adapter.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI metadata. springdoc serves it only when api docs are enabled (local profile). */
@Configuration
class ApiDocsConfig {
  @Bean
  OpenAPI noventaOpenApi(ObjectProvider<BuildProperties> build) {
    BuildProperties properties = build.getIfAvailable();
    return new OpenAPI()
        .info(
            new Info()
                .title("Noventa")
                .version(properties == null ? "dev" : properties.getVersion())
                .description(
                    "Noventa event server. One endpoint, POST /api/events, appends one validated"
                        + " event to the event log. Every other request answers 404 or 405."));
  }
}
