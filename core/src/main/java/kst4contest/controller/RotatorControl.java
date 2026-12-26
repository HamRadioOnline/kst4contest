package kst4contest.controller;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One PSTRotator as the operator drives it: start and stop, a heading command with its
 * delayed compatibility check, and the last reported position.
 * <p>Each radio owns its feedback and pending command. The scheduler is shared.</p>
 */
public final class RotatorControl {

    /** What the control needs from a rotator connection; PstRotatorClient in production. */
    public interface Link {
        void setTrackingMode(boolean on);
        void setAzimuth(double azimuth);
        /** Tells the rotor to stop turning. */
        void stopRotation();
        /** Closes the connection and its polling. */
        void stop();
    }

    private static final Logger LOGGER = Logger.getLogger(RotatorControl.class.getName());

    /**
     * How close the reported position must be to count as "reached". The target carries a
     * decimal, while many rotor controllers report whole degrees: with 0.5 a target of 145.7
     * and a report of 145 would count as missed and could trigger the retry.
     */
    public static final double REACHED_TOLERANCE_DEGREES = 1.0;

    // Polls resume at 1.5 s and 3.5 s. Allow replies time to arrive before deciding.
    static final long CHECK_MILLIS = 5000;
    private static final long BASELINE_MAX_AGE = TimeUnit.SECONDS.toNanos(3);
    private static final long REPORT_MAX_AGE = TimeUnit.SECONDS.toNanos(2);
    private static final long MIN_REPORT_SPAN = TimeUnit.MILLISECONDS.toNanos(1500);
    private static final double MOTION_DEGREES = 0.5;

    private final String threadName;
    private final Function<RotatorControl, Link> linkFactory;
    private final ScheduledExecutorService retryScheduler;
    private final Consumer<Double> reportedAzimuthSink;
    private final BooleanSupplier spidEnabled;
    private final LongSupplier nanoTime;

    private volatile Link link;
    private volatile double lastReportedAzimuth = Double.NaN;
    private long lastReportedAt;
    private CommandCheck pending;

    /** Only the current command can act. A cancelled scheduler task may already be running. */
    private static final class CommandCheck {
        final double target;
        final double initial;
        final long sentAt;
        final boolean spid;
        long firstReportElapsed = -1;
        ScheduledFuture<?> task;

        CommandCheck(double target, double initial, long sentAt, boolean spid) {
            this.target = target;
            this.initial = initial;
            this.sentAt = sentAt;
            this.spid = spid;
        }
    }

    /**
     * @param threadName names the rotator in logs and in the status bar
     * @param linkFactory opens the connection; receives this control as the event target
     * @param retryScheduler runs the delayed compatibility check
     * @param reportedAzimuthSink receives every valid, normalised reported azimuth on the
     *        receiver thread; the caller moves it to the UI thread
     */
    public RotatorControl(String threadName, Function<RotatorControl, Link> linkFactory,
                          ScheduledExecutorService retryScheduler, Consumer<Double> reportedAzimuthSink) {
        this(threadName, linkFactory, retryScheduler, () -> false, reportedAzimuthSink);
    }

    public RotatorControl(String threadName, Function<RotatorControl, Link> linkFactory,
                          ScheduledExecutorService retryScheduler, BooleanSupplier spidEnabled,
                          Consumer<Double> reportedAzimuthSink) {
        this(threadName, linkFactory, retryScheduler, spidEnabled, reportedAzimuthSink, System::nanoTime);
    }

    RotatorControl(String threadName, Function<RotatorControl, Link> linkFactory,
                   ScheduledExecutorService retryScheduler, BooleanSupplier spidEnabled,
                   Consumer<Double> reportedAzimuthSink, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.spidEnabled = spidEnabled;
        this.threadName = threadName;
        this.linkFactory = linkFactory;
        this.retryScheduler = retryScheduler;
        this.reportedAzimuthSink = reportedAzimuthSink;
    }

    /** Opens the connection unless one is open. */
    public synchronized void start() {
        if (link == null) {
            link = linkFactory.apply(this);
        }
    }

    public boolean isRunning() {
        return link != null;
    }

    /** Cancels a pending check, closes the connection and forgets the position. */
    public synchronized void stop() {
        cancelCheck();
        Link active = link;
        link = null;
        lastReportedAzimuth = Double.NaN;
        if (active != null) {
            active.stop();
        }
    }

    public double lastReportedAzimuth() {
        return lastReportedAzimuth;
    }

    /** A filter must not hide stations on the basis of a stale or disconnected antenna. */
    synchronized Double filterHeading() {
        // Allow three normal two-second poll intervals to cover delayed or lost UDP replies.
        if (link == null || !Double.isFinite(lastReportedAzimuth)
                || nanoTime.getAsLong() - lastReportedAt >= TimeUnit.SECONDS.toNanos(6)) {
            return null;
        }
        return lastReportedAzimuth;
    }

