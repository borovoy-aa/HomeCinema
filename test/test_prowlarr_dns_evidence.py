"""Deterministic local unit checks; actual Prowlarr tested only in CI."""
import struct
import unittest
from prowlarr_dotnet_dns_fixture import dns_response, validate_evidence, OK, MISSING, IP

class DNSFixtureTest(unittest.TestCase):
    def packet(self, host, kind):
        return struct.pack('!6H', 0x1234, 0x100, 1, 0, 0, 0) + b''.join(bytes([len(p)]) + p.encode() for p in host.split('.')) + b'\0' + struct.pack('!2H', kind, 1)
    def test_dns(self):
        positive = dns_response(self.packet(OK, 1))
        self.assertEqual(struct.unpack('!6H', positive[:12])[3], 1)
        self.assertTrue(positive.endswith(bytes([11,255,255,254])))
        negative = dns_response(self.packet(MISSING, 1))
        header = struct.unpack('!6H', negative[:12])
        self.assertEqual(header[1] & 15, 3)
        self.assertEqual(header[3], 0)
        aaaa = struct.unpack('!6H', dns_response(self.packet(OK, 28))[:12])
        self.assertEqual(aaaa[1] & 15, 0)
        self.assertEqual(aaaa[3], 0)
        self.assertIsNone(dns_response(b'garbage'))
    def test_evidence(self):
        a='11111111-1111-1111-1111-111111111111'
        b='22222222-2222-2222-2222-222222222222'
        events=[dict(kind='hook',pid=7),dict(kind='dns-start',pid=7,activity=a,host=OK),dict(kind='dns-stop',pid=7,activity=a),dict(kind='connection',pid=7,host=OK,address=IP),dict(kind='dns-start',pid=7,activity=b,host=MISSING),dict(kind='dns-failed',pid=7,activity=b),dict(kind='dns-stop',pid=7,activity=b),dict(kind='dns-answer',pid=7,host=OK,count=1,expected=1,failed=False,error=None),dict(kind='dns-answer',pid=7,host=MISSING,count=0,expected=0,failed=True,error='host_not_found')]
        def verify(rows): validate_evidence(rows, 7, OK, MISSING, True, True, 1)
        verify(events)
        for idx in (0,3,7,8):
            with self.assertRaises(AssertionError): verify(events[:idx]+events[idx+1:])
        with self.assertRaises(AssertionError): verify([dict(e, pid=8) for e in events])
        with self.assertRaises(AssertionError): verify([dict(e, expected=0) if e['kind']=='dns-answer' and e['host']==OK else e for e in events])
        with self.assertRaises(AssertionError): verify([dict(e, error='try_again') if e['kind']=='dns-answer' and e['host']==MISSING else e for e in events])
        for bad in [None, '127.0.0.1', 'invalid']:
            altered=[dict(e,address=bad) if e['kind']=='connection' else e for e in events]
            with self.assertRaises(AssertionError): verify(altered)
        with self.assertRaises(AssertionError): validate_evidence(events,7,OK,MISSING,False,True,1)
        with self.assertRaises(AssertionError): validate_evidence(events,7,OK,MISSING,True,False,1)
        with self.assertRaises(AssertionError): validate_evidence(events,7,OK,MISSING,True,True,0)
if __name__ == '__main__': unittest.main()
