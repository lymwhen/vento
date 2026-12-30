// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * Flick momentum, ported from RealVNC Viewer's.
 *
 * <p>Samples the raw (un-accelerated) per-event deltas. On touch-up, if the
 * finger was still moving, a glide is scheduled 50 ms later; any further move
 * cancels it, so momentum only ever starts if the finger has left the
 * screen. The glide direction and magnitude come from the <em>two oldest</em>
 * of the last three samples over the time span of all three. That lags more
 * than using the newest samples, and combined with the 50 ms delay it means
 * deliberately slowing down at the end of a flick kills the momentum. That is
 * probably why it feels good, so it is preserved.
 *
 * <p>vento: the glide speed is capped at a comfortable maximum, and a
 * stronger flick makes the glide last longer rather than move faster. The
 * decay is derived from the requested duration so the pointer stops after
 * {@link Config#inertiaMinDurationMs}..{@link Config#inertiaMaxDurationMs}.
 */
public final class PointerInertia {

    private static final int IDLE = 0, SAMPLING = 1, GLIDING = 2;

    private final Config cfg;
    private final MouseSink sink;
    private final Scheduler handler;

    private final float[] dx = new float[3];
    private final float[] dy = new float[3];
    private final long[] time = new long[3];
    private int size;

    private int state = IDLE;
    private double speed;
    private double decay;
    private float dirX, dirY;

    private final Runnable startTask = this::startGlide;
    private final Runnable tickTask = this::tick;

    public PointerInertia(Config cfg, MouseSink sink, Scheduler scheduler) {
        this.cfg = cfg;
        this.sink = sink;
        this.handler = scheduler;
    }

    public boolean isGliding() {
        return state == GLIDING;
    }

    public double speed() {
        return state == GLIDING ? speed : 0.0;
    }

    /** Feed a raw move delta. */
    public void sample(float ax, float ay, long t) {
        handler.removeCallbacks(startTask);
        if (state != SAMPLING) {
            handler.removeCallbacks(tickTask);
            state = SAMPLING;
            if (cfg.inertiaResetOnDown) {
                size = 0;
            }
            // The original's recursive re-entry pushes a (0, 0, 0) sentinel
            // here, which matters only for a gesture of one or two move events:
            // with three the sentinel has already fallen out of the window. Not
            // reproduced, because its *timestamp* is absolute: on a phone,
            // where a clock reads in the millions, the span it makes is
            // enormous and the speed is nil, so the original does not glide
            // either; under a test clock that starts at zero the same sentinel
            // makes the span one frame and the glide full speed. Leaving it out
            // makes the two agree on the original's behaviour: fewer than three
            // samples do not glide.
        }
        push(ax, ay, t);
    }

    /** Called on touch-up when the finger was still moving. */
    public void flick() {
        if (!cfg.inertiaEnabled) {
            return;
        }
        handler.removeCallbacks(startTask);
        handler.postDelayed(startTask, cfg.inertiaStartDelayMs);
    }

    /** Stop everything (new touch down, or the consumer took over). */
    public void cancel() {
        handler.removeCallbacks(startTask);
        handler.removeCallbacks(tickTask);
        state = IDLE;
        speed = 0;
    }

    private void startGlide() {
        if (size != 3) {
            return;
        }
        state = GLIDING;

        final float vx = dx[0] + dx[1];
        final float vy = dy[0] + dy[1];
        final double mag = Math.sqrt(vx * vx + vy * vy);
        if (mag != 0.0) {
            dirX = (float) (vx / mag);
            dirY = (float) (vy / mag);
        }
        if (time[0] == time[2]) {
            speed = 0;
        } else {
            final double wanted = mag * cfg.inertiaSpeedScale / (time[2] - time[0]);
            final double max = Math.max(cfg.inertiaSpeedMax, cfg.inertiaStopSpeed + 1e-6);
            speed = Math.min(wanted, max);
            if (speed > cfg.inertiaStopSpeed) {
                final double strength = Math.min(wanted / max, 2.0);
                final double duration = cfg.inertiaMinDurationMs
                        + (cfg.inertiaMaxDurationMs - cfg.inertiaMinDurationMs) * (strength / 2.0);
                final long ticks = Math.max(1, Math.round(duration / cfg.inertiaTickMs));
                decay = Math.pow(cfg.inertiaStopSpeed / speed, 1.0 / ticks);
            }
        }

        if (speed > cfg.inertiaStopSpeed) {
            handler.postDelayed(tickTask, cfg.inertiaTickMs);
        } else {
            speed = 0;
            state = IDLE;
        }
    }

    private void tick() {
        // vento: the glide is pointer motion, so the touchpad's speed applies to it
        // as much as to the finger, and Config#padMomentum is the answer to a user
        // who wants one without the other — the lift-off overshoot the original is
        // known for, on its own scale.
        final float gain = cfg.padSpeed * cfg.padMomentum;
        sink.mouseMove((float) (dirX * speed * gain), (float) (dirY * speed * gain));
        speed *= decay;
        if (speed > cfg.inertiaStopSpeed) {
            handler.postDelayed(tickTask, cfg.inertiaTickMs);
        } else {
            speed = 0;
            state = IDLE;
        }
    }

    private void push(float ax, float ay, long t) {
        if (size == 3) {
            System.arraycopy(dx, 1, dx, 0, 2);
            System.arraycopy(dy, 1, dy, 0, 2);
            System.arraycopy(time, 1, time, 0, 2);
            size = 2;
        }
        dx[size] = ax;
        dy[size] = ay;
        time[size] = t;
        size++;
    }
}
