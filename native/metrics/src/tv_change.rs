//! Conservative gate for reversible changes of a few nonessential media apps.
//! No remote command execution: Android handles the durable transaction.
const MAX: usize = 65_536;
const ALLOWED: &[&str] = &[
    "com.google.android.youtube.tvmusic",
    "com.google.android.play.games",
    "com.google.android.videos",
    "com.xiaomi.mimusic2",
];

fn field<'a>(line: &'a str, key: &str) -> Option<&'a str> {
    line.split_ascii_whitespace().find_map(|p| p.strip_prefix(key))
}

fn check(input: &str) -> i32 {
    let (mut pkg,mut user,mut brand,mut device,mut sdk,mut dream) = ("","","","","","");
    let mut section = "";
    let mut home=false;
    let (mut home_ok,mut dump_ok,mut end,mut core,mut installed,mut enabled_list,mut list_ok)=(false,false,false,false,false,false,false);
    let (mut package_header,mut flags,mut uid,mut state)=(0,false,false,None);
    let mut google=0;
    for line in input.lines().map(str::trim) {
        if line.starts_with("NODE01_") {
            section=line;
            match line {
                "NODE01_HOME_OK"=>home_ok=true,"NODE01_DUMP_OK"=>dump_ok=true,
                "NODE01_END"=>end=true,"NODE01_LIST_OK"=>list_ok=true,_=>{}
            }
            continue;
        }
        match section {
            "NODE01_PACKAGE"=>pkg=line,
            "NODE01_CURRENT"=>user=line,
            "NODE01_BRAND"=>brand=line,
            "NODE01_DEVICE"=>device=line,
            "NODE01_SDK"=>sdk=line,
            "NODE01_DREAM"=>dream=line,
            "NODE01_CORE"=>{ if line=="package:com.android.vending"||line=="package:com.google.android.gms" {google+=1;} },
            "NODE01_SYSTEM"=>{if line.strip_prefix("package:")==Some(pkg){installed=true;}},
            "NODE01_ENABLED"=>{if line.strip_prefix("package:")==Some(pkg){enabled_list=true;}},
            "NODE01_HOME"=>{
                if let Some((p,a))=line.split_once('/') {
                    if !super::tv_toolbox::package(p)||a.is_empty()||a.chars().any(char::is_whitespace){continue}
                    home=true;
                    if p==pkg||p=="com.mitv.tvhome"{return -1}
                }
            }
            "NODE01_DUMP"=>{
                if line.starts_with("Package [") {
                    if line.strip_prefix("Package [").and_then(|r|r.split_once(']')).map(|(p,_)|p)==Some(pkg){package_header+=1;} else {return -1;}
                }
                if let Some(n)=line.strip_prefix("userId=").or_else(||line.strip_prefix("appId=")){
                    uid=n.parse::<u32>().is_ok_and(|v|v>=10_000&&v<100_000);
                }
                if line.starts_with("pkgFlags=[")||line.starts_with("flags=[") {
                    flags|=line.split(|c:char| !c.is_ascii_alphanumeric()&&c!='_').any(|p|p=="SYSTEM");
                }
                if let Some(v)=line.strip_prefix("sharedUser="){if v!="null"{return -1;}}
                if ["PERSISTENT","PRIVILEGED","TV_INPUT_HARDWARE","TV_INPUT_BUTTON","BIND_TV_INPUT","BIND_INPUT_METHOD",
                    "BIND_ACCESSIBILITY_SERVICE","BIND_DEVICE_ADMIN","BIND_DREAM_SERVICE","BIND_NOTIFICATION_LISTENER_SERVICE",
                    "WRITE_SECURE_SETTINGS","MANAGE_USERS","MASTER_CLEAR"].iter().any(|p|line.contains(p)){return -1;}
                if line.starts_with("User 0:") {
                    if state.is_some()||field(line,"installed=")!=Some("true")||field(line,"hidden=")!=Some("false")||
                        field(line,"suspended=")!=Some("false"){return -1;}
                    state=field(line,"enabled=").and_then(|v|v.parse::<i32>().ok());
                }
            }
            _=>{}
        }
    }
    if google==2 {core=true;}
    // Refuse if metadata is missing, non-owner profile is active, or origin/state unclear.
    if !ALLOWED.contains(&pkg)||user!="0"||brand.is_empty()||device.is_empty()||sdk.parse::<u32>().map_or(true,|n|n<26)
        ||dream.is_empty()||dream.split(',').any(|s|s.split('/').next()==Some(pkg))||
        !home||!home_ok||!dump_ok||!end||!core||!installed||!list_ok||package_header!=1||!uid||!flags{return -1;}
    if pkg=="com.xiaomi.mimusic2" {
        let b=brand.to_ascii_lowercase();let d=device.to_ascii_lowercase();
        if !matches!((b.as_str(),d.as_str(),sdk),("xiaomi"|"mi","machuca","30")|("xiaomi"|"mi","nino","28")){return -1}
    }
    match state {Some(0) if enabled_list=>0,Some(1) if enabled_list=>1,Some(3) if !enabled_list=>3,_=>-1}
}

