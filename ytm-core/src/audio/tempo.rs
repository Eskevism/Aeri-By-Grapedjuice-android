//! Playback speed and pitch, ported in full from upstream `ytm-rs/src/audio/tempo.rs`.
//!
//! With `keep_pitch` on (the default), the song is time-stretched by WSOLA: short
//! overlapping Hann windows are laid down closer together or further apart, each taken
//! from near where it should be so it lines up with the last (normalized
//! cross-correlation search), so tempo changes and pitch does not. Without it the song
//! is resampled through a Blackman-windowed sinc filter, like a record played faster.
//! Transpose stretches by `speed / pitch` then resamples by `pitch`, keeping tempo.
//!
//! Android's Media3 player runs the same WSOLA (Sonic) through `PlaybackParameters`;
//! this module exposes the complete reference engine for offline/stream processing
//! (`Tempo`, `process_all`) and the shared lock-free `Speed` settings.

use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};

pub const MIN_SPEED: f32 = 0.5;
pub const MAX_SPEED: f32 = 2.0;
/// Transpose, in semitones either way: an octave.
pub const MAX_SEMITONES: i32 = 12;
/// The most the resampler ever shifts by.
const MAX_RATIO: f32 = MAX_SPEED * 2.0;

/// The listener's speed and pitch, read by every song's `Tempo`.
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

/// How much higher (above 1) or lower `semitones` make the song: exactly 1 at 0.
pub fn pitch_ratio(semitones: i32) -> f32 {
    2f64.powf(semitones.clamp(-MAX_SEMITONES, MAX_SEMITONES) as f64 / 12.0) as f32
}

/// The lowest transpose heard as asked at `speed` while keeping the pitch.
pub fn lowest_semitones(speed: f32, keep_pitch: bool) -> i32 {
    if !keep_pitch {
        return -MAX_SEMITONES;
    }
    let speed = speed.clamp(MIN_SPEED, MAX_SPEED);
    let lowest = (12.0 * (speed / MAX_SPEED).log2() - 0.05).ceil() as i32;
    lowest.clamp(-MAX_SEMITONES, 0)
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

    pub fn set_keep_pitch(&self, on: bool) {
        self.keep_pitch.store(on, Ordering::Relaxed);
    }

    pub fn keeps_pitch(&self) -> bool {
        self.keep_pitch.load(Ordering::Relaxed)
    }

    pub fn set_pitch(&self, semitones: i32) {
        self.pitch
            .store(pitch_ratio(semitones).to_bits(), Ordering::Relaxed);
    }

    pub fn pitch(&self) -> f32 {
        f32::from_bits(self.pitch.load(Ordering::Relaxed))
    }

    /// What the song goes through: a stretch by the first (tempo alone), then a
    /// resample by the second (tempo and pitch, like a record).
    pub fn stages(&self) -> (f32, f32) {
        let speed = self.get();
        let resample = if self.keeps_pitch() { 1.0 } else { speed } * self.pitch();
        let resample = resample.max(speed / MAX_SPEED);
        (speed / resample, resample)
    }
}

/// Each window the stretch lays down, in seconds; they overlap by half.
const STRETCH_WINDOW: f64 = 0.02;
/// How far either side of where a window should come from it may be taken from.
const STRETCH_SEARCH: f64 = 0.015;
/// Every this many frames and offsets in the rough first search.
const COARSE: usize = 4;

struct Stretch {
    n: usize,
    h: usize,
    s: usize,
    hann: Vec<f32>,
    tail: Vec<f32>,
    natural: usize,
    on: bool,
}

impl Stretch {
    fn new(rate: u32, ch: usize) -> Self {
        let n = ((rate as f64 * STRETCH_WINDOW) as usize).max(64) & !1;
        let s = (rate as f64 * STRETCH_SEARCH) as usize;
        let hann = (0..n)
            .map(|i| (0.5 - 0.5 * (std::f64::consts::TAU * i as f64 / n as f64).cos()) as f32)
            .collect();
        Self {
            n,
            h: n / 2,
            s,
            hann,
            tail: vec![0.0; n / 2 * ch],
            natural: 0,
            on: false,
        }
    }

