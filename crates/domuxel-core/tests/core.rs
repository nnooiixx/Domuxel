use domuxel_core::{ai, demo, glb, mesh, scan, *};

#[test]
fn json_round_trip() {
    let p = demo::house().unwrap();
    let back = Project::from_json(&p.to_json().unwrap()).unwrap();
    assert_eq!(p.building(), back.building());
}

#[test]
fn failed_batch_changes_nothing() {
    let mut p = demo::house().unwrap();
    let before = p.building().clone();
    let r = p.apply([
        Command::SetFloor { room_id: "living".into(), material: FloorMaterial::Stone },
        Command::SetCeilingHeight { room_id: "living".into(), height: 90.0 },
    ]);
    assert!(matches!(r, Err(Error::Invalid(_))));
    assert_eq!(&before, p.building());
}

#[test]
fn undo_redo() {
    let mut p = demo::house().unwrap();
    let before = p.building().clone();
    p.apply([Command::Remove { id: "l0-w1".into() }]).unwrap();
    let after = p.building().clone();
    assert_ne!(before, after);
    assert!(p.undo());
    assert_eq!(&before, p.building());
    assert!(p.redo());
    assert_eq!(&after, p.building());
    assert_eq!(p.apply([Command::Remove { id: "nope".into() }]), Err(Error::UnknownId("nope".into())));
}

#[test]
fn rejects_overlapping_openings_and_crossed_rooms() {
    let mut p = demo::house().unwrap();
    let mut o = p.building().levels[0].walls[0].openings[1].clone();
    o.id = "clash".into();
    o.offset += 0.5;
    assert!(p.apply([Command::AddOpening { wall_id: "l0-south".into(), opening: o }]).is_err());
    let mut r = p.building().levels[0].rooms[0].clone();
    r.id = "bow".into();
    r.outline = vec![[0.0, 0.0], [4.0, 4.0], [4.0, 0.0], [0.0, 3.0]];
    assert!(p.apply([Command::AddRoom { level_id: "l0".into(), room: r }]).is_err());
}

/// Volume by the divergence theorem: also proves faces point outwards.
fn volume(p: &mesh::Part) -> f64 {
    p.positions.chunks(3).map(|t| {
        let [a, b, c] = [t[0], t[1], t[2]].map(|v| v.map(f64::from));
        (a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])) / 6.0
    }).sum()
}

#[test]
fn mesh_volumes_match_the_model() {
    let p = demo::house().unwrap();
    let parts = mesh::build(p.building());
    let part = |n: &str| parts.iter().find(|p| p.name == n).unwrap();
    // 9.3 m long with its corners, minus one door and one window.
    let wall = 0.3 * (9.3 * 2.8 - 0.9 * 2.15 - 2.4 * 1.3);
    assert!((volume(part("l0-south")) - wall).abs() < 1e-3);
    // L-shaped slab.
    assert!((volume(part("bedroom")) - 0.2 * (5.5 * 7.0 - 1.1 * 3.7)).abs() < 1e-3);
    assert!(volume(part("cold-1")) > 0.0);
}

#[test]
fn glb_header_is_consistent() {
    for parts in [vec![], mesh::build(demo::house().unwrap().building())] {
        let g = glb::write(&parts);
        assert_eq!(&g[..4], b"glTF");
        assert_eq!(u32::from_le_bytes(g[8..12].try_into().unwrap()) as usize, g.len());
        assert_eq!(g.len() % 4, 0);
    }
}

#[test]
fn ai_answers_are_filtered() {
    let mut p = demo::house().unwrap();
    let answer = "Sure!\n```json\n{\"floor\":{\"material\":\"vinyl\",\"confidence\":0.9},\"wall\":{\"material\":\"stone\",\"confidence\":0.2}}\n```";
    let c = ai::commands_from_answer(p.building(), answer, "kitchen", Some("l0-south"), 0.6).unwrap();
    assert_eq!(c, vec![Command::SetFloor { room_id: "kitchen".into(), material: FloorMaterial::Vinyl }]);
    p.apply(c).unwrap();
    assert!(ai::commands_from_answer(p.building(), "{\"floor\":{\"material\":\"lava\",\"confidence\":1}}", "kitchen", None, 0.6).is_err());
    assert!(ai::commands_from_answer(p.building(), "} nothing {", "kitchen", None, 0.6).is_err());
    assert!(ai::prompt().contains("\"parquet\""));
}

#[test]
fn scanned_corners_meet_and_openings_stay_put() {
    let mut walls = demo::house().unwrap().building().levels[0].walls[..2].to_vec();
    walls[0].start = [0.0, 0.0];
    walls[0].end = [8.96, 0.02];
    walls[1].start = [9.04, 0.0];
    scan::snap_corners(&mut walls, 0.15);
    assert_eq!(walls[0].end, walls[1].start);
    assert!((walls[0].end[0] - 9.0).abs() < 1e-9);
    assert!((walls[0].openings[0].offset - 6.4).abs() < 1e-9);
}
