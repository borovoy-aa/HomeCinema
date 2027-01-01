import io
import unittest
from collections import Counter
from PIL import Image
from matrix_rules import blocks, distribution, markers, parse_gfx

class MatrixTest(unittest.TestCase):
    def test_balanced(self):
        for v in 'ABC':
            runs=[s for _,ver,b in blocks() if v==ver for s in b]
            self.assertEqual(len(runs),50); self.assertEqual(sum(c for c,_ in runs),30)
            self.assertEqual(sorted(Counter(h for _,h in runs).values()),[12,12,13,13])
    def test_small_tails_and_median(self):
        self.assertIsNone(distribution([1,1,400])['p95'])
        self.assertIsNone(distribution(range(50))['p99'])
        self.assertEqual(distribution(range(1,101))['p99'],99)
    def test_markers(self):
        im=Image.new("RGB",(320,180),"cyan")
        self.assertFalse(markers(im))
        im.paste("magenta",(160,0,320,180))
        self.assertTrue(markers(im))
        self.assertFalse(markers(Image.new("RGB",(320,180),"black")))
    def test_gfx_scope(self):
        hdr='Flags,IntendedVsync,FrameCompleted,DrawStart,SyncQueued,SwapBuffers,'
        raw='Window: dev.hck.tv/.TvPlayback\n---PROFILEDATA---\n'+hdr+'\n0,1,10000001,2000001,3000001,6000001,\n1,1,600,2,3,4,\n---PROFILEDATA---\n'
        x=parse_gfx(raw)
        self.assertEqual(len(x),1);self.assertEqual(x[0]['frameMs'],10)
        self.assertEqual(x[0]['vsyncToDrawMs'],2);self.assertEqual(x[0]['swapToCompleteMs'],4)
if __name__=='__main__':unittest.main()
