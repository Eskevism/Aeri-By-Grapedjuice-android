//! Audio DSP building blocks ported from upstream `ytm-rs/src/audio/`:
//! - `eq`: 10-band peaking equalizer with least-squares curve fitting and headroom.
//! - `stereo`: headphone crossfeed, mono and balance.
//! - `limiter`: look-ahead brickwall limiter to stop clipping when EQ/bass boosts.
//! - `reverb`: Freeverb (8 damped combs + 4 all-passes per side).
//! - `spectrum`: 24-band log-spaced spectrum analyzer for the Now Playing visualizer.
//! - `tempo`: playback speed / pitch control helpers and fallback resampler.

pub mod eq;
pub mod limiter;
pub mod reverb;
pub mod spectrum;
pub mod stereo;
pub mod tempo;
