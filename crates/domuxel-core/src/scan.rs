//! Clean-up of raw walls from RoomPlan (iOS) or from depth-map plane fitting (Android).
use crate::{P2, Wall};

/// Scanned walls rarely meet exactly. Endpoints closer than `tolerance` metres are
/// merged into their average, and openings are shifted so they stay where they were.
pub fn snap_corners(walls: &mut [Wall], tolerance: f64) {
    let ends: Vec<P2> = walls.iter().flat_map(|w| [w.start, w.end]).collect();
    let mut group: Vec<usize> = (0..ends.len()).collect();
    for i in 0..ends.len() {
        for j in 0..i {
            let same_wall = i / 2 == j / 2; // never collapse a short wall onto itself
            let near = (ends[i][0] - ends[j][0]).hypot(ends[i][1] - ends[j][1]) <= tolerance;
            if near && !same_wall && group[j] == j {
                group[i] = j;
                break;
            }
        }
    }
    let corner = |i: usize| {
        let members: Vec<P2> = (0..ends.len()).filter(|k| group[*k] == group[i]).map(|k| ends[k]).collect();
        let n = members.len() as f64;
        [members.iter().map(|p| p[0]).sum::<f64>() / n, members.iter().map(|p| p[1]).sum::<f64>() / n]
    };
    for (i, w) in walls.iter_mut().enumerate() {
        let (old_start, old_len) = (w.start, w.length());
        if old_len == 0.0 { continue; }
        let dir = [(w.end[0] - old_start[0]) / old_len, (w.end[1] - old_start[1]) / old_len];
        (w.start, w.end) = (corner(2 * i), corner(2 * i + 1));
        let shift = (old_start[0] - w.start[0]) * dir[0] + (old_start[1] - w.start[1]) * dir[1];
        let len = w.length();
        for o in &mut w.openings {
            o.offset = (o.offset + shift).clamp(0.0, (len - o.width).max(0.0));
        }
    }
}
