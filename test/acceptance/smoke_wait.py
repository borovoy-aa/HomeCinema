"""Do not enter the hour-long TV phase until the real search smoke passes."""
from pathlib import Path
import time
base=Path('build/acceptance-soak')
while True:
    if (base/'search-smoke.failed').exists():raise RuntimeError('Real Prowlarr smoke failed')
    if (base/'search-smoke.ok').exists():break
    time.sleep(1)
