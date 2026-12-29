// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

//! Options the two RDP backends read the same way: the desktop size to ask
//! for and the number of monitors. RDP has no "keep the current size": the
//! size is in the client's connection data, so some size has to be sent.

use crate::options::Options;

/// US English, fixed: the scancode tables both clients send are a US
/// layout, so the server has to be told to use the same layout.
pub const KEYBOARD_LAYOUT: u32 = 0x0409;

/// The logical short side the automatic mode aims for.
pub const LOGICAL_SHORT: u32 = 768;

/// The smallest desktop automatic mode asks for, as long × short.
pub const MIN_LONG: u32 = 800;
pub const MIN_SHORT: u32 = 600;

/// The client's resource budget, matching the custom resolution limits.
pub const MAX_AXIS: u32 = 4096;
pub const MAX_PIXELS: u64 = 8_294_400;

/// The Windows display scale values this client asks for, as percentages.
pub const WINDOWS_SCALES: &[u32] = &[100, 125, 150, 175, 200, 225, 250, 300];

/// The desktop size to ask for, plus the Windows scale percentage to send.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ResolvedDesktop {
    pub width: u32,
    pub height: u32,
    pub scale: u32,
}

/// `1920x1200` as its two numbers, or none.
pub fn parse_size(value: &str) -> Option<(u32, u32)> {
    let (w, h) = value.split_once('x')?;
    let (w, h) = (w.parse().ok()?, h.parse().ok()?);
    (w > 0 && h > 0).then_some((w, h))
}

/// How many monitors a connection asks for, clamped to 1 to 16, or 1 when
/// the option is not a number (it is a choice list, but a value can be
/// typed in by hand).
pub fn monitor_count(options: &Options) -> u8 {
    options.int("Monitors", 1).clamp(1, 16) as u8
}

/// Which way up the desktop is asked to be.
///
/// vento: the connection's `Orientation` row, which is one setting with two
/// answers: the client holds its screen to the shape picked, and the desktop is
/// asked for in that shape too. Missing, empty or legacy `auto` means landscape.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Orientation {
    Portrait,
    Landscape,
}

/// A stored value. Anything unrecognised, or absent, is landscape.
pub fn orientation(value: &str) -> Orientation {
    if value.trim().eq_ignore_ascii_case("portrait") {
        Orientation::Portrait
    } else {
        Orientation::Landscape
    }
}

fn oriented(long: u32, short: u32, orientation: Orientation) -> (u32, u32) {
    match orientation {
        Orientation::Portrait => (short, long),
        Orientation::Landscape => (long, short),
    }
}

fn fallback(orientation: Orientation) -> ResolvedDesktop {
    let (width, height) = oriented(MIN_LONG, MIN_SHORT, orientation);
    ResolvedDesktop {
        width,
        height,
        scale: 100,
    }
}

fn even_floor(value: u64) -> u32 {
    ((value / 2) * 2).min(u32::MAX as u64) as u32
}

fn screen_sides(screen: Option<(u32, u32)>) -> Option<(u32, u32)> {
    let (w, h) = screen?;
    if !(200..=16384).contains(&w) || !(200..=16384).contains(&h) {
        return None;
    }
    Some((w.min(h), w.max(h)))
}

fn long_for_short(short: u32, (screen_short, screen_long): (u32, u32)) -> u32 {
    even_floor(short as u64 * screen_long as u64 / screen_short as u64)
}

fn valid_resource(long: u32, short: u32) -> bool {
    long >= short
        && (200..=MAX_AXIS).contains(&short)
        && (200..=MAX_AXIS).contains(&long)
        && long as u64 * short as u64 <= MAX_PIXELS
}

fn selected_scale(o: &Options) -> u32 {
    o.int("Scale", 100).clamp(100, 500) as u32
}

fn fixed_pair(a: u32, b: u32, orientation: Orientation, scale: u32) -> ResolvedDesktop {
    let long = a.max(b);
    let short = a.min(b);
    if !valid_resource(long, short) {
        return fallback(orientation);
    }
    let (width, height) = oriented(long, short, orientation);
    ResolvedDesktop {
        width,
        height,
        scale,
    }
}

