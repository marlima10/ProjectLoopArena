package br.com.discstrike.auth.infrastructure;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Identity provider settings.
 *
 * @param issuerUri address used by the browser and written in the tokens
 * @param backchannelUri address used by the server; differs from the issuer inside the Docker network
 * @param appBaseUrl public address of the application, fixed so that request headers cannot change redirects
 */
@Validated
@ConfigurationProperties("discstrike.oidc")
record OidcProperties(
        @NotNull URI issuerUri,
        @NotNull URI backchannelUri,
        @NotBlank String clientId,
        @NotBlank String clientSecret,
        @NotNull URI appBaseUrl) {

    String browserEndpoint(String name) {
        return issuerUri + "/protocol/openid-connect/" + name;
    }

    String serverEndpoint(String name) {
        return backchannelUri + "/protocol/openid-connect/" + name;
    }

    /** The record would print the secret otherwise. */
    @Override
    public String toString() {
        return "OidcProperties[issuerUri=" + issuerUri + ", clientId=" + clientId + "]";
    }
}
