package io.github.kylepantall.budhop.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import io.github.kylepantall.budhop.core.SwitchPolicy.Decision;
import io.github.kylepantall.budhop.core.SwitchPolicy.IdleReason;
import io.github.kylepantall.budhop.core.SwitchPolicy.Input;
import io.github.kylepantall.budhop.core.SwitchPolicy.Kind;
import io.github.kylepantall.budhop.core.SwitchPolicy.Trigger;

public class SwitchPolicyTest {

    /** Buds chosen, switching on, nothing playing, no recent attempt. */
    private static Input quiet() {
        Input in = new Input();
        in.enabled = true;
        in.budsChosen = true;
        in.sinceLastAttemptMs = Long.MAX_VALUE / 2;
        return in;
    }

    private static Input playing() {
        Input in = quiet();
        in.mediaActive = true;
        in.mediaActiveForMs = SwitchPolicy.MEDIA_SUSTAIN_MS;
        return in;
    }

    private static void assertIdle(IdleReason reason, Input in) {
        Decision d = SwitchPolicy.decide(in);
        assertEquals(Kind.IDLE, d.kind);
        assertEquals(reason, d.reason);
    }

    @Test
    public void sustainedMediaTakesTheBuds() {
        Decision d = SwitchPolicy.decide(playing());
        assertEquals(Kind.CONNECT, d.kind);
        assertEquals(Trigger.MEDIA, d.trigger);
    }

    @Test
    public void mediaThatJustStartedWaitsOutTheRestOfTheSustain() {
        Input in = playing();
        in.mediaActiveForMs = 100;
        Decision d = SwitchPolicy.decide(in);
        assertEquals(Kind.WAIT, d.kind);
        assertEquals(SwitchPolicy.MEDIA_SUSTAIN_MS - 100, d.waitMs);
    }

    @Test
    public void nothingHappensWhenTheBudsAreAlreadyHere() {
        Input in = playing();
        in.mediaLinkUp = true;
        assertIdle(IdleReason.ALREADY_HERE, in);
    }

    @Test
    public void onlyOneAttemptPerStretchOfPlayback() {
        Input in = playing();
        in.mediaAttempted = true;
        assertIdle(IdleReason.ALREADY_TRIED, in);
    }

    @Test
    public void aCallTakesTheBudsWithoutWaiting() {
        Input in = quiet();
        in.callActive = true;
        Decision d = SwitchPolicy.decide(in);
        assertEquals(Kind.CONNECT, d.kind);
        assertEquals(Trigger.CALL, d.trigger);
    }

    @Test
    public void aCallWinsOverMediaThatHasNotSustainedYet() {
        Input in = playing();
        in.mediaActiveForMs = 0;
        in.callActive = true;
        Decision d = SwitchPolicy.decide(in);
        assertEquals(Kind.CONNECT, d.kind);
        assertEquals(Trigger.CALL, d.trigger);
    }

    @Test
    public void aCallWithTheBudsHereDoesNothing() {
        Input in = quiet();
        in.callActive = true;
        in.callLinkUp = true;
        assertIdle(IdleReason.ALREADY_HERE, in);
    }

    @Test
    public void anAttemptInFlightIsNotRepeated() {
        Input in = playing();
        in.sinceLastAttemptMs = SwitchPolicy.COOLDOWN_MS - 1;
        assertIdle(IdleReason.COOLING_DOWN, in);
    }

    @Test
    public void switchedOffDoesNothing() {
        Input in = playing();
        in.enabled = false;
        assertIdle(IdleReason.DISABLED, in);
    }

    @Test
    public void noBudsChosenDoesNothing() {
        Input in = playing();
        in.budsChosen = false;
        assertIdle(IdleReason.NO_BUDS_CHOSEN, in);
    }

    @Test
    public void silenceDoesNothing() {
        assertIdle(IdleReason.NOTHING_ACTIVE, quiet());
    }
}
