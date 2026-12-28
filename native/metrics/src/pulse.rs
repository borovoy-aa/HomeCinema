//! NODE Pulse: bounded, read-only interpretation of the existing numeric journal.
//! TV chronology uses receipt time, not untrusted device clock. No network I/O.
use std::collections::BTreeSet;
const MAX_INPUT:usize=132_000;
const MAX_OUTPUT:usize=24_576;
const WINDOW:i64=3_600_000;
const MAX_ROWS:usize=80;
#[derive(Debug,Clone,Copy,PartialEq,Eq)]
struct Event { at:i64,seq:i64,slot:i64,kind:i64,category:i64,level:i64,a:i64,b:i64,c:i64 }
fn valid_ms(v:i64)->bool{(0..=600_000).contains(&v)}
fn http_level(code:i64)->i64{if code==429{1}else if code>=400||code<200{2}else{0}}
fn classify(code:&str,slot:i64,a:i64,b:i64,c:i64)->Option<(i64,i64,i64)>{
    let phone=slot==0;
    let row=match code{
        "phone.doh_test" if phone&&(1..=2).contains(&a)&&(1..=6).contains(&b)&&
            ((b==2&&(0..=15).contains(&c))||(b==3&&(c==0||((100..=599).contains(&c)&&c!=200)))||(b!=2&&b!=3&&c==0))=>(26,1,if b==1{0}else if b==6{1}else{2}),
        "phone.p2p_test" if phone&&(0..=2).contains(&a)&&(1..=7).contains(&b)&&
            ((b==3&&(2500..=10000).contains(&c))||(b!=3&&c==0))=>(24,1,if b==3{0}else{1}),
        "phone.p2p_transfer" if phone&&(0..=1073741824).contains(&a)&&(2500..=10000).contains(&b)&&(0..=100000).contains(&c)=>(25,1,if a==0{1}else{0}),
        "phone.network" if phone&&(0..=31).contains(&a)=>(1,1,if a&1!=0&&a&2==0{1}else{0}),
        "phone.net_doctor" if phone&&a==0&&(1..=8).contains(&b)&&(0..=127).contains(&c)=>
            (23,1,if b==1{0}else{1}),
        "phone.net_doctor" if phone&&(1..=10).contains(&a)&&(1..=11).contains(&b)&&
            ((b==1&&((matches!(a,1|3)&&(1..=3).contains(&c))||(matches!(a,2|4|5|6|7|8|9|10)&&(200..=299).contains(&c))))||
             (b==7&&!matches!(a,1|3)&&(c==0||((100..=599).contains(&c)&&!(200..=299).contains(&c))))||
             (b==2&&((1..=6).contains(&c)||(matches!(a,5|6)&&c==7)))||
             (matches!(b,5|8)&&matches!(a,4|5|6|8|9|10)&&(0..=4).contains(&c)&&!(a==10&&c==1))||
             (b==11&&a==10&&c==0)||
             (b!=1&&b!=2&&b!=7&&b!=11&&c==0))=>
            (23,1,if b==1{0}else if matches!(b,2|9|10){1}else{2}),
        "tv.link" if !phone&&(0..=1).contains(&a)=>(2,1,if a==0{2}else{0}),
        "tv.lan_test" if !phone&&a==8*1024*1024&&b>0&&valid_ms(b)&&valid_ms(c)=>(3,1,0),
        "tv.request" if !phone&&(1..=11).contains(&a)&&valid_ms(b)&&(c==0||c==1||(100..=599).contains(&c))=>
            (4,if a==1{2}else if a==11{1}else{3},if a==1&&c==206{1}else{http_level(c)}),
        "phone.search_result" if phone&&((0..=9).contains(&a)&&(-1..=10_000).contains(&b)||(10..=13).contains(&a)&&b==-1)&&valid_ms(c)=>
            (5,2,if a==0&&b>0{0}else if a==0||a==2||a==3||a==6||a==10{1}else{2}),
        // Scoped diagnostics are distinct from a gateway search. In
        // particular a preflight result does not confirm a remote query.
        "phone.scoped_search" if phone&&(1..=19).contains(&a)&&(-1..=10_000).contains(&b)&&valid_ms(c)=>
            (27,2,if a==1&&b>0{0}else if matches!(a,1|2|3|4|8|9|10|11|12|13|14|17){1}else{2}),
        "phone.scoped_failure" if phone&&(0..=8).contains(&a)&&(0..=2).contains(&b)&&c==0=>
            (28,2,if matches!(a,0|3|6){1}else{2}),
        "phone.source_probe_result" if phone&&(1..=8).contains(&a)&&(0..=8).contains(&b)&&(0..=2).contains(&c)=>
            (29,2,if a==1{0}else if matches!(a,7|8){1}else{2}),
        "phone.search_groups" if phone&&(1..=4).contains(&a)&&(0..=a).contains(&b)&&(0..=a-b).contains(&c)=>
            (16,2,if a==b{0}else{1}),
        "phone.search_http" if phone&&(1..=4).contains(&a)&&(b==0||(100..=599).contains(&b))&&valid_ms(c)=>(17,2,http_level(b)),
        "phone.search_health" if phone&&(1..=128).contains(&a)&&(-1..=a).contains(&b)&&(1..=2).contains(&c)=>(18,2,if b==a{2}else if b!=0{1}else{0}),
        "tv.play_route" if !phone&&(1..=6).contains(&a)&&(0..=3).contains(&b)&&(0..=63).contains(&c)=>(19,4,0),
        "tv.media_error" if !phone&&(0..=4).contains(&a)&&(0..=5).contains(&b)&&c==0=>(20,4,2),
        "tv.media_http" if !phone&&((-1000..=-1).contains(&a)||(100..=599).contains(&a))&&(1..=3).contains(&b)&&(0..=7).contains(&c)=>(21,4,http_level(a)),
        "tv.media_console" if !phone&&(1..=4).contains(&a)&&b==0&&c==0=>(22,4,2),
        "phone.online_request" if phone&&(2..=10).contains(&a)&&valid_ms(b)&&(100..=599).contains(&c)=>(6,3,http_level(c)),
        "tv.buffer" if !phone&&(1..=3).contains(&a)&&valid_ms(b)&&(1..=3).contains(&c)=>
            (7,4,if c==2&&((a==1&&b>=5000)||(a==2&&b>=2000)||(a==3&&b>=3000)){1}else{0}),
        "tv.playquality" if !phone&&(1..=16384).contains(&a)&&(1..=16384).contains(&b)=>(8,4,0),
        "tv.quality_requested" if !phone&&(0..=16384).contains(&a)=>(9,4,0),
        "tv.player_phase" if !phone&&(1..=5).contains(&a)=>(10,4,0),
        "tv.media" if !phone&&a==11&&(0..=10).contains(&c)=>(11,4,2),
        "phone.health_guard" if phone&&(0..=63).contains(&a)&&(0..=63).contains(&b)&&(0..=63).contains(&c)=>
            (12,5,if b>0{2}else if a>0{1}else{0}),
        "phone.test_mark" if phone&&(1..=2).contains(&a)=>(13,6,0),
        "phone.diag_media"|"tv.diag_media" if (phone==code.starts_with("phone."))&&matches!(a,360|1080|2160)&&valid_ms(b)&&(100..=599).contains(&c)=>
            (14,6,http_level(c)),
        "journal.drop" if (1..=1_000_000).contains(&a)=>(15,6,1),
        _=>return None,
    };
    Some(row)
}
fn parse(input:&str,now:i64)->String{
    let mut section=0;
    let mut source_cut=false;
    let mut seen=BTreeSet::new();
    let mut events=Vec::new();
    for line in input.lines(){
        if line=="PHONE"||line=="PHONE_CUT"{section=1;source_cut|=line.ends_with("_CUT");continue;}
        if line=="TV"||line=="TV_CUT"{section=2;source_cut|=line.ends_with("_CUT");continue;}
        if line.len()>220{continue}
        let mut fields=line.split('\t');
        let (slot,at,tv_time) = match section{
            1=>{let Some(t)=fields.next().and_then(|f|f.parse::<i64>().ok())else{continue};(0,t,t)},
            2=>{
                let Some(s)=fields.next().and_then(|f|f.parse::<i64>().ok()).filter(|s|(1..=128).contains(s))else{continue};
                let Some(t)=fields.next().and_then(|f|f.parse::<i64>().ok())else{continue};
                let Some(v)=fields.next().and_then(|f|f.parse::<i64>().ok())else{continue};(s,t,v)
            },
            _=>continue,
        };
        if at<=0||at>now||at<now.saturating_sub(WINDOW)||tv_time<=0||tv_time>=4_000_000_000_000{continue}
        let Some(seq)=fields.next().and_then(|v|v.parse::<i64>().ok()).filter(|n|*n>0)else{continue};
        let Some(code)=fields.next()else{continue};
        let (Some(a),Some(b),Some(c))=(fields.next().and_then(|v|v.parse::<i64>().ok()),fields.next().and_then(|v|v.parse::<i64>().ok()),fields.next().and_then(|v|v.parse::<i64>().ok()))else{continue};
        if fields.next().is_some(){continue}
        let Some((kind,category,level))=classify(code,slot,a,b,c)else{continue};
        if !seen.insert((slot,seq)){continue}
        events.push(Event{at,seq,slot,kind,category,level,a,b,c});
    }
    events.sort_unstable_by_key(|e|(e.at,e.slot,e.seq));
    let count=events.len();
    let warnings=events.iter().filter(|e|e.level==1).count();
    let errors=events.iter().filter(|e|e.level==2).count();
    let first=events.first().map_or(0,|e|e.at);
    let mut output=format!("PULSE1\t{now}\t{first}\t{count}\t{warnings}\t{errors}\t{}\t{}\n",u8::from(source_cut),u8::from(count>MAX_ROWS));
    // Reserve up to 20 slots for older problems: a burst of normal requests
    // must not hide the latest evidence of a real fault in the Issues filter.
    let mut chosen=BTreeSet::new();
    for i in (0..count).rev().take(60){chosen.insert(i);}
    for i in (0..count.saturating_sub(60)).rev().filter(|i|events[*i].level>0).take(20){chosen.insert(i);}
    for i in (0..count).rev(){if chosen.len()>=MAX_ROWS{break}chosen.insert(i);}
    for index in chosen.into_iter().rev(){
        let e=events[index];
        // No raw log messages, URLs, package names, queries, or device identifiers.
        output.push_str(&format!("{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\n",e.at,e.slot,e.kind,e.category,e.level,e.a,e.b,e.c));
    }
    output
}
/// # Safety
/// input and out must be valid nonoverlapping buffers of the indicated size.
#[no_mangle]
pub unsafe extern "C" fn node01_pulse(input:*const u8,len:usize,now:i64,out:*mut u8,cap:usize)->i32{
    if input.is_null()||out.is_null()||len>MAX_INPUT||len==0||cap>MAX_OUTPUT||cap==0||!(1..4_000_000_000_000).contains(&now){return -1}
    let bytes=unsafe{std::slice::from_raw_parts(input,len)};
    let Ok(s)=std::str::from_utf8(bytes)else{return -1};
    let result=parse(s,now);if result.len()>cap{return -1}
    unsafe{std::ptr::copy_nonoverlapping(result.as_ptr(),out,result.len())};
    result.len() as i32
}
#[cfg(test)]
mod tests{
    use super::*;
    #[test] fn evidence_and_receipt_order(){
        let raw="PHONE\n10000\t1\tphone.search_result\t0\t0\t15\n10001\t2\tphone.online_request\t6\t4000\t504\n10002\t3\tphone.network\t0\t0\t0\nTV_CUT\n1\t10020\t8000\t4\ttv.buffer\t2\t3000\t2\n1\t10021\t8000\t4\ttv.buffer\t2\t3000\t2\n2\t10022\t8000\t1\ttv.playquality\t1920\t1080\t0\n2\t10023\t8000\t2\ttv.quality_requested\t2160\t0\t0\n1\t10030\t8000\t5\ttv.player_phase\t5\t0\t0\n1\t10031\t8000\t6\tphone.search_result\t0\t2\t15\ninvalid\n";
        let out=parse(raw,10100);
        assert!(out.starts_with("PULSE1\t10100\t10000\t7\t2\t1\t1\t0\n"),"{out}");
        assert!(out.contains("10020\t1\t7\t4\t1\t2\t3000\t2"));
        assert!(!out.contains("10021"));assert!(!out.contains("10031"));
        assert!(out.contains("10022\t2\t8\t4\t0\t1920\t1080"));
        assert!(out.contains("10023\t2\t9\t4\t0\t2160"));
        assert!(parse(raw,3_700_000).starts_with("PULSE1\t3700000\t0\t0"));
    }
    #[test] fn partial_search_is_warning_not_media_success(){
        let out=parse("TV\n1\t10001\t9000\t2\ttv.request\t1\t150\t206\n1\t10002\t9000\t3\ttv.media_http\t206\t1\t0\n",11000);
        assert!(out.starts_with("PULSE1\t11000\t10001\t2\t1\t0\t0\t0\n"),"{out}");
        assert!(out.contains("10001\t1\t4\t2\t1\t1\t150\t206"));
    }
    #[test] fn network_doctor_strict_checkpoint_and_control_rows(){
        assert_eq!(classify("phone.net_doctor",0,8,5,2),Some((23,1,2)));
        assert_eq!(classify("phone.net_doctor",0,7,1,204),Some((23,1,0)));
        assert_eq!(classify("phone.net_doctor",0,6,2,7),Some((23,1,1)));
        assert_eq!(classify("phone.net_doctor",0,4,8,4),Some((23,1,2)));
        assert_eq!(classify("phone.net_doctor",0,9,1,204),Some((23,1,0)));
        assert_eq!(classify("phone.net_doctor",0,10,5,2),Some((23,1,2)));
        assert_eq!(classify("phone.net_doctor",0,10,11,0),Some((23,1,2)));
        for (a,b,c) in [(2,5,2),(1,8,4),(7,2,7),(8,5,5),(3,7,403),(4,7,200),(11,1,200),(9,11,0),(10,5,1)]{
            assert_eq!(classify("phone.net_doctor",0,a,b,c),None);
        }
    }
    #[test] fn manual_p2p_and_doh_are_strict_numeric_rows(){
        assert_eq!(classify("phone.doh_test",0,1,1,0),Some((26,1,0)));
        assert_eq!(classify("phone.doh_test",0,2,2,3),Some((26,1,2)));
        assert_eq!(classify("phone.doh_test",0,3,1,0),None);
        assert_eq!(classify("phone.doh_test",0,1,1,15),None);
        assert_eq!(classify("phone.p2p_test",0,1,3,3000),Some((24,1,0)));
        assert_eq!(classify("phone.p2p_test",0,2,1,3000),None);
        assert_eq!(classify("phone.p2p_transfer",0,200,3000,3),Some((25,1,0)));
        assert_eq!(classify("phone.p2p_transfer",0,0,3000,3),Some((25,1,1)));
        assert_eq!(classify("phone.p2p_transfer",0,200,1,3),None);
    }
    #[test] fn search_failure_codes_are_not_lost_before_projection(){
        for code in 10..=13 {
            assert_eq!(classify("phone.search_result",0,code,-1,15),Some((5,2,if code==10{1}else{2})));
            assert_eq!(classify("phone.search_result",0,code,5,15),None);
        }
        assert_eq!(classify("phone.search_result",0,14,-1,15),None);
    }
    #[test] fn scoped_search_and_preflight_are_distinct_observations(){
        let raw="PHONE\n10001\t1\tphone.scoped_search\t3\t-1\t10\n10002\t2\tphone.scoped_failure\t1\t1\t0\n10003\t3\tphone.source_probe_result\t3\t1\t1\n10004\t4\tphone.source_probe_result\t1\t1\t2\n10005\t5\tphone.scoped_search\t1\t3\t40\n10006\t6\tphone.scoped_failure\t99\t1\t0\nTV\n1\t10007\t9000\t7\tphone.scoped_failure\t1\t1\t0\n";
        let o=parse(raw,11000);assert!(o.starts_with("PULSE1\t11000\t10001\t5\t1\t2\t0\t0\n"),"{o}");
        assert!(o.contains("10002\t0\t28\t2\t2\t1\t1\t0"));
        assert!(o.contains("10003\t0\t29\t2\t2\t3\t1\t1"));
        assert!(o.contains("10004\t0\t29\t2\t0\t1\t1\t2"));
        assert!(!o.contains("10006")&&!o.contains("10007"));
        assert_eq!(classify("phone.source_probe_result",0,3,9,1),None);
        assert_eq!(classify("phone.scoped_search",0,14,-1,1),Some((27,2,1)));
        assert_eq!(classify("phone.scoped_search",0,17,-1,1),Some((27,2,1)));
        assert_eq!(classify("phone.scoped_search",0,18,-1,1),Some((27,2,2)));
        assert_eq!(classify("phone.scoped_search",0,20,0,1),None);
    }
    #[test] fn bounded_latest(){
        let mut s="PHONE\n".to_owned();for i in 1..=150{s.push_str(&format!("{i}\t{i}\tphone.search_result\t0\t1\t25\n"));}
        let out=parse(&s,200);assert_eq!(out.lines().count(),81);assert!(out.starts_with("PULSE1\t200\t1\t150\t0\t0\t0\t1"));
        s.push_str("2\t999\tphone.search_result\t4\t-1\t5000\n");
        let retained=parse(&s,200);assert!(retained.contains("2\t0\t5\t2\t2\t4\t-1\t5000"));
    }
}
