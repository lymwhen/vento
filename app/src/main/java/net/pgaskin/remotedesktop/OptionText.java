// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;

import net.pgaskin.remotedesktop.backend.BackendOption;

import java.util.ArrayList;
import java.util.List;

/**
 * Localizes the labels, summaries and choices of the backend options this app
 * knows by key. Backends describe their options in English because the catalog
 * is shared with native code; the Android UI resolves its own translations
 * here and leaves an add-on's unknown options as they came.
 */
final class OptionText {

    private OptionText() {
    }

    static List<BackendOption> localize(Context ctx, List<BackendOption> options) {
        final List<BackendOption> out = new ArrayList<>(options.size());
        for (BackendOption o : options) {
            out.add(localize(ctx, o));
        }
        return out;
    }

    static BackendOption localize(Context ctx, BackendOption o) {
        final int labelRes = labelRes(o.key());
        final int summaryRes = summaryRes(o.key());
        final String label = labelRes != 0 ? ctx.getString(labelRes) : o.label();
        final String summary = summaryRes != 0 ? ctx.getString(summaryRes) : o.summary();
        final List<BackendOption.Choice> choices = new ArrayList<>(o.choices().size());
        for (BackendOption.Choice c : o.choices()) {
            final int res = choiceRes(o.key(), c.value());
            choices.add(res == 0 ? c : new BackendOption.Choice(
                    c.value(), ctx.getString(res), c.summary(), c.requires()));
        }
        return new BackendOption(o.key(), label, summary, o.type(), List.copyOf(choices),
                o.defaultValue(), o.scope(), o.live(), o.gate());
    }

    private static int labelRes(String key) {
        return switch (key) {
            case "Nla" -> R.string.opt_nla;
            case "LegacyTls" -> R.string.opt_legacy_tls;
            case "DesktopSize" -> R.string.opt_desktop_size;
            case "ResolutionMode" -> R.string.opt_resolution_mode;
            case "ResolutionShort" -> R.string.opt_resolution_short;
            case "ResolutionShortCustom" -> R.string.opt_resolution_short_custom;
            case "ResolutionFixed" -> R.string.opt_resolution_fixed;
            case "ResolutionFixedLong" -> R.string.opt_resolution_fixed_long;
            case "ResolutionFixedShort" -> R.string.opt_resolution_fixed_short;
            case "Scale" -> R.string.opt_scale;
            case "Orientation" -> R.string.opt_orientation;
            case "Monitors" -> R.string.opt_monitors;
            case "Graphics" -> R.string.opt_graphics;
            case "Experience" -> R.string.opt_experience;
            case "Sound" -> R.string.opt_sound;
            case "Compression" -> R.string.opt_compression;
            case "ViewOnly" -> R.string.opt_view_only;
            default -> 0;
        };
    }

    private static int summaryRes(String key) {
        return switch (key) {
            case "Nla" -> R.string.opt_nla_summary;
            case "LegacyTls" -> R.string.opt_legacy_tls_summary;
            case "DesktopSize" -> R.string.opt_desktop_size_summary;
            case "ResolutionMode" -> R.string.opt_resolution_mode_summary;
            case "ResolutionShort" -> R.string.opt_resolution_short_summary;
            case "ResolutionShortCustom" -> R.string.opt_resolution_short_custom_summary;
            case "ResolutionFixed" -> R.string.opt_resolution_fixed_summary;
            case "ResolutionFixedLong" -> R.string.opt_resolution_fixed_long_summary;
            case "ResolutionFixedShort" -> R.string.opt_resolution_fixed_short_summary;
            case "Scale" -> R.string.opt_scale_summary;
            case "Orientation" -> R.string.opt_orientation_summary;
            case "Monitors" -> R.string.opt_monitors_summary;
            case "Graphics" -> R.string.opt_graphics_summary;
            case "Experience" -> R.string.opt_experience_summary;
            case "Sound" -> R.string.opt_sound_summary;
            case "Compression" -> R.string.opt_compression_summary;
            case "ViewOnly" -> R.string.opt_view_only_summary;
            default -> 0;
        };
    }

    private static int choiceRes(String key, String value) {
        return switch (key) {
            case "Nla" -> switch (value) {
                case "prefer" -> R.string.opt_nla_prefer;
                case "require" -> R.string.opt_nla_require;
                case "off" -> R.string.opt_nla_off;
                default -> 0;
            };
            case "DesktopSize" -> "auto".equals(value) ? R.string.opt_automatic : 0;
            case "ResolutionMode" -> switch (value) {
                case "auto" -> R.string.opt_automatic;
                case "proportional" -> R.string.opt_proportional;
                case "fixed" -> R.string.opt_fixed;
                default -> 0;
            };
            case "ResolutionShort" -> "custom".equals(value) ? R.string.opt_custom : 0;
            case "ResolutionFixed" -> "custom".equals(value) ? R.string.opt_custom : 0;
            case "Orientation" -> switch (value) {
                case "landscape" -> R.string.opt_landscape;
                case "portrait" -> R.string.opt_portrait;
                default -> 0;
            };
            case "Monitors" -> switch (value) {
                case "1" -> R.string.opt_monitors_one;
                case "2" -> R.string.opt_monitors_two;
                case "3" -> R.string.opt_monitors_three;
                default -> 0;
            };
            case "Graphics" -> switch (value) {
                case "gfx" -> R.string.opt_graphics_gfx;
                case "gfx-novideo" -> R.string.opt_graphics_gfx_novideo;
                case "rfx" -> R.string.opt_graphics_rfx;
                case "bitmap" -> R.string.opt_graphics_bitmap;
                default -> 0;
            };
            case "Experience" -> switch (value) {
                case "full" -> R.string.opt_experience_full;
                case "balanced" -> R.string.opt_experience_balanced;
                case "plain" -> R.string.opt_experience_plain;
                default -> 0;
            };
            case "Sound" -> switch (value) {
                case "off" -> R.string.opt_sound_off;
                case "local" -> R.string.opt_sound_local;
                case "remote" -> R.string.opt_sound_remote;
                default -> 0;
            };
            default -> 0;
        };
    }
}
