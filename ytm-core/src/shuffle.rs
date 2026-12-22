//! Dithered shuffle ported from upstream `ytm-core/src/ui/shuffle.rs` (Spotify's 2014
//! "dithered" shuffle): each artist's songs spread evenly across the queue instead of
//! landing back to back, and each artist's albums take turns among their own songs.

use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap};

use crate::ffi::types::Track;

/// Shuffles `tracks` for playback after `current` (which is not placed first).
pub fn shuffle_tracks(tracks: Vec<Track>, current: Option<&Track>) -> Vec<Track> {
    let seed = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_nanos() as u64);
    shuffle_with_seed(tracks, current, seed)
}

pub fn shuffle_with_seed(v: Vec<Track>, current: Option<&Track>, seed: u64) -> Vec<Track> {
    if v.len() <= 1 {
        return v;
    }
    let mut rng = Rng::new(seed);
    let artists = groups(v.iter().enumerate().map(|(i, t)| (i, artist_key(t))));
    let songs: Vec<Vec<usize>> = artists
        .iter()
        .map(|songs| {
            let mut albums = groups(songs.iter().map(|&i| (i, album_key(&v[i]))));
            for a in &mut albums {
                for j in (1..a.len()).rev() {
                    let k = rng.below(j + 1);
                    a.swap(j, k);
                }
            }
            merge(&albums, None, &mut rng)
        })
        .collect();
    let last = current
        .and_then(artist_key)
        .and_then(|k| {
            let g = artists
                .iter()
                .position(|s| artist_key(&v[s[0]]).as_ref() == Some(&k))?;
            Some((g, 1usize))
        });
    let order = merge(&songs, last, &mut rng);
    let mut old: Vec<Option<Track>> = v.into_iter().map(Some).collect();
    let mut out = Vec::with_capacity(old.len());
    for i in order {
        if let Some(track) = old.get_mut(i).and_then(Option::take) {
            out.push(track);
        }
    }
    // Safety net: never drop a track if the merge stopped early.
    for track in old.into_iter().flatten() {
        out.push(track);
    }
    out
}

fn merge(groups: &[Vec<usize>], last: Option<(usize, usize)>, rng: &mut Rng) -> Vec<usize> {
    let placed: Vec<Vec<(f64, usize)>> = groups.iter().map(|g| dither(g, rng)).collect();
    let n = placed.iter().map(Vec::len).sum::<usize>();
    if n == 0 {
        return Vec::new();
    }
    let ahead = |g: usize| last.filter(|l| l.0 == g).map_or(0, |l| l.1);
    let most = placed
        .iter()
        .enumerate()
        .map(|(g, q)| (q.len() + ahead(g)).div_ceil(n - q.len() + 1))
        .max()
        .unwrap_or(1)
        .max(1);
    let mut taken = vec![0usize; placed.len()];
    let left_in = |g: usize, taken: &[usize]| placed[g].len() - taken[g];
    let mut fronts: BinaryHeap<Reverse<Front>> = placed
        .iter()
        .enumerate()
        .filter(|(_, q)| !q.is_empty())
        .map(|(g, q)| {
            Reverse(Front {
                place: q[0].0,
                group: g,
                at: 0,
            })
        })
        .collect();
    let mut sizes: BinaryHeap<(usize, Reverse<usize>)> = placed
        .iter()
        .enumerate()
        .map(|(g, q)| (q.len(), Reverse(g)))
        .collect();
    let mut order = Vec::with_capacity(n);
    let mut last = last.map(|l| l.0);
    for left in (1..=n).rev() {
        while sizes
            .peek()
            .is_some_and(|&(len, Reverse(g))| len != left_in(g, &taken))
        {
            sizes.pop();
        }
        let tight = sizes
            .peek()
            .filter(|&&(len, _)| len > most * (left.saturating_sub(len)))
            .map(|&(_, Reverse(g))| g);
        let Some(g) = tight
            .or_else(|| earliest(&mut fronts, &taken, last))
            .or_else(|| earliest(&mut fronts, &taken, None))
        else {
            break;
        };
        order.push(placed[g][taken[g]].1);
        taken[g] += 1;
        last = Some(g);
        if let Some(&(place, _)) = placed[g].get(taken[g]) {
            fronts.push(Reverse(Front {
                place,
                group: g,
                at: taken[g],
            }));
        }
        sizes.push((left_in(g, &taken), Reverse(g)));
    }
    order
}

