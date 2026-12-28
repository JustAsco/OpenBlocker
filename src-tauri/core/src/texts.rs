//! Reflection texts for "Type to unlock": instead of random characters, you
//! type something that makes you think about why you want to stop early.
//! Plain ASCII and single spaces, so they're fair to type exactly.

use serde::Deserialize;

/// Details filled into the texts.
pub struct Context<'a> {
    /// UI language code ("de" for German, anything else English).
    pub lang: &'a str,
    /// Name of the blocked list, e.g. "Social Media".
    pub list: &'a str,
    /// Minutes until the block ends by itself.
    pub minutes_left: i64,
    /// Local time it ends, e.g. "17:30".
    pub until: &'a str,
}

// Deliberately uncomfortable: unlocking early should feel like what it is,
// breaking a promise to yourself. The Android app uses the same file.
#[derive(Deserialize)]
struct Texts {
    en: Vec<String>,
    de: Vec<String>,
}

fn texts() -> Texts {
    serde_json::from_str(include_str!("../texts.json")).expect("texts.json is valid")
}

/// Small deterministic generator, so the text depends only on `seed`.
fn next(state: &mut u64) -> u64 {
    *state ^= *state << 13;
    *state ^= *state >> 7;
    *state ^= *state << 17;
    *state
}

/// A reflection text of at least `min_len` characters (whole texts are
/// added in random order until it's long enough).
pub fn reflection(seed: u64, ctx: &Context, min_len: usize) -> String {
    let all = texts();
    let texts = if ctx.lang.starts_with("de") { all.de } else { all.en };
    let mut order: Vec<usize> = (0..texts.len()).collect();
    let mut st = seed | 1;
    for i in (1..order.len()).rev() {
        order.swap(i, (next(&mut st) % (i as u64 + 1)) as usize);
    }
    let minutes = ctx.minutes_left.max(1).to_string();
    // Keep it fair to type: no emoji or symbols from the list name.
    let list = ctx.list.chars().filter(|c| (c.is_alphanumeric() || c.is_ascii_punctuation() || *c == ' ') && !c.is_control()).collect::<String>();
    let list = list.split_whitespace().collect::<Vec<_>>().join(" ");
    let fallback = if ctx.lang.starts_with("de") { "diese Liste" } else { "this list" };
    let list = if list.is_empty() { fallback.to_string() } else { list };
    let mut out = String::new();
    for i in order.into_iter().cycle() {
        let text = texts[i].replace("{list}", &list).replace("{minutes}", &minutes).replace("{until}", ctx.until);
        if !out.is_empty() {
            out.push(' ');
        }
        out.push_str(&text);
        if out.len() >= min_len {
            break;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fills_in_details_and_reaches_the_length() {
        let ctx = Context { lang: "en", list: "Social Media 💬", minutes_left: 42, until: "17:30" };
        let t = reflection(7, &ctx, 400);
        assert!(t.len() >= 400);
        assert!(t.is_ascii(), "fair to type: {t}");
        assert!(!t.contains('{'));
        assert!(!t.contains("  "));
        // Different seeds pick different texts, the same seed the same text.
        assert_eq!(t, reflection(7, &ctx, 400));
        assert_ne!(reflection(1, &ctx, 100), reflection(2, &ctx, 100));
    }

    #[test]
    fn every_text_is_plain() {
        let all = texts();
        for t in &all.en {
            assert!(t.is_ascii() && !t.contains("  ") && t.len() > 100, "{t}");
        }
        assert!(!all.en.is_empty() && all.en.len() == all.de.len());
        for t in &all.de {
            assert!(!t.contains("  ") && t.chars().count() > 100, "{t}");
        }
        let ctx = Context { lang: "de", list: "", minutes_left: 5, until: "18:00" };
        assert!(reflection(3, &ctx, 50).contains("18:00") || reflection(3, &ctx, 50).contains("5 Minuten") || !reflection(3, &ctx, 50).contains('{'));
    }
}
