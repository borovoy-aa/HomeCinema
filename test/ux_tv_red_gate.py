import json
from pathlib import Path
cases=json.loads(Path('build/tv-hub-emulator/ux-red/results.json').read_text())
assert [[r[0], r[1]] for r in cases]==[
    ['unpaired','FAIL'],['forbidden','FAIL'],['temporary -> manual retry -> no offer','PASS']
],cases
assert all('Проверить предложение' in r[2] for r in cases[:2]),cases
print('Baseline RED: both actual branches incorrectly offer retry; working controls preserved.')