/// # Safety
/// Input must be readable for len bytes.
#[no_mangle]
pub unsafe extern "C" fn node01_tv_change_check(input:*const u8,len:usize)->i32{
    if input.is_null()||len==0||len>MAX{return -1}
    let b=unsafe{std::slice::from_raw_parts(input,len)};
    std::str::from_utf8(b).map_or(-1,check)
}
#[cfg(test)]
mod tests{
    use super::*;
    const P:&str="com.google.android.youtube.tvmusic";
    fn fixture(state:i32)->String{
        format!("NODE01_PACKAGE\n{P}\nNODE01_CURRENT\n0\nNODE01_BRAND\nTCL\nNODE01_DEVICE\nBeyondTV4\nNODE01_SDK\n30\nNODE01_DREAM\nnull\nNODE01_CORE\npackage:com.android.vending\npackage:com.google.android.gms\nNODE01_SYSTEM\npackage:{P}\nNODE01_ENABLED\n{}NODE01_LIST_OK\nNODE01_HOME\ncom.google.android.apps.tv.launcherx/.Home\nNODE01_HOME_OK\nNODE01_DUMP\nPackage [{P}] (abc):\nuserId=10015\npkgFlags=[ SYSTEM HAS_CODE ]\nUser 0: installed=true hidden=false suspended=false enabled={state}\nNODE01_DUMP_OK\nNODE01_END\n",if state==3{String::new()}else{format!("package:{P}\n")})
    }
    #[test] fn states_and_fail_closed(){
        for n in [0,1,3]{assert_eq!(check(&fixture(n)),n)}
        let s=fixture(0);
        for bad in [s.replace("SYSTEM HAS_CODE","SYSTEM PERSISTENT"),s.replace("userId=10015","userId=1000"),
            s.replace("NODE01_HOME_OK","NODE01_ERROR"),s.replace("CURRENT\n0","CURRENT\n10"),s.replace("launcherx/.Home",&format!("launcherx/.Home\n{P}/.Home")),
            s.replace("DREAM\nnull",&format!("DREAM\n{P}/.Dream")),s.replace("hidden=false","hidden=true"),s.replace("NODE01_DUMP_OK","NODE01_ERROR"),
            s.replace("com.google.android.gms","com.fake.gms"),s.replace("pkgFlags=[ SYSTEM HAS_CODE ]","pkgFlags=[ SYSTEM HAS_CODE ]\nandroid.permission.TV_INPUT_HARDWARE"),
            s.replace(P,"com.android.systemui"),s.replace("suspended=false","suspended=true")] {assert_eq!(check(&bad),-1,"{bad}");}
    }
}
