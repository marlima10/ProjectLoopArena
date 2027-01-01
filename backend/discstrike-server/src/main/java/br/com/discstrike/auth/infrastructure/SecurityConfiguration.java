package br.com.discstrike.auth.infrastructure;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

/** Login through Keycloak with a server-side session. Tokens stay on the server; the browser gets a cookie. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OidcProperties.class)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http, OidcProperties oidc, SecurityProblemHandler problems, ProviderLogoutHandler providerLogout) {
        return http
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers("/api/**", "/ws").hasRole("PLAYER")
                        .anyRequest().denyAll())
                .oauth2Login(login -> login
                        .defaultSuccessUrl(oidc.appBaseUrl() + "/", true)
                        .failureUrl(oidc.appBaseUrl() + "/?login=failed"))
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .addLogoutHandler(providerLogout)
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                // Refused anonymous requests must not create sessions.
                .requestCache(cache -> cache.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .build();
    }

    /** Endpoints are explicit, instead of discovered, so the server starts even if Keycloak is offline. */
    @Bean
    ClientRegistrationRepository clientRegistrations(OidcProperties oidc) {
        return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("keycloak")
                .clientId(oidc.clientId())
                .clientSecret(oidc.clientSecret())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .redirectUri(oidc.appBaseUrl() + "/login/oauth2/code/keycloak")
                .scope("openid", "profile")
                .issuerUri(oidc.issuerUri().toString())
                .authorizationUri(oidc.browserEndpoint("auth"))
                .tokenUri(oidc.serverEndpoint("token"))
                .jwkSetUri(oidc.serverEndpoint("certs"))
                .userNameAttributeName(IdTokenClaimNames.SUB)
                .build());
    }

    /** Keeps the tokens in the session, so they disappear with it. */
    @Bean
    OAuth2AuthorizedClientRepository authorizedClients() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }
}
