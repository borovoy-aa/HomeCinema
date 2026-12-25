//! Read-only, curated TV advisor. External databases are evidence, not commands.
//! Exact board + SDK match, installed system packages, enabled state, HOME query.
//! No mutation API. Unknown/partial inventories cannot yield recommendations.
use std::collections::{BTreeMap, BTreeSet};
const MAX: usize = 512;

#[derive(Clone, Copy)]
struct Rule { pkg: &'static str, kind: &'static str }
const COMMON: &[Rule] = &[
    Rule { pkg: "com.google.android.feedback", kind: "feedback" },
    Rule { pkg: "com.google.android.tv.bugreportsender", kind: "feedback" },
    Rule { pkg: "com.google.android.play.games", kind: "unused_app" },
    Rule { pkg: "com.google.android.youtube.tvmusic", kind: "unused_app" },
    Rule { pkg: "com.google.android.videos", kind: "unused_app" },
    Rule { pkg: "com.netflix.ninja", kind: "unused_app" },
    Rule { pkg: "com.amazon.amazonvideo.livingroom", kind: "unused_app" },
];
const TCL: &[Rule] = &[
    Rule { pkg: "com.tcl.bi", kind: "telemetry" },
    Rule { pkg: "com.tcl.logkit", kind: "feedback" },
    Rule { pkg: "com.tcl.overseasappshow", kind: "promo" },
    Rule { pkg: "com.tcl.esticker", kind: "promo" },
    Rule { pkg: "com.tcl.browser", kind: "unused_app" },
];
const XIAOMI: &[Rule] = &[
    Rule { pkg: "com.miui.tv.analytics", kind: "telemetry" },
    Rule { pkg: "com.xiaomi.statistic", kind: "telemetry" },
    Rule { pkg: "com.xm.webcontent", kind: "promo" },
    Rule { pkg: "com.xiaomi.mimusic2", kind: "unused_app" },
    // Gallery is deliberately excluded: it can be the photo screensaver.
];
const SONY: &[Rule] = &[
    Rule { pkg: "tv.samba.ssm", kind: "acr" },
    Rule { pkg: "tv.samba.ssm.ui", kind: "acr" },
    Rule { pkg: "com.sonyericsson.idd.agent", kind: "telemetry" },
    Rule { pkg: "com.sony.dtv.sonybugreportsys", kind: "feedback" },
];
const PHILIPS: &[Rule] = &[
    Rule { pkg: "org.droidtv.candeebug", kind: "feedback" },
    Rule { pkg: "org.droidtv.gel", kind: "feedback" },
    Rule { pkg: "tv.samba.ssm", kind: "acr" },
];
const HISENSE: &[Rule] = &[Rule { pkg: "com.hisense.evservice", kind: "acr" }];

// Examples that other public lists allow but this app intentionally excludes.
const KEEP: &[Rule] = &[
    Rule { pkg: "com.tcl.channelplus", kind: "inputs" },
    Rule { pkg: "com.tcl.waterfall.overseas", kind: "home" },
    Rule { pkg: "com.tcl.ttvs", kind: "updates" },
    Rule { pkg: "com.tcl.xian.StartandroidService", kind: "updates" },
    Rule { pkg: "com.tcl.usercenter", kind: "standby" },
    Rule { pkg: "com.tcl.guard", kind: "system" },
    Rule { pkg: "com.mitv.tvhome.atv", kind: "home" },
    Rule { pkg: "com.mitv.gallery", kind: "screensaver" },
    Rule { pkg: "com.tcl.gallery", kind: "screensaver" },
    Rule { pkg: "com.google.android.tvrecommendations", kind: "home" },
    Rule { pkg: "com.google.android.leanbacklauncher.recommendations", kind: "home" },
    Rule { pkg: "com.google.android.apps.mediashell", kind: "cast" },
    Rule { pkg: "com.google.android.katniss", kind: "voice" },
    Rule { pkg: "com.google.android.backdrop", kind: "screensaver" },
    Rule { pkg: "com.google.android.apps.tv.dreamx", kind: "screensaver" },
    Rule { pkg: "com.google.android.tungsten.setupwraith", kind: "system" },
    Rule { pkg: "org.droidtv.nettvregistration", kind: "system" },
    Rule { pkg: "fusion.android.tv.demo", kind: "inputs" },
];

