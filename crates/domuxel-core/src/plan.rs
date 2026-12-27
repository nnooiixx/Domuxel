//! 2D floor plan of one level, as shapes that any canvas can draw.
use crate::{Building, Level, OpeningKind, P2, mesh};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Style { Room, Wall, Glass, Door, Fixture, Pipe }

#[derive(Debug, Clone, PartialEq)]
pub struct Shape {
    pub id: String,
    pub style: Style,
    pub points: Vec<P2>,
    pub closed: bool,
}

pub fn shapes(b: &Building, l: &Level) -> Vec<Shape> {
    let mut out = vec![];
    let mut add = |id: &str, style, points, closed| out.push(Shape { id: id.into(), style, points, closed });
    for r in &l.rooms {
        add(&r.id, Style::Room, r.outline.clone(), true);
    }
    for w in &l.walls {
        let len = w.length();
        let u = [(w.end[0] - w.start[0]) / len, (w.end[1] - w.start[1]) / len];
        let at = |s: f64, side: f64| [w.start[0] + u[0] * s - u[1] * side, w.start[1] + u[1] * s + u[0] * side];
        let t = w.thickness / 2.0;
        let rect = |a: f64, b: f64, t: f64| vec![at(a, -t), at(b, -t), at(b, t), at(a, t)];
        let mut openings: Vec<_> = w.openings.iter().collect();
        openings.sort_by(|a, b| a.offset.total_cmp(&b.offset));
        let mut x = -t;
        for o in openings {
            let (a, b) = (o.offset, o.offset + o.width);
            if a > x { add(&w.id, Style::Wall, rect(x, a, t), true); }
            match o.kind {
                OpeningKind::Window => add(&o.id, Style::Glass, rect(a, b, t), true),
                OpeningKind::Door => {
                    // Leaf and swing, drawn towards the room (left of the wall).
                    let mut arc = vec![at(a, 0.0)];
                    arc.extend((0..=8).rev().map(|k| {
                        let (s, c) = (std::f64::consts::FRAC_PI_2 * f64::from(k) / 8.0).sin_cos();
                        at(a + o.width * c, o.width * s)
                    }));
                    add(&o.id, Style::Door, arc, false);
                }
                OpeningKind::Passage => {}
            }
            x = b;
        }
        if len + t > x { add(&w.id, Style::Wall, rect(x, len + t, t), true); }
    }
    for f in &l.fixtures {
        add(&f.id, Style::Fixture, mesh::footprint(f).to_vec(), true);
    }
    let top = l.elevation + l.ceiling_height + 0.1;
    for r in b.runs.iter().filter(|r| r.path[0][2] >= l.elevation - 0.1 && r.path[0][2] < top) {
        add(&r.id, Style::Pipe, r.path.iter().map(|p| [p[0], p[1]]).collect(), false);
    }
    out
}
