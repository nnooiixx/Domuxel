//! Room capture for phones without LiDAR.
//!
//! The user aims at each floor corner, then at the ceiling, the openings, the equipment
//! and the pipes. Only the camera pose is needed, so blank walls are not a problem.
use crate::*;

const MAX_REACH: f64 = 15.0;
/// Rooms whose floors differ by less than this share a level.
const SAME_LEVEL: f64 = 0.8;

fn bad<T>(msg: &str) -> Result<T> {
    Err(Error::Invalid(msg.into()))
}

fn dist(a: P2, b: P2) -> f64 {
    (a[0] - b[0]).hypot(a[1] - b[1])
}

fn dot(a: P2, b: P2) -> f64 {
    a[0] * b[0] + a[1] * b[1]
}

fn sub(a: P2, b: P2) -> P2 {
    [a[0] - b[0], a[1] - b[1]]
}

/// Where the AR session sits in the home. The AR frame (metres, `y` up) changes at
/// every start, the home's coordinates (`z` up, first floor at 0) never do.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Placement {
    pub angle: f64,
    pub offset: P3,
}

impl Placement {
    /// For a new home: the first floor becomes `z = 0`.
    pub fn from_floor(floor: f64) -> Self {
        Self { angle: 0.0, offset: [0.0, 0.0, -floor] }
    }

    /// Finds the placement of an existing home from two of its corners, seen again.
    /// `seen` must have been read with [`Placement::from_floor`].
    /// Returns an error when their distance does not match the saved wall.
    pub fn align(saved: [P2; 2], elevation: f64, floor: f64, seen: [Ray; 2]) -> Result<Self> {
        let c = Capture::new(0.0); // both rays use `from_floor(floor)`
        let (a, b) = (c.aim_floor(seen[0])?, c.aim_floor(seen[1])?);
        if (dist(a, b) - dist(saved[0], saved[1])).abs() > 0.15 {
            return bad("the two corners do not match the saved wall");
        }
        let heading = |p: P2, q: P2| (q[1] - p[1]).atan2(q[0] - p[0]);
        let angle = heading(saved[0], saved[1]) - heading(a, b);
        let (s, k) = angle.sin_cos();
        let mid = [(a[0] + b[0]) / 2.0, (a[1] + b[1]) / 2.0];
        let goal = [(saved[0][0] + saved[1][0]) / 2.0, (saved[0][1] + saved[1][1]) / 2.0];
        Ok(Self { angle, offset: [
            goal[0] - (k * mid[0] - s * mid[1]), goal[1] - (s * mid[0] + k * mid[1]), elevation - floor,
        ]})
    }

    fn turn(&self, p: P3) -> P3 {
        let (s, c) = self.angle.sin_cos();
        let [x, y, z] = [p[0], -p[2], p[1]]; // y-up to z-up
        [c * x - s * y, s * x + c * y, z]
    }

    /// Vertical AR plane as a plan point and unit normal, or `None` if it is not vertical.
    pub fn wall(&self, point: P3, normal: P3) -> Option<(P2, P2)> {
        let (p, n) = (self.point(point), self.turn(normal));
        let len = n[0].hypot(n[1]);
        (len > 0.95 && n[2].abs() < 0.2).then(|| ([p[0], p[1]], [n[0] / len, n[1] / len]))
    }

    pub fn point(&self, p: P3) -> P3 {
        let q = self.turn(p);
        [0, 1, 2].map(|i| q[i] + self.offset[i])
    }

    /// Column-major matrix from home coordinates to the AR frame.
    pub fn matrix(&self) -> [f64; 16] {
        let (s, c) = self.angle.sin_cos();
        let o = self.offset;
        let (tx, ty) = (-(c * o[0] + s * o[1]), s * o[0] - c * o[1]);
        [c, 0.0, s, 0.0, s, 0.0, -c, 0.0, 0.0, 1.0, 0.0, 0.0, tx, -o[2], -ty, 1.0]
    }
}