fn board_rules(brand: &str, device: &str, sdk: &str) -> (&'static str, &'static [Rule]) {
    match (brand, device, sdk) {
        ("tcl", "beyondtv4", "30") => ("tcl_beyondtv4_30", TCL),
        ("xiaomi" | "mi", "machuca", "30") => ("xiaomi_machuca_30", XIAOMI),
        ("xiaomi" | "mi", "nino", "28") => ("xiaomi_nino_28", XIAOMI),
        ("sony", "bravia_vh22", "31") => ("sony_vh22_31", SONY),
        ("philips" | "tpv", "ph1m_ww_9972", "34") => ("philips_ta_34", PHILIPS),
        ("hisense", "wuyishan", "30") => ("hisense_u8h_30", HISENSE),
        _ => ("generic", &[]),
    }
}

fn component(value: &str) -> Option<&str> {
    let (p, a) = value.split_once('/')?;
    if super::tv_toolbox::package(p) && !a.is_empty() && a.len() <= 256 &&
        a.bytes().all(|c| c.is_ascii_alphanumeric() || matches!(c, b'.' | b'_' | b'$')) {
        Some(p)
    } else { None }
}
fn word(s:&str)->bool{
    !s.is_empty()&&s.len()<=128&&s.bytes().all(|c|c.is_ascii_alphanumeric()||matches!(c,b'.'|b'_'|b'-'))
}
fn xiaomi_brand(s:&str)->bool { s.eq_ignore_ascii_case("mi")||s.eq_ignore_ascii_case("xiaomi") }
fn fingerprint_matches(f:&str,brand:&str,device:&str,release:&str)->bool {
    // Android build fingerprint shape, not a certificate or a compatibility proof.
    if f.len()>256||!word(release)||!word(brand)||!word(device){return false}
    let Some((prefix,rest))=f.split_once(':')else{return false};
    let p:Vec<_>=prefix.split('/').collect();
    let t:Vec<_>=rest.split('/').collect();
    if p.len()!=3||t.len()!=4||!p.iter().all(|v|word(v)){return false}
    let Some((incremental,kind))=t[2].split_once(':')else{return false};
    (p[0].eq_ignore_ascii_case(brand)||(xiaomi_brand(p[0])&&xiaomi_brand(brand)))&&
        p[2].eq_ignore_ascii_case(device)&&t[0]==release&&word(t[1])&&word(incremental)&&
        kind=="user"&&t[3]=="release-keys"
}
fn sdk_release(sdk:&str,release:&str)->bool {
    let major=release.split('.').next().unwrap_or("");
    match sdk {
        "26"|"27"=>major=="8","28"=>major=="9","29"=>major=="10","30"=>major=="11",
        "31"|"32"=>major=="12","33"=>major=="13","34"=>major=="14","35"=>major=="15","36"=>major=="16",_=>false
    }
}
fn google_home(p:&str)->bool{
    matches!(p,"com.google.android.tvlauncher"|"com.google.android.apps.tv.launcherx")
}
fn fail(output:&mut String,profile:&str,reason:&str){
    output.push_str(&format!("OPT\t{profile}\nOPT_REASON\t{reason}\n"));
}
pub(super) fn append_plan(input: &str, output: &mut String) {
    if !input.lines().any(|l| l.trim() == "NODE01_DEVICE") { return; }
    let mut enabled = BTreeSet::new();
    let mut system = BTreeSet::new();
    let mut homes = BTreeSet::new();
    let mut default_homes = BTreeSet::new();
    let mut dreams=BTreeSet::new();
    let mut seen=BTreeSet::new();
    let mut metadata=BTreeMap::new();
    let mut section = "";
    let required=[
        "NODE01_BRAND","NODE01_DEVICE","NODE01_SDK","NODE01_ANDROID","NODE01_FINGERPRINT",
        "NODE01_CURRENT","NODE01_SYSTEM","NODE01_SYSTEM_OK","NODE01_ENABLED","NODE01_ENABLED_OK",
        "NODE01_HOME","NODE01_HOME_OK","NODE01_DEFAULT_HOME","NODE01_DEFAULT_HOME_OK",
        "NODE01_DREAM","NODE01_DEFAULT_DREAM","NODE01_END"];
    let mut invalid = false;
    for raw in input.lines() {
        let line = raw.trim();
        if line.is_empty(){continue}
        if line.starts_with("NODE01_") {
            if required.contains(&line)&&!seen.insert(line){invalid=true}
            section = line;
            continue;
        }
        if section=="NODE01_END"{invalid=true;continue}
        match section {
            "NODE01_BRAND"|"NODE01_DEVICE"|"NODE01_SDK"|"NODE01_ANDROID"|"NODE01_FINGERPRINT"|
            "NODE01_CURRENT"|"NODE01_DREAM"|"NODE01_DEFAULT_DREAM" => {
                if metadata.insert(section,line).is_some(){invalid=true}
            }
            "NODE01_ENABLED" | "NODE01_SYSTEM" => {
                if let Some(p) = line.strip_prefix("package:").filter(|p| super::tv_toolbox::package(p)) {
                    let set = if section == "NODE01_ENABLED" { &mut enabled } else { &mut system };
                    if set.len() < MAX || set.contains(p) { set.insert(p); } else { invalid = true; }
                } else {invalid=true}
            }
            "NODE01_HOME" | "NODE01_DEFAULT_HOME" => {
                // PackageManager may print count/priority prose before component rows.
                if let Some(p)=component(line){
                    let set=if section=="NODE01_HOME"{&mut homes}else{&mut default_homes};
                    if set.len()<MAX||set.contains(p){set.insert(p);}else{invalid=true}
                }else if line.contains('/') {invalid=true}
            }
            _ => {}
        }
    }
    if invalid || !["NODE01_SYSTEM","NODE01_SYSTEM_OK","NODE01_ENABLED","NODE01_ENABLED_OK","NODE01_END"].iter().all(|m|seen.contains(m)) ||
        !enabled.is_subset(&system) {
        fail(output,"unavailable","inventory");return;
    }
    let get=|name:&str|metadata.get(name).copied().unwrap_or("");
    if get("NODE01_CURRENT")!="0" {
        fail(output,"protected_firmware","owner");return;
    }
    let brand=get("NODE01_BRAND");let device=get("NODE01_DEVICE");let sdk=get("NODE01_SDK");
    if !fingerprint_matches(get("NODE01_FINGERPRINT"),brand,device,get("NODE01_ANDROID"))||
        !sdk_release(sdk,get("NODE01_ANDROID")) {
        fail(output,"protected_firmware","firmware");return;
    }
    // Play/GMS installed AND enabled. China PatchWall or an unconfirmed stock default
    // remains read-only diagnostics, not an inferred Android TV debloat recipe.
    if !enabled.contains("com.android.vending")||!enabled.contains("com.google.android.gms") {
        fail(output,"protected_firmware","google");return;
    }
    if !["NODE01_HOME","NODE01_HOME_OK","NODE01_DEFAULT_HOME","NODE01_DEFAULT_HOME_OK"].iter().all(|m|seen.contains(m))||
        homes.is_empty()||default_homes.len()!=1||!default_homes.is_subset(&homes)||
        !default_homes.iter().all(|p|google_home(p)&&enabled.contains(p))||homes.contains("com.mitv.tvhome") {
        fail(output,"protected_firmware","home");return;
    }
    for name in ["NODE01_DREAM","NODE01_DEFAULT_DREAM"]{
        let value=get(name);
        if value=="null"{continue}
        if value.is_empty(){fail(output,"unavailable","screensaver");return}
        for item in value.split(','){
            let Some(p)=component(item.trim()) else{fail(output,"unavailable","screensaver");return};
            if dreams.len()>=MAX&&!dreams.contains(p){fail(output,"unavailable","screensaver");return}
            dreams.insert(p);
        }
    }
    let brand = brand.to_ascii_lowercase();
    let device = device.to_ascii_lowercase();
    let (profile, rules) = board_rules(&brand, &device, sdk);
    output.push_str(&format!("OPT\t{profile}\nOPT_REASON\t{}\n",if profile=="generic"{"generic"}else{"board"}));
    // Exact package identity, no blanket disable list. HOME and both configured
    // screensaver sources override every review rule, including optional apps.
    let mut protected=BTreeMap::new();
    for r in KEEP{if enabled.contains(r.pkg){protected.insert(r.pkg,r.kind);}}
    for p in dreams{if enabled.contains(p){protected.insert(p,"screensaver");}}
    for p in homes{if enabled.contains(p){protected.insert(p,"home");}}
    for r in COMMON.iter().chain(rules) {
        if enabled.contains(r.pkg) && !protected.contains_key(r.pkg) {
            output.push_str(&format!("REVIEW\t{}\t{}\n", r.pkg, r.kind));
        }
    }
    for (p,kind) in protected{output.push_str(&format!("KEEP\t{p}\t{kind}\n"));}
}

