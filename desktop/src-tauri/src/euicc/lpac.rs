//! the lpac boundary.
//!
//! `libeuicc`/`lpac` is lgpl-2.1, so we keep it at arm's length: this build
//! drives the `lpac` executable (which is the same library plus its pcsc apdu
//! driver) and parses its output. swapping in a bindgen ffi backend later means
//! implementing [`LpacBackend`] once and nothing else changes.
//!
//! lpac's output format has drifted between releases, so parsing here is
//! deliberately tolerant: json when the build supports `--json`, otherwise
//! `key: value` lines.

use std::path::PathBuf;
use std::process::Command;

use serde::Serialize;
use serde_json::Value;

use super::error::{EuiccError, EuiccResult};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CardInfo {
    pub eid: String,
    pub free_nvram_kb: u32,
    pub total_nvram_kb: u32,
    pub sas_accreditation: Option<String>,
    pub lpac_version: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProfileInfo {
    pub iccid: String,
    pub nickname: Option<String>,
    pub service_provider: Option<String>,
    pub profile_name: Option<String>,
    pub enabled: bool,
    pub is_test: bool,
    /// "operational", "test" or "provisioning"
    pub class: String,
}

pub trait LpacBackend: Send + Sync {
    fn name(&self) -> &'static str;
    fn chip_info(&self, reader: Option<&str>) -> EuiccResult<CardInfo>;
    fn profiles(&self, reader: Option<&str>) -> EuiccResult<Vec<ProfileInfo>>;
    fn download(
        &self,
        reader: Option<&str>,
        activation_code: &str,
        confirm_code: Option<&str>,
        nickname: Option<&str>,
    ) -> EuiccResult<()>;
    fn set_enabled(&self, reader: Option<&str>, iccid: &str, enabled: bool) -> EuiccResult<()>;
    fn rename(&self, reader: Option<&str>, iccid: &str, nickname: &str) -> EuiccResult<()>;
    fn delete(&self, reader: Option<&str>, iccid: &str) -> EuiccResult<()>;
}

/// drives the `lpac` binary over the pc/sc apdu driver.
pub struct CliLpac {
    bin: PathBuf,
}

impl CliLpac {
    /// `$TALKE_LPAC_BIN` first, then whatever `lpac` resolves to on PATH.
    pub fn detect() -> Option<Self> {
        if let Ok(custom) = std::env::var("TALKE_LPAC_BIN") {
            let path = PathBuf::from(custom);
            if path.is_file() {
                return Some(Self { bin: path });
            }
        }
        let output = Command::new("lpac").arg("--version").output().ok()?;
        if output.status.success() {
            Some(Self { bin: PathBuf::from("lpac") })
        } else {
            None
        }
    }

    fn run(&self, reader: Option<&str>, args: &[&str]) -> EuiccResult<String> {
        let mut command = Command::new(&self.bin);
        command.args(args);
        command.env("LPAC_APDU", "pcsc");
        // reader selection is a build-time option in some lpac releases; when
        // the driver ignores it, the first reader wins and the ui shows which
        // reader it used.
        if let Some(reader) = reader {
            command.env("LPAC_APDU_PCSC_READER", reader);
        }

        let output = command.output().map_err(|e| match e.kind() {
            std::io::ErrorKind::NotFound => EuiccError::LpacMissing,
            _ => EuiccError::Io(e),
        })?;

        let stdout = String::from_utf8_lossy(&output.stdout).into_owned();
        let stderr = String::from_utf8_lossy(&output.stderr).into_owned();
        if !output.status.success() {
            let message = if stderr.trim().is_empty() { stdout.trim().to_string() } else { stderr.trim().to_string() };
            return Err(EuiccError::Lpac(if message.is_empty() {
                format!("lpac {} exited with {}", args.join(" "), output.status)
            } else {
                message
            }));
        }
        Ok(stdout)
    }

    fn version(&self) -> String {
        let mut command = Command::new(&self.bin);
        command.arg("--version");
        command
            .output()
            .ok()
            .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "unknown".to_string())
    }
}

