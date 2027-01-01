//! mdns so the phone can find this laptop without the user typing an ip.
//!
//! we advertise `_talke-sync._tcp.local.` with the device id in the txt record,
//! and browse for the same type so the ui can show a phone that is on the wifi
//! but not yet paired.

use std::sync::Arc;

use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};
use talke_core::SYNC_SERVICE;

use super::{Bridge, Nearby};

/// announce this desktop. the returned daemon must be kept alive for as long as
/// the app runs; dropping it withdraws the record.
pub fn advertise(bridge: Arc<Bridge>, port: u16) -> Result<ServiceDaemon, String> {
    let daemon = ServiceDaemon::new().map_err(|e| format!("mdns: {e}"))?;
    let host = format!("{}.local.", bridge.device_id());
    let properties: [(&str, &str); 3] = [
        ("id", bridge.device_id()),
        ("name", bridge.device_name()),
        ("proto", "1"),
    ];
    let info = ServiceInfo::new(SYNC_SERVICE, bridge.device_name(), &host, "", port, &properties[..])
        .map_err(|e| format!("mdns record: {e}"))?
        .enable_addr_auto();
    daemon.register(info).map_err(|e| format!("mdns register: {e}"))?;
    Ok(daemon)
}

/// watch the network for phones that are broadcasting the sync service.
pub fn browse(bridge: Arc<Bridge>) -> Result<ServiceDaemon, String> {
    let daemon = ServiceDaemon::new().map_err(|e| format!("mdns: {e}"))?;
    let receiver = daemon.browse(SYNC_SERVICE).map_err(|e| format!("mdns browse: {e}"))?;
    let own_id = bridge.device_id().to_string();

    std::thread::spawn(move || {
        let mut seen: Vec<Nearby> = Vec::new();
        while let Ok(event) = receiver.recv() {
            match event {
                ServiceEvent::ServiceResolved(info) => {
                    let device_id = info
                        .get_property_val_str("id")
                        .unwrap_or_default()
                        .to_string();
                    if device_id.is_empty() || device_id == own_id {
                        continue;
                    }
                    let device_name = info
                        .get_property_val_str("name")
                        .unwrap_or_else(|| info.get_fullname())
                        .to_string();
                    let address = info
                        .get_addresses()
                        .iter()
                        .next()
                        .map(|addr| addr.to_string())
                        .unwrap_or_default();
                    seen.retain(|nearby| nearby.device_id != device_id);
                    seen.push(Nearby {
                        device_id,
                        device_name,
                        address,
                        port: info.get_port(),
                    });
                    bridge.set_nearby(seen.clone());
                }
                ServiceEvent::ServiceRemoved(_, fullname) => {
                    let before = seen.len();
                    seen.retain(|nearby| !fullname.contains(&nearby.device_id));
                    if seen.len() != before {
                        bridge.set_nearby(seen.clone());
                    }
                }
                _ => {}
            }
        }
    });

    Ok(daemon)
}
