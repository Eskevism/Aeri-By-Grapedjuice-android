//! Reverb ported from upstream `ytm-rs/src/audio/reverb.rs`: Freeverb (Jezar's, public
//! domain), eight damped combs per side into four all-passes, the right side a little
//! longer than the left. The UI sets `ReverbParams`; `Reverb::process` adds the room to
//! a frame. Turning it up or down glides over `RAMP_MS`; at 0% it costs nothing.

use std::sync::Arc;
use std::sync::atomic::{AtomicU32, Ordering};

/// How long it rings: about a second, two and three.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum RoomSize {
    #[default]
    Room,
    Hall,
    BigHall,
}

impl RoomSize {
    pub const ALL: [Self; 3] = [Self::Room, Self::Hall, Self::BigHall];

    pub fn label(self) -> &'static str {
        match self {
            Self::Room => "Room",
            Self::Hall => "Hall",
            Self::BigHall => "Big hall",
        }
    }

    pub fn key(self) -> &'static str {
        match self {
            Self::Room => "room",
            Self::Hall => "hall",
            Self::BigHall => "big_hall",
        }
    }

    pub fn from_key(key: &str) -> Self {
        Self::ALL
            .into_iter()
            .find(|r| r.key() == key)
            .unwrap_or_default()
    }

    fn feedback_damp(self) -> (f32, f32) {
        match self {
            Self::Room => (0.80, 0.35),
            Self::Hall => (0.88, 0.25),
            Self::BigHall => (0.93, 0.2),
        }
    }
}

/// What the UI wants, read by the device thread: amount 0..100 and the room.
#[derive(Default)]
pub struct ReverbParams(AtomicU32);

impl ReverbParams {
    pub fn set(&self, amount: u8, room: RoomSize) {
        self.0
            .store(amount.min(100) as u32 | (room as u32) << 8, Ordering::Relaxed);
    }
}

const COMBS: [usize; 8] = [1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617];
const ALLPASSES: [usize; 4] = [556, 441, 341, 225];
const SPREAD: usize = 23;
const INPUT_GAIN: f32 = 0.015;
const NOT_DENORMAL: f32 = 1e-20;
const MAX_WET: f32 = 0.6;
const DRY_DIP: f32 = 0.25;
const RAMP_MS: f32 = 50.0;

struct Comb {
    line: Vec<f32>,
    at: usize,
    store: f32,
}

impl Comb {
    fn new(len: usize) -> Self {
        Self {
            line: vec![0.0; len],
            at: 0,
            store: 0.0,
        }
    }

    fn run(&mut self, input: f32, feedback: f32, damp: f32) -> f32 {
        let out = self.line[self.at];
        self.store = out + (self.store - out) * damp;
        self.line[self.at] = input + self.store * feedback;
        self.at = if self.at + 1 == self.line.len() {
            0
        } else {
            self.at + 1
        };
        out
    }
}

struct Allpass {
    line: Vec<f32>,
    at: usize,
}

impl Allpass {
    fn new(len: usize) -> Self {
        Self {
            line: vec![0.0; len],
            at: 0,
        }
    }

    fn run(&mut self, input: f32) -> f32 {
        let delayed = self.line[self.at];
        self.line[self.at] = input + delayed * 0.5;
        self.at = if self.at + 1 == self.line.len() {
            0
        } else {
            self.at + 1
        };
        delayed - input
    }
}

struct Side {
    combs: [Comb; 8],
    allpasses: [Allpass; 4],
}

impl Side {
    fn new(scale: f64, spread: usize) -> Self {
        let len = |n: usize| (((n + spread) as f64 * scale).round() as usize).max(1);
        Self {
            combs: COMBS.map(|n| Comb::new(len(n))),
            allpasses: ALLPASSES.map(|n| Allpass::new(len(n))),
        }
    }

    fn run(&mut self, input: f32, feedback: f32, damp: f32) -> f32 {
        let wet = self.combs.iter_mut().map(|c| c.run(input, feedback, damp)).sum();
        self.allpasses.iter_mut().fold(wet, |s, a| a.run(s))
    }
}

pub struct Reverb {
    params: Arc<ReverbParams>,
    bits: u32,
    scale: f64,
    step: f32,
    want: f32,
    mix: f32,
    feedback: f32,
    damp: f32,
    sides: Option<Box<[Side; 2]>>,
}

impl Reverb {
    pub fn new(params: Arc<ReverbParams>, rate: u32) -> Self {
        let rate = rate.max(1);
        let mut r = Self {
            params,
            bits: u32::MAX,
            scale: rate as f64 / 44_100.0,
            step: MAX_WET / (rate as f32 * RAMP_MS / 1000.0).max(1.0),
            want: 0.0,
            mix: 0.0,
            feedback: 0.0,
            damp: 0.0,
            sides: None,
        };
        r.read(r.params.0.load(Ordering::Relaxed));
        r.mix = r.want;
        r
    }

    fn read(&mut self, bits: u32) {
        self.bits = bits;
        self.want = (bits & 0xff).min(100) as f32 / 100.0 * MAX_WET;
        let room = RoomSize::ALL
            .get((bits >> 8 & 0xff) as usize)
            .copied()
            .unwrap_or_default();
        (self.feedback, self.damp) = room.feedback_damp();
    }

    /// Adds the room to a frame. False when it is off and done: the frame is unchanged.
    pub fn process(&mut self, frame: &mut [f32]) -> bool {
        let bits = self.params.0.load(Ordering::Relaxed);
        if bits != self.bits {
            self.read(bits);
        }
        if self.mix != self.want {
            self.mix = if self.mix < self.want {
                (self.mix + self.step).min(self.want)
            } else {
                (self.mix - self.step).max(self.want)
            };
        }
        if self.mix == 0.0 {
            self.sides = None;
            return false;
        }
        let (l, r) = match *frame {
            [m] => (m, m),
            [l, r, ..] => (l, r),
            [] => return false,
        };
        let input = (l + r) * INPUT_GAIN + NOT_DENORMAL;
        let (scale, feedback, damp) = (self.scale, self.feedback, self.damp);
        let sides = self
            .sides
            .get_or_insert_with(|| Box::new([Side::new(scale, 0), Side::new(scale, SPREAD)]));
        let wet = [
            sides[0].run(input, feedback, damp),
            sides[1].run(input, feedback, damp),
        ];
        let dry = 1.0 - DRY_DIP * self.mix / MAX_WET;
        match frame {
            [m] => *m = *m * dry + self.mix * (wet[0] + wet[1]) * 0.5,
            [l, r, ..] => {
                *l = *l * dry + self.mix * wet[0];
                *r = *r * dry + self.mix * wet[1];
            }
            [] => {}
        }
        true
    }
}
