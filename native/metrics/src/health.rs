//! Pure resource policy shared by the phone and NODE Panel.
//! Inputs are normalized by Android (unknown = -1); no IO, allocation, threads,
//! Android APIs or mutable globals in the Rust decision engine.
const TEMP: u32 = 1;
const THERMAL: u32 = 2;
const RAM: u32 = 4;
const DISK: u32 = 8;
const BATTERY: u32 = 16;
const CPU: u32 = 32;
const MASK: u32 = 63;

fn evaluate(previous: u32, values: [i32; 8]) -> u32 {
    let [temp, thermal, ram, low, disk, battery, charging, cpu] = values;
    let mut warnings = 0;
    let mut critical = 0;
    let mut known = 0;
    let mut set = |flag, is_known, warn, severe| {
        if is_known {
            known |= flag;
            if severe { critical |= flag; }
            else if warn { warnings |= flag; }
        }
    };
    let held = |flag| previous & flag != 0;
    set(TEMP, (0..=1000).contains(&temp), temp >= 400,
        temp >= if held(TEMP) {430} else {450});
    set(THERMAL, (0..=6).contains(&thermal), thermal >= 3,
        thermal >= if held(THERMAL) {3} else {4});
    set(RAM, ram >= 0 || matches!(low, 0 | 1), low == 1 || (0..=512).contains(&ram),
        low == 1 || (ram >= 0 && ram <= if held(RAM) {384} else {256}));
    set(DISK, disk >= 0, (0..=1024).contains(&disk),
        disk >= 0 && disk <= if held(DISK) {384} else {256});
    set(BATTERY, (0..=100).contains(&battery) && matches!(charging, 0 | 1),
        charging == 0 && battery <= 20,
        charging == 0 && battery <= if held(BATTERY) {15} else {10});
    set(CPU, (0..=1000).contains(&cpu), cpu >= 850, false);
    warnings | (critical << 8) | (known << 16)
}

#[no_mangle]
pub extern "C" fn node01_health(previous: u32, temp: i32, thermal: i32, ram: i32,
    low: i32, disk: i32, battery: i32, charging: i32, cpu: i32) -> u32 {
    evaluate(previous & MASK, [temp, thermal, ram, low, disk, battery, charging, cpu])
}

#[cfg(test)]
mod tests {
    use super::*;
    fn masks(v: [i32;8], previous: u32) -> (u32,u32,u32) {
        let p = evaluate(previous,v);
        (p & MASK, (p >> 8) & MASK, (p >> 16) & MASK)
    }
    #[test]
    fn healthy_unknown_and_thresholds() {
        assert_eq!(masks([-1;8],0),(0,0,0));
        assert_eq!(masks([300,0,800,0,2048,90,0,50],0),(0,0,MASK));
        assert_eq!(masks([400,3,512,0,1024,20,0,850],0),(MASK,0,MASK));
        assert_eq!(masks([450,4,256,0,256,10,0,950],0),(CPU,MASK^CPU,MASK));
        assert_eq!(masks([440,3,384,0,384,15,0,0],MASK),(0,MASK^CPU,MASK));
        assert_eq!(masks([429,2,385,0,385,16,0,0],MASK),(TEMP|RAM|DISK|BATTERY,0,MASK));
        assert_eq!(masks([300,0,800,1,2048,0,1,0],0),(0,RAM,MASK));
        assert_eq!(masks([i32::MAX,9,-1,-1,-1,101,0,i32::MAX],MASK),(0,0,0));
    }
}
