package com.relay;

import com.relay.engine.FakeWorld;
import java.io.UnsupportedEncodingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base for HTTP-level tests: the full app on a real Postgres container, with helpers that
 * send the platform bearer token. All subclasses share one cached Spring context.
 * The background worker is off (tests drive it with RunWorker.drain()), and external calls go
 * to a fake world shared by all tests.
 */
@SpringBootTest(properties = {"relay.worker.enabled=false", "relay.worker.retry-backoff=10ms"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class ApiTestSupport {

    protected static final FakeWorld WORLD = new FakeWorld();

    @DynamicPropertySource
    static void externalServices(DynamicPropertyRegistry registry) {
        registry.add("relay.world-url", WORLD::url);
        registry.add("relay.ai.base-url", WORLD::url); // the fake answers /chat/completions
        registry.add("relay.ai.api-key", () -> "test-key");
        registry.add("relay.api-token", () -> "relay-dev-token"); // not whatever a developer's .env holds
        registry.add("relay.demo-user", () -> "demo");
    }

    @Autowired
    protected MockMvcTester mvc;

    @Autowired
    protected JsonMapper jsonMapper;

    @Value("${relay.api-token}")
    private String apiToken;

    protected MvcTestResult get(String uri) {
        return mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer()).exchange();
    }

    protected MvcTestResult post(String uri, String jsonBody) {
        return mvc.post().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody).exchange();
    }

    protected MvcTestResult put(String uri, String jsonBody) {
        return mvc.put().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody).exchange();
    }

    /** The response body parsed as JSON, for reading values out of a response. */
    protected JsonNode json(MvcTestResult result) {
        try {
            return jsonMapper.readTree(result.getResponse().getContentAsString());
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String bearer() {
        return "Bearer " + apiToken;
    }
}
