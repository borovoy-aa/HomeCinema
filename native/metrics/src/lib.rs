//! Small in-process metrics sampler. No worker, scheduler, network or allocator
//! bridge; Android calls it on the existing metrics worker. Only same-UID
//! processes are included. Empty means the OS did not expose counters.
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader, Read};
use std::path::Path;
mod torrent;
mod health;
mod tv_toolbox;
mod tv_optimize;
mod tv_change;
mod pulse;

const MAX_PROCESSES: usize = 512;

fn parse_uid(line: &[u8]) -> Option<u32> {
    std::str::from_utf8(line).ok().and_then(|s| s.split_ascii_whitespace().next()).and_then(|s| s.parse().ok())
}

fn real_uid<R: BufRead>(mut reader: R) -> io::Result<Option<u32>> {
    // Linux exposes Uid close to the beginning of status. Inspect complete
    // lines in the first existing buffer without allocating or copying lines.
    // A partial line or unusual layout uses the original streaming parser.
    let buf = reader.fill_buf()?;
    if let Some(last_newline) = buf.iter().rposition(|&b| b == b'\n') {
        for line in buf[..last_newline].split(|&b| b == b'\n') {
            if let Some(uids) = line.strip_prefix(b"Uid:") {
                return Ok(parse_uid(uids));
            }
        }
    }
    real_uid_stream(reader)
}

fn real_uid_stream<R: BufRead>(mut reader: R) -> io::Result<Option<u32>> {
    let mut line = Vec::with_capacity(128);
    loop {
        line.clear();
        if reader.read_until(b'\n', &mut line)? == 0 {
            return Ok(None);
        }
        if let Some(uids) = line.strip_prefix(b"Uid:") {
            return Ok(parse_uid(uids));
        }
    }
}

fn stat_counters(stat: &[u8]) -> Option<(i64, i64, i64, i64)> {
    // comm may contain spaces and ')'; fields after the LAST ')' are stable.
    let close=stat.iter().rposition(|b| *b==b')')?;
    let fields=std::str::from_utf8(&stat[close+1..]).ok()?;
    let (mut user, mut system, mut start, mut rss, mut group) = (None, None, None, None, None);
    for (idx, value) in fields.split_ascii_whitespace().enumerate() {
        match idx {
            2 => group = value.parse::<i64>().ok().filter(|v| *v > 0 && *v <= i32::MAX as i64),
            11 => user = value.parse::<i64>().ok(),
            12 => system = value.parse::<i64>().ok(),
            19 => start = value.parse::<i64>().ok(),
            21 => { // /proc/[pid]/stat field 24: resident pages, not bytes or PSS.
                rss = value.parse::<i64>().ok().filter(|v| *v >= 0);
                break;
            }
            _ => {}
        }
    }
    let (user, system, start) = (user?, system?, start?);
    if user < 0 || system < 0 || start < 0 {
        return None;
    }
    Some((start, user.checked_add(system)?, rss.unwrap_or(-1), group.unwrap_or(0)))
}

fn collect_proc(root: &Path, uid: u32, out: &mut [i64]) -> io::Result<usize> {
    let mut count = 0;
    let mut stat = Vec::with_capacity(512);
    for entry in fs::read_dir(root)?.flatten() {
        let name = entry.file_name();
        let Some(pid) = name.to_str().and_then(|s| s.parse::<u32>().ok()) else { continue };
        if pid == 0 {
            continue;
        }
        let path = entry.path();
        let Ok(status) = File::open(path.join("status")) else { continue };
        if real_uid(BufReader::with_capacity(1024,status)).ok().flatten() != Some(uid) {
            continue;
        }
        let Ok(mut file) = File::open(path.join("stat")) else { continue };
        stat.clear();
        // Linux proc stat is normally far shorter than this cap.
        if (&mut file).take(4096).read_to_end(&mut stat).is_err() {
            continue;
        }
        let Some((start, ticks, rss, group)) = stat_counters(&stat) else { continue };
        if count >= out.len()/5 {
            return Err(io::Error::new(io::ErrorKind::InvalidData,"too many same-UID processes"));
        }
        out[count*5..count*5+5].copy_from_slice(&[i64::from(pid),start,ticks,rss,group]);
        count += 1;
    }
    Ok(count)
}

