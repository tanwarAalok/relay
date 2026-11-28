package com.relay;

import java.io.UnsupportedEncodingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base for HTTP-level tests: the full app on a real Postgres container, with helpers that
 * send the platform bearer token. All subclasses share one cached Spring context.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class ApiTestSupport {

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