/// A camera ray in home coordinates.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Ray {
    pub origin: P3,
    pub dir: P3,
}

impl Ray {
    pub fn from_ar(origin: P3, dir: P3, at: &Placement) -> Result<Self> {
        let len = dir.iter().map(|x| x * x).sum::<f64>().sqrt();
        if !(len > 1e-9 && len.is_finite() && origin.iter().all(|x| x.is_finite())) {
            return bad("camera direction is not usable");
        }
        Ok(Self { origin: at.point(origin), dir: at.turn(dir.map(|x| x / len)) })
    }

    fn at(&self, t: f64) -> P3 {
        [0, 1, 2].map(|i| self.origin[i] + t * self.dir[i])
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Surface { Wall(usize), Floor, Ceiling }

#[derive(Debug, Clone)]
pub struct Capture {
    floor: f64,
    corners: Vec<P2>,
    /// Clean counter-clockwise outline, once all corners are marked.
    outline: Option<Vec<P2>>,
    ceiling: Option<f64>,
    items: Vec<Item>,
}

#[derive(Debug, Clone)]
enum Item {
    Opening(usize, Opening),
    Fixture(Fixture),
    Run(Run),
}

impl Capture {
    /// `floor` is the height of the floor in home coordinates.
    pub fn new(floor: f64) -> Self {
        Self { floor, corners: vec![], outline: None, ceiling: None, items: vec![] }
    }

    pub fn floor(&self) -> f64 { self.floor }
    pub fn ceiling(&self) -> Option<f64> { self.ceiling }

    /// The clean outline when closed, the raw corners before.
    pub fn corners(&self) -> &[P2] {
        self.outline.as_deref().unwrap_or(&self.corners)
    }

    /// Point of the floor under the reticle.
    pub fn aim_floor(&self, ray: Ray) -> Result<P2> {
        if ray.dir[2] > -0.05 { return bad("aim lower, at the floor"); }
        let t = (self.floor - ray.origin[2]) / ray.dir[2];
        if !(0.0..=MAX_REACH).contains(&t) { return bad("too far, move closer to the corner"); }
        let p = ray.at(t);
        Ok([p[0], p[1]])
    }

    /// Floor point under the reticle, pulled onto the walls that the AR engine has found.
    /// `walls` are vertical planes: a point and a normal in plan coordinates. Two planes
    /// give an exact corner; a single one only corrects the distance to the wall.
    pub fn snap_floor(&self, ray: Ray, walls: &[(P2, P2)]) -> Result<(P2, bool)> {
        let p = self.aim_floor(ray)?;
        let off = |w: &(P2, P2)| dot(sub(p, w.0), w.1);
        let near: Vec<_> = walls.iter().filter(|w| off(w).abs() < 0.15).collect();
        let along = |n: P2| [-n[1], n[0]];
        let corner = near.iter().enumerate()
            .flat_map(|(i, a)| near[..i].iter().map(move |b| (*a, *b)))
            .filter(|(a, b)| dot(a.1, b.1).abs() < 0.7)
            .filter_map(|(a, b)| meet(a.0, along(a.1), b.0, along(b.1)))
            .map(|q| (dist(p, q), q)).filter(|x| x.0 < 0.15)
            .min_by(|a, b| a.0.total_cmp(&b.0));
        if let Some((_, q)) = corner { return Ok((q, true)); }
        let wall = near.iter().filter(|w| off(w).abs() < 0.06).min_by(|a, b| off(a).abs().total_cmp(&off(b).abs()));
        Ok(wall.map_or((p, false), |w| {
            let d = off(w);
            ([p[0] - w.1[0] * d, p[1] - w.1[1] * d], true)
        }))
    }

    /// True when the reticle is back on the first corner, so the outline can be closed.
    pub fn closes(&self, ray: Ray) -> bool {
        self.outline.is_none() && self.corners.len() >= 3
            && self.aim_floor(ray).is_ok_and(|p| dist(p, self.corners[0]) < 0.2)
    }

    pub fn add_corner(&mut self, ray: Ray) -> Result<P2> {
        self.add_corner_near(ray, &[])
    }

    /// Same, with the help of [`Capture::snap_floor`].
    pub fn add_corner_near(&mut self, ray: Ray, walls: &[(P2, P2)]) -> Result<P2> {
        if self.outline.is_some() { return bad("the outline is already closed"); }
        let (p, _) = self.snap_floor(ray, walls)?;
        if self.corners.iter().any(|c| dist(*c, p) < 0.1) {
            return bad("this corner is already marked");
        }
        self.corners.push(p);
        Ok(p)
    }

    pub fn undo_corner(&mut self) -> bool {
        self.reopen();
        self.corners.pop().is_some()
    }

    /// Straightens and freezes the outline. Returns the floor area.
    pub fn close(&mut self) -> Result<f64> {
        if self.outline.is_none() {
            if self.corners.len() < 3 { return bad("mark at least three corners"); }
            let mut p = self.corners.clone();
            if signed_area(&p) < 0.0 { p.reverse(); }
            if validate::self_intersects(&p) { return bad("the outline crosses itself"); }
            self.outline = Some(square_up(&p));
        }
        Ok(signed_area(self.corners()).abs())
    }

    /// Goes back to marking corners. Everything placed on the walls is dropped.
    pub fn reopen(&mut self) {
        self.outline = None;
        self.ceiling = None;
        self.items.clear();
    }

    /// Aim where the ceiling meets the wall. Returns the ceiling height.
    pub fn set_ceiling(&mut self, ray: Ray) -> Result<f64> {
        self.close()?;
        let (_, p) = self.hit_wall(ray)?;
        let h = p[2] - self.floor;
        if !(1.5..=10.0).contains(&h) { return bad("aim where the wall meets the ceiling"); }
        self.items.clear();
        self.ceiling = Some(h);
        Ok(h)
    }

    /// Adds an opening from two opposite corners. Returns its width and height.
    pub fn add_opening(&mut self, kind: OpeningKind, a: Ray, b: Ray) -> Result<[f64; 2]> {
        let Some(ceiling) = self.ceiling else { return bad("measure the ceiling height") };
        let ((i, p), (j, q)) = (self.hit_wall(a)?, self.hit_wall(b)?);
        if i != j { return bad("both corners must be on the same wall"); }
        let (start, u, len) = self.edge(i);
        let along = |p: P3| dot(sub([p[0], p[1]], start), u).clamp(0.0, len);
        let z = |p: P3| (p[2] - self.floor).clamp(0.0, ceiling);
        let (x0, x1) = (along(p).min(along(q)), along(p).max(along(q)));
        let (mut z0, z1) = (z(p).min(z(q)), z(p).max(z(q)));
        if kind != OpeningKind::Window { z0 = 0.0; } // doors start at the floor
        let size = [x1 - x0, z1 - z0];
        if size[0] < 0.2 || size[1] < 0.2 { return bad("the opening is too small"); }
        let clash = self.items.iter().any(|it| matches!(it, Item::Opening(k, o)
            if *k == i && o.offset < x1 && x0 < o.offset + o.width));
        if clash { return bad("this opening overlaps another one"); }
        self.items.push(Item::Opening(i, Opening {
            id: String::new(), kind, offset: x0, width: size[0], height: size[1], sill: z0,
            evidence: Evidence { source: Source::Measured, confidence: 0.8 },
        }));
        Ok(size)
    }

    /// Puts equipment under the reticle, against the wall when it belongs there.
    pub fn add_fixture(&mut self, kind: FixtureKind, ray: Ray) -> Result<()> {
        let (surface, p) = self.hit_surface(ray)?;
        let ceiling = self.ceiling.unwrap_or(2.5);
        let (size, on_floor) = default_size(kind);
        let [_, d, h] = size;
        let at = [p[0], p[1]];
        let n = self.corners().len();
        let near = (0..n).min_by(|a, b| self.to_edge(at, *a).total_cmp(&self.to_edge(at, *b))).unwrap_or(0);
        let wall = match surface {
            Surface::Wall(i) => Some(i),
            Surface::Floor if self.to_edge(at, near) < d / 2.0 + 0.25 => Some(near),
            _ => None,
        };
        let (_, dir, _) = self.edge(wall.unwrap_or(near));
        let mut xy = at;
        if let Some(i) = wall {
            let (start, u, _) = self.edge(i);
            let (s, inward) = (dot(sub(at, start), u), [-u[1], u[0]]);
            xy = [0, 1].map(|k| start[k] + s * u[k] + inward[k] * d / 2.0);
        }
        let z = match surface {
            _ if on_floor => 0.0,
            Surface::Floor => 0.0,
            Surface::Ceiling => ceiling - h,
            Surface::Wall(_) => (p[2] - self.floor - h / 2.0).clamp(0.0, (ceiling - h).max(0.0)),
        };
        self.items.push(Item::Fixture(Fixture {
            id: String::new(), kind, position: [xy[0], xy[1], z], size,
            rotation_deg: dir[1].atan2(dir[0]).to_degrees(),
            evidence: Evidence { source: Source::Manual, confidence: 0.9 },
        }));
        Ok(())
    }

    /// Adds a pipe or cable along the aimed points. `hidden` marks a guess inside a wall.
    /// Returns its length.
    pub fn add_run(&mut self, system: System, rays: &[Ray], hidden: bool) -> Result<f64> {
        if rays.len() < 2 { return bad("aim at two points or more"); }
        let diameter = match system {
            System::WasteWater => 0.1,
            System::Ventilation => 0.125,
            System::Electricity | System::Data => 0.02,
            _ => 0.022,
        };
        let path = rays.iter().map(|r| self.hit_surface(*r).map(|(_, mut p)| {
            p[2] -= self.floor;
            p
        })).collect::<Result<Vec<_>>>()?;
        let run = Run { id: String::new(), system, path, diameter, evidence: if hidden {
            Evidence { source: Source::Inferred, confidence: 0.3 }
        } else {
            Evidence { source: Source::Manual, confidence: 0.9 }
        }};
        let len = run.length();
        if len < 0.05 { return bad("the points are too close"); }
        self.items.push(Item::Run(run));
        Ok(len)
    }

    /// Removes the last opening, equipment or pipe.
    pub fn undo_item(&mut self) -> bool {
        self.items.pop().is_some()
    }

    pub fn item_count(&self) -> usize { self.items.len() }

    /// Outlines of what was placed, in home coordinates, to draw over the camera.
    pub fn drawings(&self) -> Vec<Vec<P3>> {
        let up = |p: P2, z: f64| [p[0], p[1], self.floor + z];
        self.items.iter().map(|it| match it {
            Item::Opening(i, o) => {
                let (s, u, _) = self.edge(*i);
                let at = |x: f64| [s[0] + u[0] * x, s[1] + u[1] * x];
                let (a, b, z0, z1) = (at(o.offset), at(o.offset + o.width), o.sill, o.sill + o.height);
                vec![up(a, z0), up(b, z0), up(b, z1), up(a, z1), up(a, z0)]
            }
            Item::Fixture(f) => {
                let r = mesh::footprint(f);
                let (z0, z1) = (f.position[2], f.position[2] + f.size[2]);
                let ring = |z| [0, 1, 2, 3, 0].map(|i| up(r[i], z));
                let mut out = ring(z0).to_vec();
                out.extend(ring(z1));
                out
            }
            Item::Run(r) => r.path.iter().map(|p| up([p[0], p[1]], p[2])).collect(),
        }).collect()
    }

    fn edge(&self, i: usize) -> (P2, P2, f64) {
        let c = self.corners();
        let (a, b) = (c[i], c[(i + 1) % c.len()]);
        let len = dist(a, b);
        (a, [(b[0] - a[0]) / len, (b[1] - a[1]) / len], len)
    }

    fn to_edge(&self, p: P2, i: usize) -> f64 {
        let (a, u, len) = self.edge(i);
        let t = dot(sub(p, a), u).clamp(0.0, len);
        dist(p, [a[0] + u[0] * t, a[1] + u[1] * t])
    }

    /// Nearest wall whose inner face is turned to the camera. Looking at faces only
    /// means that aiming from a doorway, just outside the outline, still works.
    fn wall_ahead(&self, ray: Ray) -> Option<(usize, f64)> {
        self.outline.as_ref()?;
        (0..self.corners().len()).filter_map(|i| {
            let (a, u, len) = self.edge(i);
            let det = u[0] * ray.dir[1] - u[1] * ray.dir[0]; // speed towards the inside
            if det > -1e-9 { return None; }
            let d = [a[0] - ray.origin[0], a[1] - ray.origin[1]];
            let t = (u[0] * d[1] - u[1] * d[0]) / det;
            let s = (ray.dir[0] * d[1] - ray.dir[1] * d[0]) / det;
            (t > 0.05 && (-0.05..=len + 0.05).contains(&s)).then_some((i, t))
        }).min_by(|a, b| a.1.total_cmp(&b.1))
    }

    fn hit_wall(&self, ray: Ray) -> Result<(usize, P3)> {
        if self.outline.is_none() { return bad("mark at least three corners"); }
        match self.wall_ahead(ray) {
            Some((i, t)) if t <= MAX_REACH => Ok((i, ray.at(t))),
            _ => bad("no wall there"),
        }
    }

    /// Wall, floor or ceiling under the reticle.
    pub fn hit_surface(&self, ray: Ray) -> Result<(Surface, P3)> {
        let Some(h) = self.ceiling else { return bad("measure the ceiling height") };
        let flat = if ray.dir[2] < -1e-6 { Some((Surface::Floor, self.floor)) }
            else if ray.dir[2] > 1e-6 { Some((Surface::Ceiling, self.floor + h)) }
            else { None };
        let flat = flat.map(|(s, z)| (s, (z - ray.origin[2]) / ray.dir[2]));
        let wall = self.wall_ahead(ray).map(|(i, t)| (Surface::Wall(i), t));
        [wall, flat].into_iter().flatten().filter(|x| (0.05..=MAX_REACH).contains(&x.1))
            .min_by(|a, b| a.1.total_cmp(&b.1))
            .map(|(s, t)| (s, ray.at(t)))
            .ok_or_else(|| Error::Invalid("no wall there".into()))
    }

    /// Turns the capture into commands. Corners are inner faces. `wall_thickness` is a
    /// guess that grows outwards, except between two captured rooms: there the gap
    /// between both faces gives the real thickness, and doors go through.
    pub fn commands(&self, b: &Building, room_id: &str, name: &str, wall_thickness: f64) -> Result<Vec<Command>> {
        let Some(face) = &self.outline else { return bad("mark at least three corners") };
        let Some(ceiling) = self.ceiling else { return bad("measure the ceiling height") };
        let n = face.len();
        let level = b.levels.iter()
            .filter(|l| (l.elevation - self.floor).abs() < SAME_LEVEL)
            .min_by(|x, y| (x.elevation - self.floor).abs().total_cmp(&(y.elevation - self.floor).abs()));
        let mut old: Vec<Wall> = level.map(|l| l.walls.clone()).unwrap_or_default();
        let mut changed = vec![false; old.len()];
        let mut thick = vec![wall_thickness; n];
        let mut twins: Vec<(usize, usize)> = vec![];
        for (i, t) in thick.iter_mut().enumerate() {
            let (a, u, len) = self.edge(i);
            let out = [u[1], -u[0]];
            for (j, w) in old.iter_mut().enumerate() {
                let wl = w.length();
                let v = [(w.end[0] - w.start[0]) / wl, (w.end[1] - w.start[1]) / wl];
                if dot(u, v) > -0.99 { continue; }
                // The old room is on the other side, so its face is towards `out`.
                let gap = dot(sub(w.start, a), out) + w.thickness / 2.0;
                let (s0, s1) = (dot(sub(w.end, a), u).max(0.0), dot(sub(w.start, a), u).min(len));
                if !(0.03..=0.6).contains(&gap) || s1 - s0 < 0.3 { continue; }
                let half = w.thickness.min(gap / 2.0);
                let shift = (w.thickness - half) / 2.0; // keep the old face where it is
                for p in [&mut w.start, &mut w.end] {
                    *p = [p[0] + out[0] * shift, p[1] + out[1] * shift];
                }
                w.thickness = half;
                *t = if twins.iter().any(|x| x.0 == i) { t.min(gap - half) } else { gap - half };
                changed[j] = true;
                twins.push((i, j));
            }
        }
        let axis = grow(face, &thick.iter().map(|t| t / 2.0).collect::<Vec<_>>());
        let seen = Evidence { source: Source::Measured, confidence: 0.8 };
        let mut walls: Vec<Wall> = (0..n).map(|i| Wall {
            id: format!("{room_id}-wall-{}", i + 1),
            start: axis[i], end: axis[(i + 1) % n], thickness: thick[i],
            height: Some(ceiling), material: WallMaterial::Unknown, openings: vec![], evidence: seen,
        }).collect();
        let level_id = level.map_or_else(|| format!("{room_id}-level"), |l| l.id.clone());
        let elevation = level.map_or(self.floor, |l| l.elevation);
        let (mut fixtures, mut runs) = (vec![], vec![]);
        for (k, item) in self.items.iter().enumerate() {
            let k = k + 1;
            match item.clone() {
                Item::Opening(i, mut o) => {
                    o.id = format!("{room_id}-opening-{k}");
                    // Offsets were measured from the face's corner, not from the axis' one.
                    let (a, u, _) = self.edge(i);
                    o.offset = (o.offset + dot(sub(a, walls[i].start), u)).max(0.0);
                    o.width = o.width.min(walls[i].length() - o.offset);
                    walls[i].openings.push(o);
                }
                Item::Fixture(mut f) => {
                    f.id = format!("{room_id}-fixture-{k}");
                    fixtures.push(Command::AddFixture { level_id: level_id.clone(), fixture: f });
                }
                Item::Run(mut r) => {
                    r.id = format!("{room_id}-run-{k}");
                    r.path.iter_mut().for_each(|p| p[2] += elevation);
                    runs.push(Command::AddRun { run: r });
                }
            }
        }
        for (i, j) in twins {
            let (fresh, known) = (walls[i].openings.clone(), old[j].openings.clone());
            let default = level.map_or(ceiling, |l| l.ceiling_height);
            let (new_wall, old_wall) = (walls[i].clone(), old[j].clone());
            fresh.iter().for_each(|o| mirror(o, &new_wall, &mut old[j], default));
            known.iter().filter(|o| !o.id.ends_with(TWIN))
                .for_each(|o| mirror(o, &old_wall, &mut walls[i], default));
        }
        let mut out = vec![];
        if level.is_none() {
            out.push(Command::AddLevel { level: Level {
                id: level_id.clone(), name: format!("Niveau {}", b.levels.len()), elevation, ceiling_height: ceiling,
                slab_thickness: 0.2, walls: vec![], rooms: vec![], fixtures: vec![],
            }});
        }
        out.extend(old.into_iter().zip(changed).filter(|x| x.1).map(|(wall, _)| Command::ReplaceWall { wall }));
        out.extend(walls.into_iter().map(|wall| Command::AddWall { level_id: level_id.clone(), wall }));
        out.push(Command::AddRoom { level_id, room: Room {
            id: room_id.into(), name: name.into(), outline: face.clone(), ceiling_height: Some(ceiling),
            floor: FloorMaterial::Unknown, evidence: seen,
        }});
        out.extend(fixtures);
        out.extend(runs);
        Ok(out)
    }
}

/// Suffix of an opening copied to the other half of a shared wall.
pub const TWIN: &str = "-twin";

/// Cuts `o` through the other half of a shared wall, unless something is already there.
fn mirror(o: &Opening, from: &Wall, to: &mut Wall, default_height: f64) {
    let (lf, lt) = (from.length(), to.length());
    let at = |x: f64| [0, 1].map(|k| from.start[k] + (from.end[k] - from.start[k]) * x / lf);
    let v = [(to.end[0] - to.start[0]) / lt, (to.end[1] - to.start[1]) / lt];
    let along = |x: f64| dot(sub(at(x), to.start), v);
    let (x0, x1) = (along(o.offset + o.width), along(o.offset));
    let height = o.height.min(to.height.unwrap_or(default_height) - o.sill);
    let free = to.openings.iter().all(|p| p.offset >= x1 || p.offset + p.width <= x0);
    if x0 < 0.0 || x1 > lt || height < 0.1 || !free { return; }
    // Only one of the two halves carries the door leaf or the glass.
    to.openings.push(Opening { id: format!("{}{TWIN}", o.id), kind: OpeningKind::Passage,
        offset: x0, width: x1 - x0, height, ..o.clone() });
}

/// Usual width, depth and height, and whether it stands on the floor.
pub fn default_size(k: FixtureKind) -> (P3, bool) {
    use FixtureKind::*;
    match k {
        Radiator => ([0.8, 0.1, 0.6], false),
        Fireplace => ([1.2, 0.5, 1.1], true),
        Boiler => ([0.45, 0.35, 0.75], false),
        WaterHeater => ([0.55, 0.55, 1.2], false),
        HeatPump => ([0.85, 0.22, 0.3], false),
        WaterMeter => ([0.2, 0.12, 0.15], false),
        ElectricMeter => ([0.2, 0.12, 0.3], false),
        GasMeter => ([0.35, 0.2, 0.35], false),
        ElectricPanel => ([0.35, 0.1, 0.6], false),
        Socket | Switch => ([0.08, 0.015, 0.08], false),
        Light => ([0.3, 0.3, 0.1], false),
        Sink => ([0.6, 0.5, 0.85], true),
        Toilet => ([0.38, 0.65, 0.8], true),
        Shower => ([0.9, 0.9, 2.0], true),
        Bathtub => ([1.7, 0.75, 0.55], true),
        Stairs => ([0.9, 3.0, 2.7], true),
        Furniture => ([1.0, 0.5, 0.8], true),
        Sofa => ([2.0, 0.95, 0.8], true),
        Bed => ([1.6, 2.05, 0.95], true),
        Table => ([1.6, 0.9, 0.75], true),
        Chair => ([0.45, 0.48, 0.85], true),
        Wardrobe => ([1.6, 0.6, 2.1], true),
        Fridge => ([0.6, 0.65, 1.85], true),
        Oven => ([0.6, 0.6, 0.9], true),
        Washer => ([0.6, 0.6, 0.85], true),
        Tv => ([1.2, 0.06, 0.7], false),
        Plant => ([0.45, 0.45, 1.2], true),
    }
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

/// Moves each edge of a counter-clockwise outline outwards by its own distance.
fn grow(p: &[P2], d: &[f64]) -> Vec<P2> {
    let e: Vec<(P2, P2)> = edges(p).into_iter().zip(d)
        .map(|((m, u), d)| ([m[0] + u[1] * d, m[1] - u[0] * d], u)).collect();
    (0..p.len()).map(|i| {
        let (a, b) = (e[(i + p.len() - 1) % p.len()], e[i]);
        meet(a.0, a.1, b.0, b.1).unwrap_or([p[i][0] + b.1[1] * d[i], p[i][1] - b.1[0] * d[i]])
    }).collect()
}
