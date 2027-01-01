"""A red-proof gate, never a green product acceptance. Fail on any surprise."""
import argparse
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument('stdout',type=Path);p.add_argument('stderr',type=Path);p.add_argument('rc',type=int)
a=p.parse_args()
rows=[line for line in a.stdout.read_text().splitlines() if line.startswith('OBS hub-metadata|')]
assert a.rc==1,('expected Java assertion exit=1',a.rc)
assert len(rows)==6 and len(set(rows))==6,rows
assert 'java.lang.AssertionError: gateway add/recovery contract' in a.stderr.read_text(),a.stderr.read_text()
proofs={('explicit-503-before-commit','NOT_FOUND_EMPTY'):'FAIL',
        ('explicit-503-before-commit','AUTH_DENIED'):'PASS',
        ('explicit-503-before-commit','SERVICE_DOWN'):'PASS',
        ('explicit-503-before-commit','ROUTE_NOT_FOUND'):'PASS',
        ('explicit-503-before-commit','TRANSPORT_LOST'):'PASS',
        ('lost-ack-after-commit','NOT_FOUND_EMPTY'):'PASS'}
seen=set()
for row in rows:
    parts=row.split('|');case=(parts[1],parts[2].removeprefix('proof='))
    assert case not in seen and case in proofs and parts[-1]==proofs[case],row
    seen.add(case)
    expected='first=metadata_error|read=files_ready|retry=files_ready|adds=1|gets=2|wire=[add, get, get]' if case[0]=='lost-ack-after-commit' else 'first=metadata_error|read=metadata_error|retry=metadata_error|adds=1|gets=2|wire=[add, get, get]'
    assert expected in row,row
assert seen==set(proofs)
print('EXPECTED RED only: known missing hash cannot recover; five controls pass. Not a product acceptance.')