/// C/JNI shim supplies a bounded, aligned buffer for up to 512 rows of five counters.
/// Return number of valid rows, or -1 on infrastructure failure.
///
/// # Safety
/// `out` must be writable and aligned for `capacity * 5` i64 values.
#[no_mangle]
pub unsafe extern "C" fn node01_collect_cpu(uid:u32,out:*mut i64,capacity:usize)->i32 {
    if out.is_null() || capacity==0 || capacity>MAX_PROCESSES {
        return -1;
    }
    let data=unsafe { std::slice::from_raw_parts_mut(out,capacity*5) };
    match collect_proc(Path::new("/proc"),uid,data) {
        Ok(n) => n as i32,
        Err(_) => -1,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;
    fn fixture_stat(user:i64,system:i64,start:i64,rss:i64)->String{
        let mut fields=vec!["0".to_owned();22];
        fields[0]="S".into();fields[2]="77".into();fields[11]=user.to_string();fields[12]=system.to_string();fields[19]=start.to_string();fields[21]=rss.to_string();
        format!("123 (name with ) spaces) {}",fields.join(" "))
    }
    #[test]
    fn stat_and_uid(){
        assert_eq!(stat_counters(fixture_stat(13,27,918,1000).as_bytes()),Some((918,40,1000,77)));
        assert_eq!(stat_counters(b"bad"),None);
        let mut invalid_name=fixture_stat(2,3,4,25).into_bytes();invalid_name[5]=255;
        assert_eq!(stat_counters(&invalid_name),Some((4,5,25,77)));
        assert_eq!(stat_counters(fixture_stat(i64::MAX,1,0,3).as_bytes()),None);
        assert_eq!(stat_counters(fixture_stat(-1,20,1,3).as_bytes()),None);
        assert_eq!(stat_counters(fixture_stat(1,2,3,-9).as_bytes()),Some((3,3,-1,77)));
        assert_eq!(real_uid(Cursor::new(b"Name:\ttest\nUid:\t1002\t1003\t1004\t1005\n")).unwrap(),Some(1002));
        assert_eq!(real_uid(Cursor::new(b"Name:\tmissing\n")).unwrap(),None);
    }
    #[test]
    fn uid_fast_path_parity() {
        let fixtures: &[&[u8]] = &[
            b"Name:\ttest\nPid:\t10\nUid:\t1002\t1003\t1004\t1005\n",
            b"XUid:\t55\nUid:\t42\n", b"Uid:\t42", b"Uid:\tbad\nUid:\t55\n",
            b"Name:\ttest\n", b"Uid:\t4294967296\n", b"Uid:\t42\xff\n",
        ];
        for input in fixtures {
            for capacity in 1..128 {
                let a = real_uid(BufReader::with_capacity(capacity, Cursor::new(*input))).unwrap();
                let b = real_uid_stream(BufReader::with_capacity(capacity, Cursor::new(*input))).unwrap();
                assert_eq!(a, b);
            }
        }
    }
    #[test]
    #[ignore = "explicit microbenchmark; no timing assertion on CI"]
    fn uid_microbenchmark() {
        use std::hint::black_box;
        use std::time::Instant;
        let input = b"Name:\tnode01\nUmask:\t0022\nState:\tS (sleeping)\nTgid:\t12345\nNgid:\t0\nPid:\t12345\nPPid:\t1\nTracerPid:\t0\nUid:\t1002\t1002\t1002\t1002\nGid:\t1002\t1002\t1002\t1002\n";
        for _ in 0..3 {
            let start = Instant::now();
            for _ in 0..500_000 {
                assert_eq!(black_box(real_uid_stream(Cursor::new(black_box(input))).unwrap()), Some(1002));
            }
            let old = start.elapsed();
            let start = Instant::now();
            for _ in 0..500_000 {
                assert_eq!(black_box(real_uid(Cursor::new(black_box(input))).unwrap()), Some(1002));
            }
            println!("UID scan 500k: prior {:?}, current {:?}", old, start.elapsed());
        }
    }
    #[test]
    fn own_uid_and_capacity(){
        let root=std::env::temp_dir().join(format!("node01-proc-{}",std::process::id()));
        let _=fs::remove_dir_all(&root);
        fs::create_dir_all(root.join("10")).unwrap();
        fs::create_dir_all(root.join("11")).unwrap();
        fs::create_dir_all(root.join("12")).unwrap();
        fs::write(root.join("10/status"),"Uid:\t5\t5\n").unwrap();
        fs::write(root.join("10/stat"),fixture_stat(2,3,100,500)).unwrap();
        fs::write(root.join("11/status"),"Uid:\t6\t6\n").unwrap();
        fs::write(root.join("11/stat"),fixture_stat(40,50,101,1000)).unwrap();
        fs::write(root.join("12/status"),"Uid:\t5\t5\n").unwrap();
        fs::write(root.join("12/stat"),"bad").unwrap();
        let mut data=[0i64;5];
        assert_eq!(collect_proc(&root,5,&mut data).unwrap(),1);
        assert_eq!(data,[10,100,5,500,77]);
        assert_eq!(collect_proc(&root,9,&mut data).unwrap(),0);
        assert!(collect_proc(&root,5,&mut []).is_err());
        fs::remove_dir_all(root).unwrap();
    }
}
