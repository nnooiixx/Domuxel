use domuxel_core::{capture::{Capture, Ray, square_up}, mesh, *};

/// Ray from a phone held 1.5 m above an AR floor at y = -1.4, towards a plan point.
fn aim(from: P2, floor: f64, to: P3) -> Ray {
    let o = [from[0], floor + 1.5, -from[1]];
    let t = [to[0], floor + to[2], -to[1]];
    Ray::from_ar(o, [t[0] - o[0], t[1] - o[1], t[2] - o[2]]).unwrap()
}

fn room(floor: f64, corners: &[P2]) -> Capture {
    let mut c = Capture::new(floor);
    for p in corners {
        c.add_corner(aim([2.0, 1.5], floor, [p[0], p[1], 0.0])).unwrap();
    }
    c
}

const BOX: [P2; 4] = [[0.0, 0.0], [4.0, 0.0], [4.0, 3.0], [0.0, 3.0]];

#[test]
fn captures_a_room_with_openings_in_both_directions() {
    for reversed in [false, true] {
        let mut pts = BOX.to_vec();
        if reversed { pts.reverse(); }
        let mut c = room(-1.4, &pts);
        let ray = |p| aim([2.0, 1.5], -1.4, p);
        assert!((c.set_ceiling(ray([4.0, 1.5, 2.5])).unwrap() - 2.5).abs() < 1e-9);
        let s = c.add_opening(OpeningKind::Window, ray([1.0, 0.0, 0.9]), ray([2.2, 0.0, 2.1])).unwrap();
        assert!((s[0] - 1.2).abs() < 1e-9 && (s[1] - 1.2).abs() < 1e-9);
        c.add_opening(OpeningKind::Door, ray([4.0, 1.0, 0.02]), ray([4.0, 1.9, 2.04])).unwrap();
        c.add_opening(OpeningKind::Passage, ray([0.0, 1.0, 0.1]), ray([0.0, 2.0, 2.0])).unwrap();
        assert!(c.undo_opening());
        let mut p = Project::new("t");
        p.apply(c.commands(p.building(), "r1", "Salon", -1.4, 0.1).unwrap()).unwrap();
        let l = &p.building().levels[0];
        assert!(l.elevation.abs() < 1e-9);
        assert!((l.rooms[0].area() - 12.0).abs() < 1e-9, "wall thickness must not eat the room");
        let all: Vec<_> = l.walls.iter().flat_map(|w| w.openings.iter().map(move |o| (w, o))).collect();
        assert_eq!(all.len(), 2);
        for (w, o) in all {
            let u = [(w.end[0] - w.start[0]) / w.length(), (w.end[1] - w.start[1]) / w.length()];
            let m = o.offset + o.width / 2.0;
            let mid = [w.start[0] + u[0] * m, w.start[1] + u[1] * m];
            match o.kind {
                OpeningKind::Window => {
                    assert!((mid[0] - 1.6).abs() < 1e-9 && (mid[1] + 0.05).abs() < 1e-9);
                    assert!((o.sill - 0.9).abs() < 1e-9);
                }
                _ => {
                    assert!((mid[1] - 1.45).abs() < 1e-9 && (mid[0] - 4.05).abs() < 1e-9);
                    assert_eq!(o.sill, 0.0);
                }
            }
        }
        assert!(!mesh::build(p.building()).is_empty());
    }
}

#[test]
fn rooms_land_on_the_right_level() {
    let mut p = Project::new("t");
    for (id, floor) in [("a", -1.4), ("b", -1.38), ("c", 1.4)] {
        let mut c = room(floor, &BOX);
        c.set_ceiling(aim([2.0, 1.5], floor, [4.0, 1.5, 2.5])).unwrap();
        let cmds = c.commands(p.building(), id, id, -1.4, 0.1).unwrap();
        p.apply(cmds).unwrap();
    }
    let l = &p.building().levels;
    assert_eq!((l.len(), l[0].rooms.len(), l[1].rooms.len()), (2, 2, 1));
    assert!((l[1].elevation - 2.8).abs() < 1e-9);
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
    assert!((s[3][0] - 2.0).abs() < 1e-9 && (s[3][1] - 4.0).abs() < 1e-9);
}

#[test]
fn bad_aim_is_refused() {
    let mut c = Capture::new(-1.4);
    assert!(c.add_corner(aim([0.0, 0.0], -1.4, [3.0, 0.0, 2.0])).is_err()); // upwards
    assert!(c.add_corner(aim([0.0, 0.0], -1.4, [25.0, 0.0, 0.0])).is_err()); // too far
    assert!(c.set_ceiling(aim([0.0, 0.0], -1.4, [3.0, 0.0, 2.5])).is_err()); // no wall yet
    assert!(Ray::from_ar([0.0; 3], [0.0; 3]).is_err());
    assert!(Ray::from_ar([f64::NAN; 3], [1.0; 3]).is_err());
    let mut c = room(-1.4, &BOX);
    assert!(c.add_corner(aim([2.0, 1.5], -1.4, [0.02, 0.0, 0.0])).is_err()); // twice
    let ray = |p| aim([2.0, 1.5], -1.4, p);
    assert!(c.add_opening(OpeningKind::Window, ray([1.0, 0.0, 1.0]), ray([4.0, 1.0, 2.0])).is_err());
    assert!(c.commands(&Building::new("t"), "r", "r", -1.4, 0.1).is_err()); // no ceiling
}
