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
// Android df variants can wrap the filesystem label; POSIX numeric tail is stable.
fn df_row(fields: &[&str]) -> Option<(i64,i64)> {
    let n=fields.len();
    if n<5 {return None}
    let percent=fields[n-2].strip_suffix('%')?;
    if percent.is_empty()||!percent.bytes().all(|b|b.is_ascii_digit()){return None}
    let total=nonnegative(fields.get(n-5).copied());
    let used=nonnegative(fields.get(n-4).copied());
    let free=nonnegative(fields.get(n-3).copied());
    if total>0&&used>=0&&used<=total&&free>=0&&free<=total{Some((total,free))}else{None}
}
fn stat_row(fields: &[&str]) -> Option<(i64,i64)> {
    if fields.len()!=3{return None}
    let size=nonnegative(fields.first().copied());
    let blocks=nonnegative(fields.get(1).copied());
    let available=nonnegative(fields.get(2).copied());
    if size<1||size>1_048_576||blocks<=0||available<0||available>blocks{return None}
    let total=size.checked_mul(blocks)?/1024;
    let free=size.checked_mul(available)?/1024;
    if total>0{Some((total,free))}else{None}
}
fn parse(input: &str) -> String {
    let (mut total,mut available,mut disk,mut disk_free)=(-1,-1,-1,-1);
    let mut section="";
    let (mut data_row,mut root_row,mut stat)=(None,None,None);
    let (mut valid_rows,mut ambiguous_data)=(0,false);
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
                if let Some(row)=df_row(&fields){
                    valid_rows+=1;
                    if fields.last()==Some(&"/data"){
                        if data_row.is_some()&&data_row!=Some(row){ambiguous_data=true}
                        data_row=Some(row);
                    }else if fields.last()==Some(&"/"){root_row=Some(row)}
                }
            }
            "NODE01_DISK_STAT"=>{
                let fields:Vec<_>=line.split_ascii_whitespace().collect();
                if let Some(row)=stat_row(&fields){stat=Some(row)}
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
    let selected=if !ambiguous_data&&data_row.is_some(){data_row}
        else if stat.is_some(){stat}
        else if valid_rows==1{root_row}else{None};
    if let Some((size,free))=selected{disk=size;disk_free=free}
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
    #[test] fn disk_variants(){
        for raw in [
            "NODE01_DISK\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/block/dm-0 8000000 3000000 4900000 38% /data\n",
            "NODE01_DISK\n/dev/block/very-long-name\n8000000 3000000 4900000 38% /data\n",
            "NODE01_DISK\n/dev/root 8000000 3000000 4900000 38% /\n",
            "NODE01_DISK_STAT\n4096 2000000 1225000\n",
        ]{
            let value=parse(raw);assert_eq!(value.lines().nth(2),Some("8000000"));assert_eq!(value.lines().nth(3),Some("4900000"));
        }
        for raw in [
            "NODE01_DISK\n/dev/root 8000000 3000000 4900000 38% /\n/dev/sd 99999 1 99998 1% /storage\n",
            "NODE01_DISK\n/dev/sd 99999 1 99998 1% /storage\n",
            "NODE01_DISK_STAT\n4096 9223372036854775807 1\n",
            "NODE01_DISK_STAT\n4096 2000000 3000000\n",
        ]{let value=parse(raw);assert_eq!(value.lines().nth(2),Some("-1"));assert_eq!(value.lines().nth(3),Some("-1"));}
    }
    #[test] fn fixed_key_codes(){assert_eq!(node01_tv_key(0),19);assert_eq!(node01_tv_key(10),85);assert_eq!(node01_tv_key(-1),-1);assert_eq!(node01_tv_key(11),-1);}
    #[test] fn bounded_unique_inventory(){
        let mut s="NODE01_USER\n".to_owned();for i in 0..300{s.push_str(&format!("package:com.test.app{i}\n"))}
        s.push_str("NODE01_USER_OK\n");let result=parse(&s);assert_eq!(result.lines().nth(4),Some("256"));assert_eq!(result.lines().nth(6),Some("1"));
    }
}
