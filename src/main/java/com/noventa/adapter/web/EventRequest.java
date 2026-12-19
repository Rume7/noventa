package com.noventa.adapter.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/** OpenAPI shape of the POST /api/events body. The controller never binds to it. */
@Schema(
    name = "Event",
    description = "One event. Unknown keys are rejected.",
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
record EventRequest(
    @JsonProperty("session_id")
        @Schema(
            requiredMode = RequiredMode.REQUIRED,
            pattern = "^[a-zA-Z0-9_-]{8,64}$",
            example = "session-1234")
        String sessionId,
    @JsonProperty("party")
        @Schema(
            requiredMode = RequiredMode.REQUIRED,
            allowableValues = {"solo", "couple", "family"},
            example = "family")
        String party,
    @JsonProperty("energy")
        @Schema(
            requiredMode = RequiredMode.REQUIRED,
            allowableValues = {"high", "steady", "done"},
            example = "done")
        String energy,
    @JsonProperty("trigger")
        @Schema(
            requiredMode = RequiredMode.REQUIRED,
            allowableValues = {"ask", "heat", "rain", "nearby"},
            example = "ask")
        String trigger,
    @JsonProperty("place_id")
        @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^[a-z0-9_]+$", example = "place_a")
        String placeId,
    @JsonProperty("alternative_id")
        @Schema(
            requiredMode = RequiredMode.REQUIRED,
            types = {"string", "null"},
            pattern = "^[a-z0-9_]+$",
            description = "Required key, may be null. Must be non-null for click_out.")
        String alternativeId,
    @JsonProperty("action")
        @Schema(
            requiredMode = RequiredMode.REQUIRED,
            allowableValues = {"view", "click_out"},
            example = "view")
        String action,
    @JsonProperty("click_id")
        @Schema(
            requiredMode = RequiredMode.NOT_REQUIRED,
            types = {"string", "null"},
            pattern = "^[a-zA-Z0-9_-]{8,64}$",
            description = "Required for click_out. view must omit it or send null.")
        String clickId) {}
