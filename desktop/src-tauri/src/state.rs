//! app state, settings, and the tauri side of the bridge's [`EventSink`].
//!
//! everything the bridge needs to reach into tauri (notifications, clipboard,
//! emitted events) lives here, so `bridge/` and `euicc/` stay platform free.

use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_notification::NotificationExt;

use talke_core::protocol::{Envelope, Event};

use crate::bridge::{Bridge, BridgeStatus, EventSink};
use crate::euicc::SharedEuicc;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Settings {
    /// put a detected 2fa code straight on the clipboard
    pub copy_otp: bool,
    /// seconds before that code is wiped again, 0 keeps it
    pub clear_clipboard_after: u64,
    pub notify_sms: bool,
    pub notify_calls: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Self { copy_otp: true, clear_clipboard_after: 60, notify_sms: true, notify_calls: true }
    }
}

/// a small json file next to the app's other config. no database, because
/// there is nothing here worth a database.
pub struct SettingsStore {
    path: PathBuf,
    inner: Mutex<Settings>,
}

impl SettingsStore {
    pub fn load(path: PathBuf) -> Self {
        let settings = std::fs::read_to_string(&path)
            .ok()
            .and_then(|raw| serde_json::from_str::<Settings>(&raw).ok())
            .unwrap_or_default();
        Self { path, inner: Mutex::new(settings) }
    }

    pub fn get(&self) -> Settings {
        self.inner.lock().map(|s| s.clone()).unwrap_or_default()
    }

    pub fn set(&self, settings: Settings) -> Result<Settings, String> {
        if let Some(parent) = self.path.parent() {
            std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let json = serde_json::to_string_pretty(&settings).map_err(|e| e.to_string())?;
        std::fs::write(&self.path, json).map_err(|e| e.to_string())?;
        if let Ok(mut guard) = self.inner.lock() {
            *guard = settings.clone();
        }
        Ok(settings)
    }
}

/// turns bridge events into os notifications, clipboard writes and ui events.
pub struct TauriSink {
    app: AppHandle,
    settings: Arc<SettingsStore>,
}

impl TauriSink {
    pub fn new(app: AppHandle, settings: Arc<SettingsStore>) -> Self {
        Self { app, settings }
    }

    fn notify(&self, title: &str, body: &str) {
        let _ = self.app.notification().builder().title(title).body(body).show();
    }

    fn copy_and_arm_clear(&self, code: &str, clear_after: u64) {
        if self.app.clipboard().write_text(code.to_string()).is_err() {
            return;
        }
        if clear_after == 0 {
            return;
        }
        let app = self.app.clone();
        let code = code.to_string();
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(Duration::from_secs(clear_after)).await;
            // only wipe if the user has not copied something else since
            if let Ok(current) = app.clipboard().read_text() {
                if current.trim() == code {
                    let _ = app.clipboard().write_text(String::new());
                }
            }
        });
    }
}

impl EventSink for TauriSink {
    fn sms(&self, envelope: &Envelope) {
        let Event::SmsReceived { payload } = &envelope.event else { return };
        let settings = self.settings.get();

        if settings.notify_sms {
            let title = format!("{} · {}", envelope.sim_slot.carrier, envelope.sim_slot.number);
            self.notify(&title, &format!("{}\n{}", payload.sender, payload.body));
        }
        if settings.copy_otp {
            if let Some(otp) = &payload.extracted_otp {
                self.copy_and_arm_clear(otp, settings.clear_clipboard_after);
            }
        }

        let _ = self.app.emit("talke://sms", payload);
    }

    fn call(&self, envelope: &Envelope) {
        let Event::CallState { payload } = &envelope.event else { return };
        if self.settings.get().notify_calls {
            let who = payload.number.clone().unwrap_or_else(|| "unknown number".to_string());
            self.notify(&format!("incoming call · {}", envelope.sim_slot.number), &who);
        }
        let _ = self.app.emit("talke://call", payload);
    }

    fn status(&self, status: &BridgeStatus) {
        let _ = self.app.emit("talke://bridge", status);
    }

    fn log(&self, message: &str) {
        let _ = self.app.emit("talke://log", message.to_string());
    }
}

pub struct AppState {
    pub euicc: SharedEuicc,
    pub bridge: Arc<Bridge>,
    pub settings: Arc<SettingsStore>,
    /// mdns daemons have to outlive the setup closure; parking them here keeps
    /// them alive for the life of the app
    pub mdns: Mutex<Vec<mdns_sd::ServiceDaemon>>,
}

impl AppState {
    pub fn park_mdns(&self, daemon: mdns_sd::ServiceDaemon) {
        if let Ok(mut guard) = self.mdns.lock() {
            guard.push(daemon);
        }
    }

    pub fn app_dir(app: &AppHandle) -> PathBuf {
        app.path().app_config_dir().unwrap_or_else(|_| std::env::temp_dir())
    }
}
