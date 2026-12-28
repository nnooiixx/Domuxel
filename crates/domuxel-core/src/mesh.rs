//! Turns the parametric model into triangles. Meshes are derived data, never saved.
use crate::{Building, Fixture, FloorMaterial, Level, Opening, OpeningKind, P2, P3, Source, System, Wall, WallMaterial, signed_area};

/// One object of the scene, named after its model id so the app can select it.
#[derive(Debug, Clone)]
pub struct Part {
    pub name: String,
    pub layer: Layer,
    pub color: [f32; 4],
    pub finish: Finish,
    pub positions: Vec<[f32; 3]>,
    pub normals: Vec<[f32; 3]>,
    /// Index of the level, or `None` for pipes and cables.
    pub level: Option<usize>,
}

/// Surface patterns, drawn by the viewer's shader. The numbers are shared with it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Finish {
    #[default] Plain = 0, Parquet = 1, Tile = 2, Brick = 3, Carpet = 4, Concrete = 5,
    Stone = 6, Wood = 7, Glass = 8, Metal = 9, Glow = 10,
}

/// Layers the viewer can show or hide.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Layer { Floors, Walls, Openings, Fixtures, Networks, Ceilings }

impl Part {
    pub(crate) fn new(name: &str, layer: Layer, color: [f32; 4]) -> Self {
        Self { name: name.into(), layer, color, finish: Finish::Plain, positions: vec![], normals: vec![], level: None }
    }

    pub(crate) fn with(mut self, finish: Finish) -> Self {
        self.finish = finish;
        self
    }

    fn tri(&mut self, a: P3, b: P3, c: P3) {
        let (u, v) = (sub(b, a), sub(c, a));
        let n = [u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]];
        let len = (n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt();
        if len < 1e-12 { return; }
        for p in [a, b, c] {
            self.positions.push(p.map(|x| x as f32));
            self.normals.push(n.map(|x| (x / len) as f32));
        }
    }

    fn quad(&mut self, a: P3, b: P3, c: P3, d: P3) {
        self.tri(a, b, c);
        self.tri(a, c, d);
    }

    /// Prism over a counter-clockwise plan quad.
    pub(crate) fn prism(&mut self, base: [P2; 4], z0: f64, z1: f64) {
        let at = |p: P2, z| [p[0], p[1], z];
        let [a, b, c, d] = base;
        self.quad(at(a, z1), at(b, z1), at(c, z1), at(d, z1));
        self.quad(at(d, z0), at(c, z0), at(b, z0), at(a, z0));
        for i in 0..4 {
            let (p, q) = (base[i], base[(i + 1) % 4]);
            self.quad(at(p, z0), at(q, z0), at(q, z1), at(p, z1));
        }
    }
}

fn sub(a: P3, b: P3) -> P3 { [a[0] - b[0], a[1] - b[1], a[2] - b[2]] }

pub fn build(b: &Building) -> Vec<Part> {
    let mut parts = vec![];
    for (i, l) in b.levels.iter().enumerate() {
        let first = parts.len();
        rooms(l, &mut parts);
        l.walls.iter().for_each(|w| wall(l, w, &mut parts));
        l.fixtures.iter().for_each(|f| crate::fixtures::build(l.elevation, f, &mut parts));
        parts[first..].iter_mut().for_each(|p| p.level = Some(i));
    }
    for r in &b.runs {
        let mut color = system_color(r.system);
        if r.evidence.source == Source::Inferred { color[3] = 0.35; }
        let mut p = Part::new(&r.id, Layer::Networks, color).with(if color[3] < 1.0 { Finish::Plain } else { Finish::Metal });
        r.path.windows(2).for_each(|s| tube(&mut p, s[0], s[1], r.diameter / 2.0));
        parts.push(p);
    }
    parts.retain(|p| !p.positions.is_empty());
    parts
}

fn rooms(l: &Level, parts: &mut Vec<Part>) {
    for r in &l.rooms {
        let mut o = r.outline.clone();
        if signed_area(&o) < 0.0 { o.reverse(); }
        let flat: Vec<f64> = o.iter().flatten().copied().collect();
        let Ok(tris) = earcutr::earcut(&flat, &[], 2) else { continue };
        let (top, bottom) = (l.elevation, l.elevation - l.slab_thickness);
        let ceiling = l.elevation + r.ceiling_height.unwrap_or(l.ceiling_height);
        let at = |i: usize, z| [o[i][0], o[i][1], z];
        let mut floor = Part::new(&r.id, Layer::Floors, floor_color(r.floor)).with(floor_finish(r.floor));
        let mut ceil = Part::new(&format!("{}/ceiling", r.id), Layer::Ceilings, [0.96, 0.96, 0.94, 1.0]);
        for t in tris.as_chunks::<3>().0 {
            let (a, mut b, mut c) = (t[0], t[1], t[2]);
            if signed_area(&[o[a], o[b], o[c]]) < 0.0 { std::mem::swap(&mut b, &mut c); }
            floor.tri(at(a, top), at(b, top), at(c, top));
            floor.tri(at(a, bottom), at(c, bottom), at(b, bottom));
            ceil.tri(at(a, ceiling), at(c, ceiling), at(b, ceiling));
        }
        for i in 0..o.len() {
            let j = (i + 1) % o.len();
            floor.quad(at(i, bottom), at(j, bottom), at(j, top), at(i, top));
        }
        parts.extend([floor, ceil]);
    }
}