    fn pad(&self) -> usize {
        2 * (self.n + self.s)
    }
}

/// Zero crossings of the resampling filter on each side.
const ZEROS: f64 = 8.0;
/// Points per frame in the filter's table.
const RES: usize = 64;

/// A windowed-sinc low-pass to resample through.
struct Kernel {
    ratio: f32,
    half: usize,
    table: Vec<f32>,
}

impl Kernel {
    fn new() -> Self {
        let widest = ZEROS / (0.95 / MAX_RATIO as f64);
        let mut k = Self {
            ratio: 0.0,
            half: 0,
            table: Vec::with_capacity((widest * RES as f64).ceil() as usize + 2),
        };
        k.set(1.0);
        k
    }

    fn set(&mut self, ratio: f32) {
        let cutoff = (1.0 / ratio as f64).min(1.0) * 0.95;
        let width = ZEROS / cutoff;
        let sinc = |x: f64| {
            if x == 0.0 {
                1.0
            } else {
                (std::f64::consts::PI * x).sin() / (std::f64::consts::PI * x)
            }
        };
        let window = |x: f64| {
            let u = std::f64::consts::PI * x / width;
            0.42 + 0.5 * u.cos() + 0.08 * (2.0 * u).cos()
        };
        self.table.clear();
        let count = (width * RES as f64).ceil() as usize + 1;
        self.table.extend(
            (0..=count)
                .map(|i| i as f64 / RES as f64)
                .map(|x| {
                    (if x < width {
                        cutoff * sinc(cutoff * x) * window(x)
                    } else {
                        0.0
                    }) as f32
                }),
        );
        self.ratio = ratio;
        self.half = width.ceil() as usize;
    }

    fn at(&self, x: f64) -> f32 {
        let p = x.abs() * RES as f64;
        let i = p as usize;
        match (self.table.get(i), self.table.get(i + 1)) {
            (Some(a), Some(b)) => a + (b - a) * (p - i as f64) as f32,
            _ => 0.0,
        }
    }
}

/// Frames kept before the one going out, for the filter to reach back over.
const HISTORY: usize = 48;
const _: () = assert!(
    HISTORY as f64 > ZEROS / (0.95 / MAX_RATIO as f64) + 1.0,
    "HISTORY must cover the filter at MAX_RATIO"
);
/// Frames read from the song at a time.
const CHUNK: usize = 256;
/// Frames played before letting go of them.
const DRAIN: usize = 8192;
/// Frames worked out at a time.
const BLOCK: usize = 1024;

/// A source of interleaved f32 frames.
pub trait PcmSource {
    fn channels(&self) -> u16;
    fn sample_rate(&self) -> u32;
    fn read_into(&mut self, buf: &mut Vec<f32>, max_samples: usize) -> bool;
}

/// A slice of interleaved f32 samples as a `PcmSource`.
pub struct SliceSource<'a> {
    data: &'a [f32],
    pos: usize,
    channels: u16,
    rate: u32,
}

impl<'a> SliceSource<'a> {
    pub fn new(data: &'a [f32], channels: u16, sample_rate: u32) -> Self {
        Self {
            data,
            pos: 0,
            channels: channels.max(1),
            rate: sample_rate.max(1),
        }
    }
}

impl PcmSource for SliceSource<'_> {
    fn channels(&self) -> u16 {
        self.channels
    }

    fn sample_rate(&self) -> u32 {
        self.rate
    }

    fn read_into(&mut self, buf: &mut Vec<f32>, max_samples: usize) -> bool {
        let before = buf.len();
        let take = max_samples.min(self.data.len().saturating_sub(self.pos));
        buf.extend_from_slice(&self.data[self.pos..self.pos + take]);
        self.pos += take;
        // A last frame missing some of its channels is padded with silence.
        let ch = self.channels as usize;
        let rem = buf.len() % ch;
        if rem != 0 {
            buf.resize(buf.len() + (ch - rem), 0.0);
        }
        buf.len() > before
    }
}

