use domuxel_core::{capture::{Capture, Placement, Ray, square_up}, mesh, plan, query, *};

const FLOOR: f64 = -1.4;

/// Ray from a phone held 1.5 m above the floor `z`, towards a point of the home.
fn aim_at(place: &Placement, from: P2, z: f64, to: P3) -> Ray {
    // Go through the AR frame, as the app does.
    let m = place.matrix();
    let ar = |p: P3| [0, 1, 2].map(|r| m[r] * p[0] + m[4 + r] * p[1] + m[8 + r] * p[2] + m[12 + r]);
    let (o, t) = (ar([from[0], from[1], z + 1.5]), ar([to[0], to[1], z + to[2]]));
    Ray::from_ar(o, [t[0] - o[0], t[1] - o[1], t[2] - o[2]], place).unwrap()
}

fn aim(from: P2, z: f64, to: P3) -> Ray { aim_at(&Placement::from_floor(FLOOR), from, z, to) }

fn centre(c: &[P2]) -> P2 {
    let n = c.len() as f64;
    [c.iter().map(|p| p[0]).sum::<f64>() / n, c.iter().map(|p| p[1]).sum::<f64>() / n]
}

fn room(z: f64, corners: &[P2]) -> Capture {
    let mut c = Capture::new(z);
    let from = centre(corners);
    for p in corners { c.add_corner(aim(from, z, [p[0], p[1], 0.0])).unwrap(); }
    c.close().unwrap();
    let e = [(corners[0][0] + corners[1][0]) / 2.0, (corners[0][1] + corners[1][1]) / 2.0];
    assert!((c.set_ceiling(aim(from, z, [e[0], e[1], 2.5])).unwrap() - 2.5).abs() < 1e-9);
    c
}

fn rect(x0: f64, y0: f64, x1: f64, y1: f64) -> Vec<P2> { vec![[x0, y0], [x1, y0], [x1, y1], [x0, y1]] }

fn save(p: &mut Project, c: &Capture, id: &str) {
    let cmds = c.commands(p.building(), id, id, 0.1).unwrap();
    p.apply(cmds).unwrap();
}

fn middle(w: &Wall, o: &Opening) -> P2 {
    let m = (o.offset + o.width / 2.0) / w.length();
    [0, 1].map(|k| w.start[k] + (w.end[k] - w.start[k]) * m)
}

fn close(a: P2, b: P2) -> bool { (a[0] - b[0]).hypot(a[1] - b[1]) < 1e-6 }

#[test]
fn captures_a_room_with_openings_in_both_directions() {
    for reversed in [false, true] {
        let mut pts = rect(0.0, 0.0, 4.0, 3.0);
        if reversed { pts.reverse(); }
        let mut c = room(0.0, &pts);
        let ray = |p| aim([2.0, 1.5], 0.0, p);
        let s = c.add_opening(OpeningKind::Window, ray([1.0, 0.0, 0.9]), ray([2.2, 0.0, 2.1])).unwrap();
        assert!((s[0] - 1.2).abs() < 1e-9 && (s[1] - 1.2).abs() < 1e-9);
        assert!(c.add_opening(OpeningKind::Window, ray([2.0, 0.0, 0.9]), ray([2.8, 0.0, 2.0])).is_err());
        c.add_opening(OpeningKind::Door, ray([4.0, 1.0, 0.02]), ray([4.0, 1.9, 2.04])).unwrap();
        c.add_opening(OpeningKind::Passage, ray([0.0, 1.0, 0.1]), ray([0.0, 2.0, 2.0])).unwrap();
        assert!(c.undo_item());
        let mut p = Project::new("t");
        save(&mut p, &c, "r1");
        let l = &p.building().levels[0];
        assert!(l.elevation.abs() < 1e-9);
        assert!((l.rooms[0].area() - 12.0).abs() < 1e-9, "wall thickness must not eat the room");
        let all: Vec<_> = l.walls.iter().flat_map(|w| w.openings.iter().map(move |o| (w, o))).collect();
        assert_eq!(all.len(), 2);
        for (w, o) in all {
            match o.kind {
                OpeningKind::Window => assert!(close(middle(w, o), [1.6, -0.05]) && (o.sill - 0.9).abs() < 1e-9),
                _ => assert!(close(middle(w, o), [4.05, 1.45]) && o.sill == 0.0),
            }
        }
        let r = &query::rooms(p.building())[0];
        assert!((r.wall_area - (14.0 * 2.5 - 1.2 * 1.2 - 0.9 * 2.04)).abs() < 1e-6);
        assert!((r.volume - 30.0).abs() < 1e-6);
        assert!(!mesh::build(p.building()).is_empty());
    }
}

