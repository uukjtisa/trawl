use std::{env, fs, path::PathBuf, time::Instant};
use trawlshield::{build, general, open, page, verdict};

fn scratch(name: &str) -> PathBuf {
    let dir = env::temp_dir().join(format!("trawlshield-{name}-{}", std::process::id()));
    fs::create_dir_all(&dir).unwrap();
    dir
}

#[test]
fn a_small_list_does_what_it_says() {
    let dir = scratch("small");
    fs::write(dir.join("a.txt"), "||ads.example^\n@@||ads.example/ok.js\n##.banner\nsite.example##.promo\n").unwrap();
    let out = dir.join("engine.dat");
    build(&dir, &out).unwrap();
    let e = open(&out, &dir.join("none.json")).unwrap();
    assert_eq!(verdict(&e, "https://ads.example/x.js", "https://site.example/", "script"), "block");
    assert_eq!(verdict(&e, "https://ads.example/ok.js", "https://site.example/", "script"), "");
    assert_eq!(verdict(&e, "https://cdn.example/v.m3u8", "https://site.example/", "xmlhttprequest"), "");
    assert_eq!(verdict(&e, "not an address", "", ""), "");
    assert!(page(&e, "https://site.example/").contains(".promo"));
    assert!(general(&e, r#"{"classes":["banner","text"],"ids":[],"except":[]}"#).contains(".banner"));
    assert_eq!(general(&e, "nonsense"), "[]");
    fs::remove_dir_all(dir).ok();
}

#[test]
fn nothing_to_read_is_no_engine() {
    let dir = scratch("empty");
    assert!(build(&dir, &dir.join("engine.dat")).is_none());
    fs::write(dir.join("bad.dat"), b"rubbish").unwrap();
    assert!(open(&dir.join("bad.dat"), &dir.join("none.json")).is_none());
    fs::remove_dir_all(dir).ok();
}

/// With the lists the app really downloads: `TRAWL_LISTS=<folder> cargo test`.
#[test]
fn the_real_lists() {
    let Ok(lists) = env::var("TRAWL_LISTS") else { return };
    let lists = PathBuf::from(lists);
    let dir = scratch("real");
    let out = dir.join("engine.dat");
    let t = Instant::now();
    build(&lists, &out).unwrap();
    let built = t.elapsed();
    let t = Instant::now();
    let e = open(&out, &PathBuf::from("../../app/src/main/assets/shield_scripts.json")).unwrap();
    println!("built in {built:?}, {} KB, opened in {:?}", fs::metadata(&out).unwrap().len() / 1024, t.elapsed());
    let site = "https://www.example.org/";
    for ad in [
        "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
        "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
        "https://www.google-analytics.com/analytics.js",
    ] {
        assert_ne!(verdict(&e, ad, site, "script"), "", "{ad}");
    }
    for fine in [
        "https://www.example.org/app.js",
        "https://manifest.prod.boltdns.net/manifest/v1/hls/master.m3u8",
        "https://player.odycdn.com/v6/streams/x/master.m3u8",
        "https://cdndirector.dailymotion.com/cdn/manifest/video/x.m3u8",
    ] {
        assert_eq!(verdict(&e, fine, site, "xmlhttprequest"), "", "{fine}");
    }
    let t = Instant::now();
    for i in 0..1000 {
        verdict(&e, &format!("https://cdn{i}.example.net/a/{i}.js"), site, "script");
    }
    println!("1000 checks in {:?}", t.elapsed());
    let yt = page(&e, "https://www.youtube.com/watch?v=1");
    println!("youtube page rules: {} bytes", yt.len());
    assert!(yt.contains("adPlacements"), "YouTube's ads are only disarmed by a script");
    if let Ok(to) = env::var("TRAWL_SCRIPT_OUT") {
        fs::write(to, &yt).unwrap();
    }
    fs::remove_dir_all(dir).ok();
}
