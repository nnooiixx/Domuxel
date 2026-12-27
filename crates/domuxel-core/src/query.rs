//! Read-only questions about a building: what is under the finger, and how much there is.
use crate::{Building, P3, System, mesh::Part};
use std::fmt::Write;

/// Name of the first visible part along a ray. Back faces are ignored, as on screen.
pub fn pick<'a>(parts: &'a [Part], origin: P3, dir: P3) -> Option<&'a Part> {
    let sub = |a: P3, b: P3| [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
    let cross = |a: P3, b: P3| [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
    let dot = |a: P3, b: P3| a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    let mut best: Option<(f64, &'a Part)> = None;
    for part in parts {
        for t in part.positions.as_chunks::<3>().0 {
            let [a, b, c] = t.map(|v| v.map(f64::from));
            let (e1, e2) = (sub(b, a), sub(c, a));
            let h = cross(dir, e2);
            let det = dot(e1, h);
            if det < 1e-12 { continue; }
            let s = sub(origin, a);
            let u = dot(s, h) / det;
            let q = cross(s, e1);
            let v = dot(dir, q) / det;
            if u < 0.0 || v < 0.0 || u + v > 1.0 { continue; }
            let d = dot(e2, q) / det;
            if d > 1e-6 && best.is_none_or(|x| d < x.0) { best = Some((d, part)); }
        }
    }
    best.map(|x| x.1)
}

#[derive(Debug, Clone, PartialEq)]
pub struct RoomReport {
    pub id: String,
    pub name: String,
    pub level: String,
    pub area: f64,
    pub perimeter: f64,
    pub height: f64,
    pub volume: f64,
    /// Wall surface without its openings: what there is to paint.
    pub wall_area: f64,
}

pub fn rooms(b: &Building) -> Vec<RoomReport> {
    b.levels.iter().flat_map(|l| l.rooms.iter().map(move |r| {
        let n = r.outline.len();
        let perimeter: f64 = (0..n).map(|i| {
            let (p, q) = (r.outline[i], r.outline[(i + 1) % n]);
            (p[0] - q[0]).hypot(p[1] - q[1])
        }).sum();
        let height = r.ceiling_height.unwrap_or(l.ceiling_height);
        let prefix = format!("{}-wall-", r.id);
        let holes: f64 = l.walls.iter().filter(|w| w.id.starts_with(&prefix))
            .flat_map(|w| &w.openings).map(|o| o.width * o.height).sum();
        RoomReport { id: r.id.clone(), name: r.name.clone(), level: l.name.clone(), area: r.area(), perimeter,
            height, volume: r.area() * height, wall_area: (perimeter * height - holes).max(0.0) }
    })).collect()
}

/// Length of pipes and cables per system.
pub fn networks(b: &Building) -> Vec<(System, f64)> {
    System::ALL.iter().filter_map(|s| {
        let len: f64 = b.runs.iter().filter(|r| r.system == *s).map(|r| r.length()).sum();
        (len > 0.0).then_some((*s, len))
    }).collect()
}

/// Spreadsheet of the rooms: semicolons and decimal commas, as French Excel expects.
pub fn csv(b: &Building) -> String {
    let num = |v: f64| format!("{v:.2}").replace('.', ",");
    // Quotes are doubled, and a leading formula sign is neutralised.
    let text = |s: &str| {
        let guard = if s.starts_with(['=', '+', '-', '@']) { "'" } else { "" };
        format!("\"{guard}{}\"", s.replace('"', "\"\""))
    };
    let mut out = String::from("\u{feff}Niveau;Pièce;Surface (m²);Périmètre (m);Hauteur (m);Volume (m³);Murs à peindre (m²)\r\n");
    for r in rooms(b) {
        let _ = write!(out, "{};{};{};{};{};{};{}\r\n", text(&r.level), text(&r.name), num(r.area),
            num(r.perimeter), num(r.height), num(r.volume), num(r.wall_area));
    }
    out
}
