//! Audio DSP building blocks ported from upstream `ytm-rs/src/audio/`:
//! - `limiter`: look-ahead brickwall limiter to stop clipping when EQ/bass boosts.
//! - `reverb`: Freeverb (8 damped combs + 4 all-passes per side).
//! - `spectrum`: 24-band log-spaced spectrum analyzer for the Now Playing visualizer.
//! - `tempo`: playback speed / pitch control helpers and fallback resampler.

pub mod limiter;
pub mod reverb;
pub mod spectrum;
pub mod tempo;
