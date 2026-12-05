import json, signal, subprocess, sys, time
from pathlib import Path
import av
import numpy as np

device, output = sys.argv[1:]
out = Path(output)
sim = ["xcrun","simctl"]
rows = []
def decode(movie):
    prev = None
    with av.open(str(movie)) as video:
        for frame in video.decode(video=0):
            a = frame.reformat(width=140,height=320,format='rgb24').to_ndarray()
            r,g,b = a.transpose(2,0,1)
            magenta = (r>160)&(b>160)&(g<90)
            ys = np.where(magenta[:,5]&magenta[:,135])[0]
            if not len(ys): continue
            bits = r[ys[len(ys)//2],15:130:10]>125
            ms = sum(int(x)<<i for i,x in enumerate(bits))
            if ms>=4094: continue
            if ((r<75)&(g>130)&(g<215)&(b>185)).mean()>.045:
                return ms,prev
            prev = ms
    raise ValueError(f"No visible marker, last elapsed {prev}")

for pair in range(9):
    for side in (["old","new"] if pair%2==0 else ["new","old"]):
        bid = 'org.yamibo.latency.'+side
        movie = out/f'{pair}-{side}.mp4'
        rec = subprocess.Popen(sim+['io',device,'recordVideo','--codec=h264',str(movie)])
        try:
            time.sleep(.7)
            subprocess.run(sim+['launch',device,bid],check=True)
            time.sleep(5)
        finally:
            rec.send_signal(signal.SIGINT)
            rec.wait(timeout=15)
        subprocess.run(sim+['terminate',device,bid],check=True)
        ms,prev=decode(movie)
        row=dict(pair=pair,warmup=pair==0,side=side,ms=ms,previous_frame_ms=prev)
        print(row)
        rows.append(row)
        (out/'latency.json').write_text(json.dumps(rows,indent=2))
