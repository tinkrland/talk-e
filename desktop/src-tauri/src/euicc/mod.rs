//! milestone 1: the desktop esim writer (spec section 3a).

pub mod error;
pub mod lpac;
pub mod mock;
pub mod pcsc;

use std::sync::Arc;

pub use error::{EuiccError, EuiccResult};
pub use lpac::{CardInfo, LpacBackend, ProfileInfo};
pub use pcsc::ReaderInfo;

/// one place the commands talk to, whichever backend is live.
pub struct EuiccService {
    backend: Box<dyn LpacBackend>,
    /// true when we could not find lpac and fell back to the demo card, so the
    /// ui can say so instead of pretending a card is present
    fallback: bool,
}

impl EuiccService {
    pub fn detect() -> Self {
        let forced_mock = std::env::var("TALKE_MOCK").map(|v| v != "0").unwrap_or(false);
        if forced_mock {
            return Self { backend: Box::new(mock::MockLpac::new()), fallback: false };
        }
        match lpac::CliLpac::detect() {
            Some(cli) => Self { backend: Box::new(cli), fallback: false },
            None => Self { backend: Box::new(mock::MockLpac::new()), fallback: true },
        }
    }

    pub fn backend_name(&self) -> &'static str {
        self.backend.name()
    }

    pub fn is_fallback(&self) -> bool {
        self.fallback
    }

    pub fn readers(&self) -> EuiccResult<Vec<ReaderInfo>> {
        if self.fallback {
            return Ok(vec![ReaderInfo {
                name: "demo reader (no lpac found)".to_string(),
                kind: "usb-ccid".to_string(),
                has_card: true,
            }]);
        }
        pcsc::list_readers()
    }

    pub fn card_info(&self, reader: &str) -> EuiccResult<CardInfo> {
        if !self.fallback {
            pcsc::ensure_reader(reader)?;
        }
        self.backend.chip_info(Some(reader))
    }

    pub fn profiles(&self, reader: &str) -> EuiccResult<Vec<ProfileInfo>> {
        if !self.fallback {
            pcsc::ensure_reader(reader)?;
        }
        self.backend.profiles(Some(reader))
    }

    pub fn download(
        &self,
        reader: &str,
        activation_code: &str,
        confirm_code: Option<&str>,
        nickname: Option<&str>,
    ) -> EuiccResult<()> {
        self.backend.download(Some(reader), activation_code, confirm_code, nickname)
    }

    pub fn set_enabled(&self, reader: &str, iccid: &str, enabled: bool) -> EuiccResult<()> {
        self.backend.set_enabled(Some(reader), iccid, enabled)
    }

    pub fn rename(&self, reader: &str, iccid: &str, nickname: &str) -> EuiccResult<()> {
        self.backend.rename(Some(reader), iccid, nickname)
    }

    pub fn delete(&self, reader: &str, iccid: &str) -> EuiccResult<()> {
        self.backend.delete(Some(reader), iccid)
    }
}

/// the service lives behind an arc so commands and the bridge can share it
/// without a lock around the whole thing.
pub type SharedEuicc = Arc<EuiccService>;
