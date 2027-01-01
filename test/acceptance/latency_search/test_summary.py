import importlib.util, unittest
from pathlib import Path
spec=importlib.util.spec_from_file_location('summary',Path(__file__).with_name('summary.py'))
m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
class SummaryTest(unittest.TestCase):
 def sample(self):
  return ({'operations':55,'physical_search_requests':110,'physicalBySequence':{str(i):2 for i in range(1,56)},'modelSourceHits':{str(i):{'authorized.example.org':1,'independent.example.org':1} for i in range(1,56)}},[f'SEARCH {i} {i*20} {i} 2 PASS' for i in range(1,56)])
 def test_excludes_warmups(self):
  a,rows=self.sample();self.assertEqual(m.read_block(a,rows),list(range(6,56)))
 def test_missing_or_duplicate_indexer_not_success(self):
  for mutation in [lambda d:d['modelSourceHits']['55'].update({'authorized.example.org':2,'independent.example.org':0}), lambda d:d.update(physical_search_requests=109)]:
   a,rows=self.sample();mutation(a)
   with self.assertRaises(ValueError):m.read_block(a,rows)
 def test_duplicate_log_rows_do_not_count(self):
  a,rows=self.sample();rows[-1]=rows[-2]
  with self.assertRaises(ValueError):m.read_block(a,rows)
 def test_percentiles_are_per_operation(self):
  s=m.distribution(list(range(1,101)));self.assertEqual((s['p50'],s['p95'],s['p99'],s['max'],s['n']),(50,95,99,100,100))
if __name__=='__main__':unittest.main()
