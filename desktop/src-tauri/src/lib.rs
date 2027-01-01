//! talk-e desktop
//!
//! two jobs, one binary (spec section 3):
//!   * write esim profiles onto a talk-e card through a usb-c pc/sc reader
//!   * mirror sms and call alerts from the android app over the local wifi
//!
//! there is no server behind this. the config dir holds a settings file and
//! nothing else.

mod bridge;
mod commands;
mod euicc;
mod state;

use std::sync::Arc;

use tauri::Manager;

use bridge::Bridge;
use euicc::EuiccService;
use state::{AppState, SettingsStore, TauriSink};

pub fn run() {
    let mut builder = tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .plugin(tauri_plugin_notification::init());

    builder = builder.setup(|app| {
        let handle = app.handle().clone();

        let settings = Arc::new(SettingsStore::load(AppState::app_dir(&handle).join("settings.json")));
        let euicc = Arc::new(EuiccService::detect());
        let sink = Arc::new(TauriSink::new(handle.clone(), settings.clone()));
        let bridge = Bridge::new(device_name(), sink, euicc.clone());

        app.manage(AppState {
            euicc,
            bridge: bridge.clone(),
            settings,
            mdns: std::sync::Mutex::new(Vec::new()),
        });

        let boot_handle = handle.clone();
        tauri::async_runtime::spawn(async move {
            match bridge::server::listen(bridge.clone()).await {
                Ok(port) => match bridge::discovery::advertise(bridge.clone(), port) {
                    Ok(daemon) => {
                        let state = boot_handle.state::<AppState>();
                        state.park_mdns(daemon);
                    }
                    Err(e) => bridge.sink.log(&format!("could not advertise on mdns: {e}")),
                },
                Err(e) => bridge.sink.log(&format!("phone link did not start: {e}")),
            }
            match bridge::discovery::browse(bridge.clone()) {
                Ok(daemon) => {
                    let state = boot_handle.state::<AppState>();
                    state.park_mdns(daemon);
                }
                Err(e) => bridge.sink.log(&format!("could not browse for phones: {e}")),
            }
        });

        Ok(())
    });

    builder
        .invoke_handler(tauri::generate_handler![
            commands::app_status,
            commands::list_readers,
            commands::read_card,
            commands::list_profiles,
            commands::download_profile,
            commands::set_profile_enabled,
            commands::rename_profile,
            commands::delete_profile,
            commands::bridge_status,
            commands::bridge_begin_pairing,
            commands::bridge_cancel_pairing,
            commands::bridge_unpair,
            commands::bridge_send_forward,
            commands::mmi_preview,
            commands::settings_get,
            commands::settings_set,
        ])
        .run(tauri::generate_context!())
        .expect("talk-e desktop failed to start");
}

/// a friendly name for the mdns record, falling back to the hostname.
fn device_name() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .ok()
        .filter(|name| !name.trim().is_empty())
        .unwrap_or_else(|| "talk-e desktop".to_string())
}
