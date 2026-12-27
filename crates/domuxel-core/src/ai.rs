//! Contract between the on-device vision model and the core.
//!
//! The host app runs the model with its native runtime. The core builds the prompt
//! and turns the raw answer into validated commands. The model may only label what
//! it sees: measurements come from the depth sensor or from the user.
use crate::{Building, Command, Error, FloorMaterial, Result, Source, WallMaterial};
use serde::Deserialize;

/// Labels accepted from the model for one photo of a room.
#[derive(Debug, Deserialize)]
struct Labels {
    #[serde(default)]
    floor: Option<Label<FloorMaterial>>,
    #[serde(default)]
    wall: Option<Label<WallMaterial>>,
}

#[derive(Debug, Deserialize)]
struct Label<T> {
    material: T,
    confidence: f64,
}

pub fn prompt() -> String {
    let list = |v: serde_json::Value| v.to_string();
    format!(
        "You see one photo of a room. Classify the main floor and the main wall surface.\n\
         Answer with JSON only: {{\"floor\":{{\"material\":F,\"confidence\":0..1}},\
         \"wall\":{{\"material\":W,\"confidence\":0..1}}}}\n\
         F is one of {}\nW is one of {}\n\
         Use \"unknown\" when unsure. Never estimate dimensions.",
        list(serde_json::json!(FloorMaterial::ALL)),
        list(serde_json::json!(WallMaterial::ALL)),
    )
}

/// Turns the model's answer into commands for one room and the wall in view.
/// Answers under `min_confidence` are dropped, and so are values that the user
/// confirmed by hand.
pub fn commands_from_answer(
    b: &Building, answer: &str, room_id: &str, wall_id: Option<&str>, min_confidence: f64,
) -> Result<Vec<Command>> {
    let json = match (answer.find('{'), answer.rfind('}')) {
        (Some(a), Some(z)) if a < z => &answer[a..=z], // models often add a code fence
        _ => return Err(Error::Json("no JSON object in the answer".into())),
    };
    let labels: Labels = serde_json::from_str(json).map_err(|e| Error::Json(e.to_string()))?;
    let mut out = vec![];
    if let Some(l) = labels.floor {
        let room = b.levels.iter().flat_map(|l| &l.rooms).find(|r| r.id == room_id)
            .ok_or_else(|| Error::UnknownId(room_id.into()))?;
        let locked = room.evidence.source == Source::Manual && room.floor != FloorMaterial::Unknown;
        if l.confidence >= min_confidence && l.material != FloorMaterial::Unknown && !locked {
            out.push(Command::SetFloor { room_id: room_id.into(), material: l.material });
        }
    }
    if let (Some(l), Some(id)) = (labels.wall, wall_id) {
        let wall = b.levels.iter().flat_map(|l| &l.walls).find(|w| w.id == id)
            .ok_or_else(|| Error::UnknownId(id.into()))?;
        let locked = wall.evidence.source == Source::Manual && wall.material != WallMaterial::Unknown;
        if l.confidence >= min_confidence && l.material != WallMaterial::Unknown && !locked {
            out.push(Command::SetWallMaterial { wall_id: id.into(), material: l.material });
        }
    }
    Ok(out)
}
