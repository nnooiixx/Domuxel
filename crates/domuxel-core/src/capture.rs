//! Room capture for phones without LiDAR.
//!
//! The user aims at each floor corner, then at the ceiling and at two opposite corners
//! of every opening. Only the camera pose is needed, so blank walls are not a problem.
//! Input rays use the AR world frame (metres, `y` up); output uses plan coordinates.
use crate::*;

const MAX_REACH: f64 = 15.0;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Ray {
    pub origin: P3,
    pub dir: P3,
}

impl Ray {
    /// Converts from the AR world frame (`y` up) to plan coordinates (`z` up).
    pub fn from_ar(origin: P3, dir: P3) -> Result<Self> {
        let len = dir.iter().map(|x| x * x).sum::<f64>().sqrt();
        if !(len > 1e-9 && len.is_finite() && origin.iter().all(|x| x.is_finite())) {
            return bad("camera direction is not usable");
        }
        let plan = |p: P3| [p[0], -p[2], p[1]];
        Ok(Self { origin: plan(origin), dir: plan(dir.map(|x| x / len)) })
    }

    fn at(&self, t: f64) -> P3 {
        [0, 1, 2].map(|i| self.origin[i] + t * self.dir[i])
    }
}

#[derive(Debug, Clone)]
pub struct Capture {
    floor: f64,
    corners: Vec<P2>,
    ceiling: Option<f64>,
    openings: Vec<(OpeningKind, P3, P3)>,
}

fn bad<T>(msg: &str) -> Result<T> {
    Err(Error::Invalid(msg.into()))
}

fn dist(a: P2, b: P2) -> f64 {
    (a[0] - b[0]).hypot(a[1] - b[1])
}

impl Capture {
    /// `floor` is the height of the floor in the AR world frame.
    pub fn new(floor: f64) -> Self {
        Self { floor, corners: vec![], ceiling: None, openings: vec![] }
    }

    pub fn corners(&self) -> &[P2] {
        &self.corners
    }

    /// Point of the floor under the reticle.
    pub fn aim_floor(&self, ray: Ray) -> Result<P2> {
        if ray.dir[2] > -0.05 { return bad("aim lower, at the floor"); }
        let t = (self.floor - ray.origin[2]) / ray.dir[2];
        if !(0.0..=MAX_REACH).contains(&t) { return bad("too far, move closer to the corner"); }
        let p = ray.at(t);
        Ok([p[0], p[1]])
    }

    pub fn add_corner(&mut self, ray: Ray) -> Result<P2> {
        let p = self.aim_floor(ray)?;
        if self.corners.iter().any(|c| dist(*c, p) < 0.1) {
            return bad("this corner is already marked");
        }
        self.corners.push(p);
        self.openings.clear(); // they were placed on the previous outline
        Ok(p)
    }

    pub fn undo_corner(&mut self) -> bool {
        self.openings.clear();
        self.corners.pop().is_some()
    }

    /// Aim where the ceiling meets the wall. Returns the ceiling height.
    pub fn set_ceiling(&mut self, ray: Ray) -> Result<f64> {
        let (_, p) = self.hit_wall(ray)?;
        let h = p[2] - self.floor;
        if !(1.5..=10.0).contains(&h) { return bad("aim where the wall meets the ceiling"); }
        self.ceiling = Some(h);
        Ok(h)
    }

    /// Adds an opening from two opposite corners. Returns its width and height.
    pub fn add_opening(&mut self, kind: OpeningKind, a: Ray, b: Ray) -> Result<[f64; 2]> {
        let ((i, p), (j, q)) = (self.hit_wall(a)?, self.hit_wall(b)?);
        if i != j { return bad("both corners must be on the same wall"); }
        let size = [dist([p[0], p[1]], [q[0], q[1]]), (p[2] - q[2]).abs()];
        if size[0] < 0.2 || size[1] < 0.2 { return bad("the opening is too small"); }
        self.openings.push((kind, p, q));
        Ok(size)
    }

    pub fn undo_opening(&mut self) -> bool {
        self.openings.pop().is_some()
    }

