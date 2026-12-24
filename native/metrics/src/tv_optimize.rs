//! Read-only, curated TV advisor. External databases are evidence, not commands.
//! Exact board + SDK match, installed system packages, enabled state, HOME query.
//! No mutation API. Unknown/partial inventories cannot yield recommendations.
use std::collections::BTreeSet;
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

pub(super) fn append_plan(input: &str, output: &mut String) {
    if !input.lines().any(|l| l.trim() == "NODE01_DEVICE") { return; }
    let mut enabled = BTreeSet::new();
    let mut system = BTreeSet::new();
    let mut homes = BTreeSet::new();
    let mut section = "";
    let (mut e_ok, mut s_ok, mut h_ok) = (false, false, false);
    let (mut brand, mut device, mut sdk) = ("", "", "");
    let mut overflow = false;
    for raw in input.lines() {
        let line = raw.trim();
        if line.starts_with("NODE01_") {
            match line { "NODE01_ENABLED_OK" => e_ok = true, "NODE01_SYSTEM_OK" => s_ok = true,
                "NODE01_HOME_OK" => h_ok = true, _ => {} }
            section = line;
            continue;
        }
        match section {
            "NODE01_BRAND" if brand.is_empty() => brand = line,
            "NODE01_DEVICE" if device.is_empty() => device = line,
            "NODE01_SDK" if sdk.is_empty() => sdk = line,
            "NODE01_ENABLED" | "NODE01_SYSTEM" => {
                if let Some(p) = line.strip_prefix("package:").filter(|p| super::tv_toolbox::package(p)) {
                    let set = if section == "NODE01_ENABLED" { &mut enabled } else { &mut system };
                    if set.len() < MAX || set.contains(p) { set.insert(p); } else { overflow = true; }
                }
            }
            "NODE01_HOME" => {
                // Only component records from query-activities, not prose/error output.
                if let Some((p, activity)) = line.split_once('/') {
                    if super::tv_toolbox::package(p) && !activity.is_empty() && !activity.chars().any(char::is_whitespace) {
                        if homes.len() < MAX || homes.contains(p) { homes.insert(p); } else { overflow = true; }
                    }
                }
            }
            _ => {}
        }
    }
    if overflow || !e_ok || !s_ok || !h_ok || homes.is_empty() {
        output.push_str("OPT\tunavailable\n");
        return;
    }
    // No vendor recommendations on non-Google, China PatchWall, or unidentified firmware.
    if homes.contains("com.mitv.tvhome") || !system.contains("com.android.vending") ||
        !system.contains("com.google.android.gms") || brand.is_empty() || device.is_empty() || sdk.is_empty() {
        output.push_str("OPT\tprotected_firmware\n");
        return;
    }
    let brand = brand.to_ascii_lowercase();
    let device = device.to_ascii_lowercase();
    let (profile, rules) = board_rules(&brand, &device, sdk);
    output.push_str(&format!("OPT\t{profile}\n"));
    for r in COMMON.iter().chain(rules) {
        if system.contains(r.pkg) && enabled.contains(r.pkg) && !homes.contains(r.pkg) {
            output.push_str(&format!("REVIEW\t{}\t{}\n", r.pkg, r.kind));
        }
    }
    for r in KEEP {
        if system.contains(r.pkg) && enabled.contains(r.pkg) {
            output.push_str(&format!("KEEP\t{}\t{}\n", r.pkg, r.kind));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn fixture(brand:&str, device:&str, sdk:&str, home:&str, packages:&[&str]) -> String {
        let pkgs = ["com.android.vending","com.google.android.gms"].into_iter().chain(packages.iter().copied())
            .map(|p|format!("package:{p}\n")).collect::<String>();
        format!("NODE01_BRAND\n{brand}\nNODE01_DEVICE\n{device}\nNODE01_SDK\n{sdk}\nNODE01_SYSTEM\n{pkgs}NODE01_SYSTEM_OK\nNODE01_ENABLED\n{pkgs}NODE01_ENABLED_OK\nNODE01_HOME\n{home}/.Home\nNODE01_HOME_OK\nNODE01_END\n")
    }
    fn plan(s:&str) -> String { let mut out=String::new();append_plan(s,&mut out);out }
    #[test] fn exact_board_and_conflict() {
        let s=fixture("TCL","BeyondTV4","30","com.google.android.apps.tv.launcherx",&["com.tcl.bi","com.tcl.channelplus","com.tcl.ttvs","com.tcl.usercenter","com.miui.tv.analytics","com.google.android.youtube.tvmusic"]);
        let p=plan(&s);
        assert!(p.contains("OPT\ttcl_beyondtv4_30")); assert!(p.contains("REVIEW\tcom.tcl.bi\ttelemetry"));
        assert!(p.contains("KEEP\tcom.tcl.channelplus\tinputs")); assert!(p.contains("KEEP\tcom.tcl.ttvs\tupdates"));
        assert!(p.contains("KEEP\tcom.tcl.usercenter\tstandby")); assert!(!p.contains("REVIEW\tcom.miui"));
        assert!(!plan(&s.replace("BeyondTV4","Other")).contains("REVIEW\tcom.tcl.bi"));
        assert!(!plan(&s.replace("SDK\n30","SDK\n31")).contains("REVIEW\tcom.tcl.bi"));
    }
    #[test] fn missing_data_china_home_disabled() {
        let s=fixture("Xiaomi","machuca","30","com.google.android.tvlauncher",&["com.miui.tv.analytics","com.mitv.tvhome.atv","com.google.android.videos"]);
        assert!(plan(&s).contains("REVIEW\tcom.miui.tv.analytics"));
        assert_eq!(plan(&s.replace("NODE01_HOME_OK","NODE01_OTHER")),"OPT\tunavailable\n");
        assert_eq!(plan(&s.replace("com.google.android.tvlauncher","com.mitv.tvhome")),"OPT\tprotected_firmware\n");
        assert_eq!(plan(&s.replace("com.android.vending","com.unknown.store")),"OPT\tprotected_firmware\n");
        let disabled=s.replacen("NODE01_ENABLED\npackage:com.android.vending\npackage:com.google.android.gms\npackage:com.miui.tv.analytics\n","NODE01_ENABLED\npackage:com.android.vending\npackage:com.google.android.gms\n",1);
        assert!(!plan(&disabled).contains("REVIEW\tcom.miui.tv.analytics"));
        assert!(!plan(&s.replace("com.google.android.tvlauncher","com.miui.tv.analytics")).contains("REVIEW\tcom.miui.tv.analytics"));
    }
}
