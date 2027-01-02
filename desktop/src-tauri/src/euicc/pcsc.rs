//! reader discovery over the os smart card daemon.
//!
//! browsers cannot touch usb ccid readers (`class 0x0b`), which is the whole
//! reason this is a native app. pc/sc gives us one api across winscard,
//! cryptotokenkit and pcscd.

use std::ffi::CString;

use pcsc::{Context, Scope, ShareMode, Protocols};
use serde::Serialize;

use super::error::{EuiccError, EuiccResult};

/// the isd-r application id, byte for byte the one lpac uses (`euicc.c`). every
/// gsma compliant euicc answers it, which is how we tell a talk-e card apart
/// from an old bank card left in the reader.
const ISD_R_AID: [u8; 16] = [
    0xa0, 0x00, 0x00, 0x05, 0x59, 0x10, 0x10, 0xff, 0xff, 0xff, 0xff, 0x89, 0x00, 0x00, 0x01, 0x00,
];

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReaderInfo {
    pub name: String,
    /// "usb-ccid" for a plug-in reader, "builtin" for a laptop's own slot
    pub kind: String,
    /// true when the reader has a card seated and it answers as an euicc
    pub has_card: bool,
}

/// every reader the daemon knows about, with a cheap isd-r probe.
pub fn list_readers() -> EuiccResult<Vec<ReaderInfo>> {
    let ctx = Context::establish(Scope::User)?;
    let mut buffer = [0u8; 4096];
    let names: Vec<String> = ctx
        .list_readers(&mut buffer)?
        .map(|name| name.to_string_lossy().into_owned())
        .collect();

    if names.is_empty() {
        return Ok(Vec::new());
    }

    let mut readers = Vec::with_capacity(names.len());
    for name in names {
        let has_card = match probe(&ctx, &name) {
            Ok(ok) => ok,
            Err(EuiccError::Pcsc(_)) => false,
            Err(_) => false,
        };
        let kind = if name.to_lowercase().contains("integrated") || name.to_lowercase().contains("builtin") {
            "builtin"
        } else {
            "usb-ccid"
        };
        readers.push(ReaderInfo { name, kind: kind.to_string(), has_card });
    }
    Ok(readers)
}

/// select the isd-r aid and see whether the card returns a usable response.
pub fn probe(ctx: &Context, reader: &str) -> EuiccResult<bool> {
    let name = CString::new(reader).map_err(|_| EuiccError::UnknownReader(reader.to_string()))?;
    let card = match ctx.connect(&name, ShareMode::Shared, Protocols::ANY) {
        Ok(card) => card,
        Err(pcsc::Error::NoSmartcard) => return Ok(false),
        Err(e) => return Err(EuiccError::Pcsc(e)),
    };

    let mut apdu = Vec::with_capacity(5 + ISD_R_AID.len());
    apdu.extend_from_slice(&[0x00, 0xa4, 0x04, 0x00, ISD_R_AID.len() as u8]);
    apdu.extend_from_slice(&ISD_R_AID);

    let mut response = [0u8; 258];
    let reply = card.transmit(&apdu, &mut response)?;
    if reply.len() < 2 {
        return Ok(false);
    }
    let status = u16::from_be_bytes([reply[reply.len() - 2], reply[reply.len() - 1]]);
    // 9000 is a clean select; 61xx means the card has data waiting, still a hit
    Ok(status == 0x9000 || (status & 0xff00) == 0x6100)
}

/// does this reader name exist right now?
pub fn ensure_reader(reader: &str) -> EuiccResult<()> {
    let ctx = Context::establish(Scope::User)?;
    let mut buffer = [0u8; 4096];
    let found = ctx
        .list_readers(&mut buffer)?
        .any(|name| name.to_string_lossy() == reader);
    if found {
        Ok(())
    } else {
        Err(EuiccError::UnknownReader(reader.to_string()))
    }
}
