"""Build a tiny silent synthetic decoder/transport fixture, not a movie."""
import json
import subprocess
from pathlib import Path
import sys

def generate_fixture(folder):
    # Intentionally silent moving synthetic patterns, 6 s, 10 fps. Enough to prove
    # actual dimensions and progress, not representative of 4K movie bitrate.
    for height in (360,1080,2160):
        width=height*16//9
        subprocess.run([
            "ffmpeg","-hide_banner","-loglevel","error","-nostdin","-y",
            "-f","lavfi","-i",f"testsrc2=size={width}x{height}:rate=10",
            "-t","6","-an","-c:v","libx264","-pix_fmt","yuv420p","-preset","ultrafast",
            "-b:v",{360:"120k",1080:"500k",2160:"900k"}[height],
            "-maxrate",{360:"120k",1080:"500k",2160:"900k"}[height],
            "-bufsize",{360:"240k",1080:"1000k",2160:"1800k"}[height],"-threads","2","-g","10","-keyint_min","10","-sc_threshold","0",
            "-f","hls","-hls_time","1","-hls_playlist_type","vod",
            "-hls_segment_filename",str(folder/f"{height}_%d.ts"),str(folder/f"{height}.m3u8")
        ],check=True)
        info=json.loads(subprocess.check_output([
            "ffprobe","-v","error","-show_streams","-of","json",str(folder/f"{height}_0.ts")
        ]))
        streams=info["streams"]
        assert len(streams)==1 and streams[0]["codec_type"]=="video"
        assert (streams[0]["width"],streams[0]["height"])==(width,height)

if __name__=="__main__":
    folder=Path(sys.argv[1])
    folder.mkdir(parents=True,exist_ok=True)
    generate_fixture(folder)
    files=list(folder.iterdir())
    assert len(files)==21 and all(f.stat().st_size<=262144 for f in files)
    total=sum(f.stat().st_size for f in files)
    assert total<=2*1024*1024,total
    print(f"Silent diagnostic HLS fixture: {total} bytes in {len(files)} files")