fn wall(l: &Level, w: &Wall, parts: &mut Vec<Part>) {
    let len = w.length();
    let u = [(w.end[0] - w.start[0]) / len, (w.end[1] - w.start[1]) / len];
    let (z, h) = (l.elevation, w.height.unwrap_or(l.ceiling_height));
    let slice = |a: f64, b: f64, thick: f64| {
        let t = thick / 2.0;
        let p = |s: f64, side: f64| [w.start[0] + u[0] * s - u[1] * side, w.start[1] + u[1] * s + u[0] * side];
        [p(a, -t), p(b, -t), p(b, t), p(a, t)]
    };
    let mut body = Part::new(&w.id, Layer::Walls, wall_color(w.material)).with(wall_finish(w.material));
    let mut openings: Vec<_> = w.openings.iter().collect();
    openings.sort_by(|a, b| a.offset.total_cmp(&b.offset));
    // Square off outer corners by half a thickness.
    let (first, last) = (-w.thickness / 2.0, len + w.thickness / 2.0);
    let mut x = first;
    for o in openings {
        let (a, b) = (o.offset, o.offset + o.width);
        if a > x { body.prism(slice(x, a, w.thickness), z, z + h); }
        if o.sill > 1e-6 { body.prism(slice(a, b, w.thickness), z, z + o.sill); }
        if h - o.sill - o.height > 1e-6 { body.prism(slice(a, b, w.thickness), z + o.sill + o.height, z + h); }
        joinery(o, w.thickness, parts, |a, b, y0, y1| {
            let p = |s: f64, side: f64| [w.start[0] + u[0] * s - u[1] * side, w.start[1] + u[1] * s + u[0] * side];
            [p(a, y0), p(b, y0), p(b, y1), p(a, y1)]
        }, z);
        x = b;
    }
    if last > x { body.prism(slice(x, last, w.thickness), z, z + h); }
    parts.push(body);
}

/// Floor rectangle of a piece of equipment, counter-clockwise.
pub fn footprint(f: &Fixture) -> [P2; 4] {
    let (sin, cos) = f.rotation_deg.to_radians().sin_cos();
    let (w, d) = (f.size[0] / 2.0, f.size[1] / 2.0);
    [[-w, -d], [w, -d], [w, d], [-w, d]]
        .map(|[x, y]| [f.position[0] + x * cos - y * sin, f.position[1] + x * sin + y * cos])
}

/// Frame, glass, leaf and handles of an opening. `at` maps a stretch of wall and a depth
/// range to a plan quad.
fn joinery(o: &Opening, thickness: f64, parts: &mut Vec<Part>, at: impl Fn(f64, f64, f64, f64) -> [P2; 4], z: f64) {
    let (a, b, z0, z1) = (o.offset, o.offset + o.width, z + o.sill, z + o.sill + o.height);
    let t = thickness / 2.0;
    let white = [0.95, 0.95, 0.94, 1.0];
    let f = 0.055_f64.min(o.width / 6.0).min(o.height / 6.0);
    let d = 0.035_f64.min(t);
    let mut frame = Part::new(&o.id, Layer::Openings, white);
    let mut post = |x0: f64, x1: f64, h0: f64, h1: f64, d: f64| frame.prism(at(x0, x1, -d, d), h0, h1);
    match o.kind {
        OpeningKind::Passage => {}
        OpeningKind::Window => {
            post(a, a + f, z0, z1, d);
            post(b - f, b, z0, z1, d);
            post(a + f, b - f, z1 - f, z1, d);
            post(a + f, b - f, z0, z0 + f, (t + 0.03).min(d + 0.12)); // sill board
            let panes = (o.width / 0.9).round().max(1.0);
            for i in 1..panes as usize {
                let x = a + o.width * i as f64 / panes;
                post(x - f / 2.0, x + f / 2.0, z0 + f, z1 - f, d);
            }
            let mut glass = Part::new(&o.id, Layer::Openings, [0.62, 0.80, 0.90, 0.28]).with(Finish::Glass);
            glass.prism(at(a + f, b - f, -0.006, 0.006), z0 + f, z1 - f);
            parts.push(glass);
        }
        OpeningKind::Door => {
            let d = t + 0.012;
            post(a, a + f, z0, z1, d);
            post(b - f, b, z0, z1, d);
            post(a + f, b - f, z1 - f, z1, d);
            let mut leaf = Part::new(&o.id, Layer::Openings, [0.55, 0.37, 0.23, 1.0]).with(Finish::Wood);
            leaf.prism(at(a + f, b - f, -0.02, 0.02), z0 + 0.005, z1 - f);
            let mut handle = Part::new(&o.id, Layer::Openings, [0.75, 0.75, 0.77, 1.0]).with(Finish::Metal);
            let x = b - f - 0.07;
            handle.prism(at(x - 0.11, x + 0.01, -0.065, -0.045), z0 + 1.02, z0 + 1.04);
            handle.prism(at(x - 0.11, x + 0.01, 0.045, 0.065), z0 + 1.02, z0 + 1.04);
            handle.prism(at(x - 0.01, x + 0.01, -0.065, 0.065), z0 + 1.02, z0 + 1.04);
            parts.extend([leaf, handle]);
        }
    }
    parts.push(frame);
}

