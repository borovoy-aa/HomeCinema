include!(concat!(env!("OUT_DIR"), "/import.rs"));

fn main() {
    subject::bench::main();
}