fn auto_desktop(orientation: Orientation, screen: Option<(u32, u32)>) -> ResolvedDesktop {
    let Some((screen_short, screen_long)) = screen_sides(screen) else {
        return fallback(orientation);
    };
    // The scale is the largest allowed one not exceeding screen_short / 768.
    for &scale in WINDOWS_SCALES.iter().rev() {
        if scale as u64 * LOGICAL_SHORT as u64 > screen_short as u64 * 100 {
            continue;
        }
        let short = (LOGICAL_SHORT as u64 * scale as u64 / 100) as u32;
        let long = long_for_short(short, (screen_short, screen_long));
        if long > screen_long || short > screen_short {
            continue;
        }
        if long < MIN_LONG || short < MIN_SHORT {
            continue;
        }
        if !valid_resource(long, short) {
            continue;
        }
        let (width, height) = oriented(long, short, orientation);
        return ResolvedDesktop {
            width,
            height,
            scale,
        };
    }
    fallback(orientation)
}

fn proportional(
    o: &Options,
    orientation: Orientation,
    screen: Option<(u32, u32)>,
) -> ResolvedDesktop {
    let value = o.get("ResolutionShort").trim();
    let short = if value.eq_ignore_ascii_case("custom") {
        let parsed = o.int("ResolutionShortCustom", 0);
        if parsed <= 0 {
            return fallback(orientation);
        }
        parsed as u32
    } else {
        match value.parse::<u32>() {
            Ok(v) if v > 0 => v,
            _ => return fallback(orientation),
        }
    };
    let Some(sides) = screen_sides(screen) else {
        return fallback(orientation);
    };
    let long = long_for_short(short, sides);
    if long > sides.1 || short > sides.0 || !valid_resource(long, short) {
        return fallback(orientation);
    }
    let (width, height) = oriented(long, short, orientation);
    ResolvedDesktop {
        width,
        height,
        scale: selected_scale(o),
    }
}

fn fixed(o: &Options, orientation: Orientation) -> ResolvedDesktop {
    let value = o.get("ResolutionFixed").trim();
    let (a, b) = if value.eq_ignore_ascii_case("custom") {
        let long = o.int("ResolutionFixedLong", 0);
        let short = o.int("ResolutionFixedShort", 0);
        if long <= 0 || short <= 0 {
            return fallback(orientation);
        }
        (long as u32, short as u32)
    } else {
        match parse_size(value) {
            Some(size) => size,
            None => return fallback(orientation),
        }
    };
    fixed_pair(a, b, orientation, selected_scale(o))
}