#[test]
fn equipment_sits_against_the_wall() {
    let mut c = room(0.0, &rect(0.0, 0.0, 4.0, 3.0));
    let ray = |p| aim([2.0, 1.5], 0.0, p);
    c.add_fixture(FixtureKind::Radiator, ray([4.0, 1.5, 0.4])).unwrap();
    c.add_fixture(FixtureKind::Fireplace, ray([2.0, 3.0, 1.0])).unwrap();
    c.add_fixture(FixtureKind::Light, ray([2.1, 1.6, 2.5])).unwrap();
    // From the doorway, 20 cm outside the room, towards the opposite wall.
    c.add_fixture(FixtureKind::Socket, aim([-0.2, 1.5], 0.0, [4.0, 1.2, 0.3])).unwrap();
    assert!(c.add_fixture(FixtureKind::Light, ray([2.0, 1.5, 2.5])).is_ok() && c.undo_item()); // straight up
    c.add_fixture(FixtureKind::Sink, ray([0.3, 1.5, 0.0])).unwrap(); // floor, near the wall
    let len = c.add_run(System::ColdWater, &[ray([4.0, 1.0, 0.2]), ray([4.0, 2.0, 0.2])], false).unwrap();
    assert!((len - 1.0).abs() < 1e-9);
    c.add_run(System::Electricity, &[ray([1.0, 0.0, 0.3]), ray([1.0, 0.0, 2.3])], true).unwrap();
    assert_eq!((c.item_count(), c.drawings().len()), (7, 7));
    let mut p = Project::new("t");
    save(&mut p, &c, "r1");
    let b = p.building();
    let at = |k| b.levels[0].fixtures.iter().find(|f| f.kind == k).unwrap();
    let rad = at(FixtureKind::Radiator);
    assert!(close([rad.position[0], rad.position[1]], [3.95, 1.5]) && (rad.position[2] - 0.1).abs() < 1e-9);
    assert!((rad.rotation_deg - 90.0).abs() < 1e-6);
    let fire = at(FixtureKind::Fireplace);
    assert!(close([fire.position[0], fire.position[1]], [2.0, 2.75]) && fire.position[2] == 0.0);
    assert!((at(FixtureKind::Light).position[2] - 2.4).abs() < 1e-9);
    assert!(at(FixtureKind::Socket).position[0] > 3.9);
    assert!((at(FixtureKind::Sink).position[0] - 0.25).abs() < 1e-9);
    // Nothing may stick out of the room.
    for f in &b.levels[0].fixtures {
        assert!(mesh::footprint(f).iter().all(|q| (-1e-9..=4.0 + 1e-9).contains(&q[0]) && (-1e-9..=3.0 + 1e-9).contains(&q[1])));
    }
    assert_eq!(b.runs[1].evidence.source, Source::Inferred);
    assert_eq!(query::networks(b).len(), 2);
    p.apply([Command::Remove { id: "r1".into() }]).unwrap();
    assert!(p.building().levels.is_empty() && p.building().runs.is_empty());
}

#[test]
fn neighbours_share_a_wall_and_its_door() {
    let mut p = Project::new("t");
    save(&mut p, &room(0.0, &rect(0.0, 0.0, 4.0, 3.0)), "a");
    // The other side of the partition is 7 cm away.
    let mut b = room(0.02, &rect(4.07, 0.0, 7.0, 3.0));
    let ray = |q| aim([5.5, 1.5], 0.02, q);
    b.add_opening(OpeningKind::Door, ray([4.07, 1.0, 0.0]), ray([4.07, 1.8, 2.0])).unwrap();
    save(&mut p, &b, "b");
    let l = &p.building().levels[0];
    assert_eq!((p.building().levels.len(), l.rooms.len(), l.walls.len()), (1, 2, 8));
    let near = |w: &&Wall| (w.start[0] - w.end[0]).abs() < 1e-9 && (4.0..4.07).contains(&w.start[0]);
    let halves: Vec<_> = l.walls.iter().filter(near).collect();
    assert_eq!(halves.len(), 2);
    assert!((halves.iter().map(|w| w.thickness).sum::<f64>() - 0.07).abs() < 1e-6, "measured thickness");
    for w in &halves {
        assert_eq!(w.openings.len(), 1);
        assert!((middle(w, &w.openings[0])[1] - 1.4).abs() < 1e-6, "the door must go through");
    }
    assert!(plan::shapes(p.building(), l).iter().any(|s| s.style == plan::Style::Door));
    let id = halves[0].openings[0].id.clone();
    p.apply([Command::Remove { id }]).unwrap();
    assert!(p.building().levels[0].walls.iter().all(|w| w.openings.is_empty()));
    p.apply([Command::Remove { id: "a".into() }]).unwrap();
    assert_eq!(p.building().levels[0].walls.len(), 4);
}

