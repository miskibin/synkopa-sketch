//! Renders single notes of Synkopa's instruments: bake <instrument> <kit dir> <out dir> <seconds> <keys lo:hi:step> <vels a,b,c> [articulation]
use serde_json::json;
use std::{path::{Path, PathBuf}, sync::Arc};
use wave_engine::{keys::{self, KeysBank}, model::KeysState, poly, sources::Audio, Engine, NoPlugins};

const SR: u32 = 48000;
fn project(channel: serde_json::Value, key: u8, vel: f64, secs: f64, dir: &Path) -> PathBuf {
    let steps = secs * 4.0; // 60 BPM: a beat a second
    let mut ch = json!({"id":12,"name":"I","color":"#e0a44a","vol":0.7937,"pan":0.0,"mute":false,"solo":false,"root":60});
    for (k, v) in channel.as_object().unwrap() { ch[k] = v.clone(); }
    let p = json!({"version":10,"bpm":60.0,
      "tracks":[{"id":2,"name":"N","color":"#e0a44a","muted":false,"solo":false,"arm":false,"vol":0.7937,"h":56.0,"insert":0}],
      "inserts":[{"id":0,"name":"Master","color":"#d5dae2","vol":0.7937,"pan":0.0,"width":1.0,"muted":false,"solo":false,"fx":[]}],
      "patterns":[{"id":10,"name":"P","color":"#e0a44a","len":secs,"minLen":secs,"notes":[{"ch":12,"step":0,"len":steps,"p":key,"v":vel}]}],
      "sources":[],"clips":[{"id":21,"track":0,"start":0.0,"len":secs,"offset":0.0,"kind":"pat","ref":10,"muted":false,"gain":0.0}],
      "loop":{"a":0.0,"b":secs},"channels":[ch],"key":0,"scale":1,"nextId":100});
    let f = dir.join(format!("tmp-{key}-{}.synkopa", (vel * 100.0) as i32));
    std::fs::write(&f, p.to_string()).unwrap();
    f
}
fn render(ch: &serde_json::Value, bank: Option<(&str, Arc<KeysBank>)>, key: u8, vel: f64, secs: f64, dir: &Path) -> Vec<f32> {
    let f = project(ch.clone(), key, vel, secs, dir);
    let e = Engine::new(wave_engine::Project::empty(), Arc::new(NoPlugins));
    let w = e.open(&f).unwrap();
    assert!(format!("{w:?}") == "[]", "{w:?}");
    if let Some((id, b)) = bank { e.set_keys_bank(id, Some(b)); }
    let a = e.render(0.0, secs, 0.0, SR).unwrap();
    std::fs::remove_file(f).unwrap();
    a
}
fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let (id, kit, out) = (a[0].as_str(), Path::new(&a[1]), Path::new(&a[2]));
    std::fs::create_dir_all(out).unwrap();
    let write = |name: &str, x: &[f32]| wave_engine::sources::write_wav(&out.join(name), x, SR).unwrap();
    if id == "room" {
        // the reverb's answer to a click, the click itself taken off
        let mut click = vec![0f32; 2 * SR as usize]; click[200] = 0.5; click[201] = 0.5;
        for space in [13.0f32, 26.0] {
            let mut r = vec![];
            for s in [space, 0.0] {
                let k = KeysState { instrument: "grand-piano".into(), space: s, ..Default::default() };
                let b = Arc::new(KeysBank::single(&Audio::from_stereo(click.clone(), SR, 2), false));
                r.push(render(&json!({"kind":"keys","keys":k}), Some(("grand-piano", b)), 60, 1.0, 4.0, out));
            }
            let g = r[1].iter().fold(0f32, |m, x| m.max(x.abs()));
            let wet: Vec<f32> = r[0].iter().zip(&r[1]).map(|(a, b)| (a - b) / g).collect();
            println!("space {space}: dry peak {g}, wet energy {}", wet.iter().map(|x| x * x).sum::<f32>());
            write(&format!("room-{space}.wav"), &wet);
        }
        return;
    }
    let secs: f64 = a[3].parse().unwrap();
    let r: Vec<u8> = a[4].split(':').map(|x| x.parse().unwrap()).collect();
    let vels: Vec<f64> = a[5].split(',').map(|x| x.parse().unwrap()).collect();
    let articulation = a.get(6).map(|n| keys::articulations(id).iter().find(|x| x.name == *n).expect("articulation").key);
    let (ch, bank) = if let Some(info) = keys::instrument(id) {
        let k = KeysState { space: 0.0, noise: 0.0, articulation, ..KeysState::preset(id) };
        (json!({"kind":"keys","keys":k}), Some(Arc::new(KeysBank::load_instrument(info, kit).unwrap())))
    } else {
        (json!({"kind":"synth","synth":poly::preset_state(id).expect("preset")}), None)
    };
    let shown = if keys::instrument(id).is_some() { json!({"kind":"keys","keys":KeysState { articulation, ..KeysState::preset(id) }}) } else { ch.clone() };
    std::fs::write(out.join("channel.json"), shown.to_string()).unwrap();
    for key in (r[0]..=r[1]).step_by(r[2] as usize) {
        for v in &vels {
            let x = render(&ch, bank.clone().map(|b| (id, b)), key, *v, secs, out);
            write(&format!("{key}-{}.wav", (v * 100.0).round() as i32), &x);
        }
    }
}
