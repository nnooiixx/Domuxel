//! Parametric model of a home interior: the single source of truth of Domuxel.
//!
//! Units are metres. Plan coordinates are `[x, y]`, `z` points up.
//! AI models never write geometry directly: they propose [`Command`]s,
//! which are validated before they change a [`Project`].

pub mod ai;
pub mod capture;
pub mod command;
pub mod demo;
mod fixtures;
pub mod glb;
pub mod mesh;
pub mod model;
pub mod plan;
pub mod query;
pub mod scan;
pub mod validate;

pub use command::{Command, Project};
pub use model::*;

#[derive(Debug, thiserror::Error, PartialEq)]
pub enum Error {
    #[error("unknown id: {0}")]
    UnknownId(String),
    #[error("invalid model: {0}")]
    Invalid(String),
    #[error("invalid JSON: {0}")]
    Json(String),
}

pub type Result<T> = std::result::Result<T, Error>;
