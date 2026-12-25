"""Generate host fixture directly from pinned and patched upstream functions."""
from pathlib import Path
import subprocess
import tempfile
import sys
source=Path(sys.argv[1]).read_text()
a=source.index("static void nfq_deinit(")
b=source.index("static void notify_ready(",a)
fixture=Path(__file__).with_name("zapret2-nfq-fixture.c").read_text()
with tempfile.TemporaryDirectory() as tmp:
    c=Path(tmp)/"fixture.c"
    c.write_text(fixture.replace("/* PATCHED_NFQ_FUNCTIONS */",source[a:b]))
    exe=Path(tmp)/"fixture"
    subprocess.run(["cc","-std=c11","-Wall","-Wextra","-Wno-unused-function","-Wno-unused-variable",str(c),"-o",str(exe)],check=True)
    subprocess.run([str(exe)],check=True,timeout=5)
