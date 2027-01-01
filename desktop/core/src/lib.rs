//! talk-e core
//!
//! the pieces both clients must agree on, kept free of platform bindings so
//! they can be unit tested without a phone or a smart card reader:
//!
//! * [`protocol`] the local p2p envelope (spec section 4)
//! * [`otp`] pulling 2fa codes out of sms bodies
//! * [`mmi`] gsm supplementary service codes and carrier presets
//! * [`crypto`] pairing fingerprints and the encrypted frame layer

pub mod crypto;
pub mod error;
pub mod mmi;
pub mod otp;
pub mod protocol;

pub use error::{Error, Result};

/// protocol revision spoken by this build
pub const PROTOCOL_VERSION: u8 = 1;
/// mdns service type both clients advertise (spec section 2c / 3b)
pub const SYNC_SERVICE: &str = "_talke-sync._tcp.local.";