/// A song at the listener's speed and pitch, counting the song's own clock in ms.
pub struct Tempo<S: PcmSource> {
    inner: S,
    speed: Arc<Speed>,
    channels: u16,
    rate: u32,
    pos: Arc<AtomicU64>,
    buf: Vec<f32>,
    first: i64,
    t: f64,
    end: Option<usize>,
    stretch: Stretch,
    mid: Vec<f32>,
    mid_ms: Vec<f64>,
    mid_t: f64,
    mid_end: Option<usize>,
    kernel: Kernel,
    out: Vec<f32>,
    out_ms: Vec<u64>,
    out_pos: usize,
}

impl<S: PcmSource> Tempo<S> {
    /// `inner` starts at `at_ms` into the song; `pos` follows where it is up to.
    pub fn new(inner: S, speed: Arc<Speed>, at_ms: u64, pos: Arc<AtomicU64>) -> Self {
        let (channels, rate) = (inner.channels().max(1), inner.sample_rate().max(1));
        let ch = channels as usize;
        let stretch = Stretch::new(rate, ch);
        let reach = 4 * (stretch.n + stretch.s) + stretch.pad();
        let mut t = Self {
            inner,
            speed,
            channels,
            rate,
            pos,
            buf: Vec::with_capacity((DRAIN + CHUNK + 4 * HISTORY + reach) * ch),
            first: 0,
            t: 0.0,
            end: None,
            mid: Vec::with_capacity((DRAIN + CHUNK + 4 * HISTORY + stretch.n) * ch),
            mid_ms: Vec::with_capacity(DRAIN + CHUNK + 4 * HISTORY + stretch.n),
            mid_t: 0.0,
            mid_end: None,
            kernel: Kernel::new(),
            out: Vec::with_capacity(BLOCK * ch),
            stretch,
            out_ms: Vec::with_capacity(BLOCK),
            out_pos: 0,
        };
        t.reset(at_ms);
        t
    }

    fn ch(&self) -> usize {
        self.channels as usize
    }

    fn reset(&mut self, at_ms: u64) {
        let ch = self.ch();
        self.buf.clear();
        self.buf.resize(HISTORY * ch, 0.0);
        let at_secs = at_ms as f64 / 1000.0;
        self.first = (at_secs * self.rate as f64).round() as i64 - HISTORY as i64;
        self.t = HISTORY as f64;
        self.end = None;
        self.stretch.on = false;
        self.mid.clear();
        self.mid.resize(HISTORY * ch, 0.0);
        self.mid_ms.clear();
        self.mid_ms.resize(HISTORY, at_ms as f64);
        self.mid_t = HISTORY as f64;
        self.mid_end = None;
        self.pos.store(at_ms, Ordering::Relaxed);
        self.fill();
    }

    fn frames(&self) -> usize {
        self.buf.len() / self.ch()
    }

    fn mid_frames(&self) -> usize {
        self.mid.len() / self.ch()
    }

    fn read(&mut self) -> bool {
        let (before, ch) = (self.buf.len(), self.ch());
        self.inner.read_into(&mut self.buf, CHUNK * ch);
        self.buf.resize(self.buf.len().next_multiple_of(ch), 0.0);
        self.buf.len() > before
    }

    /// Works out the next block, empty once the song is over.
    fn fill(&mut self) {
        self.out.clear();
        self.out_ms.clear();
        self.out_pos = 0;
        while self.out_ms.len() < BLOCK && self.next_frame() {}
    }

    fn stretched(&mut self) -> bool {
        let (stretch, _) = self.speed.stages();
        if stretch != 1.0 {
            return self.stretch_hop(stretch);
        }
        if std::mem::take(&mut self.stretch.on) {
            self.t = self.stretch.natural as f64;
        }
        self.pass_frames()
    }

    fn pass_frames(&mut self) -> bool {
        self.t = self.t.round();
        let from = self.t as usize;
        self.read_to(from + 1);
        let have = self.end.unwrap_or_else(|| self.frames());
        if from >= have {
            return false;
        }
        let (ch, to) = (self.ch(), have.min(from + CHUNK));
        self.mid.extend_from_slice(&self.buf[from * ch..to * ch]);
        let (first, rate) = (self.first as f64, self.rate as f64);
        self.mid_ms
            .extend((from..to).map(|f| (first + f as f64) * 1000.0 / rate));
        self.t = to as f64;
        let done = to.saturating_sub(HISTORY);
        if done >= DRAIN {
            self.buf.drain(..done * ch);
            self.t -= done as f64;
            self.first += done as i64;
            self.end = self.end.map(|e| e - done);
        }
        true
    }

