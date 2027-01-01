// Built with the real crate root by native.sh. One process per fixed batch.
use std::hint::black_box;

fn main() {
    let case = std::env::args().nth(1).expect("missing benchmark name");
    match case.as_str() {
        "uid-stream" | "uid-fast" => {
            let input = b"Name:\tnode01\nUmask:\t0022\nState:\tS (sleeping)\nTgid:\t12345\nNgid:\t0\nPid:\t12345\nPPid:\t1\nTracerPid:\t0\nUid:\t1002\t1002\t1002\t1002\nGid:\t1002\t1002\t1002\t1002\n";
            let scan = if case == "uid-fast" {
                real_uid
            } else {
                real_uid_stream
            };
            let mut uid = None;
            for _ in 0..4096 {
                uid = black_box(scan(std::io::Cursor::new(black_box(input))).unwrap());
            }
            assert_eq!(uid, Some(1002));
        }
        "proc-stat" => {
            let line =
                b"123 (worker ) with spaces) S 1 77 0 0 0 0 0 0 0 0 13 27 0 0 0 0 0 0 918 0 1000";
            let mut result = None;
            for _ in 0..4096 {
                result = black_box(stat_counters(black_box(line)));
            }
            assert_eq!(result, Some((918, 40, 1000, 77)));
        }
        "metadata" => {
            // Fixed large binary field, no network or file access.
            let mut data =
                b"d8:announce17:udp://example.org4:infod4:name4:test6:pieces80000:".to_vec();
            data.extend([0xff; 80_000]);
            data.extend(b"ee");
            let mut ranges = [0; 514];
            let mut count = 0;
            for _ in 0..4096 {
                let input = black_box(data.as_slice());
                // SAFETY: disjoint, live slices; lengths match the passed buffers.
                count = black_box(unsafe {
                    torrent::node01_scan_torrent(
                        input.as_ptr(),
                        input.len(),
                        ranges.as_mut_ptr(),
                        ranges.len(),
                    )
                });
                black_box(&ranges);
            }
            assert_eq!(count, 4);
            assert_eq!(ranges[1] as usize, data.len() - 1);
            assert_eq!(
                &data[ranges[2] as usize..(ranges[2] + ranges[3]) as usize],
                b"udp://example.org"
            );
        }
        "pulse" => {
            // Interleaved timestamps, both devices, HTTP throttling, bounded output.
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
            let mut size = 0;
            for _ in 0..16 {
                let input = black_box(log.as_bytes());
                // SAFETY: input and output are separate and valid for their stated lengths.
                size = black_box(unsafe {
                    pulse::node01_pulse(
                        input.as_ptr(),
                        input.len(),
                        11000,
                        out.as_mut_ptr(),
                        out.len(),
                    )
                });
                black_box(&out);
            }
            let result = std::str::from_utf8(&out[..usize::try_from(size).unwrap()]).unwrap();
            assert!(result.starts_with("PULSE1\t11000\t10002\t256\t128\t0\t0\t1\n"));
            assert_eq!(result.lines().count(), 81);
        }
        _ => panic!("unknown case: {case}"),
    }
}
