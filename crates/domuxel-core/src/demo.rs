//! A two-storey sample house.
use crate::*;

fn seen(source: Source, confidence: f64) -> Evidence { Evidence { source, confidence } }

fn wall(id: &str, start: P2, end: P2, thickness: f64, material: WallMaterial) -> Wall {
    Wall { id: id.into(), start, end, thickness, height: None, material, openings: vec![], evidence: seen(Source::Measured, 0.95) }
}

fn opening(id: &str, kind: OpeningKind, offset: f64, width: f64, height: f64, sill: f64) -> Opening {
    Opening { id: id.into(), kind, offset, width, height, sill, evidence: seen(Source::Measured, 0.9) }
}

fn room(id: &str, name: &str, [x0, y0, x1, y1]: [f64; 4], floor: FloorMaterial, ceiling: Option<f64>) -> Room {
    Room { id: id.into(), name: name.into(), outline: vec![[x0, y0], [x1, y0], [x1, y1], [x0, y1]],
        ceiling_height: ceiling, floor, evidence: seen(Source::Measured, 0.95) }
}

fn fixture(id: &str, kind: FixtureKind, position: P3, size: P3) -> Fixture {
    Fixture { id: id.into(), kind, position, size, rotation_deg: 0.0, evidence: seen(Source::Detected, 0.8) }
}

/// Turns a fixture: at 0 its front faces +y, at 90 it faces -x.
fn turned(mut f: Fixture, degrees: f64) -> Fixture {
    f.rotation_deg = degrees;
    f
}

