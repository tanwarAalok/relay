package com.relay.workflow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Webhook secrets are write-only: API responses show a mask, and a definition sent back with
 * the mask keeps the stored secret. This lets a client GET, edit and PUT a workflow without
 * ever seeing, or accidentally overwriting, the real secret.
 */
public final class SecretMasking {

    static final String MASK = "********";

    private SecretMasking() {
    }

    /** A copy of the definition with trigger.secret replaced by the mask; the input is untouched. */
    static JsonNode masked(JsonNode definition) {
        if (definition == null || !definition.path("trigger").has("secret")) {
            return definition;
        }
        JsonNode copy = definition.deepCopy();
        ((ObjectNode) copy.get("trigger")).put("secret", MASK);
        return copy;
    }

    /** A copy of the definition without trigger.secret, for places that never need it (run snapshots). */
    public static JsonNode withoutSecret(JsonNode definition) {
        if (definition == null || !definition.path("trigger").has("secret")) {
            return definition;
        }
        JsonNode copy = definition.deepCopy();
        ((ObjectNode) copy.get("trigger")).remove("secret");
        return copy;
    }

    /**
     * If the incoming definition carries the mask, puts back the secret from the stored
     * definition (or drops the field if there is none, so validation reports it missing).
     */
    static void restoreMaskedSecret(JsonNode incoming, JsonNode stored) {
        if (!(incoming.path("trigger") instanceof ObjectNode trigger) || !MASK.equals(trigger.path("secret").asString(null))) {
            return;
        }
        JsonNode storedSecret = stored == null ? null : stored.path("trigger").get("secret");
        if (storedSecret != null && storedSecret.isString()) {
            trigger.set("secret", storedSecret);
        } else {
            trigger.remove("secret");
        }
    }
}