impl LpacBackend for CliLpac {
    fn name(&self) -> &'static str {
        "lpac-cli"
    }

    fn chip_info(&self, reader: Option<&str>) -> EuiccResult<CardInfo> {
        let raw = self.run(reader, &["chip", "info", "--json"])?;
        let json = parse_json(&raw);
        let eid = json
            .as_ref()
            .and_then(|v| pick(v, &["eid", "EID"]))
            .map(value_to_string)
            .or_else(|| line_field(&raw, &["eid"]))
            .ok_or_else(|| EuiccError::Parse("no eid in chip info".into()))?;

        let free_nvram_kb = json
            .as_ref()
            .and_then(|v| pick(v, &["free_nvram", "freeNonVolatileMemory", "free_nvram_kb"]))
            .map(value_to_u32)
            .or_else(|| line_field(&raw, &["free nvram", "free nvram bytes"]).map(|s| parse_kb(&s)))
            .unwrap_or(0);

        let total_nvram_kb = json
            .as_ref()
            .and_then(|v| pick(v, &["total_nvram", "nonVolatileMemory", "total_nvram_kb"]))
            .map(value_to_u32)
            .or_else(|| line_field(&raw, &["nvram", "total nvram"]).map(|s| parse_kb(&s)))
            .unwrap_or(0);

        let sas_accreditation = json
            .as_ref()
            .and_then(|v| pick(v, &["sas_accreditation", "sasAccreditationNumber"]))
            .map(value_to_string);

        Ok(CardInfo { eid, free_nvram_kb, total_nvram_kb, sas_accreditation, lpac_version: self.version() })
    }

    fn profiles(&self, reader: Option<&str>) -> EuiccResult<Vec<ProfileInfo>> {
        let raw = self.run(reader, &["profile", "list", "--json"])?;
        match parse_json(&raw) {
            Some(Value::Array(items)) => Ok(items.iter().map(profile_from_json).collect()),
            _ => Ok(profiles_from_lines(&raw)),
        }
    }

    fn download(
        &self,
        reader: Option<&str>,
        activation_code: &str,
        confirm_code: Option<&str>,
        nickname: Option<&str>,
    ) -> EuiccResult<()> {
        let mut args: Vec<&str> = vec!["profile", "download", "-a", activation_code];
        if let Some(confirm) = confirm_code {
            if !confirm.is_empty() {
                args.push("-c");
                args.push(confirm);
            }
        }
        self.run(reader, &args)?;
        if let Some(nickname) = nickname {
            if !nickname.trim().is_empty() {
                // the iccid is only known after the download, so set the
                // nickname on whatever ended up enabled last
                if let Some(profile) = self.profiles(reader)?.into_iter().max_by_key(|p| p.iccid.clone()) {
                    let _ = self.rename(reader, &profile.iccid, nickname);
                }
            }
        }
        Ok(())
    }

    fn set_enabled(&self, reader: Option<&str>, iccid: &str, enabled: bool) -> EuiccResult<()> {
        let action = if enabled { "enable" } else { "disable" };
        self.run(reader, &["profile", action, iccid])?;
        Ok(())
    }

    fn rename(&self, reader: Option<&str>, iccid: &str, nickname: &str) -> EuiccResult<()> {
        self.run(reader, &["profile", "nickname", iccid, nickname])?;
        Ok(())
    }

    fn delete(&self, reader: Option<&str>, iccid: &str) -> EuiccResult<()> {
        self.run(reader, &["profile", "delete", iccid])?;
        Ok(())
    }
}

fn parse_json(raw: &str) -> Option<Value> {
    let trimmed = raw.trim();
    if !trimmed.starts_with('{') && !trimmed.starts_with('[') {
        return None;
    }
    serde_json::from_str(trimmed).ok()
}

fn pick<'a>(value: &'a Value, keys: &[&str]) -> Option<&'a Value> {
    let object = value.as_object()?;
    for key in keys {
        if let Some(found) = object.get(*key) {
            return Some(found);
        }
        if let Some(found) = object.iter().find(|(k, _)| k.eq_ignore_ascii_case(key)).map(|(_, v)| v) {
            return Some(found);
        }
    }
    None
}

fn value_to_string(value: &Value) -> String {
    match value {
        Value::String(s) => s.clone(),
        other => other.to_string(),
    }
}

fn value_to_u32(value: &Value) -> u32 {
    match value {
        Value::Number(n) => n.as_u64().unwrap_or(0) as u32,
        Value::String(s) => parse_kb(s),
        _ => 0,
    }
}

/// lpac reports nvram in bytes on most builds and kb on some
fn parse_kb(raw: &str) -> u32 {
    let digits: String = raw.chars().filter(|c| c.is_ascii_digit()).collect();
    let value: u64 = digits.parse().unwrap_or(0);
    if value > 100_000 {
        (value / 1024) as u32
    } else {
        value as u32
    }
}

