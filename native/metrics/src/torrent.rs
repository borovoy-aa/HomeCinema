//! Bounded, zero-copy scan of torrent metainfo. No networking or hashing here:
//! Java retains the platform SHA-1 and tracker URL validation. Return byte ranges only.
const MAX_SIZE: usize = 1024 * 1024;
const MAX_TRACKERS: usize = 256;
const MAX_NODES: usize = 50_000;
#[derive(Debug, PartialEq)]
enum ScanError { Invalid, Fallback }
type Result<T> = std::result::Result<T, ScanError>;

struct Scanner<'a, 'b> {
    bytes: &'a [u8],
    pos: usize,
    nodes: usize,
    out: &'b mut [i32],
    count: usize,
}

impl Scanner<'_, '_> {
    fn peek(&self) -> Result<u8> { self.bytes.get(self.pos).copied().ok_or(ScanError::Invalid) }
    fn consume(&mut self, byte: u8) -> Result<()> {
        if self.peek()? != byte { return Err(ScanError::Invalid); }
        self.pos += 1;
        Ok(())
    }
    fn range(&mut self) -> Result<(usize, usize)> {
        let (mut size, mut digits) = (0usize, 0usize);
        while self.peek()? != b':' {
            let c = self.peek()?;
            if !c.is_ascii_digit() || digits == 7 { return Err(ScanError::Invalid); }
            size = size * 10 + usize::from(c - b'0');
            digits += 1;
            self.pos += 1;
            if size > self.bytes.len() { return Err(ScanError::Invalid); }
        }
        if digits == 0 { return Err(ScanError::Invalid); }
        self.pos += 1;
        let start = self.pos;
        self.pos = self.pos.checked_add(size).filter(|n| *n <= self.bytes.len()).ok_or(ScanError::Invalid)?;
        Ok((start, self.pos))
    }
    fn integer(&mut self) -> Result<(usize, usize)> {
        self.consume(b'i')?;
        let start = self.pos;
        if self.peek()? == b'-' { self.pos += 1; }
        let mut digits = 0;
        while self.peek()? != b'e' {
            if !self.peek()?.is_ascii_digit() || digits == 20 { return Err(ScanError::Invalid); }
            self.pos += 1;
            digits += 1;
        }
        if digits == 0 { return Err(ScanError::Invalid); }
        let end = self.pos;
        self.pos += 1;
        Ok((start, end))
    }
    fn skip(&mut self, depth: usize) -> Result<()> {
        self.nodes += 1;
        if depth > 32 || self.nodes > MAX_NODES { return Err(ScanError::Invalid); }
        match self.peek()? {
            b'i' => { self.integer()?; }
            b'd' | b'l' => {
                let dict = self.peek()? == b'd';
                self.pos += 1;
                while self.peek()? != b'e' {
                    if dict { self.range()?; }
                    self.skip(depth + 1)?;
                }
                self.pos += 1;
            }
            _ => { self.range()?; }
        }
        Ok(())
    }
    fn tracker(&mut self) -> Result<()> {
        let (start, end) = self.range()?;
        // Java already ignores tracker strings longer than 1024 UTF-16 chars.
        // Do not prefilter bytes (Unicode may have more bytes than chars).
        if self.count + 2 > self.out.len() { return Err(ScanError::Fallback); }
        self.out[self.count] = start as i32;
        self.out[self.count + 1] = (end - start) as i32;
        self.count += 2;
        Ok(())
    }
    fn announce_list(&mut self) -> Result<()> {
        if self.peek()? != b'l' { return self.skip(1); }
        self.pos += 1;
        while self.peek()? != b'e' {
            if self.peek()? != b'l' { self.skip(2)?; continue; }
            self.pos += 1;
            while self.peek()? != b'e' { self.tracker()?; }
            self.pos += 1;
        }
        self.pos += 1;
        Ok(())
    }
    fn scan(&mut self) -> Result<usize> {
        self.consume(b'd')?;
        let mut info = None;
        while self.peek()? != b'e' {
            let (a, b) = self.range()?;
            match &self.bytes[a..b] {
                b"info" => {
                    if info.is_some() { return Err(ScanError::Invalid); }
                    let start = self.pos;
                    self.consume(b'd')?;
                    while self.peek()? != b'e' {
                        let (a, b) = self.range()?;
                        if &self.bytes[a..b] == b"private" {
                            let (a, b) = self.integer()?;
                            if &self.bytes[a..b] != b"0" { return Err(ScanError::Invalid); }
                        } else { self.skip(2)?; }
                    }
                    self.pos += 1;
                    info = Some((start, self.pos));
                }
                b"announce" => self.tracker()?,
                b"announce-list" => self.announce_list()?,
                _ => self.skip(1)?,
            }
        }
        self.pos += 1;
        if self.pos != self.bytes.len() { return Err(ScanError::Invalid); }
        let (start, end) = info.ok_or(ScanError::Invalid)?;
        self.out[0] = start as i32;
        self.out[1] = end as i32;
        Ok(self.count)
    }
}

fn scan(bytes: &[u8], out: &mut [i32]) -> Result<usize> {
    if bytes.is_empty() || bytes.len() > MAX_SIZE || out.len() < 2 { return Err(ScanError::Invalid); }
    Scanner { bytes, pos: 0, nodes: 0, out, count: 2 }.scan()
}

/// Returns number of i32 values (info start/end then tracker start/length pairs),
/// 0 for malformed/private data, -1 for a bounded fallback to the Java reference.
/// # Safety
/// Caller provides valid non-overlapping buffers of the stated lengths.
#[no_mangle]
pub unsafe extern "C" fn node01_scan_torrent(
    bytes: *const u8, size: usize, out: *mut i32, capacity: usize,
) -> i32 {
    if bytes.is_null() || out.is_null() || size == 0 || size > MAX_SIZE ||
        capacity < 2 || capacity > 2 + 2 * MAX_TRACKERS { return -1; }
    let input = unsafe { std::slice::from_raw_parts(bytes, size) };
    let output = unsafe { std::slice::from_raw_parts_mut(out, capacity) };
    match scan(input, output) {
        Ok(n) => n as i32,
        Err(ScanError::Invalid) => 0,
        Err(ScanError::Fallback) => -1,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn exact_bytes_and_private() {
        let b = b"d8:announce17:udp://example.org4:infod4:name4:testee";
        let mut out = [0; 514];
        assert_eq!(scan(b, &mut out), Ok(4));
        assert_eq!(&b[out[0] as usize..out[1] as usize], b"d4:name4:teste");
        assert_eq!(&b[out[2] as usize..(out[2]+out[3]) as usize], b"udp://example.org");
        for invalid in [b"d4:infod7:privatei1eee".as_slice(), b"d4:infod7:privatei1e7:privatei0eee", b"d4:infod4:name7:abc", b"d4:infodeeextra", b"d4:infodx:e"] {
            assert_eq!(scan(invalid, &mut out), Err(ScanError::Invalid));
        }
        assert_eq!(scan(b, &mut [0;2]), Err(ScanError::Fallback));
    }
    #[test]
    fn large_binary_ignored_without_decoding() {
        let mut b = b"d4:infod6:pieces524288:".to_vec();
        b.extend(vec![0xff; 524288]); b.extend(b"ee");
        let mut out = [0;514];
        assert_eq!(scan(&b, &mut out), Ok(2));
        assert_eq!(&b[out[0] as usize..out[1] as usize], &b[7..b.len()-1]);
        let truncated = &b[..b.len()-1];
        assert_eq!(scan(truncated, &mut out), Err(ScanError::Invalid));
    }
}
