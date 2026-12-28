//! Recognisable shapes for equipment and furniture. Everything stays inside the
//! fixture's box. In local axes, `x` runs along the wall and `y` points into the room.
use crate::{Fixture, FixtureKind, P3, mesh::{Finish, Layer, Part, tube}};

type Look = ([f32; 4], Finish);

const WHITE: Look = ([0.95, 0.95, 0.95, 1.0], Finish::Plain);
const CERAMIC: Look = ([0.97, 0.97, 0.98, 1.0], Finish::Plain);
const DARK: Look = ([0.13, 0.14, 0.16, 1.0], Finish::Plain);
const GREY: Look = ([0.60, 0.62, 0.64, 1.0], Finish::Plain);
const STEEL: Look = ([0.76, 0.77, 0.79, 1.0], Finish::Metal);
const OAK: Look = ([0.76, 0.63, 0.48, 1.0], Finish::Wood);
const WALNUT: Look = ([0.45, 0.30, 0.20, 1.0], Finish::Wood);
const GLASS: Look = ([0.70, 0.86, 0.92, 0.25], Finish::Glass);
const WATER: Look = ([0.35, 0.68, 0.85, 1.0], Finish::Plain);

struct Kit<'a> {
    f: &'a Fixture,
    z: f64,
    parts: Vec<(Look, Part)>,
}

impl Kit<'_> {
    fn part(&mut self, look: Look) -> &mut Part {
        let i = self.parts.iter().position(|p| p.0 == look).unwrap_or_else(|| {
            self.parts.push((look, Part::new(&self.f.id, Layer::Fixtures, look.0).with(look.1)));
            self.parts.len() - 1
        });
        &mut self.parts[i].1
    }

    fn at(&self, x: f64, y: f64) -> [f64; 2] {
        let (s, c) = self.f.rotation_deg.to_radians().sin_cos();
        [self.f.position[0] + x * c - y * s, self.f.position[1] + x * s + y * c]
    }

    /// Box from fractions of the fixture: -1 to 1 sideways and in depth, 0 to 1 upwards.
    fn block(&mut self, look: Look, x: [f64; 2], y: [f64; 2], z: [f64; 2]) {
        let [w, d, h] = self.f.size;
        self.cuboid(look, x.map(|v| v * w / 2.0), y.map(|v| v * d / 2.0), z.map(|v| v * h));
    }

    /// Box in metres.
    fn cuboid(&mut self, look: Look, x: [f64; 2], y: [f64; 2], z: [f64; 2]) {
        if x[1] - x[0] < 1e-4 || y[1] - y[0] < 1e-4 || z[1] - z[0] < 1e-4 { return; }
        let base = [self.at(x[0], y[0]), self.at(x[1], y[0]), self.at(x[1], y[1]), self.at(x[0], y[1])];
        let e = self.z;
        self.part(look).prism(base, e + z[0], e + z[1]);
    }

    /// Round bar between two local points, in metres.
    fn rod(&mut self, look: Look, a: P3, b: P3, r: f64) {
        let e = self.z;
        let [p, q] = [a, b].map(|v| {
            let [x, y] = self.at(v[0], v[1]);
            [x, y, e + v[2]]
        });
        tube(self.part(look), p, q, r);
    }

    fn legs(&mut self, look: Look, r: f64, top: f64) {
        let [w, d, _] = self.f.size;
        for (x, y) in [(-1.0, -1.0), (1.0, -1.0), (-1.0, 1.0), (1.0, 1.0)] {
            let (x, y) = (x * (w / 2.0 - 2.0 * r), y * (d / 2.0 - 2.0 * r));
            self.rod(look, [x, y, 0.0], [x, y, top], r);
        }
    }
}

