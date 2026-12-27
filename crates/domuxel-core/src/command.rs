use crate::{Building, Error, Fixture, FloorMaterial, Level, Opening, Result, Room, Run, Wall, WallMaterial, validate};
use serde::{Deserialize, Serialize};

/// Every possible edit. The UI, the scanner and the AI all go through this enum.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum Command {
    AddLevel { level: Level },
    AddWall { level_id: String, wall: Wall },
    AddOpening { wall_id: String, opening: Opening },
    AddRoom { level_id: String, room: Room },
    AddFixture { level_id: String, fixture: Fixture },
    AddRun { run: Run },
    SetCeilingHeight { room_id: String, height: f64 },
    SetFloor { room_id: String, material: FloorMaterial },
    SetWallMaterial { wall_id: String, material: WallMaterial },
    Remove { id: String },
}

const HISTORY: usize = 100;

/// A building plus undo/redo.
#[derive(Debug, Clone)]
pub struct Project {
    building: Building,
    undo: Vec<Building>,
    redo: Vec<Building>,
}

impl Project {
    pub fn new(name: impl Into<String>) -> Self {
        Self { building: Building::new(name), undo: vec![], redo: vec![] }
    }

    pub fn from_json(json: &str) -> Result<Self> {
        let building: Building = serde_json::from_str(json).map_err(|e| Error::Json(e.to_string()))?;
        validate::check(&building)?;
        Ok(Self { building, undo: vec![], redo: vec![] })
    }

    pub fn to_json(&self) -> Result<String> {
        serde_json::to_string_pretty(&self.building).map_err(|e| Error::Json(e.to_string()))
    }

    pub fn building(&self) -> &Building {
        &self.building
    }

    /// Applies all commands as one undo step, or none of them.
    pub fn apply(&mut self, commands: impl IntoIterator<Item = Command>) -> Result<()> {
        let mut next = self.building.clone();
        for c in commands {
            run(&mut next, c)?;
        }
        validate::check(&next)?;
        self.undo.push(std::mem::replace(&mut self.building, next));
        if self.undo.len() > HISTORY {
            self.undo.remove(0);
        }
        self.redo.clear();
        Ok(())
    }

    pub fn undo(&mut self) -> bool {
        let Some(prev) = self.undo.pop() else { return false };
        self.redo.push(std::mem::replace(&mut self.building, prev));
        true
    }

    pub fn redo(&mut self) -> bool {
        let Some(next) = self.redo.pop() else { return false };
        self.undo.push(std::mem::replace(&mut self.building, next));
        true
    }
}

fn run(b: &mut Building, c: Command) -> Result<()> {
    match c {
        Command::AddLevel { level } => b.levels.push(level),
        Command::AddWall { level_id, wall } => level_mut(b, &level_id)?.walls.push(wall),
        Command::AddOpening { wall_id, opening } => wall_mut(b, &wall_id)?.openings.push(opening),
        Command::AddRoom { level_id, room } => level_mut(b, &level_id)?.rooms.push(room),
        Command::AddFixture { level_id, fixture } => level_mut(b, &level_id)?.fixtures.push(fixture),
        Command::AddRun { run } => b.runs.push(run),
        Command::SetCeilingHeight { room_id, height } => room_mut(b, &room_id)?.ceiling_height = Some(height),
        Command::SetFloor { room_id, material } => room_mut(b, &room_id)?.floor = material,
        Command::SetWallMaterial { wall_id, material } => wall_mut(b, &wall_id)?.material = material,
        Command::Remove { id } => remove(b, id)?,
    }
    Ok(())
}

fn level_mut<'a>(b: &'a mut Building, id: &str) -> Result<&'a mut Level> {
    b.levels.iter_mut().find(|l| l.id == id).ok_or_else(|| Error::UnknownId(id.into()))
}

fn wall_mut<'a>(b: &'a mut Building, id: &str) -> Result<&'a mut Wall> {
    b.levels.iter_mut().flat_map(|l| &mut l.walls).find(|w| w.id == id).ok_or_else(|| Error::UnknownId(id.into()))
}

fn room_mut<'a>(b: &'a mut Building, id: &str) -> Result<&'a mut Room> {
    b.levels.iter_mut().flat_map(|l| &mut l.rooms).find(|r| r.id == id).ok_or_else(|| Error::UnknownId(id.into()))
}

fn remove(b: &mut Building, id: String) -> Result<()> {
    let count = |b: &Building| {
        b.runs.len() + b.levels.iter().map(|l| {
            1 + l.rooms.len() + l.fixtures.len() + l.walls.iter().map(|w| 1 + w.openings.len()).sum::<usize>()
        }).sum::<usize>()
    };
    let before = count(b);
    b.runs.retain(|r| r.id != id);
    b.levels.retain(|l| l.id != id);
    for l in &mut b.levels {
        l.walls.retain(|w| w.id != id);
        l.rooms.retain(|r| r.id != id);
        l.fixtures.retain(|f| f.id != id);
        for w in &mut l.walls {
            w.openings.retain(|o| o.id != id);
        }
    }
    if count(b) == before { Err(Error::UnknownId(id)) } else { Ok(()) }
}
