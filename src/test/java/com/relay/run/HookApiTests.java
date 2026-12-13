package com.relay.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Webhook calls are anonymous apart from the secret: no bearer token is sent here. */
class HookApiTests extends ApiTestSupport {

    private static final String EXPENSE_SECRET = "whsec_expense_774"; // from data/seed_workflows.json

    private MvcTestResult hook(String workflowId, String secret, String body) {
        var request = mvc.post().uri("/hooks/" + workflowId).contentType(MediaType.APPLICATION_JSON).content(body);
        if (secret != null) {
            request.header("X-Relay-Secret", secret);
        }
        return request.exchange();
    }

    @Test
    void rightSecretQueuesARunWithTheBodyAsInput() {
        MvcTestResult result = hook("wf_expense_approval", EXPENSE_SECRET, """
                {"employee_email": "dev1@example.com", "amount_usd": 250}""");

        assertThat(result).hasStatus(HttpStatus.ACCEPTED)
                .bodyJson().extractingPath("$.status").isEqualTo("queued");

        String runId = json(result).get("run_id").asString();
        var run = json(get("/runs/" + runId));
        assertThat(run.get("trigger").asString()).isEqualTo("webhook");
        assertThat(run.at("/input/amount_usd").asInt()).isEqualTo(250);
    }

    @Test
    void wrongOrMissingSecretIs401() {
        assertThat(hook("wf_expense_approval", "whsec_wrong", "{}"))
                .hasStatus(HttpStatus.UNAUTHORIZED)
                .bodyJson().extractingPath("$.error.code").isEqualTo("invalid_secret");
        assertThat(hook("wf_expense_approval", null, "{}"))
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void sameAnswerForUnknownAndNonWebhookWorkflows() {
        // wf_slow_fulfillment exists but uses a manual trigger: indistinguishable from an unknown id
        assertThat(hook("wf_slow_fulfillment", "anything", "{}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(hook("wf_does_not_exist", "anything", "{}")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void sameWebhookTwiceCreatesTwoRuns() {
        // webhooks are at-least-once; each delivery is its own run (side effects are deduped per run)
        String first = json(hook("wf_expense_approval", EXPENSE_SECRET, "{\"amount_usd\": 40}")).get("run_id").asString();
        String second = json(hook("wf_expense_approval", EXPENSE_SECRET, "{\"amount_usd\": 40}")).get("run_id").asString();

        assertThat(first).isNotEqualTo(second);
    }
}