    fn mid_to(&mut self, need: usize) {
        while self.mid_frames() < need && self.mid_end.is_none() {
            if !self.stretched() {
                let n = self.mid_frames();
                self.mid_end = Some(n);
                let last = self.mid_ms.last().copied().unwrap_or(0.0);
                self.mid.resize(self.mid.len() + HISTORY * self.ch(), 0.0);
                self.mid_ms.resize(n + HISTORY, last);
            }
        }
    }

    fn read_to(&mut self, need: usize) {
        while self.frames() < need && self.end.is_none() {
            if !self.read() {
                self.end = Some(self.frames());
                let pad = HISTORY.max(self.stretch.pad());
                self.buf.resize(self.buf.len() + pad * self.ch(), 0.0);
            }
        }
    }

    fn stretch_hop(&mut self, speed: f32) -> bool {
        let (ch, n, h, s) = (self.ch(), self.stretch.n, self.stretch.h, self.stretch.s);
        let target = self.t.round() as usize;
        if !self.stretch.on {
            self.read_to(target + n + 1);
            self.stretch.natural = target;
            for j in 0..h {
                for c in 0..ch {
                    self.stretch.tail[j * ch + c] = self
                        .buf
                        .get((target + j) * ch + c)
                        .copied()
                        .unwrap_or(0.0)
                        * self.stretch.hann[h + j];
                }
            }
            self.stretch.on = true;
        }
        let natural = self.stretch.natural;
        self.read_to(target.max(natural) + s + n + 1);
        if self.end.is_some_and(|end| target >= end) {
            return false;
        }
        let best = self.line_up(target, natural);
        let st = &mut self.stretch;
        for j in 0..h {
            for c in 0..ch {
                let k = j * ch + c;
                self.mid
                    .push(st.tail[k] + self.buf[(best + j) * ch + c] * st.hann[j]);
                st.tail[k] = self.buf[(best + h + j) * ch + c] * st.hann[h + j];
            }
        }
        let rate = self.rate as f64;
        let (first, t) = (self.first as f64, self.t);
        self.mid_ms
            .extend((0..h).map(|j| (first + t + j as f64 * speed as f64) * 1000.0 / rate));
        self.t += h as f64 * speed as f64;
        self.stretch.natural = best + h;
        let done = (self.t as usize)
            .min(self.stretch.natural)
            .saturating_sub(s + HISTORY);
        if done >= DRAIN {
            self.buf.drain(..done * ch);
            self.t -= done as f64;
            self.first += done as i64;
            self.end = self.end.map(|e| e - done);
            self.stretch.natural -= done;
        }
        true
    }

    fn line_up(&self, target: usize, natural: usize) -> usize {
        let (ch, n, s) = (self.ch(), self.stretch.n, self.stretch.s);
        let mono = |f: usize| -> f32 { self.buf[f * ch..(f + 1) * ch].iter().sum() };
        let score = |c: usize, step: usize| -> f32 {
            let (mut xc, mut e) = (0.0f32, 0.0f32);
            for i in (0..n).step_by(step) {
                let a = mono(c + i);
                xc += a * mono(natural + i);
                e += a * a;
            }
            if e > 1e-9 { xc / e.sqrt() } else { f32::MIN }
        };
        let (lo, hi) = (target.saturating_sub(s), target + s);
        let best_of = |from: usize, to: usize, by: usize, step: usize| {
            (from..=to)
                .step_by(by)
                .map(|c| (c, score(c, step)))
                .fold((target, f32::MIN), |b, x| if x.1 > b.1 { x } else { b })
        };
        let (rough, sc) = best_of(lo, hi, COARSE, COARSE);
        if sc == f32::MIN {
            return target;
        }
        best_of(
            rough.saturating_sub(COARSE - 1).max(lo),
            (rough + COARSE - 1).min(hi),
            1,
            1,
        )
        .0
    }

