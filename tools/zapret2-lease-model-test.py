"""Non-privileged contract simulation for future Android NFQUEUE lease.
No subprocess/network/firewall access; production activation must pass physical tests.
"""
from dataclasses import dataclass
import ipaddress
import re
import unittest

@dataclass(frozen=True)
class Rule:
    uid: int
    dest: str
    queue: int
    tag: str
    protocol: str = "tcp"
    port: int = 443
    bypass: bool = True

def plan(uid, dest, queue, tag):
    # Only a single authorized IPv4 /32 HTTPS control endpoint; no CIDR, wildcard or input rule.
    addr = ipaddress.IPv4Address(dest)
    # Fixture uses RFC 5737 documentation range; prod endpoint must be reviewed independently.
    if addr not in ipaddress.IPv4Network("192.0.2.0/24"):
        raise ValueError("not fixture target")
    if not 10000 <= uid <= 2**31-1 or not 1024 <= queue <= 65535:
        raise ValueError("invalid scoped lease")
    if not re.fullmatch(r"NODE01-[0-9a-f]{16}", tag):
        raise ValueError("invalid ownership tag")
    return Rule(uid,str(addr),queue,tag)

class MockKernel:
    def __init__(self):
        self.queues = {}
        self.rules = set()
        self.fail_install = False
        self.fail_remove = False
    def enqueue(self, rule):
        if rule.queue in self.queues:
            raise RuntimeError("queue conflict")
        self.queues[rule.queue] = rule.tag
    def install(self, rule):
        self.rules.add(rule)
        if self.fail_install:
            raise RuntimeError("partial installation")
    def remove(self, rule):
        if self.fail_remove:
            raise RuntimeError("rollback pending")
        self.rules.discard(rule)
    def stop(self, rule):
        if self.queues.get(rule.queue) == rule.tag:
            del self.queues[rule.queue]
    def route(self, uid, address, port, protocol):
        for r in self.rules:
            if (r.uid,r.dest,r.port,r.protocol)==(uid,address,port,protocol):
                return "queue" if r.queue in self.queues else ("direct" if r.bypass else "drop")
        return "direct"

class LeaseModel:
    def __init__(self,kernel,journal):
        self.k=kernel
        self.j=journal
    def start(self, rule, now, confirmed):
        if not confirmed or self.j:
            raise RuntimeError("explicit consent and empty journal required")
        if rule.queue in self.k.queues:
            raise RuntimeError("queue conflict")
        # Journal before mutation; retain exact ownership if any rollback fails.
        self.j.update(rule=rule,expires=now+60)
        try:
            self.k.enqueue(rule)
            self.k.install(rule)
        except RuntimeError:
            self.recover()
            raise
    def recover(self):
        if not self.j:
            return
        r=self.j["rule"]
        try:
            self.k.remove(r)
        finally:
            # No queue reading = fail-open direct. Never stop another owner's queue.
            self.k.stop(r)
        self.j.clear()
    def expire(self,now):
        if self.j and now>=self.j["expires"]:
            self.recover()

class Tests(unittest.TestCase):
    def setUp(self):
        self.rule=plan(12345,"192.0.2.5",23456,"NODE01-0123456789abcdef")
        self.k=MockKernel()
        self.j={}
        self.m=LeaseModel(self.k,self.j)
    def test_only_exact_scope_and_no_udp(self):
        self.m.start(self.rule,0,True)
        self.assertEqual(self.k.route(12345,"192.0.2.5",443,"tcp"),"queue")
        for a in [(1000,"192.0.2.5",443,"tcp"),(12346,"192.0.2.5",443,"tcp"),
                  (12345,"192.0.2.6",443,"tcp"),(12345,"192.0.2.5",80,"tcp"),(12345,"192.0.2.5",443,"udp")]:
            self.assertEqual(self.k.route(*a),"direct")
        self.m.expire(60)
        self.assertFalse(self.j)
        self.assertEqual(self.k.route(12345,"192.0.2.5",443,"tcp"),"direct")
    def test_partial_install_and_pending(self):
        self.k.fail_install=True
        with self.assertRaises(RuntimeError): self.m.start(self.rule,0,True)
        self.assertFalse(self.j);self.assertFalse(self.k.rules);self.assertFalse(self.k.queues)
        self.k.fail_remove=True
        with self.assertRaises(RuntimeError): self.m.start(self.rule,0,True)
        self.assertTrue(self.j)
        self.assertEqual(self.k.route(12345,"192.0.2.5",443,"tcp"),"direct")
        self.k.fail_remove=False
        # Simulate app death/restart with retained journal and exact ownership.
        LeaseModel(self.k,self.j).recover()
        self.assertFalse(self.j);self.assertFalse(self.k.rules)
    def test_queue_collision_and_consent(self):
        self.k.queues[self.rule.queue]="OTHER"
        with self.assertRaises(RuntimeError): self.m.start(self.rule,0,True)
        self.assertEqual(self.k.queues[self.rule.queue],"OTHER")
        self.assertFalse(self.j)
        with self.assertRaises(RuntimeError): self.m.start(self.rule,0,False)
    def test_stale_rule_queue_reuse_is_real_gate(self):
        self.m.start(self.rule,0,True)
        # Model sudden supervisor/listener death: kernel rule is still present.
        self.k.stop(self.rule)
        self.assertEqual(self.k.route(12345,"192.0.2.5",443,"tcp"),"direct")
        # NFQUEUE selects the queue number, not the NODE01 ownership token.
        # Reuse before cleanup is dangerous even if the old rule was fail-open.
        self.k.queues[self.rule.queue]="OTHER"
        self.assertEqual(self.k.route(12345,"192.0.2.5",443,"tcp"),"queue")
        # Recovery must remove stale owned rule but never the new listener.
        LeaseModel(self.k,self.j).recover()
        self.assertEqual(self.k.route(12345,"192.0.2.5",443,"tcp"),"direct")
        self.assertEqual(self.k.queues[self.rule.queue],"OTHER")
    def test_invalid_scope(self):
        for uid,dest,queue,tag in [(0,"192.0.2.5",23456,self.rule.tag),
          (12345,"0.0.0.0",23456,self.rule.tag),(12345,"192.0.2.0/24",23456,self.rule.tag),
          (12345,"192.0.2.5",0,self.rule.tag),(12345,"192.0.2.5",23456,"OTHER")]:
            with self.assertRaises(ValueError): plan(uid,dest,queue,tag)
    def test_no_other_rule_mutations(self):
        other=Rule(12346,"192.0.2.6",23457,"OTHER")
        self.k.rules.add(other);self.k.queues[23457]="OTHER"
        self.m.start(self.rule,0,True);self.m.recover()
        self.assertEqual(self.k.rules,{other});self.assertEqual(self.k.queues,{23457:"OTHER"})
if __name__ == "__main__":
    unittest.main()
