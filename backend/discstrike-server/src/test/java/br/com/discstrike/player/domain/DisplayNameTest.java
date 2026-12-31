package br.com.discstrike.player.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class DisplayNameTest {

    @ParameterizedTest
    @ValueSource(strings = {"A", "jogador1", "João D'Ávila", "Ana-Clara_2.0", "12345678901234567890123456789012"})
    void acceptsPublicNames(String name) {
        assertThat(DisplayName.isValid(name)).isTrue();
        assertThat(new DisplayName(name).value()).isEqualTo(name);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "123456789012345678901234567890123", "ana@example.com", "<b>Ana</b>",
        "Ana\nBia", "Ana\u202EaiB", "-Ana", "😀"})
    void refusesOtherNames(String name) {
        assertThat(DisplayName.isValid(name)).isFalse();
        assertThatThrownBy(() -> new DisplayName(name)).isInstanceOf(InvalidDisplayNameException.class);
    }

    @Test
    void normalizesSpacesAndAccents() {
        assertThat(new DisplayName("  Joa\u0303o ").value()).isEqualTo("João");
    }
}
