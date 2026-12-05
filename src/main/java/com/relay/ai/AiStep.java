package com.relay.ai;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaException;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.relay.engine.NodeFailure;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The ai node: prompt in, JSON matching output_schema out. An invalid reply gets one repair
 * attempt with the validation errors appended; a second invalid reply fails the step.
 * The output only ever feeds templates and conditions: it cannot open the approval gate.
 */
@Component
public class AiStep {

    static final int MAX_REPLIES = 2; // the first reply and one repair

    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    private final ClaudeModel model;
    private final JsonMapper json;

    AiStep(ClaudeModel model, JsonMapper json) {
        this.model = model;
        this.json = json;
    }

    /** @param input the node's params after template resolution: prompt, output_schema */
    @SuppressWarnings("unchecked")
    public JsonNode run(JsonNode input, TokenUsage usage) {
        JsonNode outputSchema = input.path("output_schema");
        Schema validator = compile(outputSchema);
        Map<String, Object> apiSchema = json.convertValue(OutputSchemas.forApi(outputSchema), Map.class);

        List<ClaudeModel.Turn> conversation = new ArrayList<>();
        conversation.add(new ClaudeModel.Turn(true, input.path("prompt").asString()));
        for (int reply = 1; ; reply++) {
            ClaudeModel.Reply r;
            try {
                r = model.complete(conversation, apiSchema);
            } catch (AiFailure f) {
                usage.add(f.inputTokens, f.outputTokens);
                throw f;
            }
            usage.add(r.inputTokens(), r.outputTokens());

            List<String> errors = check(r.text(), validator);
            if (errors.isEmpty()) {
                return json.readTree(r.text());
            }
            if (reply == MAX_REPLIES) {
                throw NodeFailure.permanent("ai_output_invalid",
                        "Model output did not match output_schema after a repair attempt: " + String.join("; ", errors));
            }
            conversation.add(new ClaudeModel.Turn(false, r.text()));
            conversation.add(new ClaudeModel.Turn(true, """
                    Your reply did not match the required output schema:
                    - %s
                    Reply again with only the corrected JSON.""".formatted(String.join("\n- ", errors))));
        }
    }

    private List<String> check(String text, Schema validator) {
        JsonNode output;
        try {
            output = json.readTree(text);
        } catch (JacksonException e) {
            return List.of("reply is not valid JSON");
        }
        return validator.validate(output).stream().map(Error::getMessage).toList();
    }

    private static Schema compile(JsonNode outputSchema) {
        if (!outputSchema.isObject()) {
            throw NodeFailure.permanent("invalid_output_schema", "output_schema must be a JSON Schema object");
        }
        try {
            return SCHEMAS.getSchema(outputSchema);
        } catch (SchemaException e) {
            throw NodeFailure.permanent("invalid_output_schema", e.getMessage());
        }
    }
}
