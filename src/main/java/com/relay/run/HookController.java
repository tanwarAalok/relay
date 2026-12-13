package com.relay.run;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Webhook entry point for external systems. Authenticated only by the workflow's secret in
 * {@code X-Relay-Secret} (no platform token). The JSON body becomes {{trigger.body}}.
 */
@RestController
class HookController {

    private final RunService service;

    HookController(RunService service) {
        this.service = service;
    }

    @PostMapping("/hooks/{workflowId}")
    ResponseEntity<RunController.TriggerResponse> receive(
            @PathVariable String workflowId,
            @RequestHeader(name = "X-Relay-Secret", required = false) String secret,
            @RequestBody(required = false) JsonNode body) {
        return RunController.accepted(service.triggerFromWebhook(workflowId, secret, body));
    }
}
