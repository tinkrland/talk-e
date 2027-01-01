use thiserror::Error;

pub type Result<T> = std::result::Result<T, Error>;

#[derive(Debug, Error)]
pub enum Error {
    #[error("protocol version {got} is not supported (expected {expected})")]
    Version { got: u8, expected: u8 },

    #[error("malformed frame: {0}")]
    Frame(String),

    #[error("pairing rejected: {0}")]
    Pairing(String),

    #[error("decrypt failed, frame key or session is wrong")]
    Decrypt,

    #[error(transparent)]
    Json(#[from] serde_json::Error),
}
