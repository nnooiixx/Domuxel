//! Minimal binary glTF 2.0 writer. The nodes are grouped by layer.
use crate::mesh::{Finish, Layer, Part};
use serde_json::{Value, json};
use std::collections::BTreeMap;

pub fn write(parts: &[Part]) -> Vec<u8> {
    let mut bin: Vec<u8> = vec![];
    let (mut views, mut accessors, mut materials, mut meshes, mut nodes) = (vec![], vec![], vec![], vec![], vec![]);
    let mut layers: BTreeMap<Layer, Vec<usize>> = BTreeMap::new();
    for (i, p) in parts.iter().enumerate() {
        for (k, data) in [&p.positions, &p.normals].into_iter().enumerate() {
            let start = bin.len();
            let (mut min, mut max) = ([f32::MAX; 3], [f32::MIN; 3]);
            for v in data {
                let v = [v[0], v[2], -v[1]]; // z-up to glTF's y-up
                for a in 0..3 {
                    min[a] = min[a].min(v[a]);
                    max[a] = max[a].max(v[a]);
                    bin.extend(v[a].to_le_bytes());
                }
            }
            views.push(json!({"buffer": 0, "byteOffset": start, "byteLength": bin.len() - start, "target": 34962}));
            let mut acc = json!({"bufferView": views.len() - 1, "componentType": 5126, "count": data.len(), "type": "VEC3"});
            if k == 0 {
                acc["min"] = json!(min);
                acc["max"] = json!(max);
            }
            accessors.push(acc);
        }
        let mut mat = json!({"pbrMetallicRoughness": {
            "baseColorFactor": p.color, "metallicFactor": if p.finish == Finish::Metal { 0.9 } else { 0.0 },
            "roughnessFactor": match p.finish { Finish::Metal => 0.35, Finish::Glass => 0.05, Finish::Tile => 0.4, _ => 0.85 }}});
        if p.color[3] < 1.0 {
            mat["alphaMode"] = json!("BLEND");
        }
        materials.push(mat);
        meshes.push(json!({"name": p.name, "primitives": [{
            "attributes": {"POSITION": 2 * i, "NORMAL": 2 * i + 1}, "material": i}]}));
        nodes.push(json!({"name": p.name, "mesh": i}));
        layers.entry(p.layer).or_default().push(i);
    }
    let mut roots = vec![];
    for (layer, children) in layers {
        roots.push(nodes.len());
        nodes.push(json!({"name": format!("{layer:?}").to_lowercase(), "children": children}));
    }
    let mut doc = json!({"asset": {"version": "2.0", "generator": "domuxel"}});
    if !parts.is_empty() {
        doc["scene"] = json!(0);
        doc["scenes"] = json!([{"nodes": roots}]);
        for (key, list) in [("nodes", nodes), ("meshes", meshes), ("materials", materials),
                            ("accessors", accessors), ("bufferViews", views)] {
            doc[key] = Value::Array(list);
        }
        doc["buffers"] = json!([{"byteLength": bin.len()}]);
    }
    let mut text = doc.to_string().into_bytes();
    text.resize(text.len().next_multiple_of(4), b' ');
    let bin_chunk = if bin.is_empty() { 0 } else { 8 + bin.len() };
    let mut out = Vec::with_capacity(20 + text.len() + bin_chunk);
    for v in [0x4654_6C67_u32, 2, (20 + text.len() + bin_chunk) as u32, text.len() as u32, 0x4E4F_534A] {
        out.extend(v.to_le_bytes());
    }
    out.extend(text);
    if !bin.is_empty() {
        out.extend((bin.len() as u32).to_le_bytes());
        out.extend(0x004E_4942_u32.to_le_bytes());
        out.extend(bin);
    }
    out
}
