//! gsm supplementary service codes for call forwarding (spec section 2b).
//!
//! these are 3gpp ts 22.030 mmi strings. the phone sends them with
//! `TelephonyManager.sendUssdRequest` on the talk-e subscription only, so the
//! local sim's own forwarding settings are never touched.

use serde::{Deserialize, Serialize};

/// the four conditional/unconditional forwarding services plus the reset code
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ForwardService {
    /// `21` forward all calls
    Unconditional,
    /// `61` forward when unanswered
    NoAnswer,
    /// `62` forward when unreachable
    Unreachable,
    /// `67` forward when busy
    Busy,
}

impl ForwardService {
    pub fn code(self) -> &'static str {
        match self {
            ForwardService::Unconditional => "21",
            ForwardService::NoAnswer => "61",
            ForwardService::Unreachable => "62",
            ForwardService::Busy => "67",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            ForwardService::Unconditional => "all calls",
            ForwardService::NoAnswer => "when unanswered",
            ForwardService::Unreachable => "when unreachable",
            ForwardService::Busy => "when busy",
        }
    }

    pub fn from_code(code: &str) -> Option<Self> {
        match code {
            "21" => Some(ForwardService::Unconditional),
            "61" => Some(ForwardService::NoAnswer),
            "62" => Some(ForwardService::Unreachable),
            "67" => Some(ForwardService::Busy),
            _ => None,
        }
    }

    pub const ALL: [ForwardService; 4] = [
        ForwardService::Unconditional,
        ForwardService::NoAnswer,
        ForwardService::Unreachable,
        ForwardService::Busy,
    ];
}

/// `**21*+15550192834#` turns forwarding on, `##21#` turns it off.
pub fn enable(service: ForwardService, number: &str) -> String {
    format!("**{}*{}#", service.code(), sanitize_number(number))
}

pub fn disable(service: ForwardService) -> String {
    format!("##{}#", service.code())
}

/// `*#21#` asks the network what is currently set, without changing anything
pub fn query(service: ForwardService) -> String {
    format!("*#{}#", service.code())
}

/// `##002#` clears every forwarding rule on the subscription
pub fn reset_all() -> &'static str {
    "##002#"
}

/// mmi numbers must be dial digits only, no spaces, no brackets
fn sanitize_number(number: &str) -> String {
    number.chars().filter(|c| c.is_ascii_digit() || *c == '+').collect()
}

/// per-carrier voicemail handling.
///
/// the voicemail *access* number is carrier specific and not something we can
/// guess, so presets carry the mmi behaviour and leave the number to the user
/// (or to a later verified table). `voicemail_number` staying `None` means the
/// ui must ask for it before enabling forwarding to voicemail.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CarrierPreset {
    pub id: &'static str,
    pub name: &'static str,
    pub region: &'static str,
    /// services this carrier is known to accept over ussd
    pub supports: &'static [ForwardService],
    /// voicemail deposit number, verified against carrier docs before filling
    pub voicemail_number: Option<&'static str>,
    /// where the user can confirm their own voicemail number
    pub help_url: &'static str,
}

pub const PRESETS: &[CarrierPreset] = &[
    CarrierPreset {
        id: "tello",
        name: "tello",
        region: "us",
        supports: &ForwardService::ALL,
        voicemail_number: None,
        help_url: "https://tello.com/faq",
    },
    CarrierPreset {
        id: "giffgaff",
        name: "giffgaff",
        region: "gb",
        supports: &ForwardService::ALL,
        voicemail_number: None,
        help_url: "https://www.giffgaff.com/help",
    },
    CarrierPreset {
        id: "ultra_mobile",
        name: "ultra mobile",
        region: "us",
        supports: &ForwardService::ALL,
        voicemail_number: None,
        help_url: "https://www.ultramobile.com/help",
    },
];

pub fn preset(id: &str) -> Option<&'static CarrierPreset> {
    PRESETS.iter().find(|p| p.id == id)
}

/// does a ussd reply mean the network accepted the change?
///
/// carriers word this differently ("forwarding on", "service was activated",
/// "request accepted"), so match on the quiet signals first and treat anything
/// with an explicit failure word as a rejection.
pub fn interpret_reply(reply: &str) -> UssdOutcome {
    let lower = reply.to_lowercase();
    let failure = [
        "not allowed",
        "not available",
        "not supported",
        "error",
        "failed",
        "failure",
        "invalid",
        "denied",
        "rejected",
        "cannot",
        "unable",
    ];
    if failure.iter().any(|f| lower.contains(f)) {
        return UssdOutcome::Rejected;
    }
    let success = ["on", "activated", "enabled", "accepted", "successful", "set", "forwarded", "registered"];
    if success.iter().any(|s| lower.contains(s)) {
        return UssdOutcome::Accepted;
    }
    UssdOutcome::Unknown
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UssdOutcome {
    Accepted,
    Rejected,
    Unknown,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn enable_strings_match_spec() {
        assert_eq!(enable(ForwardService::Unconditional, "+15550192834"), "**21*+15550192834#");
        assert_eq!(enable(ForwardService::NoAnswer, "+15550192834"), "**61*+15550192834#");
        assert_eq!(enable(ForwardService::Unreachable, "+15550192834"), "**62*+15550192834#");
        assert_eq!(enable(ForwardService::Busy, "+15550192834"), "**67*+15550192834#");
    }

    #[test]
    fn disable_and_reset() {
        assert_eq!(disable(ForwardService::NoAnswer), "##61#");
        assert_eq!(reset_all(), "##002#");
        assert_eq!(query(ForwardService::Busy), "*#67#");
    }

    #[test]
    fn numbers_are_stripped_of_formatting() {
        assert_eq!(enable(ForwardService::Busy, "+1 (555) 019-2834"), "**67*+15550192834#");
    }

    #[test]
    fn service_codes_round_trip() {
        for s in ForwardService::ALL {
            assert_eq!(ForwardService::from_code(s.code()), Some(s));
        }
        assert_eq!(ForwardService::from_code("99"), None);
    }

    #[test]
    fn ussd_replies() {
        assert_eq!(interpret_reply("Call forwarding on"), UssdOutcome::Accepted);
        assert_eq!(interpret_reply("Service was activated"), UssdOutcome::Accepted);
        assert_eq!(interpret_reply("Request not allowed"), UssdOutcome::Rejected);
        assert_eq!(interpret_reply("MWI 0"), UssdOutcome::Unknown);
    }

    #[test]
    fn presets_are_addressable() {
        assert_eq!(preset("tello").map(|p| p.region), Some("us"));
        assert!(preset("nope").is_none());
    }
}