/// Resolve the connection's display options into the desktop size and Windows
/// scale percentage to send to the server.
///
/// Automatic mode uses the full screen's short side and aspect ratio; the
/// target short side is 768 × the largest Windows scale not exceeding
/// screen_short / 768. Its long side is rounded down to an even number and the
/// result is capped by the screen and the client's resource budget. If no
/// scale fits, or the result would be below 800 × 600, it falls back to
/// 800 × 600 in the requested orientation.
pub fn resolve_desktop(o: &Options, screen: Option<(u32, u32)>) -> ResolvedDesktop {
    let orientation = orientation(o.get("Orientation"));
    let mode = o.get("ResolutionMode").trim().to_ascii_lowercase();
    if !o.is_set("ResolutionMode") && o.is_set("DesktopSize") {
        if let Some((w, h)) = parse_size(o.get("DesktopSize")) {
            return fixed_pair(w, h, orientation, selected_scale(o));
        }
    }
    match mode.as_str() {
        "proportional" => proportional(o, orientation, screen),
        "fixed" => fixed(o, orientation),
        _ => auto_desktop(orientation, screen),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn opts(pairs: &[(&str, &str)]) -> Options {
        let mut o = Options::defaults(&[]);
        for &(k, v) in pairs {
            o.set(k, v);
        }
        o
    }

    #[test]
    fn the_orientation_option_defaults_to_landscape() {
        assert_eq!(orientation("auto"), Orientation::Landscape);
        assert_eq!(orientation(""), Orientation::Landscape);
        assert_eq!(orientation("sideways"), Orientation::Landscape);
        assert_eq!(orientation("landscape"), Orientation::Landscape);
        assert_eq!(orientation("Portrait"), Orientation::Portrait);
        assert_eq!(orientation("  LANDSCAPE "), Orientation::Landscape);
    }

    #[test]
    fn automatic_mode_uses_the_screen_aspect_and_even_long_side() {
        let d = resolve_desktop(&opts(&[]), Some((1920, 1080)));
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 1706,
                height: 960,
                scale: 125
            }
        );

        let d = resolve_desktop(&opts(&[]), Some((2560, 1600)));
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 2456,
                height: 1536,
                scale: 200
            }
        );

        let d = resolve_desktop(&opts(&[]), Some((3840, 2160)));
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 3412,
                height: 1920,
                scale: 250
            }
        );

        let d = resolve_desktop(&opts(&[]), Some((1024, 768)));
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 1024,
                height: 768,
                scale: 100
            }
        );
    }

    #[test]
    fn automatic_mode_steps_down_for_the_resource_budget() {
        // 300% would be 2304 × 4096 = 9,437,184 pixels, over 8,294,400.
        let d = resolve_desktop(&opts(&[]), Some((5120, 2880)));
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 3412,
                height: 1920,
                scale: 250
            }
        );
    }

    #[test]
    fn automatic_mode_falls_back_to_800x600_in_the_chosen_orientation() {
        assert_eq!(
            resolve_desktop(&opts(&[]), Some((1280, 720))),
            ResolvedDesktop {
                width: 800,
                height: 600,
                scale: 100
            }
        );
        assert_eq!(
            resolve_desktop(&opts(&[("Orientation", "portrait")]), Some((1280, 720))),
            ResolvedDesktop {
                width: 600,
                height: 800,
                scale: 100
            }
        );
        assert_eq!(
            resolve_desktop(&opts(&[]), None),
            ResolvedDesktop {
                width: 800,
                height: 600,
                scale: 100
            }
        );
        assert_eq!(
            resolve_desktop(&opts(&[]), Some((900, 900))),
            ResolvedDesktop {
                width: 800,
                height: 600,
                scale: 100
            }
        );
    }

    #[test]
    fn orientation_turns_automatic_results() {
        let d = resolve_desktop(&opts(&[("Orientation", "portrait")]), Some((1920, 1080)));
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 960,
                height: 1706,
                scale: 125
            }
        );
    }

    #[test]
    fn proportional_mode_uses_the_short_side_and_screen_aspect() {
        let d = resolve_desktop(
            &opts(&[
                ("ResolutionMode", "proportional"),
                ("ResolutionShort", "1080"),
            ]),
            Some((1920, 1080)),
        );
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 1920,
                height: 1080,
                scale: 100
            }
        );

        let d = resolve_desktop(
            &opts(&[
                ("ResolutionMode", "proportional"),
                ("ResolutionShort", "custom"),
                ("ResolutionShortCustom", "960"),
                ("Orientation", "portrait"),
            ]),
            Some((1920, 1080)),
        );
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 960,
                height: 1706,
                scale: 100
            }
        );
    }

    #[test]
    fn fixed_mode_is_long_by_short_and_follows_orientation() {
        let d = resolve_desktop(
            &opts(&[
                ("ResolutionMode", "fixed"),
                ("ResolutionFixed", "1920x1080"),
                ("Scale", "150"),
            ]),
            None,
        );
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 1920,
                height: 1080,
                scale: 150
            }
        );

        let d = resolve_desktop(
            &opts(&[
                ("ResolutionMode", "fixed"),
                ("ResolutionFixed", "1920x1080"),
                ("Orientation", "portrait"),
            ]),
            None,
        );
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 1080,
                height: 1920,
                scale: 100
            }
        );

        let d = resolve_desktop(
            &opts(&[
                ("ResolutionMode", "fixed"),
                ("ResolutionFixed", "custom"),
                ("ResolutionFixedLong", "2560"),
                ("ResolutionFixedShort", "1440"),
            ]),
            None,
        );
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 2560,
                height: 1440,
                scale: 100
            }
        );
    }

    #[test]
    fn invalid_custom_sizes_fall_back() {
        let d = resolve_desktop(
            &opts(&[
                ("ResolutionMode", "fixed"),
                ("ResolutionFixed", "custom"),
                ("ResolutionFixedLong", "5000"),
                ("ResolutionFixedShort", "1440"),
            ]),
            None,
        );
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 800,
                height: 600,
                scale: 100
            }
        );
    }

    #[test]
    fn legacy_desktop_size_is_still_read_when_mode_is_unset() {
        let d = resolve_desktop(&opts(&[("DesktopSize", "1366x768")]), None);
        assert_eq!(
            d,
            ResolvedDesktop {
                width: 1366,
                height: 768,
                scale: 100
            }
        );
    }
}