struct Front {
    place: f64,
    group: usize,
    at: usize,
}

impl Ord for Front {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        self.place
            .total_cmp(&other.place)
            .then(self.group.cmp(&other.group))
    }
}

impl PartialOrd for Front {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}

impl PartialEq for Front {
    fn eq(&self, other: &Self) -> bool {
        self.cmp(other).is_eq()
    }
}

impl Eq for Front {}

fn earliest(
    fronts: &mut BinaryHeap<Reverse<Front>>,
    taken: &[usize],
    skip: Option<usize>,
) -> Option<usize> {
    let mut held = None;
    let found = loop {
        let Some(Reverse(f)) = fronts.peek() else {
            break None;
        };
        if f.at != taken[f.group] {
            fronts.pop();
        } else if Some(f.group) == skip && held.is_none() {
            held = fronts.pop();
        } else {
            break Some(f.group);
        }
    };
    fronts.extend(held);
    found
}

fn dither(items: &[usize], rng: &mut Rng) -> Vec<(f64, usize)> {
    let (n, start) = (items.len() as f64, rng.unit());
    items
        .iter()
        .enumerate()
        .map(|(j, &i)| ((j as f64 + start + (rng.unit() - 0.5) * 0.2) / n, i))
        .collect()
}

fn groups(items: impl Iterator<Item = (usize, Option<String>)>) -> Vec<Vec<usize>> {
    let mut at = HashMap::new();
    let mut out: Vec<Vec<usize>> = Vec::new();
    for (i, k) in items {
        match k.map(|k| *at.entry(k).or_insert(out.len())) {
            Some(g) if g < out.len() => out[g].push(i),
            _ => out.push(vec![i]),
        }
    }
    out
}

fn artist_key(t: &Track) -> Option<String> {
    let first = t.artist.split([',', '&']).next().unwrap_or("").trim();
    let key = if first.is_empty() {
        t.artist.trim()
    } else {
        first
    }
    .to_lowercase();
    (!key.is_empty()).then_some(key)
}

fn album_key(t: &Track) -> Option<String> {
    t.album
        .as_deref()
        .map(|a| a.trim().to_lowercase())
        .filter(|a| !a.is_empty())
}

/// xorshift64: shuffling does not need an RNG crate.
struct Rng(u64);

impl Rng {
    fn new(seed: u64) -> Self {
        Self(seed.wrapping_mul(0x9e37_79b9_7f4a_7c15) | 1)
    }

    fn next(&mut self) -> u64 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        self.0
    }

    fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }

    fn unit(&mut self) -> f64 {
        (self.next() >> 11) as f64 / (1u64 << 53) as f64
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn track(artist: &str, album: &str, id: &str) -> Track {
        Track {
            video_id: id.to_owned(),
            title: id.to_owned(),
            artist: artist.to_owned(),
            artist_id: None,
            album: Some(album.to_owned()),
            album_id: None,
            duration_secs: None,
            thumbnail_url: None,
            explicit: false,
            is_video: false,
        }
    }

    #[test]
    fn keeps_every_track_and_spreads_artists() {
        let tracks = vec![
            track("a", "x", "1"),
            track("a", "x", "2"),
            track("a", "y", "3"),
            track("a", "y", "4"),
            track("b", "z", "5"),
            track("b", "z", "6"),
            track("c", "w", "7"),
        ];
        let shuffled = shuffle_with_seed(tracks, None, 42);
        assert_eq!(shuffled.len(), 7);
        for w in shuffled.windows(2) {
            assert_ne!(w[0].artist, w[1].artist);
        }
    }
}