#[cfg(test)]
mod tests {
    use super::*;
    const HOME:&str="com.google.android.apps.tv.launcherx";
    fn fixture(brand:&str, device:&str, sdk:&str, home:&str, packages:&[&str]) -> String {
        let release=match sdk{"28"=>"9","31"=>"12","34"=>"14",_=>"11"};
        let pkgs = ["com.android.vending","com.google.android.gms",home].into_iter().chain(packages.iter().copied())
            .map(|p|format!("package:{p}\n")).collect::<String>();
        format!("NODE01_BRAND\n{brand}\nNODE01_DEVICE\n{device}\nNODE01_SDK\n{sdk}\nNODE01_ANDROID\n{release}\nNODE01_CURRENT\n0\nNODE01_FINGERPRINT\n{brand}/product/{device}:{release}/ID/123:user/release-keys\nNODE01_DREAM\nnull\nNODE01_DEFAULT_DREAM\nnull\nNODE01_SYSTEM\n{pkgs}NODE01_SYSTEM_OK\nNODE01_ENABLED\n{pkgs}NODE01_ENABLED_OK\nNODE01_HOME\n{home}/.Home\nNODE01_HOME_OK\nNODE01_DEFAULT_HOME\n{home}/.Home\nNODE01_DEFAULT_HOME_OK\nNODE01_END\n")
    }
    fn plan(s:&str) -> String { let mut out=String::new();append_plan(s,&mut out);out }
    #[test] fn exact_board_and_conflict() {
        let s=fixture("TCL","BeyondTV4","30",HOME,&["com.tcl.bi","com.tcl.channelplus","com.tcl.ttvs","com.tcl.usercenter","com.miui.tv.analytics","com.google.android.youtube.tvmusic"]);
        let p=plan(&s);
        assert!(p.contains("OPT\ttcl_beyondtv4_30\nOPT_REASON\tboard"));
        assert!(p.contains("REVIEW\tcom.tcl.bi\ttelemetry"));
        assert!(p.contains("KEEP\tcom.tcl.channelplus\tinputs"));
        assert!(p.contains("KEEP\tcom.tcl.ttvs\tupdates"));
        assert!(p.contains("KEEP\tcom.tcl.usercenter\tstandby"));
        assert!(p.contains("KEEP\tcom.google.android.apps.tv.launcherx\thome"));
        assert!(!p.contains("REVIEW\tcom.miui"));
        assert!(!plan(&s.replace("BeyondTV4","Other")).contains("REVIEW\tcom.tcl.bi"));
        assert!(!plan(&s.replace("SDK\n30","SDK\n31")).contains("REVIEW\tcom.tcl.bi"));
        assert!(plan(&fixture("Unknown","fixture","30",HOME,&["com.google.android.youtube.tvmusic"])).contains("OPT\tgeneric\nOPT_REASON\tgeneric"));
    }
    #[test] fn missing_conflicting_identities_fail_closed() {
        let s=fixture("Xiaomi","machuca","30","com.google.android.tvlauncher",&["com.miui.tv.analytics","com.mitv.tvhome.atv","com.google.android.videos"]);
        assert!(plan(&s).contains("REVIEW\tcom.miui.tv.analytics"));
        assert!(plan(&fixture("mi","nino","28","com.google.android.tvlauncher",&["com.xiaomi.mimusic2"])).contains("OPT\txiaomi_nino_28"));
        for (bad,reason) in [
            (s.replace("NODE01_HOME_OK","NODE01_OTHER"),"home"),
            (s.replace("NODE01_CURRENT\n0","NODE01_CURRENT\n10"),"owner"),
            (s.replace("/product/machuca:","/product/unknown:"),"firmware"),
            (s.replace("user/release-keys","userdebug/test-keys"),"firmware"),
            (s.replace("NODE01_SDK\n30","NODE01_SDK\n31"),"firmware"),
            (s.replace("NODE01_FINGERPRINT\nXiaomi","NODE01_OTHER\nXiaomi"),"firmware"),
            (s.replace("com.google.android.tvlauncher","com.mitv.tvhome"),"home"),
            (s.replace("com.android.vending","com.unknown.store"),"google"),
            (s.replace("NODE01_DEFAULT_DREAM\nnull","NODE01_DEFAULT_DREAM\ninvalid"),"screensaver"),
            (s.replace("NODE01_ENABLED_OK","package:com.fake.enabled\nNODE01_ENABLED_OK"),"inventory"),
            (s.replace("NODE01_HOME_OK","NODE01_HOME_OK\nNODE01_HOME_OK"),"inventory"),
            (s.replace("NODE01_DEFAULT_HOME\ncom.google.android.tvlauncher/.Home","NODE01_DEFAULT_HOME\ncom.fake.home/.Home"),"home"),
        ] {
            let p=plan(&bad);assert!(p.contains(&format!("OPT_REASON\t{reason}")),"{p}");assert!(!p.contains("REVIEW"),"{p}");
        }
        let disabled=s.replacen("NODE01_ENABLED\npackage:com.android.vending\npackage:com.google.android.gms\npackage:com.google.android.tvlauncher\npackage:com.miui.tv.analytics\n","NODE01_ENABLED\npackage:com.android.vending\npackage:com.google.android.gms\npackage:com.google.android.tvlauncher\n",1);
        assert!(!plan(&disabled).contains("REVIEW\tcom.miui.tv.analytics"));
    }
    #[test] fn actual_home_and_both_savers_override_review() {
        let s=fixture("TCL","BeyondTV4","30",HOME,&["com.google.android.videos","com.google.android.youtube.tvmusic","com.tcl.bi","com.google.android.apps.mediashell"]);
        let s=s.replace("NODE01_DREAM\nnull","NODE01_DREAM\ncom.google.android.videos/.Dream")
           .replace("NODE01_DEFAULT_DREAM\nnull","NODE01_DEFAULT_DREAM\ncom.google.android.youtube.tvmusic/.Dream")
           .replace("NODE01_HOME_OK","com.tcl.bi/.Alternate\nNODE01_HOME_OK");
        let p=plan(&s);
        for (pkg,reason) in [("com.google.android.videos","screensaver"),("com.google.android.youtube.tvmusic","screensaver"),("com.tcl.bi","home"),("com.google.android.apps.mediashell","cast")]{
            assert!(p.contains(&format!("KEEP\t{pkg}\t{reason}")),"{p}");assert!(!p.contains(&format!("REVIEW\t{pkg}")),"{p}");
        }
    }
}
