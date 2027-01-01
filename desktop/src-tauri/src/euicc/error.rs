use thiserror::Error;

#[derive(Debug, Error)]
pub enum EuiccError {
    #[error("no smart card reader is plugged in")]
    NoReader,

    #[error("reader '{0}' is gone")]
    UnknownReader(String),

    #[error("no card in the reader, or the card is not seated")]
    NoCard,

    #[error("smart card daemon: {0}")]
    Pcsc(#[from] pcsc::Error),

    #[error("lpac is not installed (set TALKE_LPAC_BIN or put lpac on PATH)")]
    LpacMissing,

    #[error("lpac: {0}")]
    Lpac(String),

    #[error("this reader holds a card that does not answer as an euicc")]
    NotEuicc,

    #[error("could not read lpac output: {0}")]
    Parse(String),

    #[error(transparent)]
    Io(#[from] std::io::Error),
}

pub type EuiccResult<T> = std::result::Result<T, EuiccError>;