    /// First wall in front of the camera, and the point aimed at.
    fn hit_wall(&self, ray: Ray) -> Result<(usize, P3)> {
        let c = &self.corners;
        if c.len() < 3 { return bad("mark at least three corners first"); }
        let mut best: Option<(f64, usize)> = None;
        for i in 0..c.len() {
            let (a, b) = (c[i], c[(i + 1) % c.len()]);
            let e = [b[0] - a[0], b[1] - a[1]];
            let det = e[0] * ray.dir[1] - e[1] * ray.dir[0];
            if det.abs() < 1e-9 { continue; }
            let d = [a[0] - ray.origin[0], a[1] - ray.origin[1]];
            let t = (e[0] * d[1] - e[1] * d[0]) / det;
            let s = (ray.dir[0] * d[1] - ray.dir[1] * d[0]) / det;
            let slack = 0.05 / e[0].hypot(e[1]);
            if t > 0.05 && t <= MAX_REACH && (-slack..=1.0 + slack).contains(&s) && best.is_none_or(|x| t < x.0) {
                best = Some((t, i));
            }
        }
        best.map(|(t, i)| (i, ray.at(t))).ok_or_else(|| Error::Invalid("no wall there".into()))
    }

    /// Turns the capture into commands. `reference_floor` is the floor height of the
    /// lowest level, so a room captured upstairs lands at the right elevation.
    ///
    /// Corners are inner faces. `wall_thickness` cannot be seen: it is a guess that
    /// only grows outwards and never changes the room.
    pub fn commands(
        &self, b: &Building, room_id: &str, name: &str, reference_floor: f64, wall_thickness: f64,
    ) -> Result<Vec<Command>> {
        if self.corners.len() < 3 { return bad("mark at least three corners"); }
        let Some(ceiling) = self.ceiling else { return bad("measure the ceiling height") };
        let mut raw = self.corners.clone();
        let mut openings = self.openings.clone();
        if signed_area(&raw) < 0.0 { raw.reverse(); }
        let face = square_up(&raw);
        let n = face.len();
        let axis = grow(&face, wall_thickness / 2.0);
        let seen = Evidence { source: Source::Measured, confidence: 0.8 };
        let mut walls: Vec<Wall> = (0..n).map(|i| Wall {
            id: format!("{room_id}-wall-{}", i + 1),
            start: axis[i], end: axis[(i + 1) % n], thickness: wall_thickness,
            height: Some(ceiling), material: WallMaterial::Unknown, openings: vec![], evidence: seen,
        }).collect();
        for (k, (kind, p, q)) in openings.drain(..).enumerate() {
            let mid = [(p[0] + q[0]) / 2.0, (p[1] + q[1]) / 2.0];
            let i = (0..n).min_by(|a, b| {
                to_segment(mid, raw[*a], raw[(a + 1) % n]).total_cmp(&to_segment(mid, raw[*b], raw[(b + 1) % n]))
            }).unwrap_or(0);
            let w = &mut walls[i];
            let len = w.length();
            let u = [(w.end[0] - w.start[0]) / len, (w.end[1] - w.start[1]) / len];
            let along = |p: P3| ((p[0] - w.start[0]) * u[0] + (p[1] - w.start[1]) * u[1]).clamp(0.0, len);
            let (x0, x1) = (along(p).min(along(q)), along(p).max(along(q)));
            let z = |p: P3| (p[2] - self.floor).clamp(0.0, ceiling);
            let (mut z0, z1) = (z(p).min(z(q)), z(p).max(z(q)));
            if kind != OpeningKind::Window { z0 = 0.0; } // doors start at the floor
            w.openings.push(Opening {
                id: format!("{room_id}-opening-{}", k + 1), kind, offset: x0, width: x1 - x0,
                height: z1 - z0, sill: z0, evidence: seen,
            });
        }
        let elevation = self.floor - reference_floor;
        let known = b.levels.iter().find(|l| (l.elevation - elevation).abs() < 0.8);
        let mut out = vec![];
        let level_id = match known {
            Some(l) => l.id.clone(),
            None => {
                let id = format!("{room_id}-level");
                out.push(Command::AddLevel { level: Level {
                    id: id.clone(), name: format!("Level {}", b.levels.len()), elevation, ceiling_height: ceiling,
                    slab_thickness: 0.2, walls: vec![], rooms: vec![], fixtures: vec![],
                }});
                id
            }
        };
        out.extend(walls.into_iter().map(|wall| Command::AddWall { level_id: level_id.clone(), wall }));
        out.push(Command::AddRoom { level_id, room: Room {
            id: room_id.into(), name: name.into(), outline: face, ceiling_height: Some(ceiling),
            floor: FloorMaterial::Unknown, evidence: seen,
        }});
        Ok(out)
    }
}

