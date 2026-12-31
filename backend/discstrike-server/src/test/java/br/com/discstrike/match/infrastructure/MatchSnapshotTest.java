package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Team;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchSnapshotTest {

    @Test
    void discsArePublishedInMillimetresAndDegrees() {
        DiscState disc = new DiscState(new UUID(0, 1), Team.BLUE, 184, 63.5, 10, -2, Math.PI / 2, -Math.PI);

        MatchSnapshot.Disc published = MatchSnapshot.Disc.of(disc);

        assertThat(published).usingRecursiveComparison().withComparatorForType(
                (a, b) -> Math.abs(a - b) < 1e-9 ? 0 : Double.compare(a, b), Double.class)
                .isEqualTo(new MatchSnapshot.Disc(disc.id(), Team.BLUE, 1840, 635, 100, -20, 90, -180));
    }
}
