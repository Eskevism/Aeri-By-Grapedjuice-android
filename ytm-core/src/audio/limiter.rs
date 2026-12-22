//! Peak limiter ported from upstream `ytm-rs/src/audio/limiter.rs`.
//!
//! Holds peaks at -1 dBFS and lets go over about 100 ms. It looks `LOOKAHEAD_MS`
//! ahead (the output runs that much behind), so it is already turned down by the
//! time a peak gets out. Below the ceiling it changes nothing.

use std::collections::VecDeque;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

/// Peaks are held here: -1 dBFS, leaving room for the device's own resampling.
const CEILING: f32 = 0.891;
/// How far ahead it looks, in ms (and how far the output runs behind).
pub const LOOKAHEAD_MS: u32 = 2;
/// How quickly it lets go once the peaks have passed.
const RELEASE_MS: f32 = 100.0;

pub struct Limiter {
    /// Off, it passes everything through, the same lookahead behind.
    on: Arc<AtomicBool>,
    /// On as well before this frame: the stage before it turns peaks up (balance,
    /// crossfeed), and what it turned up is still in the lookahead after it stops.
    boost_until: u64,
    channels: usize,
    /// The last `lookahead` frames, interleaved; the oldest is the next out.
    delay: Vec<f32>,
    at: usize,
    /// The peaks of the frames in `delay`, in falling order from the oldest.
    peaks: VecDeque<(u64, f32)>,
    frame: u64,
    lookahead: u64,
    /// The loudest sample of the frame coming in.
    peak: f32,
    idle: bool,
    gain: f32,
    attack: f32,
    release: f32,
}

impl Limiter {
    pub fn new(on: Arc<AtomicBool>, sample_rate: u32, channels: u16) -> Self {
        let rate = sample_rate.max(8000);
        let channels = channels.max(1) as usize;
        let lookahead = (rate as u64 * LOOKAHEAD_MS as u64 / 1000).max(2);
        let attack = 1.0 - (-6.0 / (lookahead - 1) as f32).exp();
        let release = 1.0 - (-1000.0 / (RELEASE_MS * rate as f32)).exp();
        Self {
            on,
            boost_until: 0,
            channels,
            delay: vec![0.0; lookahead as usize * channels],
            at: 0,
            peaks: VecDeque::new(),
            frame: 0,
            lookahead,
            peak: 0.0,
            idle: false,
            gain: 1.0,
            attack,
            release,
        }
    }

    /// On as well for the frame about to come in, and until it is out.
    pub fn boost(&mut self) {
        self.boost_until = self.frame + self.lookahead + 1;
    }

    /// One sample in (channel `channel` of the frame), the one from `LOOKAHEAD_MS`
    /// earlier out.
    pub fn process(&mut self, s: f32, channel: usize) -> f32 {
        if channel == 0 && self.idle && self.active() {
            self.rebuild_peaks();
        }
        let out = std::mem::replace(&mut self.delay[self.at], s);
        self.at = (self.at + 1) % self.delay.len();
        if !self.idle {
            self.peak = self.peak.max(s.abs());
        }
        if channel + 1 >= self.channels {
            self.end_frame();
        }
        (out * self.gain).clamp(-1.0, 1.0)
    }

    fn active(&self) -> bool {
        self.frame < self.boost_until || self.on.load(Ordering::Relaxed)
    }

    fn end_frame(&mut self) {
        if self.idle {
            self.frame += 1;
            return;
        }
        let peak = std::mem::take(&mut self.peak);
        self.push_peak(self.frame, peak);
        while self
            .peaks
            .front()
            .is_some_and(|&(f, _)| f + self.lookahead <= self.frame)
        {
            self.peaks.pop_front();
        }
        self.frame += 1;
        let active = self.active();
        let loudest = self.peaks.front().map_or(0.0, |&(_, p)| p);
        let want = if active && loudest > CEILING {
            CEILING / loudest
        } else {
            1.0
        };
        let k = if want < self.gain {
            self.attack
        } else {
            self.release
        };
        let next = self.gain + (want - self.gain) * k;
        self.gain = if want == 1.0 && next == self.gain {
            1.0
        } else {
            next
        };
        if !active && self.gain == 1.0 {
            self.idle = true;
            self.peaks.clear();
        }
    }

    fn push_peak(&mut self, frame: u64, peak: f32) {
        while self.peaks.back().is_some_and(|&(_, p)| p <= peak) {
            self.peaks.pop_back();
        }
        self.peaks.push_back((frame, peak));
    }

    /// `peaks` again from the frames in `delay`, oldest (the next out) first.
    fn rebuild_peaks(&mut self) {
        self.idle = false;
        self.peaks.clear();
        let len = self.delay.len();
        for k in 0..self.lookahead {
            let Some(frame) = (self.frame + k).checked_sub(self.lookahead) else {
                continue;
            };
            let start = self.at + k as usize * self.channels;
            let peak = (0..self.channels)
                .map(|c| self.delay[(start + c) % len].abs())
                .fold(0.0, f32::max);
            self.push_peak(frame, peak);
        }
    }
}
