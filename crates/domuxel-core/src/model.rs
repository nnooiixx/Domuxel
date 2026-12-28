use serde::{Deserialize, Serialize};

pub const SCHEMA_VERSION: u32 = 1;
pub type P2 = [f64; 2];
pub type P3 = [f64; 3];

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Building {
    pub schema_version: u32,
    pub name: String,
    #[serde(default)]
    pub levels: Vec<Level>,
    /// Pipes, cables and ducts. They may cross levels, so they use building coordinates.
    #[serde(default)]
    pub runs: Vec<Run>,
}

impl Building {
    pub fn new(name: impl Into<String>) -> Self {
        Self { schema_version: SCHEMA_VERSION, name: name.into(), levels: vec![], runs: vec![] }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Level {
    pub id: String,
    pub name: String,
    /// Height of the finished floor in building coordinates.
    pub elevation: f64,
    /// Default clear height under the ceiling.
    pub ceiling_height: f64,
    pub slab_thickness: f64,
    #[serde(default)]
    pub walls: Vec<Wall>,
    #[serde(default)]
    pub rooms: Vec<Room>,
    #[serde(default)]
    pub fixtures: Vec<Fixture>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Wall {
    pub id: String,
    pub start: P2,
    pub end: P2,
    pub thickness: f64,
    /// `None` means the level's ceiling height.
    #[serde(default)]
    pub height: Option<f64>,
    #[serde(default)]
    pub material: WallMaterial,
    #[serde(default)]
    pub openings: Vec<Opening>,
    #[serde(default)]
    pub evidence: Evidence,
}

impl Wall {
    pub fn length(&self) -> f64 {
        (self.end[0] - self.start[0]).hypot(self.end[1] - self.start[1])
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Opening {
    pub id: String,
    pub kind: OpeningKind,
    /// Distance from the wall's start to the near edge.
    pub offset: f64,
    pub width: f64,
    pub height: f64,
    /// Height of the bottom edge above the floor.
    #[serde(default)]
    pub sill: f64,
    #[serde(default)]
    pub evidence: Evidence,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Room {
    pub id: String,
    pub name: String,
    pub outline: Vec<P2>,
    #[serde(default)]
    pub ceiling_height: Option<f64>,
    #[serde(default)]
    pub floor: FloorMaterial,
    #[serde(default)]
    pub evidence: Evidence,
}

impl Room {
    pub fn area(&self) -> f64 {
        signed_area(&self.outline).abs()
    }
}

pub fn signed_area(p: &[P2]) -> f64 {
    (0..p.len()).map(|i| {
        let (a, b) = (p[i], p[(i + 1) % p.len()]);
        a[0] * b[1] - b[0] * a[1]
    }).sum::<f64>() / 2.0
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Fixture {
    pub id: String,
    pub kind: FixtureKind,
    /// Centre of the base; `z` is relative to the level's floor.
    pub position: P3,
    /// Width, depth, height.
    pub size: P3,
    #[serde(default)]
    pub rotation_deg: f64,
    #[serde(default)]
    pub evidence: Evidence,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Run {
    pub id: String,
    pub system: System,
    pub path: Vec<P3>,
    pub diameter: f64,
    #[serde(default)]
    pub evidence: Evidence,
}

impl Run {
    pub fn length(&self) -> f64 {
        self.path.windows(2).map(|s| {
            let d = [0, 1, 2].map(|i| s[1][i] - s[0][i]);
            (d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).sqrt()
        }).sum()
    }
}

/// Where a fact comes from. A camera cannot see inside a wall, so the UI must
/// always be able to tell a measured pipe from a guessed one.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Evidence {
    pub source: Source,
    pub confidence: f64,
}

impl Default for Evidence {
    /// Missing provenance is treated as a guess, never as a fact.
    fn default() -> Self {
        Self { source: Source::Inferred, confidence: 0.0 }
    }
}

macro_rules! names {
    ($(#[$m:meta])* $name:ident { $($(#[$vm:meta])* $v:ident),+ $(,)? }) => {
        $(#[$m])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
        #[serde(rename_all = "snake_case")]
        pub enum $name { $($(#[$vm])* $v),+ }
        impl $name {
            pub const ALL: &'static [$name] = &[$($name::$v),+];
        }
    };
}

names!(Source { Measured, Detected, Inferred, Manual });
names!(OpeningKind { Door, Window, Passage });
names!(#[derive(Default)] WallMaterial {
    #[default] Unknown, Plasterboard, Brick, Concrete, ConcreteBlock, Stone, Timber, Tiled, Glass
});
names!(#[derive(Default)] FloorMaterial {
    #[default] Unknown, Parquet, Laminate, Tile, Carpet, Vinyl, Concrete, Stone
});
names!(FixtureKind {
    Radiator, Fireplace, Boiler, WaterHeater, HeatPump, WaterMeter, ElectricMeter, GasMeter,
    ElectricPanel, Socket, Switch, Light, Sink, Toilet, Shower, Bathtub, Stairs, Furniture,
    Sofa, Bed, Table, Chair, Wardrobe, Fridge, Oven, Washer, Tv, Plant
});
names!(System { ColdWater, HotWater, WasteWater, Heating, Electricity, Gas, Ventilation, Data });
