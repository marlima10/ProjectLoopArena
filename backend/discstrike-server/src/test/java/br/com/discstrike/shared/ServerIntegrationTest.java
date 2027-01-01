package br.com.discstrike.shared;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.UseMainMethod;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** Whole server with a real PostgreSQL. A single definition lets every test class reuse the same context. */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(useMainMethod = UseMainMethod.ALWAYS, properties = {
    "discstrike.oidc.client-secret=test-only",
    // Tests control the clock, so only the ones about the scheduler turn it on.
    "discstrike.match.deadline-scheduler.enabled=false",
    "discstrike.match.shot-recovery.enabled=false",
    "springdoc.writer-with-order-by-keys=true",
    "springdoc.override-with-generic-response=false",
    "springdoc.default-produces-media-type=application/json",
})
@AutoConfigureMockMvc
@Import({PostgresTestConfiguration.class, OpenApiTestConfiguration.class})
public @interface ServerIntegrationTest {}