pub fn house() -> Result<Project> {
    use {FixtureKind as F, FloorMaterial as Fl, OpeningKind as O, WallMaterial as M};
    let shell = |p: &str, m| vec![
        wall(&format!("{p}-south"), [0.0, 0.0], [9.0, 0.0], 0.3, m),
        wall(&format!("{p}-east"), [9.0, 0.0], [9.0, 7.0], 0.3, m),
        wall(&format!("{p}-north"), [9.0, 7.0], [0.0, 7.0], 0.3, m),
        wall(&format!("{p}-west"), [0.0, 7.0], [0.0, 0.0], 0.3, m),
        wall(&format!("{p}-inner"), [5.5, 0.0], [5.5, 7.0], 0.1, M::Plasterboard),
    ];
    let mut ground = Level { id: "l0".into(), name: "Rez-de-chaussée".into(), elevation: 0.0, ceiling_height: 2.6,
        slab_thickness: 0.2, walls: shell("l0", M::Brick), rooms: vec![], fixtures: vec![] };
    // Outer walls also cover the edge of the upper slab.
    ground.walls[..4].iter_mut().for_each(|w| w.height = Some(2.8));
    ground.walls[0].openings = vec![opening("l0-entrance", O::Door, 6.4, 0.9, 2.15, 0.0), opening("l0-w1", O::Window, 1.2, 2.4, 1.3, 0.9)];
    ground.walls[1].openings = vec![opening("l0-w2", O::Window, 4.4, 1.2, 1.2, 1.0)];
    ground.walls[3].openings = vec![opening("l0-w3", O::Window, 4.4, 1.6, 1.3, 0.9)];
    ground.walls[4].openings = vec![opening("l0-pass", O::Passage, 1.0, 1.4, 2.1, 0.0)];
    ground.rooms = vec![room("living", "Séjour", [0.0, 0.0, 5.5, 7.0], Fl::Parquet, None),
        room("kitchen", "Cuisine", [5.5, 0.0, 9.0, 7.0], Fl::Tile, Some(2.5))];
    ground.fixtures = vec![
        turned(fixture("fireplace", F::Fireplace, [2.2, 6.55, 0.0], [1.4, 0.6, 1.2]), 180.0),
        fixture("sofa", F::Sofa, [2.2, 3.7, 0.0], [2.2, 0.95, 0.8]),
        fixture("table", F::Table, [2.6, 1.75, 0.0], [1.8, 0.9, 0.75]),
        turned(fixture("chair-1", F::Chair, [2.15, 1.15, 0.0], [0.45, 0.48, 0.85]), 0.0),
        turned(fixture("chair-2", F::Chair, [3.05, 1.15, 0.0], [0.45, 0.48, 0.85]), 0.0),
        turned(fixture("chair-3", F::Chair, [2.15, 2.35, 0.0], [0.45, 0.48, 0.85]), 180.0),
        turned(fixture("chair-4", F::Chair, [3.05, 2.35, 0.0], [0.45, 0.48, 0.85]), 180.0),
        fixture("plant", F::Plant, [0.55, 6.4, 0.0], [0.55, 0.55, 1.5]),
        fixture("rad-1", F::Radiator, [2.4, 0.22, 0.15], [1.4, 0.1, 0.6]),
        fixture("stairs", F::Stairs, [4.95, 5.0, 0.0], [0.9, 3.4, 2.8]),
        fixture("panel", F::ElectricPanel, [7.9, 0.2, 1.2], [0.35, 0.1, 0.6]),
        fixture("water-meter", F::WaterMeter, [8.6, 0.25, 0.3], [0.2, 0.15, 0.15]),
        turned(fixture("fridge", F::Fridge, [8.5, 3.0, 0.0], [0.65, 0.65, 1.85]), 90.0),
        turned(fixture("oven", F::Oven, [8.53, 3.65, 0.0], [0.6, 0.6, 0.9]), 90.0),
        turned(fixture("sink", F::Sink, [8.53, 4.88, 0.0], [1.8, 0.6, 0.9]), 90.0),
        turned(fixture("boiler", F::Boiler, [6.6, 6.65, 1.1], [0.45, 0.4, 0.8]), 180.0),
        fixture("light", F::Light, [7.2, 3.5, 2.4], [0.35, 0.35, 0.1]),
    ];
    let mut upper = Level { id: "l1".into(), name: "Étage".into(), elevation: 2.8, ceiling_height: 2.4,
        slab_thickness: 0.2, walls: shell("l1", M::Plasterboard), rooms: vec![], fixtures: vec![] };
    upper.walls[0].openings = vec![opening("l1-w1", O::Window, 1.6, 1.4, 1.2, 0.9), opening("l1-w2", O::Window, 6.6, 1.0, 1.0, 1.1)];
    upper.walls[4].openings = vec![opening("l1-d1", O::Door, 2.0, 0.83, 2.04, 0.0)];
    // The outline leaves the stairwell open.
    let mut bedroom = room("bedroom", "Chambre", [0.0, 0.0, 5.5, 7.0], Fl::Carpet, None);
    bedroom.outline = vec![[0.0, 0.0], [5.5, 0.0], [5.5, 3.3], [4.4, 3.3], [4.4, 7.0], [0.0, 7.0]];
    upper.rooms = vec![bedroom, room("bathroom", "Salle de bain", [5.5, 0.0, 9.0, 7.0], Fl::Tile, None)];
    upper.fixtures = vec![
        turned(fixture("bed", F::Bed, [2.2, 5.8, 0.0], [1.6, 2.05, 0.95]), 180.0),
        turned(fixture("wardrobe", F::Wardrobe, [0.46, 2.6, 0.0], [1.8, 0.6, 2.1]), -90.0),
        fixture("plant-2", F::Plant, [4.9, 0.6, 0.0], [0.45, 0.45, 1.2]),
        fixture("rad-2", F::Radiator, [2.3, 0.22, 0.15], [1.2, 0.1, 0.6]),
        turned(fixture("bath", F::Bathtub, [8.45, 5.8, 0.0], [1.7, 0.8, 0.55]), 90.0),
        turned(fixture("basin", F::Sink, [5.85, 4.6, 0.0], [1.2, 0.5, 0.85]), -90.0),
        turned(fixture("toilet", F::Toilet, [8.5, 3.6, 0.0], [0.38, 0.65, 0.8]), 90.0),
        fixture("shower", F::Shower, [8.35, 0.65, 0.0], [0.95, 0.95, 2.0]),
        turned(fixture("washer", F::Washer, [5.85, 6.4, 0.0], [0.6, 0.6, 0.85]), -90.0)];
    let runs = vec![
        Run { id: "cold-1".into(), system: System::ColdWater, diameter: 0.03, evidence: seen(Source::Detected, 0.7),
            path: vec![[8.6, 0.2, 0.2], [8.82, 0.2, 0.12], [8.82, 6.82, 0.12], [6.7, 6.82, 0.12], [6.7, 6.82, 1.1]] },
        Run { id: "heat-1".into(), system: System::Heating, diameter: 0.03, evidence: seen(Source::Inferred, 0.3),
            path: vec![[6.5, 6.8, 1.1], [6.5, 6.8, 0.08], [5.6, 6.8, 0.08], [5.6, 0.2, 0.08], [2.4, 0.2, 0.08], [2.4, 0.2, 0.2]] },
        Run { id: "elec-1".into(), system: System::Electricity, diameter: 0.02, evidence: seen(Source::Inferred, 0.3),
            path: vec![[7.9, 0.18, 1.8], [7.9, 0.18, 2.45], [0.4, 0.18, 2.45]] },
    ];
    let mut p = Project::new("Maison exemple");
    p.apply([ground, upper].map(|level| Command::AddLevel { level }).into_iter()
        .chain(runs.into_iter().map(|run| Command::AddRun { run })))?;
    Ok(p)
}
