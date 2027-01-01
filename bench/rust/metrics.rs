use super::{pulse, real_uid, real_uid_stream, stat_counters, torrent};
use bencher::{benchmark_group, benchmark_main, Bencher};
use std::hint::black_box;
use std::io::Cursor;

const STATUS: &[u8] = b"Name:\tnode01\nUmask:\t0022\nState:\tS (sleeping)\nTgid:\t12345\nNgid:\t0\nPid:\t12345\nPPid:\t1\nTracerPid:\t0\nUid:\t1002\t1002\t1002\t1002\nGid:\t1002\t1002\t1002\t1002\n";

fn uid_stream(b: &mut Bencher) {
    assert_eq!(real_uid_stream(Cursor::new(STATUS)).unwrap(), Some(1002));
    b.iter(|| real_uid_stream(Cursor::new(black_box(STATUS))).unwrap());
}

fn uid_fast(b: &mut Bencher) {
    assert_eq!(real_uid(Cursor::new(STATUS)).unwrap(), Some(1002));
    b.iter(|| real_uid(Cursor::new(black_box(STATUS))).unwrap());
}

fn proc_stat(b: &mut Bencher) {
    let line = b"123 (worker ) with spaces) S 1 77 0 0 0 0 0 0 0 0 13 27 0 0 0 0 0 0 918 0 1000";
    assert_eq!(stat_counters(line), Some((918, 40, 1000, 77)));
    b.iter(|| stat_counters(black_box(line)));
}

fn metadata_80k(b: &mut Bencher) {
    let mut data = b"d8:announce17:udp://example.org4:infod4:name4:test6:pieces80000:".to_vec();
    data.extend([0xff; 80_000]);
    data.extend(b"ee");
    let mut ranges = [0; 514];
    let scan = |out: &mut [i32]| {
        let input = black_box(data.as_slice());
        // SAFETY: disjoint, live slices; lengths match the passed buffers.
        let count = unsafe {
            torrent::node01_scan_torrent(input.as_ptr(), input.len(), out.as_mut_ptr(), out.len())
        };
        black_box(out);
        count
    };
    assert_eq!(scan(&mut ranges), 4);
    assert_eq!(ranges[1] as usize, data.len() - 1);
    assert_eq!(
        &data[ranges[2] as usize..(ranges[2] + ranges[3]) as usize],
        b"udp://example.org"
    );
    b.iter(|| scan(&mut ranges));
}

fn pulse_256(b: &mut Bencher) {
    let mut log = String::from("PHONE\n");
    for i in 1..=128 {
        log.push_str(&format!(
            "{}\t{i}\tphone.search_http\t1\t429\t250\n",
            10000 + 2 * i
        ));
    }
    log.push_str("TV\n");
    for i in 1..=128 {
        log.push_str(&format!(
            "1\t{}\t8000\t{i}\ttv.playquality\t1920\t1080\t0\n",
            10001 + 2 * i
        ));
    }
    let mut out = [0; 24576];
    let parse = |out: &mut [u8]| {
        let input = black_box(log.as_bytes());
        // SAFETY: input and output are separate and valid for their stated lengths.
        let size = unsafe {
            pulse::node01_pulse(
                input.as_ptr(),
                input.len(),
                11000,
                out.as_mut_ptr(),
                out.len(),
            )
        };
        black_box(out);
        size
    };
    let size = usize::try_from(parse(&mut out)).unwrap();
    let result = std::str::from_utf8(&out[..size]).unwrap();
    assert!(result.starts_with("PULSE1\t11000\t10002\t256\t128\t0\t0\t1\n"));
    assert_eq!(result.lines().count(), 81);
    b.iter(|| parse(&mut out));
}

benchmark_group!(
    metrics,
    uid_stream,
    uid_fast,
    proc_stat,
    metadata_80k,
    pulse_256
);
benchmark_main!(metrics);
