//! the tauri command surface the react ui calls.
//!
//! every command returns `Result<_, String>`: the frontend shows the string as
//! a toast, so the messages are written for a person, not a log.

use serde::Serialize;
use tauri::State;

use talke_core::mmi::{self, ForwardService};
use talke_core::protocol::{Envelope, Event, ForwardRequest};

use crate::bridge::{now_unix, BridgeStatus, PairingOffer};
use crate::euicc::{CardInfo, ProfileInfo, ReaderInfo};
use crate::state::{AppState, Settings};

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppStatus {
    pub version: String,
    pub backend: String,
    /// true when lpac was not found and the demo card is showing
    pub fallback: bool,
    pub protocol_version: u8,
    pub os: String,
    pub settings: Settings,
}

#[tauri::command]
pub fn app_status(state: State<'_, AppState>) -> AppStatus {
    AppStatus {
        version: env!("CARGO_PKG_VERSION").to_string(),
        backend: state.euicc.backend_name().to_string(),
        fallback: state.euicc.is_fallback(),
        protocol_version: talke_core::PROTOCOL_VERSION,
        os: std::env::consts::OS.to_string(),
        settings: state.settings.get(),
    }
}

#[tauri::command]
pub fn list_readers(state: State<'_, AppState>) -> Result<Vec<ReaderInfo>, String> {
    state.euicc.readers().map_err(|e| e.to_string())
}

#[tauri::command]
pub fn read_card(state: State<'_, AppState>, reader: String) -> Result<CardInfo, String> {
    state.euicc.card_info(&reader).map_err(|e| e.to_string())
}

#[tauri::command]
pub fn list_profiles(state: State<'_, AppState>, reader: String) -> Result<Vec<ProfileInfo>, String> {
    state.euicc.profiles(&reader).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn download_profile(
    state: State<'_, AppState>,
    reader: String,
    activation_code: String,
    confirm_code: Option<String>,
    nickname: Option<String>,
) -> Result<(), String> {
    let code = normalize_activation_code(&activation_code)?;
    let euicc = state.euicc.clone();
    // downloading holds the card for 10-60s, so keep it off the ui thread
    tauri::async_runtime::spawn_blocking(move || {
        euicc.download(&reader, &code, confirm_code.as_deref(), nickname.as_deref())
            .map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn set_profile_enabled(
    state: State<'_, AppState>,
    reader: String,
    iccid: String,
    enabled: bool,
) -> Result<(), String> {
    let euicc = state.euicc.clone();
    tauri::async_runtime::spawn_blocking(move || {
        euicc.set_enabled(&reader, &iccid, enabled).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn rename_profile(
    state: State<'_, AppState>,
    reader: String,
    iccid: String,
    nickname: String,
) -> Result<(), String> {
    let euicc = state.euicc.clone();
    tauri::async_runtime::spawn_blocking(move || {
        euicc.rename(&reader, &iccid, &nickname).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn delete_profile(state: State<'_, AppState>, reader: String, iccid: String) -> Result<(), String> {
    let euicc = state.euicc.clone();
    tauri::async_runtime::spawn_blocking(move || {
        euicc.delete(&reader, &iccid).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub fn bridge_status(state: State<'_, AppState>) -> BridgeStatus {
    state.bridge.status()
}

#[tauri::command]
pub fn bridge_begin_pairing(state: State<'_, AppState>) -> PairingOffer {
    state.bridge.begin_pairing()
}

#[tauri::command]
pub fn bridge_cancel_pairing(state: State<'_, AppState>) {
    state.bridge.cancel_pairing();
}

#[tauri::command]
pub fn bridge_unpair(state: State<'_, AppState>, device_id: String) {
    state.bridge.unpair(&device_id);
}

/// what the mmi strings for one number would look like, for the forwarding
/// preview in the ui.
#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MmiPreview {
    pub service: String,
    pub label: String,
    pub enable: String,
    pub disable: String,
    pub query: String,
}

#[tauri::command]
pub fn mmi_preview(number: String) -> Vec<MmiPreview> {
    ForwardService::ALL
        .iter()
        .map(|service| MmiPreview {
            service: service.code().to_string(),
            label: service.label().to_string(),
            enable: mmi::enable(*service, &number),
            disable: mmi::disable(*service),
            query: mmi::query(*service),
        })
        .collect()
}

/// ask the phone to send calls to voicemail, from the desktop call pop-up.
#[tauri::command]
pub async fn bridge_send_forward(
    state: State<'_, AppState>,
    service: String,
    number: String,
    enabled: bool,
) -> Result<(), String> {
    let slot = state
        .bridge
        .last_slot()
        .ok_or_else(|| "no phone has checked in yet".to_string())?;
    let envelope = Envelope::new(
        state.bridge.device_id().to_string(),
        now_unix(),
        slot,
        Event::ForwardRequest {
            payload: ForwardRequest { service, number, enabled },
        },
    );
    state.bridge.send(&envelope).await
}

#[tauri::command]
pub fn settings_get(state: State<'_, AppState>) -> Settings {
    state.settings.get()
}

#[tauri::command]
pub fn settings_set(state: State<'_, AppState>, settings: Settings) -> Result<Settings, String> {
    state.settings.set(settings)
}

/// accept what people actually paste: a full `LPA:1$...` code, the same code
/// with the `LPA:` prefix dropped, or a bare `sm-dp+$matching-id` pair.
fn normalize_activation_code(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("paste the activation code from your carrier email".to_string());
    }
    if trimmed.to_lowercase().starts_with("http") {
        return Err("that is a link, not an activation code. look for the LPA:1$ string".to_string());
    }
    if trimmed.to_uppercase().starts_with("LPA:") {
        return Ok(trimmed.to_string());
    }

    let parts: Vec<&str> = trimmed.split('$').collect();
    // "1$sm-dp$matching-id": the version is there, only the scheme is missing
    if parts.len() >= 3 && !parts[0].is_empty() && parts[0].chars().all(|c| c.is_ascii_digit()) {
        return Ok(format!("LPA:{trimmed}"));
    }
    // "sm-dp$matching-id": no version either, so assume the current one
    if parts.len() >= 2 && !parts[0].is_empty() && !parts[1].is_empty() {
        return Ok(format!("LPA:1${trimmed}"));
    }
    Err("an activation code needs an sm-dp+ address and a matching id".to_string())
}

#[cfg(test)]
mod tests {
    use super::normalize_activation_code;

    #[test]
    fn keeps_full_codes() {
        let code = "LPA:1$sm-dp.tello.com$ABC-123";
        assert_eq!(normalize_activation_code(code).unwrap(), code);
    }

    #[test]
    fn wraps_a_bare_smdp_pair() {
        assert_eq!(
            normalize_activation_code(" sm-dp.tello.com$ABC-123 ").unwrap(),
            "LPA:1$sm-dp.tello.com$ABC-123"
        );
    }

    #[test]
    fn adds_the_scheme_when_the_version_is_already_there() {
        assert_eq!(
            normalize_activation_code("1$sm-dp.tello.com$ABC-123").unwrap(),
            "LPA:1$sm-dp.tello.com$ABC-123"
        );
    }

    #[test]
    fn refuses_a_lone_matching_id() {
        assert!(normalize_activation_code("ABC-123").is_err());
    }

    #[test]
    fn rejects_links_and_blanks() {
        assert!(normalize_activation_code("https://tello.com/esim").is_err());
        assert!(normalize_activation_code("   ").is_err());
    }
}
