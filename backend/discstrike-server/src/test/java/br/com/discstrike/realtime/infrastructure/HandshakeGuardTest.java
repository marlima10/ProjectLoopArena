package br.com.discstrike.realtime.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HandshakeGuardTest {

    @ParameterizedTest
    @CsvSource({
        "http://localhost:8088, http://localhost:8088",
        "https://Arena.Example/, https://arena.example",
        "https://arena.example:443/jogo, https://arena.example",
        "http://arena.example:80, http://arena.example",
        "http://arena.example:443, http://arena.example:443",
    })
    void theOriginIsWrittenAsBrowsersDo(URI address, String origin) {
        assertThat(HandshakeGuard.originOf(address)).isEqualTo(origin);
    }

    @Test
    void anIncompleteAddressStopsTheServerFromStarting() {
        assertThatIllegalArgumentException().isThrownBy(() -> HandshakeGuard.originOf(URI.create("arena.example")));
    }
}
