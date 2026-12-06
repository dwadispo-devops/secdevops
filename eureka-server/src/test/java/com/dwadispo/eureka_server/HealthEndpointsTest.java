package com.dwadispo.eureka_server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** DO06 : points de santé accessibles sans jeton, sans détail interne, et rien d'autre d'exposé. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HealthEndpointsTest {

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void laSanteEstPubliqueEtSansDetail() throws Exception {
        HttpResponse<String> r = get("/actuator/health");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"status\":\"UP\"").doesNotContain("components");
    }

    @Test
    void lesSondesLivenessEtReadinessRepondent() throws Exception {
        for (String sonde : new String[] {"/actuator/health/liveness", "/actuator/health/readiness"}) {
            HttpResponse<String> r = get(sonde);
            assertThat(r.statusCode()).as(sonde).isEqualTo(200);
            assertThat(r.body()).as(sonde).contains("\"status\":\"UP\"");
        }
    }

    @Test
    void lesInformationsDuServiceSontPubliees() throws Exception {
        HttpResponse<String> r = get("/actuator/info");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"name\"").contains("\"version\"");
    }

    @Test
    void lesPointsSensiblesNeSontPasExposes() throws Exception {
        for (String url : new String[] {"/actuator/env", "/actuator/heapdump", "/actuator/configprops", "/actuator/beans"}) {
            assertThat(get(url).statusCode()).as(url).isNotEqualTo(200);
        }
    }
}