fn profile_from_json(item: &Value) -> ProfileInfo {
    let state = pick(item, &["profileState", "state", "enabled"]).map(|v| match v {
        Value::Bool(b) => *b,
        other => {
            let text = value_to_string(other).to_lowercase();
            text == "0" || text == "enabled" || text == "true"
        }
    });
    let class_raw = pick(item, &["profileClass", "class"]).map(value_to_string).unwrap_or_default();
    let class = match class_raw.as_str() {
        "0" => "test",
        "1" => "provisioning",
        "2" => "operational",
        "" => "operational",
        other => other,
    };

    ProfileInfo {
        iccid: pick(item, &["iccid", "ICCID"]).map(value_to_string).unwrap_or_default(),
        nickname: pick(item, &["nickname", "profileNickname"]).map(value_to_string).filter(|s| !s.is_empty()),
        service_provider: pick(item, &["serviceProviderName", "serviceProvider", "spn"])
            .map(value_to_string)
            .filter(|s| !s.is_empty()),
        profile_name: pick(item, &["profileName", "name"]).map(value_to_string).filter(|s| !s.is_empty()),
        enabled: state.unwrap_or(false),
        is_test: class == "test",
        class: class.to_string(),
    }
}

fn profiles_from_lines(raw: &str) -> Vec<ProfileInfo> {
    let mut out = Vec::new();
    let mut current: Option<ProfileInfo> = None;

    for line in raw.lines() {
        let line = line.trim();
        if line.is_empty() {
            if let Some(profile) = current.take() {
                out.push(profile);
            }
            continue;
        }
        let Some((key, value)) = line.split_once(':').or_else(|| line.split_once('=')) else {
            continue;
        };
        let key = key.trim().to_lowercase();
        let value = value.trim().to_string();

        if key.contains("iccid") {
            if let Some(profile) = current.take() {
                out.push(profile);
            }
            current = Some(ProfileInfo {
                iccid: value,
                nickname: None,
                service_provider: None,
                profile_name: None,
                enabled: false,
                is_test: false,
                class: "operational".to_string(),
            });
            continue;
        }
        let Some(profile) = current.as_mut() else { continue };
        match key.as_str() {
            k if k.contains("nickname") => profile.nickname = Some(value).filter(|v| !v.is_empty()),
            k if k.contains("provider") => profile.service_provider = Some(value).filter(|v| !v.is_empty()),
            k if k.contains("profile name") || k.contains("profilename") => {
                profile.profile_name = Some(value).filter(|v| !v.is_empty())
            }
            k if k.contains("state") || k.contains("enabled") => {
                let lower = value.to_lowercase();
                profile.enabled = lower == "0" || lower == "enabled" || lower == "true";
            }
            k if k.contains("class") => {
                let lower = value.to_lowercase();
                profile.is_test = lower == "test" || lower == "0";
                profile.class = if profile.is_test { "test".into() } else { "operational".into() };
            }
            _ => {}
        }
    }
    if let Some(profile) = current.take() {
        out.push(profile);
    }
    out.into_iter().filter(|p| !p.iccid.is_empty()).collect()
}

fn line_field(raw: &str, keys: &[&str]) -> Option<String> {
    for line in raw.lines() {
        let Some((key, value)) = line.split_once(':').or_else(|| line.split_once('=')) else {
            continue;
        };
        let key = key.trim().to_lowercase();
        if keys.iter().any(|k| key == *k || key.contains(k)) {
            let value = value.trim();
            if !value.is_empty() {
                return Some(value.to_string());
            }
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_lpac_json_profiles() {
        let raw = r#"[
          {"iccid":"8908603020200000001","isdr":"8908603020200000002","profileName":"tello",
           "nickname":"us tello +1","serviceProviderName":"tello","profileState":0,"profileClass":2},
          {"iccid":"8908603020200000003","profileName":"travel","profileState":1,"profileClass":0}
        ]"#;
        let parsed = parse_json(raw).unwrap();
        let Value::Array(items) = parsed else { panic!("expected array") };
        let profiles: Vec<ProfileInfo> = items.iter().map(profile_from_json).collect();

        assert_eq!(profiles.len(), 2);
        assert_eq!(profiles[0].nickname.as_deref(), Some("us tello +1"));
        assert!(profiles[0].enabled);
        assert!(!profiles[0].is_test);
        assert!(!profiles[1].enabled);
        assert!(profiles[1].is_test);
    }

    #[test]
    fn parses_lpac_plain_text_profiles() {
        let raw = "\
ICCID: 8908603020200000001
Profile name: tello
Service provider: tello
State: Enabled
Class: Operational

ICCID: 8908603020200000003
Profile name: travel
State: Disabled
";
        let profiles = profiles_from_lines(raw);
        assert_eq!(profiles.len(), 2);
        assert_eq!(profiles[0].iccid, "8908603020200000001");
        assert_eq!(profiles[0].profile_name.as_deref(), Some("tello"));
        assert!(profiles[0].enabled);
        assert!(!profiles[1].enabled);
    }

    #[test]
    fn nvram_bytes_are_normalised_to_kb() {
        assert_eq!(parse_kb("524288"), 512);
        assert_eq!(parse_kb("512"), 512);
    }
}