fn to_segment(p: P2, a: P2, b: P2) -> f64 {
    let e = [b[0] - a[0], b[1] - a[1]];
    let t = (((p[0] - a[0]) * e[0] + (p[1] - a[1]) * e[1]) / (e[0] * e[0] + e[1] * e[1])).clamp(0.0, 1.0);
    dist(p, [a[0] + t * e[0], a[1] + t * e[1]])
}

/// Intersection of two lines given as point and direction; `None` when nearly parallel.
fn meet(p: P2, u: P2, q: P2, v: P2) -> Option<P2> {
    let det = u[0] * v[1] - u[1] * v[0];
    if det.abs() < 0.1 { return None; }
    let t = ((q[0] - p[0]) * v[1] - (q[1] - p[1]) * v[0]) / det;
    Some([p[0] + t * u[0], p[1] + t * u[1]])
}

fn edges(p: &[P2]) -> Vec<(P2, P2)> {
    (0..p.len()).map(|i| {
        let (a, b) = (p[i], p[(i + 1) % p.len()]);
        let len = dist(a, b);
        ([(a[0] + b[0]) / 2.0, (a[1] + b[1]) / 2.0], [(b[0] - a[0]) / len, (b[1] - a[1]) / len])
    }).collect()
}

/// Straightens edges within 6 degrees of the room's main directions. Real slanted
/// walls are left alone, and so is any corner that would move by more than 25 cm.
pub fn square_up(p: &[P2]) -> Vec<P2> {
    use std::f64::consts::FRAC_PI_2;
    let e = edges(p);
    let (mut s, mut c) = (0.0, 0.0);
    for (i, (_, d)) in e.iter().enumerate() {
        let (len, a) = (dist(p[i], p[(i + 1) % p.len()]), 4.0 * d[1].atan2(d[0]));
        s += len * a.sin();
        c += len * a.cos();
    }
    let main = s.atan2(c) / 4.0;
    let snapped: Vec<(P2, P2)> = e.into_iter().map(|(m, d)| {
        let a = d[1].atan2(d[0]);
        let target = main + ((a - main) / FRAC_PI_2).round() * FRAC_PI_2;
        if (a - target).abs() < 6_f64.to_radians() { (m, [target.cos(), target.sin()]) } else { (m, d) }
    }).collect();
    (0..p.len()).map(|i| {
        let (a, b) = (snapped[(i + p.len() - 1) % p.len()], snapped[i]);
        meet(a.0, a.1, b.0, b.1).filter(|q| dist(*q, p[i]) < 0.25).unwrap_or(p[i])
    }).collect()
}

/// Moves every edge of a counter-clockwise outline outwards by `d`.
fn grow(p: &[P2], d: f64) -> Vec<P2> {
    let e: Vec<(P2, P2)> = edges(p).into_iter()
        .map(|(m, u)| ([m[0] + u[1] * d, m[1] - u[0] * d], u)).collect();
    (0..p.len()).map(|i| {
        let (a, b) = (e[(i + p.len() - 1) % p.len()], e[i]);
        meet(a.0, a.1, b.0, b.1).unwrap_or([p[i][0] + b.1[1] * d, p[i][1] - b.1[0] * d])
    }).collect()
}
