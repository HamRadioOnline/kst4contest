package kst4contest.controller;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Advance the monotonic clock and the scheduled check separately, without sleeping. */
class RotatorControlTest {

    private final List<String> commands = new ArrayList<>();
    private final List<Double> reported = new ArrayList<>();
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private Runnable pendingRetry;
    private long millis;
    private boolean legacy;

    private RotatorControl control() {
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(call -> {
            pendingRetry = call.getArgument(0);
            return mock(ScheduledFuture.class);
        });
        RotatorControl control = new RotatorControl(
                "PSTRotator",
                ignored -> new RotatorControl.Link() {
                    @Override public void setTrackingMode(boolean on) { commands.add("tracking " + on); }
                    @Override public void setAzimuth(double azimuth) { commands.add("az " + azimuth); }
                    @Override public void stopRotation() { commands.add("halt"); }
                    @Override public void stop() { commands.add("stop"); }
                },
                scheduler, () -> legacy, reported::add, () -> TimeUnit.MILLISECONDS.toNanos(millis));
        control.start();
        return control;
    }

    @Test
    void filterRequiresLiveReportsAndForgetsTheHeadingAfterDisconnect() {
        RotatorControl control = control();
        assertNull(control.filterHeading());
        report(control, 100, 360);
        millis = 6099;
        assertEquals(0.0, control.filterHeading());
        millis = 6100;
        assertNull(control.filterHeading());
        assertEquals(0.0, control.lastReportedAzimuth());
        report(control, 6200, 257.5);
        assertEquals(257.5, control.filterHeading());
        control.stop();
        assertNull(control.filterHeading());
        control.start();
        assertNull(control.filterHeading());
        assertEquals(List.of("stop"), commands);
    }

    private void report(RotatorControl control, long at, double azimuth) {
        millis = at;
        control.onAzimuthUpdate(azimuth);
    }

    private RotatorControl turn(boolean spid, double initial, double target) {
        legacy = spid;
        RotatorControl control = control();
        control.onAzimuthUpdate(initial);
        control.rotateTo(target);
        return control;
    }

    private void check() {
        millis = 5000;
        pendingRetry.run();
    }

    private void unchanged(RotatorControl control, double heading) {
        report(control, 1500, heading);
        report(control, 3500, heading);
    }