#[test]
fn a_door_seen_first_cuts_the_neighbour_too() {
    let mut p = Project::new("t");
    let mut a = room(0.0, &rect(0.0, 0.0, 4.0, 3.0));
    let ray = |q| aim([2.0, 1.5], 0.0, q);
    a.add_opening(OpeningKind::Door, ray([4.0, 1.0, 0.0]), ray([4.0, 1.8, 2.0])).unwrap();
    save(&mut p, &a, "a");
    save(&mut p, &room(0.0, &rect(4.2, 0.0, 7.0, 3.0)), "b");
    let cut = p.building().levels[0].walls.iter().filter(|w| w.id.starts_with("b-") && !w.openings.is_empty()).count();
    assert_eq!(cut, 1);
}

#[test]
fn rooms_land_on_the_right_level() {
    let mut p = Project::new("t");
    for (id, z, x) in [("a", 0.0, 0.0), ("b", 0.02, 6.0), ("c", 2.8, 0.0)] {
        save(&mut p, &room(z, &rect(x, 0.0, x + 4.0, 3.0)), id);
    }
    let l = &p.building().levels;
    assert_eq!((l.len(), l[0].rooms.len(), l[1].rooms.len()), (2, 2, 1));
    assert!((l[1].elevation - 2.8).abs() < 1e-9);
}

#[test]
fn a_new_session_finds_the_saved_home() {
    // The same room seen from an AR frame that is turned, shifted and higher.
    let truth = Placement { angle: 2.2, offset: [3.0, -1.0, 4.1] };
    let floor = 2.8 - truth.offset[2]; // AR height of a floor at elevation 2.8
    let saved = [[0.0, 0.0], [4.0, 0.0]];
    let seen = |to: P2| {
        let r = aim_at(&truth, [2.0, 1.5], 2.8, [to[0], to[1], 0.0]);
        // Read the same physical ray with the provisional placement.
        let m = truth.matrix();
        let turn = |p: P3| [0, 1, 2].map(|k| m[k] * p[0] + m[4 + k] * p[1] + m[8 + k] * p[2]);
        let o = turn(r.origin);
        Ray::from_ar([0, 1, 2].map(|k| o[k] + m[12 + k]), turn(r.dir), &Placement::from_floor(floor)).unwrap()
    };
    let found = Placement::align(saved, 2.8, floor, [seen(saved[0]), seen(saved[1])]).unwrap();
    for q in [[0.0, 0.0, 0.0], [1.0, 2.0, 3.0]] {
        let (a, b) = (found.point(q), truth.point(q));
        assert!((0..3).all(|i| (a[i] - b[i]).abs() < 1e-9), "{a:?} {b:?}");
    }
    assert!(Placement::align([[0.0, 0.0], [5.0, 0.0]], 2.8, floor, [seen(saved[0]), seen(saved[1])]).is_err());
}

#[test]
fn squares_shaky_corners_but_keeps_real_slants() {
    let shaky = [[0.03, -0.02], [4.02, 0.03], [3.97, 3.02], [-0.02, 2.96]];
    let s = square_up(&shaky);
    for i in 0..4 {
        let (a, b, c) = (s[i], s[(i + 1) % 4], s[(i + 2) % 4]);
        let dot = (b[0] - a[0]) * (c[0] - b[0]) + (b[1] - a[1]) * (c[1] - b[1]);
        assert!(dot.abs() < 1e-9);
        assert!((s[i][0] - shaky[i][0]).hypot(s[i][1] - shaky[i][1]) < 0.06);
    }
    let slanted = [[0.0, 0.0], [4.0, 0.0], [4.0, 3.0], [2.0, 4.0], [0.0, 3.0]];
    let s = square_up(&slanted);
    assert!(close(s[3], [2.0, 4.0]));
}

#[test]
fn bad_aim_is_refused() {
    let home = Placement::from_floor(FLOOR);
    let mut c = Capture::new(0.0);
    assert!(c.add_corner(aim([0.0, 0.0], 0.0, [3.0, 0.0, 2.0])).is_err()); // upwards
    assert!(c.add_corner(aim([0.0, 0.0], 0.0, [25.0, 0.0, 0.0])).is_err()); // too far
    assert!(c.set_ceiling(aim([0.0, 0.0], 0.0, [3.0, 0.0, 2.5])).is_err()); // no wall yet
    assert!(Ray::from_ar([0.0; 3], [0.0; 3], &home).is_err());
    assert!(Ray::from_ar([f64::NAN; 3], [1.0; 3], &home).is_err());
    let ray = |p| aim([2.0, 1.5], 0.0, p);
    for p in rect(0.0, 0.0, 4.0, 3.0) { c.add_corner(ray([p[0], p[1], 0.0])).unwrap(); }
    assert!(c.closes(ray([0.05, 0.0, 0.0])) && !c.closes(ray([2.0, 0.5, 0.0])));
    assert!(c.add_corner(ray([0.02, 0.0, 0.0])).is_err()); // twice
    c.close().unwrap();
    assert!(c.add_fixture(FixtureKind::Socket, ray([4.0, 1.0, 0.3])).is_err()); // no ceiling
    assert!(c.commands(&Building::new("t"), "r", "r", 0.1).is_err());
    c.set_ceiling(ray([4.0, 1.0, 2.5])).unwrap();
    assert!(c.add_opening(OpeningKind::Window, ray([1.0, 0.0, 1.0]), ray([4.0, 1.0, 2.0])).is_err());
    let mut bow = Capture::new(0.0);
    for p in [[0.0, 0.0], [4.0, 3.0], [4.0, 0.0], [0.0, 2.0]] { bow.add_corner(ray([p[0], p[1], 0.0])).unwrap(); }
    assert!(bow.close().is_err());
}

