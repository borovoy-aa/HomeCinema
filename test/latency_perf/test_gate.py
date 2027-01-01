import json, tempfile, unittest
from pathlib import Path
from gate import J,R,simulation,walltime,memory

class Gate(unittest.TestCase):
 def setUp(self):
    self.d=tempfile.TemporaryDirectory(); self.addCleanup(self.d.cleanup); self.p=Path(self.d.name)
 def test_duplicate_and_truncated_sim(self):
    lines=['desc: Trigger: Client Request: bench/rust/metrics.rs::%s\nevents: Ir Dr\ntotals: 10 3\n'%k for k in sorted(R)]
    f=self.p/'12.out';f.write_text(''.join(lines)); self.assertEqual(len(simulation(self.p)),5)
    for bad in [lines[:-1],lines+lines[:1],[s.replace('10 3','10') for s in lines]]:
        f.write_text(''.join(bad))
        with self.assertRaises(ValueError):simulation(self.p)
 def test_walltime_complete(self):
    rows=[{'uri':'bench::'+n,'stats':dict(zip(['min_ns','q1_ns','median_ns','q3_ns','max_ns','rounds'],[1,2,3,4,5,5]))} for n in sorted(J)]
    def put(xs): (self.p/'v.json').write_text(json.dumps({'instrument':{'type':'walltime'},'benchmarks':xs}))
    put(rows); self.assertEqual(len(walltime(self.p)),7)
    for bad in (rows[:-1],rows+rows[:1]):
        put(bad)
        with self.assertRaises(ValueError):walltime(self.p)
    rows[0]['stats']['rounds']=1; put(rows)
    with self.assertRaises(ValueError):walltime(self.p)
 def test_no_data_is_not_zero_allocations(self):
    with self.assertRaises(ValueError):memory(self.p)
if __name__=='__main__':unittest.main()