pub fn build(elevation: f64, f: &Fixture, out: &mut Vec<Part>) {
    use FixtureKind::*;
    let mut k = Kit { f, z: elevation + f.position[2], parts: vec![] };
    let [w, d, h] = f.size;
    let (x, y) = (w / 2.0, d / 2.0);
    const ALL: [f64; 2] = [-1.0, 1.0];
    match f.kind {
        Radiator => {
            k.block(WHITE, ALL, [-0.4, 0.3], [0.04, 0.96]);
            let n = (w / 0.06).floor().clamp(3.0, 60.0);
            for i in 0..n as usize {
                let c = -x + w * (i as f64 + 0.5) / n;
                k.cuboid(WHITE, [c - w / n * 0.32, c + w / n * 0.32], [y * 0.3, y], [0.0, h]);
            }
            k.rod(STEEL, [x - 0.02, 0.0, h * 0.06], [x, 0.0, h * 0.06], y.min(0.02));
        }
        Fireplace => {
            let look = ([0.86, 0.83, 0.78, 1.0], Finish::Stone);
            k.block(look, [-0.92, -0.58], [-1.0, 0.8], [0.0, 0.9]);
            k.block(look, [0.58, 0.92], [-1.0, 0.8], [0.0, 0.9]);
            k.block(look, [-0.58, 0.58], [-1.0, 0.8], [0.68, 0.9]);
            k.block(DARK, [-0.58, 0.58], [-1.0, -0.6], [0.0, 0.68]);
            k.block(DARK, [-0.58, 0.58], [-0.6, 0.6], [0.0, 0.04]);
            k.block(WALNUT, ALL, ALL, [0.9, 1.0]);
            for i in 0..3 {
                let z = h * 0.08 + 0.05 * f64::from(i);
                k.rod(WALNUT, [-w * 0.18, y * (0.1 - 0.15 * f64::from(i % 2)), z], [w * 0.18, y * (-0.1 + 0.2 * f64::from(i % 2)), z], 0.03);
            }
            k.block(([1.0, 0.42, 0.12, 1.0], Finish::Glow), [-0.22, 0.22], [-0.2, 0.0], [0.05, 0.3]);
        }
        Boiler | HeatPump => {
            k.block(WHITE, ALL, ALL, [0.0, 1.0]);
            if f.kind == Boiler {
                k.cuboid(DARK, [-x * 0.6, x * 0.6], [y, y + 0.004], [h * 0.12, h * 0.26]);
                k.cuboid(([0.35, 0.80, 0.95, 1.0], Finish::Glow), [-x * 0.18, x * 0.18], [y + 0.004, y + 0.006], [h * 0.15, h * 0.23]);
            } else {
                for i in 0..4 {
                    let z = h * (0.10 + 0.07 * f64::from(i));
                    k.cuboid(GREY, [-x * 0.9, x * 0.9], [y, y + 0.004], [z, z + h * 0.025]);
                }
            }
        }
        WaterHeater => {
            let r = x.min(y);
            k.rod(WHITE, [0.0, 0.0, h * 0.03], [0.0, 0.0, h], r);
            k.rod(GREY, [0.0, 0.0, 0.0], [0.0, 0.0, h * 0.03], r * 0.9);
            for (s, c) in [(-0.4, [0.2, 0.45, 0.95, 1.0]), (0.4, [0.92, 0.25, 0.2, 1.0])] {
                k.rod((c, Finish::Metal), [s * r, 0.0, 0.0], [s * r, 0.0, h * 0.05], 0.014);
            }
        }
        WaterMeter | GasMeter | ElectricMeter => {
            let body = match f.kind {
                WaterMeter => ([0.20, 0.45, 0.80, 1.0], Finish::Plain),
                GasMeter => ([0.93, 0.80, 0.25, 1.0], Finish::Plain),
                _ => ([0.55, 0.78, 0.25, 1.0], Finish::Plain),
            };
            k.block(body, ALL, [-1.0, 0.8], [0.0, 1.0]);
            k.block(WHITE, [-0.65, 0.65], [0.8, 0.9], [0.5, 0.85]);
            k.block(DARK, [-0.5, 0.5], [0.9, 1.0], [0.58, 0.77]);
        }
        ElectricPanel => {
            k.block(WHITE, ALL, [-1.0, 0.7], [0.0, 1.0]);
            for i in 0..3 {
                let z = 0.12 + 0.28 * f64::from(i);
                k.block(GREY, [-0.85, 0.85], [0.7, 0.8], [z, z + 0.18]);
                for j in 0..7 {
                    let c = -0.72 + 0.24 * f64::from(j);
                    k.block(DARK, [c - 0.05, c + 0.05], [0.8, 1.0], [z + 0.06, z + 0.12]);
                }
            }
        }
        Socket => {
            k.block(WHITE, ALL, [-1.0, 0.5], [0.0, 1.0]);
            k.block(GREY, [-0.6, 0.6], [0.5, 0.75], [0.2, 0.8]);
            k.block(DARK, [-0.35, -0.15], [0.75, 1.0], [0.44, 0.56]);
            k.block(DARK, [0.15, 0.35], [0.75, 1.0], [0.44, 0.56]);
        }
        Switch => {
            k.block(WHITE, ALL, [-1.0, 0.3], [0.0, 1.0]);
            k.block(CERAMIC, [-0.6, 0.6], [0.3, 1.0], [0.2, 0.8]);
        }
        Light => {
            let r = x.min(y);
            k.rod(([1.0, 0.93, 0.78, 1.0], Finish::Glow), [0.0, 0.0, 0.0], [0.0, 0.0, h * 0.7], r);
            k.rod(STEEL, [0.0, 0.0, h * 0.7], [0.0, 0.0, h], r * 0.6);
        }
        Sink => {
            k.block(WHITE, [-0.97, 0.97], [-1.0, 0.92], [0.08, 0.94]);
            k.block(DARK, [-0.95, 0.95], [-1.0, 0.8], [0.0, 0.08]);
            let doors = (w / 0.55).round().max(1.0);
            for i in 0..doors as usize {
                let (a, b) = (-x + w * i as f64 / doors, -x + w * (i as f64 + 1.0) / doors);
                k.cuboid(OAK, [a + 0.015, b - 0.015], [y * 0.92, y * 0.97], [h * 0.1, h * 0.92]);
            }
            // Worktop around the basin.
            let (bw, by0, by1) = ((x * 0.8).min(0.27), -y * 0.45, y * 0.6);
            let top = [h * 0.95, h * 0.98];
            let stone = ([0.32, 0.33, 0.35, 1.0], Finish::Stone);
            k.cuboid(stone, [-x, -bw], [-y, y], top);
            k.cuboid(stone, [bw, x], [-y, y], top);
            k.cuboid(stone, [-bw, bw], [-y, by0], top);
            k.cuboid(stone, [-bw, bw], [by1, y], top);
            k.cuboid(STEEL, [-bw, bw], [by0, by1], [h * 0.94, h * 0.945]);
            let tap = -y * 0.72;
            k.rod(STEEL, [0.0, tap, h * 0.98], [0.0, tap, h * 0.98 + 0.2], 0.012);
            k.rod(STEEL, [0.0, tap, h * 0.98 + 0.2], [0.0, tap + d * 0.28, h * 0.98 + 0.2], 0.012);
        }
        Toilet => {
            k.block(CERAMIC, [-0.95, 0.95], [-1.0, -0.45], [0.42, 1.0]);
            k.block(CERAMIC, [-0.5, 0.5], [-0.9, 0.5], [0.0, 0.42]);
            let r = x * 0.95;
            k.rod(CERAMIC, [0.0, y - r, h * 0.3], [0.0, y - r, h * 0.48], r);
            k.cuboid(CERAMIC, [-r, r], [-y * 0.5, y - r], [h * 0.3, h * 0.48]);
            k.rod(GREY, [0.0, y - r, h * 0.48], [0.0, y - r, h * 0.485], r * 0.72);
            k.rod(STEEL, [0.0, -y * 0.72, h * 0.985], [0.0, -y * 0.72, h], 0.025);
        }
        Shower => {
            k.block(CERAMIC, ALL, ALL, [0.0, 0.03]);
            k.rod(STEEL, [0.0, 0.0, h * 0.03], [0.0, 0.0, h * 0.033], 0.05);
            k.cuboid(GLASS, [-x, x], [y - 0.012, y], [h * 0.03, h * 0.97]);
            k.cuboid(GLASS, [x - 0.012, x], [-y, y - 0.012], [h * 0.03, h * 0.97]);
            k.rod(STEEL, [-x * 0.5, -y + 0.03, h * 0.45], [-x * 0.5, -y + 0.03, h * 0.97], 0.012);
            k.rod(STEEL, [-x * 0.5, -y + 0.03, h * 0.97], [-x * 0.5, 0.0, h * 0.97], 0.012);
            k.rod(STEEL, [-x * 0.5, 0.0, h * 0.945], [-x * 0.5, 0.0, h * 0.97], 0.1);
        }
        Bathtub => {
            let t = 0.07_f64.min(x * 0.3).min(y * 0.3);
            k.cuboid(CERAMIC, [-x, x], [-y, -y + t], [0.0, h]);
            k.cuboid(CERAMIC, [-x, x], [y - t, y], [0.0, h]);
            k.cuboid(CERAMIC, [-x, -x + t], [-y + t, y - t], [0.0, h]);
            k.cuboid(CERAMIC, [x - t, x], [-y + t, y - t], [0.0, h]);
            k.cuboid(WATER, [-x + t, x - t], [-y + t, y - t], [0.0, h * 0.7]);
            k.rod(STEEL, [-x + t * 0.5, 0.0, h], [-x + t * 0.5, 0.0, h + 0.12], 0.014);
            k.rod(STEEL, [-x + t * 0.5, 0.0, h + 0.12], [-x + t + 0.1, 0.0, h + 0.12], 0.014);
        }
        Stairs => {
            let n = (h / 0.18).ceil().max(1.0); // steps of at most 18 cm
            for i in 0..n as usize {
                let i = i as f64;
                let (a, b, top) = (-y + d * i / n, -y + d * (i + 1.0) / n, h * (i + 1.0) / n);
                let tread = 0.04_f64.min(h / n);
                k.cuboid(WHITE, [-x + 0.01, x - 0.01], [a + 0.01, b], [0.0, top - tread]);
                k.cuboid(OAK, [-x, x], [a, b], [top - tread, top]);
            }
        }
        Furniture => {
            k.block(OAK, ALL, [-1.0, 0.94], [0.12, 1.0]);
            for (a, b) in [(-0.97, -0.02), (0.02, 0.97)] {
                k.block(WHITE, [a, b], [0.94, 0.98], [0.16, 0.94]);
                k.block(STEEL, [(a + b) / 2.0 - 0.12, (a + b) / 2.0 + 0.12], [0.98, 1.0], [0.82, 0.84]);
            }
            k.legs(DARK, 0.018, h * 0.12);
        }
        Sofa => {
            let cloth = ([0.55, 0.60, 0.66, 1.0], Finish::Carpet);
            let pad = ([0.64, 0.68, 0.73, 1.0], Finish::Carpet);
            let arm = 0.16_f64.min(w * 0.12);
            k.cuboid(cloth, [-x, x], [-y, y * 0.95], [h * 0.1, h * 0.34]);
            k.cuboid(cloth, [-x, x], [-y, -y + d * 0.22], [h * 0.34, h]);
            k.cuboid(cloth, [-x, -x + arm], [-y + d * 0.22, y * 0.95], [h * 0.34, h * 0.72]);
            k.cuboid(cloth, [x - arm, x], [-y + d * 0.22, y * 0.95], [h * 0.34, h * 0.72]);
            let (l, n) = (w - 2.0 * arm, ((w - 2.0 * arm) / 0.75).round().max(1.0));
            for i in 0..n as usize {
                let (a, b) = (-l / 2.0 + l * i as f64 / n, -l / 2.0 + l * (i as f64 + 1.0) / n);
                k.cuboid(pad, [a + 0.01, b - 0.01], [-y + d * 0.24, y], [h * 0.35, h * 0.54]);
                k.cuboid(pad, [a + 0.03, b - 0.03], [-y + d * 0.22, -y + d * 0.38], [h * 0.55, h * 0.95]);
            }
            k.legs(WALNUT, 0.02, h * 0.1);
        }
        Bed => {
            k.block(OAK, ALL, [-1.0, -0.94], [0.0, 1.0]);
            k.block(OAK, ALL, [-0.94, 1.0], [0.1, 0.32]);
            k.block(WHITE, [-0.96, 0.96], [-0.93, 0.97], [0.32, 0.52]);
            k.block(([0.47, 0.56, 0.66, 1.0], Finish::Carpet), [-0.99, 0.99], [-0.35, 0.99], [0.34, 0.57]);
            for (a, b) in [(-0.88, -0.06), (0.06, 0.88)] {
                k.block(CERAMIC, [a, b], [-0.88, -0.5], [0.52, 0.66]);
            }
        }
        Table => {
            k.block(OAK, ALL, ALL, [0.94, 1.0]);
            k.legs(DARK, 0.022, h * 0.94);
        }
        Chair => {
            k.block(OAK, ALL, [-0.9, 1.0], [0.50, 0.545]);
            k.block(OAK, [-0.92, 0.92], [-1.0, -0.9], [0.68, 1.0]);
            k.legs(DARK, 0.014, h * 0.5);
            for s in [-1.0, 1.0] {
                k.rod(DARK, [s * (x - 0.028), -y * 0.94, h * 0.5], [s * (x - 0.028), -y * 0.94, h * 0.7], 0.012);
            }
        }
        Wardrobe => {
            k.block(WHITE, ALL, [-1.0, 0.95], [0.0, 1.0]);
            let n = (w / 0.55).round().max(1.0);
            for i in 0..n as usize {
                let (a, b) = (-x + w * i as f64 / n, -x + w * (i as f64 + 1.0) / n);
                k.cuboid(OAK, [a + 0.006, b - 0.006], [y * 0.95, y * 0.985], [h * 0.03, h * 0.99]);
                k.cuboid(DARK, [b - 0.05, b - 0.035], [y * 0.985, y], [h * 0.42, h * 0.55]);
            }
        }
        Fridge => {
            k.block(STEEL, ALL, [-1.0, 0.92], [0.0, 1.0]);
            k.block(STEEL, [-0.99, 0.99], [0.93, 0.98], [0.01, 0.35]);
            k.block(STEEL, [-0.99, 0.99], [0.93, 0.98], [0.36, 0.995]);
            k.block(DARK, [-0.9, -0.84], [0.98, 1.0], [0.42, 0.7]);
            k.block(DARK, [-0.9, -0.84], [0.98, 1.0], [0.22, 0.32]);
        }
        Oven => {
            k.block(STEEL, ALL, [-1.0, 0.95], [0.0, 0.97]);
            k.block(DARK, ALL, [-1.0, 0.95], [0.97, 1.0]);
            k.block(DARK, [-0.82, 0.82], [0.95, 0.98], [0.18, 0.66]);
            k.block(GREY, [-0.8, 0.8], [0.98, 1.0], [0.71, 0.735]);
            for i in 0..4 {
                let c = -0.6 + 0.4 * f64::from(i);
                k.block(DARK, [c - 0.06, c + 0.06], [0.95, 1.0], [0.82, 0.89]);
            }
        }
        Washer => {
            k.block(WHITE, ALL, [-1.0, 0.94], [0.0, 1.0]);
            let c = h * 0.45;
            let r = (x * 0.68).min(h * 0.36);
            k.rod(STEEL, [0.0, y * 0.94, c], [0.0, y * 0.97, c], r);
            k.rod(DARK, [0.0, y * 0.97, c], [0.0, y, c], r * 0.78);
            k.block(GREY, [-0.9, 0.9], [0.94, 0.96], [0.86, 0.95]);
        }
        Tv => {
            k.block(DARK, ALL, ALL, [0.0, 1.0]);
            k.cuboid(([0.10, 0.16, 0.24, 1.0], Finish::Glass), [-x * 0.98, x * 0.98], [y, y + 0.002], [h * 0.03, h * 0.98]);
        }
        Plant => {
            let r = x.min(y);
            k.rod(([0.80, 0.52, 0.38, 1.0], Finish::Plain), [0.0, 0.0, 0.0], [0.0, 0.0, h * 0.28], r * 0.6);
            k.rod(WALNUT, [0.0, 0.0, h * 0.28], [0.0, 0.0, h * 0.6], 0.015);
            let greens = [[0.25, 0.48, 0.28, 1.0], [0.33, 0.58, 0.34, 1.0]];
            for i in 0..14 {
                let t = f64::from(i);
                let (s, c) = (t * 2.4).sin_cos();
                let (low, high) = (h * (0.36 + 0.022 * t), (h * (0.62 + 0.03 * t)).min(h));
                let reach = r * (0.95 - 0.035 * t);
                k.rod((greens[i as usize % 2], Finish::Plain), [0.0, 0.0, low], [c * reach, s * reach, high], 0.028);
            }
        }
    }
    out.extend(k.parts.into_iter().map(|p| p.1));
}
