package com.relay;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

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

    private String bearer() {
        return "Bearer " + apiToken;
    }
}