pub(crate) fn tube(p: &mut Part, a: P3, b: P3, r: f64) {
    const SIDES: usize = 14;
    let d = sub(b, a);
    let len = (d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).sqrt();
    if len < 1e-6 { return; }
    let d = d.map(|x| x / len);
    let up = if d[2].abs() > 0.9 { [1.0, 0.0, 0.0] } else { [0.0, 0.0, 1.0] };
    let cross = |a: P3, b: P3| [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
    let u = cross(up, d);
    let ul = (u[0] * u[0] + u[1] * u[1] + u[2] * u[2]).sqrt();
    let u = u.map(|x| x / ul);
    let v = cross(d, u);
    let ring = |c: P3, i: usize| {
        let (s, k) = (std::f64::consts::TAU * (i % SIDES) as f64 / SIDES as f64).sin_cos();
        [0, 1, 2].map(|n| c[n] + r * (k * u[n] + s * v[n]))
    };
    for i in 0..SIDES {
        p.quad(ring(a, i), ring(a, i + 1), ring(b, i + 1), ring(b, i));
        p.tri(a, ring(a, i + 1), ring(a, i));
        p.tri(b, ring(b, i), ring(b, i + 1));
    }
}

fn wall_color(m: WallMaterial) -> [f32; 4] {
    use WallMaterial::*;
    match m {
        Unknown | Plasterboard => [0.94, 0.93, 0.90, 1.0],
        Brick => [0.63, 0.38, 0.30, 1.0],
        Concrete | ConcreteBlock => [0.62, 0.62, 0.60, 1.0],
        Stone => [0.70, 0.65, 0.55, 1.0],
        Timber => [0.72, 0.53, 0.34, 1.0],
        Tiled => [0.80, 0.89, 0.90, 1.0],
        Glass => [0.70, 0.88, 0.95, 0.35],
    }
}

fn floor_color(m: FloorMaterial) -> [f32; 4] {
    use FloorMaterial::*;
    match m {
        Unknown => [0.75, 0.75, 0.75, 1.0],
        Parquet => [0.70, 0.55, 0.41, 1.0],
        Laminate => [0.78, 0.67, 0.54, 1.0],
        Tile => [0.80, 0.82, 0.82, 1.0],
        Carpet => [0.66, 0.66, 0.68, 1.0],
        Vinyl => [0.66, 0.62, 0.56, 1.0],
        Concrete => [0.58, 0.58, 0.57, 1.0],
        Stone => [0.68, 0.64, 0.56, 1.0],
    }
}

fn wall_finish(m: WallMaterial) -> Finish {
    use WallMaterial::*;
    match m {
        Unknown | Plasterboard => Finish::Plain,
        Brick => Finish::Brick,
        Concrete | ConcreteBlock => Finish::Concrete,
        Stone => Finish::Stone,
        Timber => Finish::Wood,
        Tiled => Finish::Tile,
        Glass => Finish::Glass,
    }
}

fn floor_finish(m: FloorMaterial) -> Finish {
    use FloorMaterial::*;
    match m {
        Unknown | Vinyl => Finish::Plain,
        Parquet | Laminate => Finish::Parquet,
        Tile => Finish::Tile,
        Carpet => Finish::Carpet,
        Concrete => Finish::Concrete,
        Stone => Finish::Stone,
    }
}

fn system_color(s: System) -> [f32; 4] {
    use System::*;
    match s {
        ColdWater => [0.15, 0.45, 0.95, 1.0],
        HotWater => [0.95, 0.20, 0.20, 1.0],
        WasteWater => [0.45, 0.35, 0.25, 1.0],
        Heating => [0.95, 0.50, 0.10, 1.0],
        Electricity => [0.95, 0.80, 0.10, 1.0],
        Gas => [0.80, 0.85, 0.10, 1.0],
        Ventilation => [0.60, 0.75, 0.80, 1.0],
        Data => [0.55, 0.30, 0.80, 1.0],
    }
}
