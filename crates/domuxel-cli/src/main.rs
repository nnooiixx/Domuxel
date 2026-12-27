use domuxel_core::{Project, demo, glb, mesh};
use std::{error::Error, fs};

fn main() -> Result<(), Box<dyn Error>> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["demo", dir] => {
            let p = demo::house()?;
            fs::create_dir_all(dir)?;
            fs::write(format!("{dir}/house.json"), p.to_json()?)?;
            export(&p, &format!("{dir}/house.glb"))
        }
        ["export", input, output] => export(&Project::from_json(&fs::read_to_string(input)?)?, output),
        _ => Err("usage: domuxel demo <dir> | domuxel export <house.json> <house.glb>".into()),
    }
}

fn export(p: &Project, path: &str) -> Result<(), Box<dyn Error>> {
    fs::write(path, glb::write(&mesh::build(p.building())))?;
    for l in &p.building().levels {
        for r in &l.rooms {
            println!("{} / {}: {:.1} m2", l.name, r.name, r.area());
        }
    }
    println!("wrote {path}");
    Ok(())
}
