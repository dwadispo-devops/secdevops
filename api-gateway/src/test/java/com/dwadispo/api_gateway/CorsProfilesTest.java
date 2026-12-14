package com.dwadispo.api_gateway;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("default")
class DefaultCorsProfileTest {
    @Value("${local.server.port}") int port;

    @Test
    void defaultProfileRejectsLocalhostAndKeepsHealthPublic() throws Exception {
        assertThat(CorsProfilesTest.health(port, "http://localhost:4200").statusCode()).isEqualTo(403);
        assertThat(CorsProfilesTest.health(port, null).statusCode()).isEqualTo(200);
    }
}

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
class DevelopmentCorsProfileTest {
    @Value("${local.server.port}") int port;

    @Test
    void devProfileLoadsLocalhostAllowlistFromConfiguration() throws Exception {
        var response = CorsProfilesTest.health(port, "http://localhost:4200");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains("http://localhost:4200");
        assertThat(CorsProfilesTest.health(port, "https://unapproved.example").statusCode()).isEqualTo(403);
    }
}

final class CorsProfilesTest {
    private CorsProfilesTest() { }

    static HttpResponse<String> health(int port, String origin) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"));
        if (origin != null) builder.header("Origin", origin);
        return HttpClient.newHttpClient().send(builder.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
