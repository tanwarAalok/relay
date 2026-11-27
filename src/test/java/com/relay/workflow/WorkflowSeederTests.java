package com.relay.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.TestcontainersConfiguration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WorkflowSeederTests {

    private static final List<String> SEED_IDS = List.of(
            "wf_support_triage", "wf_expense_approval", "wf_slow_fulfillment", "wf_runaway");

    @Autowired
    WorkflowRepository workflows;

    @Autowired
    WorkflowSeeder seeder;

    @Test
    void loadsAllSeedWorkflowsAsPublishedOnStartup() {
        List<Workflow> all = workflows.findAll();

        assertThat(all).extracting(Workflow::getId).containsExactlyInAnyOrderElementsOf(SEED_IDS);
        assertThat(all).allSatisfy(wf -> {
            assertThat(wf.status()).isEqualTo(WorkflowStatus.PUBLISHED);
            assertThat(wf.hasDraft()).isFalse();
            assertThat(wf.publishedDefinition()).hasValueSatisfying(def -> {
                assertThat(def.path("entry").isString()).isTrue();
                assertThat(def.path("nodes").isArray()).isTrue();
            });
        });
    }

    @Test
    void reseedingIsIdempotent() throws Exception {
        Workflow before = workflows.findById("wf_expense_approval").orElseThrow();

        seeder.run(null);

        Workflow after = workflows.findById("wf_expense_approval").orElseThrow();
        assertThat(workflows.count()).isEqualTo(SEED_IDS.size());
        assertThat(after.getVersion()).isEqualTo(before.getVersion());
        assertThat(after.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
    }
}
