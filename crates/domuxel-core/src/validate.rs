//! Physical sanity checks, run on every change whatever its author (AI, scan or user).
use crate::{Building, Error, Evidence, P2, Result, SCHEMA_VERSION, signed_area};
use std::collections::HashSet;

const EPS: f64 = 1e-6;
const MAX_COORD: f64 = 1_000.0;

fn fail<T>(msg: String) -> Result<T> {
    Err(Error::Invalid(msg))
}

fn range(id: &str, what: &str, v: f64, min: f64, max: f64) -> Result<()> {
    // NaN and infinities fail this test too.
    if (min..=max).contains(&v) { Ok(()) } else { fail(format!("{id}: {what} = {v}, expected {min}..{max}")) }
}

fn coords(id: &str, p: &[f64]) -> Result<()> {
    p.iter().try_for_each(|v| range(id, "coordinate", *v, -MAX_COORD, MAX_COORD))
}

fn evidence(id: &str, e: &Evidence) -> Result<()> {
    range(id, "confidence", e.confidence, 0.0, 1.0)
}

pub fn check(b: &Building) -> Result<()> {
    if b.schema_version != SCHEMA_VERSION {
        return fail(format!("schema version {} is not supported", b.schema_version));
    }
    let mut ids = HashSet::new();
    let mut unique = |id: &str| {
        if id.is_empty() { return fail("empty id".into()); }
        if ids.insert(id.to_owned()) { Ok(()) } else { fail(format!("duplicate id {id}")) }
    };
    for l in &b.levels {
        unique(&l.id)?;
        coords(&l.id, &[l.elevation])?;
        range(&l.id, "ceiling height", l.ceiling_height, 1.0, 20.0)?;
        range(&l.id, "slab thickness", l.slab_thickness, 0.01, 2.0)?;
        for w in &l.walls {
            unique(&w.id)?;
            coords(&w.id, &w.start)?;
            coords(&w.id, &w.end)?;
            evidence(&w.id, &w.evidence)?;
            range(&w.id, "length", w.length(), 0.05, MAX_COORD)?;
            range(&w.id, "thickness", w.thickness, 0.01, 2.0)?;
            let h = w.height.unwrap_or(l.ceiling_height);
            range(&w.id, "height", h, 0.1, 20.0)?;
            let mut spans: Vec<(f64, f64, &str)> = vec![];
            for o in &w.openings {
                unique(&o.id)?;
                evidence(&o.id, &o.evidence)?;
                range(&o.id, "width", o.width, 0.1, MAX_COORD)?;
                range(&o.id, "height", o.height, 0.1, 20.0)?;
                range(&o.id, "offset", o.offset, 0.0, MAX_COORD)?;
                range(&o.id, "sill", o.sill, 0.0, 20.0)?;
                if o.offset + o.width > w.length() + EPS || o.sill + o.height > h + EPS {
                    return fail(format!("{} does not fit in wall {}", o.id, w.id));
                }
                spans.push((o.offset, o.offset + o.width, &o.id));
            }
            spans.sort_by(|a, b| a.0.total_cmp(&b.0));
            if let Some(p) = spans.windows(2).find(|p| p[0].1 > p[1].0 + EPS) {
                return fail(format!("{} overlaps {}", p[0].2, p[1].2));
            }
        }
        for r in &l.rooms {
            unique(&r.id)?;
            evidence(&r.id, &r.evidence)?;
            r.outline.iter().try_for_each(|p| coords(&r.id, p))?;
            range(&r.id, "ceiling height", r.ceiling_height.unwrap_or(l.ceiling_height), 1.0, 20.0)?;
            if r.outline.len() < 3 || signed_area(&r.outline).abs() < 0.1 {
                return fail(format!("{}: outline is degenerate", r.id));
            }
            if self_intersects(&r.outline) {
                return fail(format!("{}: outline crosses itself", r.id));
            }
        }
        for f in &l.fixtures {
            unique(&f.id)?;
            coords(&f.id, &f.position)?;
            evidence(&f.id, &f.evidence)?;
            range(&f.id, "rotation", f.rotation_deg, -360.0, 360.0)?;
            f.size.iter().try_for_each(|s| range(&f.id, "size", *s, 0.005, 50.0))?;
        }
    }
    for r in &b.runs {
        unique(&r.id)?;
        evidence(&r.id, &r.evidence)?;
        range(&r.id, "diameter", r.diameter, 0.001, 1.0)?;
        if r.path.len() < 2 { return fail(format!("{}: a run needs two points", r.id)); }
        r.path.iter().try_for_each(|p| coords(&r.id, p))?;
    }
    Ok(())
}

pub(crate) fn self_intersects(p: &[P2]) -> bool {
    let cross = |a: P2, b: P2, c: P2| (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    let n = p.len();
    for i in 0..n {
        for j in i + 2..n {
            if i == 0 && j == n - 1 { continue; } // neighbours share a corner
            let (a, b, c, d) = (p[i], p[i + 1], p[j], p[(j + 1) % n]);
            if cross(a, b, c) * cross(a, b, d) < 0.0 && cross(c, d, a) * cross(c, d, b) < 0.0 {
                return true;
            }
        }
    }
    false
}
