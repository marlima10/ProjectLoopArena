package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.engine.match.LaunchOutcome;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.ShotOutcome;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.LaunchCommand;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.application.StarterDraw;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(EngineConfiguration.class)
class EngineConfigurationTest {

    @Autowired
    private MatchEngine engine;
    @Autowired
    private PhysicsConfig physics;
    @Autowired
    private MatchRules rules;
    @Autowired
    private StarterDraw starterDraw;

    @Test
    void usesTheApprovedVersions() {
        assertThat(physics.version()).isEqualTo("java-1");
        assertThat(rules.version()).isEqualTo("digital-0.3");
    }

    /** With a fair draw, 200 equal results in a row are practically impossible. */
    @Test
    void theDrawMayChooseEitherTeam() {
        assertThat(Stream.generate(starterDraw::draw).limit(200)).contains(Team.RED, Team.BLUE);
    }

    @Test
    void playsAShotWithTheConfiguredEngine() {
        LaunchCommand command = new LaunchCommand(new UUID(0, 1), Team.RED, 125, 635, 0, 68, 0);
        LaunchOutcome outcome = engine.launch(engine.start(Team.RED), command);
        assertThat(outcome).isInstanceOf(LaunchOutcome.Accepted.class);
        MatchState simulating = ((LaunchOutcome.Accepted) outcome).state();
        ShotSimulation simulation = engine.simulate(simulating);
        simulation.runToEnd();

        ShotOutcome result = engine.settle(simulating, simulation);

        assertThat(result.state().round().score()).isEqualTo(new TeamTally(5, 0));
    }
}
