package br.com.discstrike.engine.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModelTest {

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void discStateIsAlwaysFinite(double invalid) {
        UUID id = new UUID(0, 1);
        assertThatIllegalArgumentException().isThrownBy(() -> DiscState.atRest(id, Team.RED, invalid, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> DiscState.atRest(id, Team.RED, 0, invalid));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DiscState(id, Team.RED, 0, 0, invalid, 0, 0, 0));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DiscState(id, Team.RED, 0, 0, 0, invalid, 0, 0));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DiscState(id, Team.RED, 0, 0, 0, 0, invalid, 0));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DiscState(id, Team.RED, 0, 0, 0, 0, 0, invalid));
    }

    @Test
    void tallyKnowsTheLeader() {
        assertThat(new TeamTally(3, 3).leader()).isEmpty();
        assertThat(new TeamTally(3, 2).leader()).contains(Team.RED);
        assertThat(new TeamTally(0, 1).leader()).contains(Team.BLUE);
    }

    @Test
    void tallyIsNeverNegative() {
        assertThatIllegalArgumentException().isThrownBy(() -> TeamTally.ZERO.plus(Team.RED, -1));
        assertThatIllegalArgumentException().isThrownBy(() -> TeamTally.ZERO.plus(Team.BLUE, -1));
    }
}
