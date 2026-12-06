package ma.ensa.pharma.prescription.supervision;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.util.Base64;

import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DO06 : points de santé accessibles sans jeton, sans détail interne, et rien d'autre d'exposé. */
@SpringBootTest
@AutoConfigureMockMvc @Testcontainers
class HealthEndpointsTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres")
    );

    /** Clés générées au lancement du test : aucun secret, même factice, n'est écrit dans le dépôt (gitleaks). */
    @DynamicPropertySource
    static void clesDeTest(DynamicPropertyRegistry registry) {
        registry.add("app.jwt.secret", () -> cleAleatoire());
        registry.add("prescription.storage.encryption-key", () -> cleAleatoire());
        registry.add("spring.ai.google.genai.api-key", () -> "cle-de-test");
    }

    private static String cleAleatoire() {
        byte[] octets = new byte[32];
        new SecureRandom().nextBytes(octets);
        return Base64.getEncoder().encodeToString(octets);
    }

    @Autowired MockMvc mvc;

    @Test void laSanteEstPubliqueEtSansDetail() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test void lesSondesLivenessEtReadinessRepondent() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
        // readiness inclut la base de données : UP seulement si elle répond
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test void lesInformationsDuServiceSontPubliees() throws Exception {
        mvc.perform(get("/actuator/info")).andExpect(status().isOk())
            .andExpect(jsonPath("$.app.name").exists())
            .andExpect(jsonPath("$.app.version").exists());
    }

    @Test void lesPointsSensiblesNeSontPasExposes() throws Exception {
        for (String url : new String[] {"/actuator/env", "/actuator/heapdump", "/actuator/configprops", "/actuator/beans"}) {
            mvc.perform(get(url)).andExpect(status().is(not(200)));
        }
    }
}
