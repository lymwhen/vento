// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

//! Options the two RDP backends read the same way: the desktop size to ask
//! for and the number of monitors. RDP has no "keep the current size": the
//! size is in the client's connection data, so some size has to be sent.

use crate::options::Options;

/// US English, fixed: the scancode tables both clients send are a US
/// layout, so the server has to be told to use the same layout.
pub const KEYBOARD_LAYOUT: u32 = 0x0409;

/// The size to ask for when nothing better is known: the first connection
/// to a machine under `remote`, and any unparseable value.
pub const FALLBACK_SIZE: (u32, u32) = (1920, 1200);

/// `1920x1200` as its two numbers, or none.
pub fn parse_size(value: &str) -> Option<(u32, u32)> {
    let (w, h) = value.split_once('x')?;
    let (w, h) = (w.parse().ok()?, h.parse().ok()?);
    (w > 0 && h > 0).then_some((w, h))
}

/// The desktop size to ask this connection's server for. `remote` means
/// the size from last time, `last`, which a client may record per address
/// (the phone does), or the fallback when it does not. `device` is the
/// screen the session will be drawn on, if the caller knows it.
pub fn desktop_size(value: &str, screen: Option<(u32, u32)>, last: Option<(u32, u32)>) -> (u32, u32) {
    match value {
        "remote" => last.filter(|&(w, h)| w > 0 && h > 0).unwrap_or(FALLBACK_SIZE),
        "auto" | "device" => screen
            .filter(|&(w, h)| (200..=4096).contains(&w) && (200..=4096).contains(&h))
            .unwrap_or(FALLBACK_SIZE),
        _ => parse_size(value).unwrap_or(FALLBACK_SIZE),
    }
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
/// asked for in that shape too. `Auto` is everything as it was — the size from the
/// option, whichever way round that happens to be, which for `device` is the
/// window the session opened in.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Orientation {
    Auto,
    Portrait,
    Landscape,
}

/// A stored value. Anything unrecognised, or absent, is auto: an option written by
/// a newer client, or typed by hand as something the list does not hold.
pub fn orientation(value: &str) -> Orientation {
    match value.trim().to_ascii_lowercase().as_str() {
        "portrait" => Orientation::Portrait,
        "landscape" => Orientation::Landscape,
        _ => Orientation::Auto,
    }
}

/// Whether a size is the tall way round. The C is not *told* the orientation, it
/// reads it off the size it was given: a desktop's shape and its orientation are
/// one fact, and handing a client two ways of saying it is two ways of making them
/// disagree.
pub fn is_portrait(width: u32, height: u32) -> bool {
    height > width
}

/// The same size, turned to the shape the connection asked for. Auto, and a size
/// already the right way round, come back unchanged: asking for landscape on a
/// `1280x1024` record keeps `1280x1024`, and asking for portrait is what turns it
/// into `1024x1280`.
///
/// Only the pair is swapped. Where a connection wants more than one monitor each is
/// turned the same way, and the total the C works out from the count follows, which
/// is how the size was asked for in the first place.
pub fn orient_size(value: &str, (width, height): (u32, u32)) -> (u32, u32) {
    match orientation(value) {
        Orientation::Portrait if width > height => (height, width),
        Orientation::Landscape if height > width => (height, width),
        _ => (width, height),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_desktop_size_option_is_read_as_the_provider_reads_it() {
        assert_eq!(desktop_size("1366x768", None, None), (1366, 768));
        assert_eq!(desktop_size("remote", Some((800, 600)), None), FALLBACK_SIZE);
        assert_eq!(desktop_size("remote", None, Some((1279, 800))), (1279, 800));
        assert_eq!(desktop_size("1366x768", None, Some((1279, 800))), (1366, 768));
        assert_eq!(desktop_size("device", Some((2560, 1440)), None), (2560, 1440));
        assert_eq!(desktop_size("auto", Some((2560, 1440)), None), (2560, 1440));
        assert_eq!(desktop_size("device", Some((100, 100)), None), FALLBACK_SIZE);
        assert_eq!(desktop_size("device", None, None), FALLBACK_SIZE);
        assert_eq!(desktop_size("nonsense", None, None), FALLBACK_SIZE);
        assert_eq!(parse_size("0x5"), None);
    }

    // vento: the two tests for the helpers above.
    #[test]
    fn the_orientation_option_is_read_leniently() {
        assert_eq!(orientation("auto"), Orientation::Auto);
        assert_eq!(orientation(""), Orientation::Auto);
        assert_eq!(orientation("Portrait"), Orientation::Portrait);
        assert_eq!(orientation("  LANDSCAPE "), Orientation::Landscape);
        // Absent, or nonsense, or a value from a client that had more choices: the
        // size the record already asked for, rather than a guess at one.
        assert_eq!(orientation("sideways"), Orientation::Auto);
        assert_eq!(orientation("auto"), Orientation::Auto);
    }

    #[test]
    fn an_orientation_turns_the_size_it_was_handed_and_only_that() {
        // Auto never moves anything, which is every record written before the row.
        assert_eq!(orient_size("auto", (1920, 1200)), (1920, 1200));
        assert_eq!(orient_size("auto", (1080, 2400)), (1080, 2400));
        assert_eq!(orient_size("sideways", (1920, 1200)), (1920, 1200));
        // The two that mean something swap, and agree when they already have it.
        assert_eq!(orient_size("portrait", (1920, 1200)), (1200, 1920));
        assert_eq!(orient_size("portrait", (1200, 1920)), (1200, 1920));
        assert_eq!(orient_size("portrait", (1080, 1080)), (1080, 1080));
        assert_eq!(orient_size("landscape", (1080, 2400)), (2400, 1080));
        assert_eq!(orient_size("landscape", (2400, 1080)), (2400, 1080));
        // And the answer is always the shape asked for, whichever way round the
        // size started.
        for size in [(1920u32, 1200u32), (1200, 1920), (900, 900), (640, 480)] {
            let p = orient_size("portrait", size);
            assert!(p.1 >= p.0, "portrait of {size:?} came out {p:?}");
            let l = orient_size("landscape", size);
            assert!(l.0 >= l.1, "landscape of {size:?} came out {l:?}");
            assert_eq!(orient_size("portrait", p), p);
            assert_eq!(orient_size("landscape", l), l);
        }
        assert!(is_portrait(1200, 1920));
        assert!(!is_portrait(1920, 1200));
        // Square is not portrait: the same answer the swap gives for it, which is
        // the only case where the two could disagree.
        assert!(!is_portrait(1080, 1080));
    }
}