#[test]
fn picking_and_editing() {
    let mut p = demo::house().unwrap();
    let parts = mesh::build(p.building());
    // From the street, straight at the living room window.
    let hit = query::pick(&parts, [2.4, -5.0, 1.5], [0.0, 1.0, 0.0]).unwrap();
    assert_eq!(hit.name, "l0-w1");
    assert!(query::pick(&parts, [2.4, -5.0, 1.5], [0.0, -1.0, 0.0]).is_none());
    p.apply([Command::Rename { id: "living".into(), name: "=Séjour \"bis\"".into() }]).unwrap();
    assert!(query::csv(p.building()).contains("\"'=Séjour \"\"bis\"\"\";38,50;"));
    assert!(p.apply([Command::ResizeFixture { id: "sink".into(), size: [0.0, 1.0, 1.0] }]).is_err());
}

#[test]
fn big_homes_stay_fast() {
    let mut p = Project::new("t");
    for i in 0..60 {
        let x = f64::from(i % 10) * 4.1;
        let y = f64::from(i / 10) * 3.1;
        save(&mut p, &room(0.0, &rect(x, y, x + 4.0, y + 3.0)), &format!("r{i}"));
    }
    let t = std::time::Instant::now();
    let parts = mesh::build(p.building());
    let bytes = glb::write(&parts).len();
    println!("60 rooms: {:?}, {} KB", t.elapsed(), bytes / 1024);
    assert!(t.elapsed().as_millis() < 500);
}

#[test]
fn detected_walls_pull_the_corner() {
    let c = Capture::new(0.0);
    let place = Placement::from_floor(FLOOR);
    // Faces of two walls meeting at (4, 0), as the AR engine reports them.
    let walls = [place.wall([2.0, 0.0, 0.0], [0.0, 0.0, -1.0]).unwrap(), place.wall([4.0, 0.3, -1.0], [-1.0, 0.0, 0.0]).unwrap()];
    assert!(place.wall([0.0; 3], [0.0, 1.0, 0.0]).is_none(), "a floor is not a wall");
    let ray = |x, y| aim([2.0, 1.5], 0.0, [x, y, 0.0]);
    let (p, magnet) = c.snap_floor(ray(3.93, 0.08), &walls).unwrap();
    assert!(magnet && close(p, [4.0, 0.0]));
    let (p, magnet) = c.snap_floor(ray(2.0, 0.04), &walls).unwrap();
    assert!(magnet && close(p, [2.0, 0.0]));
    let (p, magnet) = c.snap_floor(ray(3.0, 1.0), &walls).unwrap();
    assert!(!magnet && close(p, [3.0, 1.0]));
}

#[test]
fn every_fixture_has_a_shape_near_its_box() {
    for kind in FixtureKind::ALL {
        let (size, _) = domuxel_core::capture::default_size(*kind);
        let mut c = room(0.0, &rect(0.0, 0.0, 6.0, 5.0));
        c.add_fixture(*kind, aim([3.0, 2.5], 0.0, [6.0, 2.5, 1.0])).unwrap();
        let mut p = Project::new("t");
        save(&mut p, &c, "r");
        let f = &p.building().levels[0].fixtures[0];
        let parts: Vec<_> = mesh::build(p.building()).into_iter().filter(|q| q.name == f.id).collect();
        assert!(!parts.is_empty(), "{kind:?}");
        for v in parts.iter().flat_map(|p| &p.positions) {
            let (dx, dy) = (f64::from(v[0]) - f.position[0], f64::from(v[1]) - f.position[1]);
            assert!(dx.abs() <= size[1] / 2.0 + 0.03 && dy.abs() <= size[0] / 2.0 + 0.03, "{kind:?} sticks out");
            assert!(f64::from(v[2]) >= f.position[2] - 0.001, "{kind:?} goes through the floor");
        }
    }
}
