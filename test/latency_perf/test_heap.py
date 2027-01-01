import tempfile, unittest
from pathlib import Path
import msgpack,zstandard
from heap import raw_heap,windows
def event(t,kind,addr=10,size=0,**extra):return dict(pid=1,tid=1,timestamp=t,type=kind,addr=addr,size=size,**extra)
class Heap(unittest.TestCase):
 def setUp(self):
    self.d=tempfile.TemporaryDirectory();self.addCleanup(self.d.cleanup);self.path=Path(self.d.name)/'cpu.MemtrackArtifact.msgpack'
    self.ts=dict(uri_by_ts=[(40,'::foo'),(70,'::empty')],markers=[{'RoundStart':10},{'RoundEnd':30},{'RoundStart':50},{'RoundEnd':60}])
 def write(self,events,partial=b''):
    self.path.write_bytes(zstandard.ZstdCompressor().compress(b''.join(msgpack.packb(e) for e in events)+partial))
 def test_alloc_boundary_and_failed_realloc(self):
    self.write([event(1,'Malloc',1,1000),event(11,'Free',1),event(12,'Malloc',10,64),event(13,'Realloc',0,128,old_addr=10),event(14,'Realloc',20,128,old_addr=10),event(15,'Free',20),event(31,'Malloc',20,512)])
    r=raw_heap([self.path],self.ts);self.assertEqual(r['::foo'],{'local_peak_live_bytes_from_in_round_allocations':128,'gross_allocated_bytes':192,'allocations':2,'frees_of_preexisting_or_untracked_addresses':1});self.assertEqual(r['::empty']['allocations'],0)
 def test_corruption(self):
    self.write([event(11,'Malloc',10,10)],b'\x82')
    with self.assertRaisesRegex(ValueError,'truncated'):raw_heap([self.path],self.ts)
 def test_ambiguous_round(self):
    self.ts['uri_by_ts'][0]=(51,'::foo')
    with self.assertRaisesRegex(ValueError,'inconsistent'):windows(self.ts)
 def test_empty(self):
    self.write([])
    with self.assertRaisesRegex(ValueError,'no eBPF events'):raw_heap([self.path],self.ts)
if __name__=='__main__':unittest.main()
