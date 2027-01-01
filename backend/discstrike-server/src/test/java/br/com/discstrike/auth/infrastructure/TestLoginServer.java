package br.com.discstrike.auth.infrastructure;

import br.com.discstrike.DiscStrikeApplication;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/**
 * The real server, to run in a process of its own. The only difference is the login: a header opens the session that
 * Keycloak would open. Session, cookie and CSRF are the real ones.
 */
public final class TestLoginServer {

    public static final String LOGIN_HEADER = "X-Test-Login";

    private TestLoginServer() {}

    public static void main(String[] args) {
        SpringApplication.from(DiscStrikeApplication::main).with(HeaderLogin.class).run(args);
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class HeaderLogin {

        @Bean
        FilterRegistrationBean<Filter> headerLoginFilter() {
            FilterRegistrationBean<Filter> login = new FilterRegistrationBean<>((request, response, chain) -> {
                HttpServletRequest http = (HttpServletRequest) request;
                String player = http.getHeader(LOGIN_HEADER);
                if (player != null) {
                    if (http.getSession(false) != null) {
                        // As the real login does.
                        http.changeSessionId();
                    }
                    http.getSession().setAttribute(
                            HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                            new SecurityContextImpl(TestSession.tokenOf(UUID.fromString(player))));
                }
                chain.doFilter(request, response);
            });
            // Before the security filters, which read the session.
            login.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return login;
        }
    }
}
