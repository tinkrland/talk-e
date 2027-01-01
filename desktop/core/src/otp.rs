//! 2fa extraction.
//!
//! the phone decides the code once and ships it in the envelope, so the
//! desktop never re-guesses. scoring is deliberately conservative: a wrong
//! clipboard overwrite is worse than a missed auto-copy, because the user can
//! still read the notification.

use once_cell::sync::Lazy;
use regex::Regex;

/// words that reliably introduce a one time code
const KEYWORDS: &[&str] = &[
    "otp",
    "o.t.p",
    "one-time",
    "one time",
    "onetime",
    "verification",
    "verify",
    "code",
    "passcode",
    "password",
    "pin",
    "token",
    "2fa",
    "auth",
    "security",
    "confirm",
    "do not share",
];

/// how far from the digits a keyword still counts
const WINDOW_BEFORE: usize = 48;
const WINDOW_AFTER: usize = 64;

static SPACED: Lazy<Regex> = Lazy::new(|| Regex::new(r"\d{3}[-\u{2013} ]\d{3}").unwrap());
static DIGITS: Lazy<Regex> = Lazy::new(|| Regex::new(r"\d+").unwrap());

/// a plausible code and how strongly the surrounding text supports it
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Candidate {
    pub digits: String,
    pub score: i32,
}

/// pull the most likely one time code out of an sms body.
///
/// returns `None` when nothing scores high enough, which is the common case
/// for ordinary texts.
pub fn extract(body: &str) -> Option<String> {
    let candidates = candidates(body);
    let best = candidates.into_iter().max_by_key(|c| c.score)?;
    if best.score >= 2 {
        Some(best.digits)
    } else {
        None
    }
}

/// every plausible 4-8 digit run with its score, exposed for tests and for the
/// desktop's "show me why" affordance.
pub fn candidates(body: &str) -> Vec<Candidate> {
    let lower = body.to_lowercase();
    let mut out: Vec<Candidate> = Vec::new();
    let mut consumed: Vec<(usize, usize)> = Vec::new();

    // "123-456" / "123 456" first, so the halves are not scored separately
    for m in SPACED.find_iter(body) {
        let start = m.start();
        let end = m.end();
        if touches_digit(body, start, end) {
            continue;
        }
        let digits: String = m.as_str().chars().filter(|c| c.is_ascii_digit()).collect();
        consumed.push((start, end));
        out.push(score(&lower, body, &digits, start));
    }

    for m in DIGITS.find_iter(body) {
        let start = m.start();
        let end = m.end();
        let len = end - start;
        if !(4..=8).contains(&len) {
            continue;
        }
        if consumed.iter().any(|(s, e)| start < *e && end > *s) {
            continue;
        }
        out.push(score(&lower, body, m.as_str(), start));
    }

    out
}

fn touches_digit(body: &str, start: usize, end: usize) -> bool {
    let before = body[..start].chars().next_back();
    let after = body[end..].chars().next();
    before.map(|c| c.is_ascii_digit()).unwrap_or(false) || after.map(|c| c.is_ascii_digit()).unwrap_or(false)
}

fn score(lower: &str, original: &str, digits: &str, start: usize) -> Candidate {
    let mut score = 2;

    let from = start.saturating_sub(WINDOW_BEFORE);
    let before = &lower[from..start];
    let after_end = (start + digits.len() + WINDOW_AFTER).min(lower.len());
    let after = &lower[start.min(lower.len())..after_end];

    if KEYWORDS.iter().any(|k| before.contains(k) || after.contains(k)) {
        score += 10;
    }

    let prev = original[..start].chars().next_back();
    match prev {
        Some('+') => score -= 12,
        Some('$') | Some('\u{20b9}') | Some('\u{20ac}') | Some('\u{00a3}') => score -= 8,
        _ => {}
    }

    // years and yyyymmdd dates are not codes
    let looks_like_year = digits.len() == 4 && (digits.starts_with("19") || digits.starts_with("20"));
    let looks_like_date = digits.len() == 8
        && (digits.starts_with("19") || digits.starts_with("20"))
        && digits[4..6].parse::<u8>().map(|m| (1..=12).contains(&m)).unwrap_or(false);
    if looks_like_year {
        score -= 10;
    }
    if looks_like_date {
        score -= 12;
    }

    match digits.len() {
        6 | 8 => score += 1,
        4 => score -= 1,
        _ => {}
    }

    Candidate { digits: digits.to_string(), score }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spec_example() {
        assert_eq!(extract("your stripe verification code is 849201.").as_deref(), Some("849201"));
    }

    #[test]
    fn google_style_prefix() {
        assert_eq!(extract("G-482913 is your Google verification code").as_deref(), Some("482913"));
    }

    #[test]
    fn spaced_codes_join() {
        assert_eq!(extract("Your code: 123-456").as_deref(), Some("123456"));
        assert_eq!(extract("your talk-e code 123 456").as_deref(), Some("123456"));
    }

    #[test]
    fn keyword_after_digits() {
        assert_eq!(extract("849201 is your one-time passcode").as_deref(), Some("849201"));
    }

    #[test]
    fn ignores_phone_numbers() {
        assert_eq!(extract("call +15550192834 now"), None);
    }

    #[test]
    fn ignores_prices() {
        assert_eq!(extract("your uber ride cost $24.50"), None);
        assert_eq!(extract("total $2450 charged"), None);
    }

    #[test]
    fn ignores_dates_and_years() {
        assert_eq!(extract("invoice 20240115 attached"), None);
        assert_eq!(extract("see you in 2027"), None);
    }

    #[test]
    fn empty_and_plain() {
        assert_eq!(extract(""), None);
        assert_eq!(extract("ok see you then"), None);
    }

    #[test]
    fn eight_digit_codes_survive() {
        assert_eq!(extract("code 48291377 expires in 10 min").as_deref(), Some("48291377"));
    }
}
