#!/usr/bin/env python3
"""Text-only TV empty-state regression; no UI rendering claim."""
from pathlib import Path
s=Path("tv/src/main/java/dev/hck/tv/TvFiles.java").read_text()
first=next(x for x in s.splitlines() if 'Для новой копии недостаточно места' in x)
second=next(x for x in s.splitlines() if 'Нет предложения.' in x)
for line in (first,second):
    assert 'Личные медиа' in line and 'NODE Drop' in line and 'Сохранить на ТВ' in line, 'Both phone copy paths must be named in TV guidance'
assert 'Сохранён на телевизоре' in s
print('PR03_TV_HINTS_PASS')
