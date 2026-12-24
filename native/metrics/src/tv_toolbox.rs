//! On-demand parser for bounded, labelled Android TV shell diagnostics.
//! No device access or network I/O. Missing data remains -1; never estimate
//! package sizes or treat RSS/MemFree as available system memory.
use std::collections::BTreeSet;
const MAX_IN: usize = 65_536;
const MAX_OUT: usize = 65_536;
const MAX_APPS: usize = 256;

fn nonnegative(value: Option<&str>) -> i64 {
    value.and_then(|s| s.parse::<i64>().ok()).filter(|n| *n >= 0).unwrap_or(-1)
}
pub(super) fn package(s: &str) -> bool {
    s.len() <= 160 && (s.contains('.') || s == "android") && s.split('.').all(|segment| {
        !segment.is_empty() && segment.as_bytes()[0].is_ascii_alphabetic() &&
        segment.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
    })
}
fn parse(input: &str) -> String {
    let (mut total,mut available,mut disk,mut disk_free)=(-1,-1,-1,-1);
    let mut section="";
    let mut user = BTreeSet::new();
    let mut system = BTreeSet::new();
    let mut truncated=false;
    let (mut user_ok,mut system_ok)=(false,false);
    for line in input.lines() {
        let line=line.trim();
        if line.starts_with("NODE01_") {if line=="NODE01_USER_OK"{user_ok=true;}if line=="NODE01_SYSTEM_OK"{system_ok=true;}section=line;continue}
        match section {
            "NODE01_RAM" => {
                let mut parts=line.split_ascii_whitespace();
                let key=parts.next();
                let n=nonnegative(parts.next());
                if parts.next()==Some("kB") {
                    match key {Some("MemTotal:")=>total=n,Some("MemAvailable:")=>available=n,_=>{}}
                }
            }
            "NODE01_DISK" => {
                let fields:Vec<_> = line.split_ascii_whitespace().collect();
                if fields.len()>=6 && fields.last()==Some(&"/data") {
                    disk=nonnegative(fields.get(1).copied());disk_free=nonnegative(fields.get(3).copied());
                }
            }
            "NODE01_USER" | "NODE01_SYSTEM" => {
                if let Some(p) = line.strip_prefix("package:").filter(|p|package(p)) {
                    let set=if section=="NODE01_USER" {&mut user} else {&mut system};
                    if set.len()<MAX_APPS || set.contains(p) {set.insert(p);}
                    else {truncated=true;}
                }
            }
            _=>{}
        }
    }
    if total<0 || available>total {available=-1;}
    if disk<0 || disk_free>disk {disk_free=-1;}
    let mut out=format!("{total}\n{available}\n{disk}\n{disk_free}\n{}\n{}\n{}\n",if user_ok{user.len() as i64}else{-1},if system_ok{system.len() as i64}else{-1},if truncated {1}else{0});
    if user_ok {for p in user {out.push_str(p);out.push('\n');}}
    super::tv_optimize::append_plan(input,&mut out);
    out
}

/// # Safety
/// Input readable for len, output writable for cap. Non-overlapping buffers.
#[no_mangle]
pub unsafe extern "C" fn node01_tv_toolbox(input:*const u8,len:usize,out:*mut u8,cap:usize)->i32 {
    if input.is_null()||out.is_null()||len==0||len>MAX_IN||cap==0||cap>MAX_OUT {return -1}
    let bytes=unsafe{std::slice::from_raw_parts(input,len)};
    let Ok(text)=std::str::from_utf8(bytes) else{return -1};
    let result=parse(text);
    if result.len()>cap{return -1}
    unsafe{std::ptr::copy_nonoverlapping(result.as_ptr(),out,result.len())};
    result.len() as i32
}
/// Fixed Android key codes; no arbitrary shell or input text.
#[no_mangle]
pub extern "C" fn node01_tv_key(index: i32)->i32 {
    const KEYS:[i32;11]=[19,20,21,22,23,4,3,24,25,164,85];
    usize::try_from(index).ok().and_then(|i|KEYS.get(i).copied()).unwrap_or(-1)
}
#[cfg(test)]
mod tests{
    use super::*;
    #[test] fn valid_and_missing(){
        let p=parse("NODE01_RAM\nMemTotal: 4000000 kB\nMemAvailable: 800000 kB\nNODE01_DISK\nFilesystem 1K-blocks Used Available Use% Mounted on\n/dev/block 3000000 1000000 2000000 33% /data\nNODE01_USER\npackage:com.example.app\npackage:com.example.app\npackage:bad;rm\nNODE01_USER_OK\nNODE01_SYSTEM\npackage:android.system\nNODE01_SYSTEM_OK\n");
        assert_eq!(p,"4000000\n800000\n3000000\n2000000\n1\n1\n0\ncom.example.app\n");
        assert_eq!(parse("NODE01_RAM\nMemTotal: 12 kB\nMemAvailable: 99 kB"),"12\n-1\n-1\n-1\n-1\n-1\n0\n");
        assert!(!package("a..b"));assert!(!package("com.example;bad"));assert!(package("org.a_B.c"));
    }
    #[test] fn fixed_key_codes(){assert_eq!(node01_tv_key(0),19);assert_eq!(node01_tv_key(10),85);assert_eq!(node01_tv_key(-1),-1);assert_eq!(node01_tv_key(11),-1);}
    #[test] fn bounded_unique_inventory(){
        let mut s="NODE01_USER\n".to_owned();for i in 0..300{s.push_str(&format!("package:com.test.app{i}\n"))}
        s.push_str("NODE01_USER_OK\n");let result=parse(&s);assert_eq!(result.lines().nth(4),Some("256"));assert_eq!(result.lines().nth(6),Some("1"));
    }
}
