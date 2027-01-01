//! the local p2p json envelope, android <-> desktop.
//!
//! matches spec section 4 exactly:
//!
//! ```json
//! {
//!   "version": 1,
//!   "device_id": "uuid-v4",
//!   "timestamp": 1767150000,
//!   "type": "sms_received",
//!   "sim_slot": { "sub_id": 2, "carrier": "tello", "number": "+15550192834" },
//!   "payload": { "sender": "+18005550199", "body": "...", "extracted_otp": "849201" }
//! }
//! ```
//!
//! `type` and `payload` come from the flattened [`Event`] so the wire shape
//! stays flat as the spec shows it, while rust code still gets one enum.

use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::{Error, Result, PROTOCOL_VERSION};

/// which sim the event happened on. the android side fills `sub_id` from
/// `SubscriptionManager`, never from the slot index, because the talk-e card
/// can move between physical slots.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SimSlot {
    pub sub_id: i32,
    pub carrier: String,
    pub number: String,
}

impl SimSlot {
    pub fn new(sub_id: i32, carrier: impl Into<String>, number: impl Into<String>) -> Self {
        Self { sub_id, carrier: carrier.into(), number: number.into() }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Envelope {
    pub version: u8,
    pub device_id: String,
    pub timestamp: i64,
    pub sim_slot: SimSlot,
    #[serde(flatten)]
    pub event: Event,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Event {
    SmsReceived { payload: SmsPayload },
    CallState { payload: CallPayload },
    OtpCopied { payload: OtpPayload },
    ForwardingChanged { payload: ForwardingPayload },
    ForwardRequest { payload: ForwardRequest },
    Ping,
    Pong,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SmsPayload {
    pub sender: String,
    pub body: String,
    #[serde(skip_serializing_if = "Option::is_none", default)]
    pub extracted_otp: Option<String>,
}

impl SmsPayload {
    /// build from a raw sms, running the otp extractor once so the desktop
    /// never has to re-guess what the phone already decided.
    pub fn parse(sender: impl Into<String>, body: impl Into<String>) -> Self {
        let body = body.into();
        let extracted_otp = crate::otp::extract(&body);
        Self { sender: sender.into(), body, extracted_otp }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CallState {
    Ringing,
    Offhook,
    Idle,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CallPayload {
    pub state: CallState,
    #[serde(skip_serializing_if = "Option::is_none", default)]
    pub number: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none", default)]
    pub contact: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct OtpPayload {
    pub code: String,
    pub source_sender: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ForwardingPayload {
    pub service: String,
    pub number: Option<String>,
    pub enabled: bool,
}

/// desktop -> android. lets the call pop-up send a caller to voicemail
/// without the user opening the phone.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ForwardRequest {
    pub service: String,
    pub number: String,
    pub enabled: bool,
}

impl Envelope {
    pub fn new(device_id: impl Into<String>, timestamp: i64, sim_slot: SimSlot, event: Event) -> Self {
        Self { version: PROTOCOL_VERSION, device_id: device_id.into(), timestamp, sim_slot, event }
    }

    /// convenience for the common case: one sms, one envelope.
    pub fn sms(device_id: impl Into<String>, timestamp: i64, sim_slot: SimSlot, sender: &str, body: &str) -> Self {
        let event = Event::SmsReceived { payload: SmsPayload::parse(sender, body) };
        Self::new(device_id, timestamp, sim_slot, event)
    }

    pub fn to_json(&self) -> Result<String> {
        Ok(serde_json::to_string(self)?)
    }

    pub fn from_json(raw: &str) -> Result<Self> {
        let env: Envelope = serde_json::from_str(raw)?;
        if env.version != PROTOCOL_VERSION {
            return Err(Error::Version { got: env.version, expected: PROTOCOL_VERSION });
        }
        Ok(env)
    }

    pub fn device_id(&self) -> &str {
        &self.device_id
    }
}

/// first message on a fresh websocket, sent in the clear. everything after
/// the [`Welcome`] is sealed with the session key from [`crate::crypto`].
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Hello {
    pub role: Role,
    pub device_id: String,
    pub device_name: String,
    pub public_key: String,
    pub fingerprint: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Welcome {
    pub device_id: String,
    pub device_name: String,
    pub public_key: String,
    pub fingerprint: String,
    pub session: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Role {
    Android,
    Desktop,
}

pub fn new_device_id() -> String {
    Uuid::new_v4().to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wire_shape_matches_spec_example() {
        let slot = SimSlot::new(2, "tello", "+15550192834");
        let env = Envelope::sms(
            "3f2a1c66-0f9d-4c7b-9c1e-2a9f5d0b7e11",
            1_767_150_000,
            slot,
            "+18005550199",
            "your stripe verification code is 849201.",
        );
        let raw = env.to_json().unwrap();
        let value: serde_json::Value = serde_json::from_str(&raw).unwrap();

        assert_eq!(value["version"], 1);
        assert_eq!(value["type"], "sms_received");
        assert_eq!(value["sim_slot"]["sub_id"], 2);
        assert_eq!(value["sim_slot"]["carrier"], "tello");
        assert_eq!(value["payload"]["extracted_otp"], "849201");
        assert_eq!(Envelope::from_json(&raw).unwrap(), env);
    }

    #[test]
    fn rejects_unknown_version() {
        let raw = r#"{"version":9,"device_id":"a","timestamp":1,"type":"ping",
            "sim_slot":{"sub_id":1,"carrier":"x","number":"+1"}}"#;
        assert!(matches!(Envelope::from_json(raw), Err(Error::Version { got: 9, .. })));
    }

    #[test]
    fn ping_round_trips_without_payload() {
        let env = Envelope::new("d", 5, SimSlot::new(1, "tello", "+15550000000"), Event::Ping);
        let raw = env.to_json().unwrap();
        assert!(!raw.contains("payload"));
        assert_eq!(Envelope::from_json(&raw).unwrap().event, Event::Ping);
    }

    #[test]
    fn forward_request_parses_from_desktop() {
        let raw = r#"{"version":1,"device_id":"desk","timestamp":2,"type":"forward_request",
            "sim_slot":{"sub_id":2,"carrier":"tello","number":"+15550192834"},
            "payload":{"service":"unconditional","number":"+15550192834","enabled":true}}"#;
        match Envelope::from_json(raw).unwrap().event {
            Event::ForwardRequest { payload } => {
                assert_eq!(payload.service, "unconditional");
                assert!(payload.enabled);
            }
            other => panic!("wrong event: {other:?}"),
        }
    }
}
