//! an in-memory card, for developing the ui without hardware.
//!
//! used when `TALKE_MOCK=1` or when no `lpac` binary is installed, so the whole
//! writer flow stays clickable on a machine with no reader and no card.

use std::sync::Mutex;

use super::error::{EuiccError, EuiccResult};
use super::lpac::{CardInfo, LpacBackend, ProfileInfo};

const DEMO_EID: &str = "89049032005008882600033249000011";

pub struct MockLpac {
    profiles: Mutex<Vec<ProfileInfo>>,
}

impl MockLpac {
    pub fn new() -> Self {
        let seed = vec![
            ProfileInfo {
                iccid: "8901240000000000011".into(),
                nickname: Some("us tello +1".into()),
                service_provider: Some("tello".into()),
                profile_name: Some("tello us".into()),
                enabled: true,
                is_test: false,
                class: "operational".into(),
            },
            ProfileInfo {
                iccid: "8944200000000000022".into(),
                nickname: Some("uk giffgaff +44".into()),
                service_provider: Some("giffgaff".into()),
                profile_name: Some("giffgaff uk".into()),
                enabled: false,
                is_test: false,
                class: "operational".into(),
            },
            ProfileInfo {
                iccid: "8900000000000000033".into(),
                nickname: None,
                service_provider: Some("test lab".into()),
                profile_name: Some("test profile".into()),
                enabled: false,
                is_test: true,
                class: "test".into(),
            },
        ];
        Self { profiles: Mutex::new(seed) }
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Vec<ProfileInfo>> {
        self.profiles.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }
}

impl Default for MockLpac {
    fn default() -> Self {
        Self::new()
    }
}

impl LpacBackend for MockLpac {
    fn name(&self) -> &'static str {
        "mock"
    }

    fn chip_info(&self, _reader: Option<&str>) -> EuiccResult<CardInfo> {
        Ok(CardInfo {
            eid: DEMO_EID.to_string(),
            free_nvram_kb: 812,
            total_nvram_kb: 1024,
            sas_accreditation: Some("demo".to_string()),
            lpac_version: "mock".to_string(),
        })
    }

    fn profiles(&self, _reader: Option<&str>) -> EuiccResult<Vec<ProfileInfo>> {
        Ok(self.lock().clone())
    }

    fn download(
        &self,
        _reader: Option<&str>,
        activation_code: &str,
        _confirm_code: Option<&str>,
        nickname: Option<&str>,
    ) -> EuiccResult<()> {
        if !activation_code.starts_with("LPA:1$") && !activation_code.contains('$') {
            return Err(EuiccError::Lpac("activation code must look like LPA:1$sm-dp+$matching-id".into()));
        }
        let mut profiles = self.lock();
        let iccid = format!("890124000000000{:04}", profiles.len() + 100);
        profiles.push(ProfileInfo {
            iccid,
            nickname: nickname.map(|n| n.to_string()),
            service_provider: Some("downloaded".into()),
            profile_name: Some("new esim".into()),
            enabled: false,
            is_test: false,
            class: "operational".into(),
        });
        Ok(())
    }

    fn set_enabled(&self, _reader: Option<&str>, iccid: &str, enabled: bool) -> EuiccResult<()> {
        let mut profiles = self.lock();
        let Some(index) = profiles.iter().position(|p| p.iccid == iccid) else {
            return Err(EuiccError::Lpac(format!("no profile {iccid}")));
        };
        if enabled {
            // an euicc can only have one enabled profile at a time
            for (position, other) in profiles.iter_mut().enumerate() {
                other.enabled = position == index;
            }
        } else {
            profiles[index].enabled = false;
        }
        Ok(())
    }

    fn rename(&self, _reader: Option<&str>, iccid: &str, nickname: &str) -> EuiccResult<()> {
        let mut profiles = self.lock();
        let Some(profile) = profiles.iter_mut().find(|p| p.iccid == iccid) else {
            return Err(EuiccError::Lpac(format!("no profile {iccid}")));
        };
        profile.nickname = Some(nickname.to_string());
        Ok(())
    }

    fn delete(&self, _reader: Option<&str>, iccid: &str) -> EuiccResult<()> {
        let mut profiles = self.lock();
        let before = profiles.len();
        profiles.retain(|p| p.iccid != iccid);
        if profiles.len() == before {
            return Err(EuiccError::Lpac(format!("no profile {iccid}")));
        }
        Ok(())
    }
}
