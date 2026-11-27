package com.relay.workflow;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads the capstone's seed workflows as PUBLISHED on startup.
 *
 * <p>Idempotent: a workflow that already exists is left untouched, so restarts never
 * duplicate seeds or overwrite later edits. Seeds are validated first: an invalid seed file
 * stops startup with a clear message instead of failing later mid-run.
 */
@Component
class WorkflowSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WorkflowSeeder.class);

    private final WorkflowRepository workflows;
    private final DefinitionValidator validator;
    private final JsonMapper jsonMapper;
    private final Path seedFile;

    WorkflowSeeder(
            WorkflowRepository workflows,
            DefinitionValidator validator,
            JsonMapper jsonMapper,
            @Value("${relay.seed.workflows-file}") Path seedFile) {
        this.workflows = workflows;
        this.validator = validator;
        this.jsonMapper = jsonMapper;
        this.seedFile = seedFile;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (!Files.exists(seedFile)) {
            throw new IllegalStateException("Seed file not found: " + seedFile.toAbsolutePath());
        }

        JsonNode root = jsonMapper.readTree(seedFile.toFile());
        int created = 0;
        for (JsonNode definition : root.required("workflows")) {
            List<ValidationError> errors = validator.validate(definition);
            if (!errors.isEmpty()) {
                throw new IllegalStateException("Invalid seed workflow " + definition.path("id") + ": " + errors);
            }
            String id = definition.required("id").asString();
            if (!workflows.existsById(id)) {
                workflows.save(Workflow.fromDefinition(definition, WorkflowStatus.PUBLISHED));
                created++;
            }
        }
        log.info("Seed workflows loaded from {}: {} created, {} already present",
                seedFile, created, root.required("workflows").size() - created);
    }
}
