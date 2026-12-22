//! Playback speed and pitch control ported from upstream `ytm-rs/src/audio/tempo.rs`.
//!
//! On Android, Media3's `PlaybackParameters(speed, pitch)` runs Sonic time-stretching
//! in the player pipeline using the values computed here. `Speed` stores the listener's
//! speed, keep-pitch flag and transpose as lock-free atomics shared across playback.
//! `resample_interleaved` is a clean fallback resampler for offline processing.

use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};

pub const MIN_SPEED: f32 = 0.5;
pub const MAX_SPEED: f32 = 2.0;
/// Transpose, in semitones either way: an octave.
pub const MAX_SEMITONES: i32 = 12;

/// How much higher (above 1) or lower `semitones` make the song: exactly 1 at 0.
pub fn pitch_ratio(semitones: i32) -> f32 {
    2f64.powf(semitones.clamp(-MAX_SEMITONES, MAX_SEMITONES) as f64 / 12.0) as f32
}

/// The lowest transpose that is heard as asked at `speed` while keeping the pitch.
pub fn lowest_semitones(speed: f32, keep_pitch: bool) -> i32 {
    if !keep_pitch {
        return -MAX_SEMITONES;
    }
    let speed = speed.clamp(MIN_SPEED, MAX_SPEED);
    let lowest = (12.0 * (speed / MAX_SPEED).log2() - 0.05).ceil() as i32;
    lowest.clamp(-MAX_SEMITONES, 0)
}

/// The listener's speed and pitch, read by the playback pipeline.
pub struct Speed {
    /// f32 bits.
    bits: AtomicU32,
    keep_pitch: AtomicBool,
    /// The transpose, as a ratio (f32 bits): 1 leaves it.
    pitch: AtomicU32,
}

impl Default for Speed {
    fn default() -> Self {
        Self {
            bits: AtomicU32::new(1f32.to_bits()),
            keep_pitch: AtomicBool::new(true),
            pitch: AtomicU32::new(1f32.to_bits()),
        }
    }
}

impl Speed {
    /// Rounded, so slider steps land exactly on 1x, which costs nothing.
    pub fn set(&self, speed: f32) {
        let speed = (speed.clamp(MIN_SPEED, MAX_SPEED) * 1000.0).round() / 1000.0;
        self.bits.store(speed.to_bits(), Ordering::Relaxed);
    }

    pub fn get(&self) -> f32 {
        f32::from_bits(self.bits.load(Ordering::Relaxed))
    }

    /// Faster or slower without sounding higher or lower; off, like a record.
    pub fn set_keep_pitch(&self, on: bool) {
        self.keep_pitch.store(on, Ordering::Relaxed);
    }

    pub fn keeps_pitch(&self) -> bool {
        self.keep_pitch.load(Ordering::Relaxed)
    }

    /// Higher or lower by `semitones`, at any speed.
    pub fn set_pitch(&self, semitones: i32) {
        self.pitch.store(pitch_ratio(semitones).to_bits(), Ordering::Relaxed);
    }

    pub fn pitch(&self) -> f32 {
        f32::from_bits(self.pitch.load(Ordering::Relaxed))
    }

    /// What the song goes through: a stretch by the first, then a resample by the
    /// second. Together they make the speed's tempo at the pitch asked for.
    pub fn stages(&self) -> (f32, f32) {
        let speed = self.get();
        let resample = if self.keeps_pitch() { 1.0 } else { speed } * self.pitch();
        let resample = resample.max(speed / MAX_SPEED);
        (speed / resample, resample)
    }
}

/// Resamples interleaved f32 audio by `ratio` (>1 = faster and higher) using linear
/// interpolation. Keeps every channel aligned.
pub fn resample_interleaved(input: &[f32], channels: u16, ratio: f32) -> Vec<f32> {
    let ch = channels.max(1) as usize;
    if ch == 0 || input.len() < ch {
        return Vec::new();
    }
    let ratio = ratio.clamp(0.25, 4.0) as f64;
    let in_frames = input.len() / ch;
    let out_frames = ((in_frames as f64) / ratio).floor() as usize;
    let mut out = Vec::with_capacity(out_frames * ch);
    for i in 0..out_frames {
        let pos = i as f64 * ratio;
        let i0 = pos.floor() as usize;
        let frac = (pos - i0 as f64) as f32;
        let i1 = (i0 + 1).min(in_frames - 1);
        for c in 0..ch {
            let a = input[i0 * ch + c];
            let b = input[i1 * ch + c];
            out.push(a + (b - a) * frac);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn speed_clamps_and_pitch_ratios_are_octaves() {
        let s = Speed::default();
        s.set(4.0);
        assert_eq!(s.get(), 2.0);
        assert!((pitch_ratio(12) - 2.0).abs() < 0.001);
        assert!((pitch_ratio(-12) - 0.5).abs() < 0.001);
    }

    #[test]
    fn resampler_halves_frame_count_at_double_speed() {
        let input = vec![0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0];
        let out = resample_interleaved(&input, 2, 2.0);
        assert_eq!(out.len(), 4);
    }
}
