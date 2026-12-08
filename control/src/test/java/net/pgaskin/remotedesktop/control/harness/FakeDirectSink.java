// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.harness;

import net.pgaskin.remotedesktop.control.input.Button;
import net.pgaskin.remotedesktop.control.input.DirectSink;
import net.pgaskin.remotedesktop.control.input.RegionSink;
import net.pgaskin.remotedesktop.control.input.TapRegions;
import net.pgaskin.remotedesktop.control.input.ZoomSink;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The direct touch mode's whole world, on a virtual clock: a pointer that records
 * instead of travelling, a zoom that records instead of scaling, and the two
 * questions about the screen answered by whatever a test says.
 *
 * <p>One log, not one per interface, because what a direct gesture has to prove is
 * the <em>order</em> across them: an aim before the press that depends on it, a
 * release before the pinch that follows it. Format is the {@link Harness}'s, so a
 * golden of a touch stream reads the same whichever mode made it.
 */
public final class FakeDirectSink implements DirectSink, ZoomSink, RegionSink {

    /** place x,y / down LEFT / up LEFT / pan dx,dy / region x,y / zoom... */
    public final List<String> log = new ArrayList<>();

    /** What {@link #regionAt} answers. Off by default: a bare desktop. */
    public boolean claimsRegions;
    /** What {@link #canPan} answers: whether the desktop is bigger than the window. */
    public boolean pannable;
    /** How many times a claimed tap came back due, and where. */
    public int regionTaps;
    public float lastRegionX, lastRegionY;

    /** The bands the host has, and the window they are fractions of. */
    public final TapRegions bands = TapRegions.standard();
    public int viewW = 2400, viewH = 1080;

    private static String fmt(String f, Object... args) {
        return String.format(Locale.ROOT, f, args);
    }

    // ---- DirectSink --------------------------------------------------------

    @Override
    public void placeAt(float screenX, float screenY) {
        log.add(fmt("place %.1f,%.1f", screenX, screenY));
    }

    @Override
    public void mouseMove(float dx, float dy) {
        // Nothing in this mode is supposed to ask; a line here is a test finding.
        log.add(fmt("move %.2f,%.2f", dx, dy));
    }

    @Override
    public void mouseDown(int mask) {
        log.add("down " + Button.maskName(mask));
    }

    @Override
    public void mouseUp(int mask) {
        log.add("up " + Button.maskName(mask));
    }

    @Override
    public void panBy(float screenDx, float screenDy) {
        if (screenDx == 0.0f && screenDy == 0.0f) {
            return; // the midpoint's first frame, which moves nothing
        }
        log.add(fmt("pan %.2f,%.2f", screenDx, screenDy));
    }

    @Override
    public boolean canPan() {
        return pannable;
    }

    @Override
    public boolean regionAt(float screenX, float screenY) {
        // The host's own rule, in the host's own words: a band that is there, and on.
        // Which is what SessionView answers with its region hints and its view-only
        // check, and what the touchpad asks by way of RegionSink instead.
        return claimsRegions && bandAt(screenX, screenY) != null;
    }

    private TapRegions.Region bandAt(float x, float y) {
        return bands.hit(x, y, viewW, viewH);
    }

    @Override
    public void regionTapped(float screenX, float screenY) {
        regionTaps++;
        lastRegionX = screenX;
        lastRegionY = screenY;
        log.add(fmt("region %.1f,%.1f", screenX, screenY));
    }

    // ---- RegionSink (the touchpad's route to the same bands) ---------------

    @Override
    public boolean regionTapped(TapRegions.Region region, float x, float y) {
        regionTaps++;
        lastRegionX = x;
        lastRegionY = y;
        log.add("band " + region.name() + " " + String.format(Locale.ROOT, "%.1f,%.1f", x, y));
        return claimsRegions;
    }

    // ---- ZoomSink ----------------------------------------------------------

    @Override
    public void zoomBegan() {
        log.add("zoomBegan");
    }

    @Override
    public void zoomChanged(float factor) {
        log.add(fmt("zoomChanged %.4f", factor));
    }

    @Override
    public void zoomPanned(float screenDx, float screenDy) {
        log.add(fmt("zoomPanned %.2f,%.2f", screenDx, screenDy));
    }

    @Override
    public void zoomEnded() {
        log.add("zoomEnded");
    }

    @Override
    public void scaleCentre(float screenX, float screenY) {
        log.add(fmt("scaleCentre %.1f,%.1f", screenX, screenY));
    }

    // ---- assertions --------------------------------------------------------

    /** The lines, joined the way {@link Harness} joins its goldens. */
    public String joined() {
        return String.join("\n", log) + "\n";
    }

    public int count(String prefix) {
        int n = 0;
        for (String l : log) {
            if (l.startsWith(prefix)) {
                n++;
            }
        }
        return n;
    }

    /** Everything but the aims, which are noise in a statement about buttons. */
    public List<String> withoutPlaces() {
        final List<String> out = new ArrayList<>();
        for (String l : log) {
            if (!l.startsWith("place ")) {
                out.add(l);
            }
        }
        return out;
    }
}