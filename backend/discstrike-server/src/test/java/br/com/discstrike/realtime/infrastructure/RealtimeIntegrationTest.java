package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.auth.infrastructure.TestLoginServer;
import br.com.discstrike.shared.PostgresTestConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.UseMainMethod;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;

/** Real server on a real port, with PostgreSQL. Only the login is replaced, by a header. */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, useMainMethod = UseMainMethod.ALWAYS, properties = {
    "discstrike.oidc.client-secret=test-only",
    "discstrike.oidc.app-base-url=" + RealtimeIntegrationTest.ORIGIN,
    "discstrike.match.deadline-scheduler.enabled=false",
    "discstrike.match.shot-recovery.enabled=false",
})
@Import({PostgresTestConfiguration.class, TestLoginServer.HeaderLogin.class, RealtimeScenario.class})
@interface RealtimeIntegrationTest {

    /** Different from the address of the server, as it is behind a proxy. */
    String ORIGIN = "https://arena.example";
}
