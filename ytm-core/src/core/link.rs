//! Re-exports the shared link parser from `crate::link` so existing callers in
//! `core::` keep working while Android-specific services are parsed in one place.

pub use crate::link::*;
