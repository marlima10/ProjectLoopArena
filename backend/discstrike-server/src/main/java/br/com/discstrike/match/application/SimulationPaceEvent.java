package br.com.discstrike.match.application;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Timespan;

/**
 * How far the live simulation is behind the clock, at each instant it should reach. It only exists in a Java Flight
 * Recorder recording, and costs almost nothing without one. It does not tell when a frame arrives at a player.
 */
@Name(SimulationPaceEvent.NAME)
@Label("Simulation Pace")
@Category("Loop Arena")
@StackTrace(false)
class SimulationPaceEvent extends Event {

    static final String NAME = "br.com.discstrike.SimulationPace";

    @Label("Tick")
    int tick;

    @Label("Delay")
    @Description("Time between the instant planned for the tick and the one it was reached")
    @Timespan(Timespan.NANOSECONDS)
    long delay;

    @Label("Skipped")
    @Description("The frame was not shown because the turn of the next one had come")
    boolean skipped;

    static void record(int tick, long delay, boolean skipped) {
        SimulationPaceEvent event = new SimulationPaceEvent();
        if (event.shouldCommit()) {
            event.tick = tick;
            event.delay = delay;
            event.skipped = skipped;
            event.commit();
        }
    }
}