    fn next_frame(&mut self) -> bool {
        let (_, ratio) = self.speed.stages();
        if ratio == 1.0 {
            self.mid_t = self.mid_t.round();
        } else if self.kernel.ratio != ratio {
            self.kernel.set(ratio);
        }
        let half = if ratio == 1.0 { 0 } else { self.kernel.half };
        self.mid_to(self.mid_t as usize + half + 1);
        if self.mid_end.is_some_and(|end| self.mid_t >= end as f64) {
            return false;
        }
        let (ch, start, base) = (self.ch(), self.out.len(), self.mid_t as usize);
        if ratio == 1.0 {
            self.out
                .extend_from_slice(&self.mid[base * ch..(base + 1) * ch]);
        } else {
            self.out.resize(start + ch, 0.0);
            let frame = &mut self.out[start..];
            let mut sum = 0.0;
            for k in base + 1 - half..=base + half {
                let w = self.kernel.at(k as f64 - self.mid_t);
                sum += w;
                for (o, s) in frame.iter_mut().zip(&self.mid[k * ch..(k + 1) * ch]) {
                    *o += w * s;
                }
            }
            if sum != 0.0 {
                frame.iter_mut().for_each(|s| *s /= sum);
            }
        }
        let a = self.mid_ms[base];
        let b = self.mid_ms.get(base + 1).copied().unwrap_or(a);
        let ms = a + (b - a) * (self.mid_t - base as f64);
        self.out_ms.push(ms.max(0.0) as u64);
        self.mid_t += ratio as f64;
        let done = (self.mid_t as usize).saturating_sub(HISTORY);
        if done >= DRAIN {
            self.mid.drain(..done * ch);
            self.mid_ms.drain(..done);
            self.mid_t -= done as f64;
            self.mid_end = self.mid_end.map(|e| e - done);
        }
        true
    }

    /// One sample out; `None` once the song is over.
    pub fn next_sample(&mut self) -> Option<f32> {
        let sample = *self.out.get(self.out_pos)?;
        let ch = self.ch();
        if self.out_pos.is_multiple_of(ch) {
            self.pos
                .store(self.out_ms[self.out_pos / ch], Ordering::Relaxed);
        }
        self.out_pos += 1;
        if self.out_pos == self.out.len() {
            self.fill();
        }
        Some(sample)
    }

    /// Seeks to `at_ms` and drops buffered output.
    pub fn seek(&mut self, at_ms: u64) {
        self.reset(at_ms);
    }

    /// Runs the whole source through and returns every output sample.
    pub fn collect_all(mut self) -> Vec<f32> {
        let mut out = Vec::new();
        while let Some(s) = self.next_sample() {
            out.push(s);
        }
        out
    }

    pub fn channels(&self) -> u16 {
        self.channels
    }

    pub fn sample_rate(&self) -> u32 {
        self.rate
    }
}

/// Processes a whole interleaved buffer with the given speed/pitch settings.
pub fn process_all(
    samples: &[f32],
    channels: u16,
    sample_rate: u32,
    speed: f32,
    keep_pitch: bool,
    pitch_semitones: i32,
) -> Vec<f32> {
    let settings = Arc::new(Speed::default());
    settings.set(speed);
    settings.set_keep_pitch(keep_pitch);
    settings.set_pitch(pitch_semitones);
    let pos = Arc::new(AtomicU64::new(0));
    let source = SliceSource::new(samples, channels.max(1), sample_rate.max(8000));
    Tempo::new(source, settings, 0, pos).collect_all()
}

/// Resamples interleaved f32 audio by `ratio` (>1 = faster and higher) using linear
/// interpolation. Kept as a lightweight fallback.
pub fn resample_interleaved(input: &[f32], channels: u16, ratio: f32) -> Vec<f32> {
    let ch = channels.max(1) as usize;
    if input.len() < ch {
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
    fn at_normal_speed_samples_pass_through_untouched() {
        let input: Vec<f32> = (0..4800).map(|i| (i as f32 * 0.01).sin()).collect();
        let out = process_all(&input, 1, 48_000, 1.0, true, 0);
        assert_eq!(out.len(), input.len());
        assert!(out.iter().zip(&input).all(|(a, b)| (a - b).abs() < 1e-4));
    }
}
