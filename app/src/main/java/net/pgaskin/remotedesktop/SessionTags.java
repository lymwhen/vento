// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;

import net.pgaskin.remotedesktop.backend.BackendOption;
import net.pgaskin.remotedesktop.backend.Backends;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a home card says about a saved connection beyond its name and address:
 * the tags that describe how the session opens, and the sound badge.
 *
 * <p>The tags are a pure summary of the effective options (the backend's
 * global defaults plus this connection's overrides), not a second settings
 * model. Orientation and the combined resolution/scale tag are always shown;
 * the rest appear only when they differ from their defaults or affect the
 * session's behavior. View-only is never folded. Protocol appears only when
 * more than one backend is installed. Touch mode is deliberately absent:
 * Remote Touch and Touchpad can be switched during a session and do not belong
 * on the card.
 */
final class SessionTags {

    private SessionTags() {
    }

    enum Style {
        /** Accent-filled core tag: orientation and resolution/scale. */
        ACCENT,
        /** Filled view-only warning tag. */
        VIEW_ONLY,
        /** Filled protocol tag, only with multiple backends. */
        PROTOCOL,
        /** Quiet outlined configuration tag. */
        NEUTRAL
    }

    record Tag(String label, Style style, boolean collapsible) {
    }

    record Summary(List<Tag> tags, String sound) {
    }

    record Folded(List<Tag> shown, int more, boolean collapse) {
    }

    static Summary forConnection(Context ctx, Connection conn) {
        final Map<String, String> values = new LinkedHashMap<>();
        if (conn.backendId() != null && !conn.backendId().isEmpty()) {
            values.putAll(Options.inherited(ctx, conn.backendId()));
        }
        for (Map.Entry<String, String> e : conn.options().entrySet()) {
            if (e.getValue() != null && !e.getValue().isEmpty()) {
                values.put(e.getKey(), e.getValue());
            }
        }
        final Map<String, BackendOption> options = new LinkedHashMap<>();
        if (conn.backendId() != null && !conn.backendId().isEmpty()) {
            for (BackendOption o : OptionText.localize(ctx, Backends.options(conn.backendId()))) {
                options.put(o.key(), o);
            }
        }

        final List<Tag> tags = new ArrayList<>();
        if (Backends.ids().size() > 1) {
            final String shortName = Backends.shortName(conn.backendId());
            if (shortName != null && !shortName.isEmpty()) {
                tags.add(new Tag(shortName, Style.PROTOCOL, false));
            }
        }

        if (Boolean.parseBoolean(values.get("ViewOnly"))) {
            tags.add(new Tag(ctx.getString(R.string.opt_view_only), Style.VIEW_ONLY, false));
        }

        final String orientation = values.getOrDefault("Orientation", "landscape");
        tags.add(new Tag(ctx.getString("portrait".equals(orientation)
                ? R.string.orientation_portrait : R.string.orientation_landscape),
                Style.ACCENT, false));

        tags.add(new Tag(resolutionLabel(ctx, values), Style.ACCENT, false));

        if (Boolean.parseBoolean(values.getOrDefault(AppOptions.FOLLOW_WINDOW, "false"))) {
            tags.add(new Tag(ctx.getString(R.string.tag_follow_window), Style.NEUTRAL, true));
        }

        final int monitors = parseInt(values.getOrDefault("Monitors", "1"), 1);
        if (monitors > 1) {
            final String label = switch (monitors) {
                case 2 -> ctx.getString(R.string.tag_monitors_two);
                case 3 -> ctx.getString(R.string.tag_monitors_three);
                default -> ctx.getString(R.string.tag_monitors_many, monitors);
            };
            tags.add(new Tag(label, Style.NEUTRAL, true));
        }

        final String nla = values.getOrDefault("Nla", "prefer");
        if ("require".equals(nla)) {
            tags.add(new Tag(ctx.getString(R.string.tag_nla_required), Style.NEUTRAL, true));
        } else if ("off".equals(nla)) {
            tags.add(new Tag(ctx.getString(R.string.tag_nla_off), Style.NEUTRAL, true));
        }

        if (Boolean.parseBoolean(values.getOrDefault("LegacyTls", "false"))) {
            tags.add(new Tag(ctx.getString(R.string.opt_legacy_tls), Style.NEUTRAL, true));
        }

        final String graphics = values.getOrDefault("Graphics", "gfx");
        if (!graphics.isEmpty() && !"gfx".equals(graphics)) {
            final BackendOption o = options.get("Graphics");
            tags.add(new Tag(o != null ? o.labelFor(graphics) : graphics,
                    Style.NEUTRAL, true));
        }

        final String effects = values.getOrDefault("Experience", "balanced");
        if ("full".equals(effects)) {
            tags.add(new Tag(ctx.getString(R.string.tag_effects_full), Style.NEUTRAL, true));
        } else if ("plain".equals(effects)) {
            tags.add(new Tag(ctx.getString(R.string.tag_effects_plain), Style.NEUTRAL, true));
        }

        String sound = values.getOrDefault("Sound", "off");
        if (!"local".equals(sound) && !"remote".equals(sound)) {
            sound = "off";
        }
        return new Summary(List.copyOf(tags), sound);
    }

    /**
     * The tag's visible slice: core tags are never folded, and the curated
     * card shows at most three tags plus {@code +N} unless everything fits in
     * four. {@code collapse} adds the trailing minus chip after expanding.
     */
    static Folded fold(List<Tag> tags, boolean expanded) {
        if (tags.size() <= 4) {
            return new Folded(tags, 0, false);
        }
        if (expanded) {
            return new Folded(tags, 0, true);
        }
        int fixed = 0;
        for (Tag t : tags) {
            if (!t.collapsible()) {
                fixed++;
            }
        }
        final int target = Math.max(3, fixed);
        final int room = Math.max(0, target - fixed);
        final List<Tag> shown = new ArrayList<>();
        int flexible = 0;
        for (Tag t : tags) {
            if (!t.collapsible()) {
                shown.add(t);
            } else if (flexible < room) {
                shown.add(t);
                flexible++;
            }
        }
        return new Folded(List.copyOf(shown), tags.size() - shown.size(), false);
    }

    private static String resolutionLabel(Context ctx, Map<String, String> values) {
        final String mode = values.getOrDefault("ResolutionMode", "auto");
        final String label;
        final boolean scaleApplies;
        if ("proportional".equals(mode)) {
            String shortSide = values.getOrDefault("ResolutionShort", "768");
            if ("custom".equals(shortSide)) {
                shortSide = nonEmpty(values.get("ResolutionShortCustom"), "768");
            }
            label = ctx.getString(R.string.tag_resolution_proportional, shortSide);
            scaleApplies = true;
        } else if ("fixed".equals(mode)) {
            final String fixed = values.getOrDefault("ResolutionFixed", "1920x1080");
            final String longSide;
            final String shortSide;
            if ("custom".equals(fixed)) {
                longSide = nonEmpty(values.get("ResolutionFixedLong"), "1920");
                shortSide = nonEmpty(values.get("ResolutionFixedShort"), "1080");
            } else {
                final int x = fixed.indexOf('x');
                if (x > 0 && x < fixed.length() - 1) {
                    longSide = fixed.substring(0, x);
                    shortSide = fixed.substring(x + 1);
                } else {
                    longSide = "1920";
                    shortSide = "1080";
                }
            }
            label = ctx.getString(R.string.tag_resolution_fixed, longSide, shortSide);
            scaleApplies = true;
        } else {
            label = ctx.getString(R.string.tag_resolution_auto);
            scaleApplies = false;
        }
        if (scaleApplies) {
            final String scale = values.getOrDefault("Scale", "100");
            if (!scale.isEmpty() && !"100".equals(scale) && scale.matches("\\d+")) {
                return label + " " + scale + "%";
            }
        }
        return label;
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