    /** Tells the rotor to stop turning; used when the session ends. */
    public synchronized void stopRotation() {
        cancelCheck();
        Link active = link;
        if (active != null) {
            active.stopRotation();
        }
    }

    private void cancelCheck() {
        if (pending != null) {
            pending.task.cancel(false);
            pending = null;
        }
    }

    /** Send a single target. The optional legacy retry requires evidence of a stationary rotor. */
    public synchronized void rotateTo(double azimuth) {
        if (!Double.isFinite(azimuth)) {
            LOGGER.log(Level.WARNING, "Ignoring invalid {0} azimuth: {1}", new Object[] { threadName, azimuth });
            return;
        }
        Link active = link;
        if (active == null) {
            LOGGER.log(Level.WARNING, "Cannot rotate antenna to {0} degrees: {1} integration is not active.",
                    new Object[] { azimuth, threadName });
            return;
        }

        cancelCheck();
        double target = normalizeAzimuth(azimuth);
        active.setTrackingMode(false);
        long now = nanoTime.getAsLong();
        active.setAzimuth(target);
        double initial = now - lastReportedAt <= BASELINE_MAX_AGE ? lastReportedAzimuth : Double.NaN;
        CommandCheck check = new CommandCheck(target, initial, now, spidEnabled.getAsBoolean());
        LOGGER.log(Level.INFO, "{0} target={1}, recent position={2}, legacy SPID={3}",
                new Object[] { threadName, target, initial, check.spid });
        pending = check;
        check.task = retryScheduler.schedule(() -> checkPosition(check), CHECK_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** Keep forwarding reports during the polling guard, even when they cancel the retry. */
    public void onAzimuthUpdate(double azimuth) {
        if (!Double.isFinite(azimuth)) {
            LOGGER.log(Level.WARNING, "Ignoring invalid {0} azimuth: {1}", new Object[] { threadName, azimuth });
            return;
        }
        double normalized = normalizeAzimuth(azimuth);
        synchronized (this) {
            lastReportedAt = nanoTime.getAsLong();
            lastReportedAzimuth = normalized;
            if (pending != null) {
                observePosition(pending, normalized);
            }
        }
        reportedAzimuthSink.accept(normalized);
    }

    private void observePosition(CommandCheck check, double position) {
        long elapsed = lastReportedAt - check.sentAt;
        boolean reached = angularDistance(position, check.target) < REACHED_TOLERANCE_DEGREES;
        boolean moved = Double.isFinite(check.initial)
                && angularDistance(position, check.initial) >= MOTION_DEGREES;
        LOGGER.log(Level.FINE, "{0} position={1}, target={2}, elapsedMs={3}, moved={4}, reached={5}",
                new Object[] { threadName, position, check.target, TimeUnit.NANOSECONDS.toMillis(elapsed),
                        moved, reached });
        // Movement in either direction vetoes the retry, even if the rotor later returns.
        if (reached || moved) {
            cancelCheck();
        } else if (check.firstReportElapsed < 0 && elapsed >= PstRotatorClient.POLL_GUARD_NANOS) {
            check.firstReportElapsed = elapsed;
        }
    }

    private synchronized void checkPosition(CommandCheck check) {
        if (pending != check || link == null) {
            return;
        }
        pending = null;
        long now = nanoTime.getAsLong();
        long age = now - lastReportedAt;
        if (check.firstReportElapsed < 0 || age > REPORT_MAX_AGE) {
            LOGGER.log(Level.WARNING, "{0} no recent position after target {1}, no retry",
                    new Object[] { threadName, check.target });
            return;
        }
        if (!check.spid || !spidEnabled.getAsBoolean()) {
            LOGGER.log(Level.FINE, "{0} SPID retry disabled for target {1}", new Object[] { threadName, check.target });
            return;
        }
        long span = lastReportedAt - check.sentAt - check.firstReportElapsed;
        if (!Double.isFinite(check.initial) || span < MIN_REPORT_SPAN
                || now - check.sentAt > TimeUnit.SECONDS.toNanos(6)) {
            LOGGER.log(Level.FINE, "{0} insufficient or expired standstill evidence for {1}, no retry",
                    new Object[] { threadName, check.target });
            return;
        }
        LOGGER.log(Level.WARNING, "{0} stationary at {1}, sample ageMs={2}, legacy SPID retry for {3}",
                new Object[] { threadName, lastReportedAzimuth, TimeUnit.NANOSECONDS.toMillis(age), check.target });
        // A genuine north target already sends zero. Do not send that packet twice.
        if (!"0.0".equals(PstRotatorClient.formatAzimuth(check.target))) {
            link.setAzimuth(0.0);
        }
        link.setAzimuth(check.target);
    }

    static double angularDistance(double first, double second) {
        double difference = Math.abs(normalizeAzimuth(first) - normalizeAzimuth(second));
        return Math.min(difference, 360.0 - difference);
    }

    static double normalizeAzimuth(double azimuth) {
        double normalized = azimuth % 360.0;
        return normalized < 0.0 ? normalized + 360.0 : normalized;
    }
}