    @Test
    void standardModeSendsOnlyTheNormalisedTargetEvenIfTheRotorStaysStill() {
        RotatorControl control = turn(false, 145, -10);
        unchanged(control, 145);
        check();
        assertEquals(List.of("tracking false", "az 350.0"), commands);
        verify(scheduler).schedule(any(Runnable.class), eq(5000L), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    void twoFreshReportsConfirmStandstillForOneLegacyRetryOnly() {
        RotatorControl control = turn(true, 145, 331);
        unchanged(control, 145);
        check();
        pendingRetry.run();
        assertEquals(List.of("tracking false", "az 331.0", "az 0.0", "az 331.0"), commands);
    }

    @Test
    void aTargetRoundingToNorthGetsOneRetryDatagram() {
        RotatorControl control = turn(true, 145, 359.99);
        unchanged(control, 145);
        check();
        assertEquals(List.of("tracking false", "az 359.99", "az 359.99"), commands);
    }

    @Test
    void reportsWithinTargetToleranceSuppressTheZeroSequence() {
        RotatorControl control = turn(true, 145, 145.7);
        unchanged(control, 145);
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void earlyMovementAcrossNorthVetoesRetryEvenIfPositionReturns() {
        RotatorControl control = turn(true, 359, 20);
        report(control, 400, 1);
        unchanged(control, 359);
        check();
        assertEquals(List.of(359.0, 1.0, 359.0, 359.0), reported);
        assertEquals(2, commands.size());
    }

    @Test
    void movementAwayFromTargetAlsoVetoesRetry() {
        RotatorControl control = turn(true, 145, 175);
        report(control, 1500, 145);
        report(control, 3500, 142);
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void noFeedbackCannotProveStandstill() {
        turn(true, 145, 175);
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void positionFromBeforeTheGuardAndOneFreshReportAreInsufficient() {
        RotatorControl control = turn(true, 145, 175);
        report(control, 200, 145);
        report(control, 2100, Double.NaN);
        report(control, 3500, 145);
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void duplicatePacketsInOneBurstCannotProveStandstill() {
        RotatorControl control = turn(true, 145, 175);
        report(control, 3450, 145);
        report(control, 3500, 145);
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void anOldBaselineCannotProveStandstill() {
        legacy = true;
        RotatorControl control = control();
        report(control, 0, 145);
        millis = 4000;
        control.rotateTo(175);
        report(control, 5500, 145);
        report(control, 7500, 145);
        millis = 9000;
        pendingRetry.run();
        assertEquals(2, commands.size());
    }

    @Test
    void aLateSchedulerCallbackCannotDriveTheRotor() {
        RotatorControl control = turn(true, 145, 175);
        unchanged(control, 145);
        report(control, 6900, 145);
        millis = 7000;
        pendingRetry.run();
        assertEquals(2, commands.size());
    }

    @Test
    void newTargetSupersedesAnAlreadyDequeuedTask() {
        RotatorControl control = turn(true, 145, 175);
        unchanged(control, 145);
        Runnable first = pendingRetry;
        control.rotateTo(115);
        millis = 5000;
        first.run();
        assertEquals(List.of("tracking false", "az 175.0", "tracking false", "az 115.0"), commands);
        report(control, 5100, 145);
        report(control, 7100, 145);
        millis = 8500;
        pendingRetry.run();
        assertEquals(List.of("az 0.0", "az 115.0"), commands.subList(4, commands.size()));
    }

    @Test
    void stopRotationCancelsTheCheckEvenWithAnOpenConnection() {
        RotatorControl control = turn(true, 145, 175);
        unchanged(control, 145);
        control.stopRotation();
        check();
        assertEquals(List.of("tracking false", "az 175.0", "halt"), commands);
    }

    @Test
    void reconnectDoesNotInheritThePreviousCheck() {
        RotatorControl control = turn(true, 145, 175);
        unchanged(control, 145);
        control.stop();
        control.start();
        check();
        assertEquals(List.of("tracking false", "az 175.0", "stop"), commands);
    }

    @Test
    void disablingLegacyModeCancelsItsEffectImmediately() {
        RotatorControl control = turn(true, 145, 175);
        unchanged(control, 145);
        legacy = false;
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void enablingLegacyModeIsNotRetroactive() {
        RotatorControl control = turn(false, 145, 175);
        unchanged(control, 145);
        legacy = true;
        check();
        assertEquals(2, commands.size());
    }

    @Test
    void twoRadiosWithTheSameSchedulerKeepIndependentDecisions() {
        RotatorControl first = turn(true, 145, 331);
        Runnable firstCheck = pendingRetry;
        RotatorControl.Link mockLink = mock(RotatorControl.Link.class);
        RotatorControl second = new RotatorControl("second", ignored -> mockLink,
                scheduler, () -> false, ignored -> {}, () -> TimeUnit.MILLISECONDS.toNanos(millis));
        second.start();
        second.onAzimuthUpdate(90);
        second.rotateTo(60);
        report(first, 1500, 145);
        report(second, 1500, 90);
        report(first, 3500, 145);
        report(second, 3500, 90);
        check();
        firstCheck.run();
        verify(mockLink, times(1)).setAzimuth(60);
        verify(mockLink, never()).setAzimuth(0);
        assertEquals(List.of("tracking false", "az 331.0", "az 0.0", "az 331.0"), commands);
    }

    @Test
    void reportsAreNormalisedAndPassedOnAndInvalidOnesIgnored() {
        RotatorControl control = control();

        control.onAzimuthUpdate(370.0);
        control.onAzimuthUpdate(Double.NaN);

        assertEquals(List.of(10.0), reported);
        assertEquals(10.0, control.lastReportedAzimuth());
    }

    @Test
    void stopClosesTheLinkForgetsThePositionAndIgnoresLaterCommands() {
        RotatorControl control = control();
        control.onAzimuthUpdate(100.0);

        control.stop();
        control.rotateTo(50.0);

        assertEquals(List.of("stop"), commands);
        assertFalse(control.isRunning());
        assertTrue(Double.isNaN(control.lastReportedAzimuth()));
    }
}
