import json, signal, subprocess, sys, time
from pathlib import Path
import av
import numpy as np

device, output = sys.argv[1:]
out = Path(output)
sim = ["xcrun","simctl"]
rows = []
docs = {s: Path(subprocess.check_output(sim+['get_app_container',device,'org.yamibo.latency.'+s,'data'],text=True).strip())/'Documents' for s in ('old','new')}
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

import os
combined = os.getenv("LATENCY_VIDEO") == "1"
for pair in (range(-1,24) if combined else range(9)):
    for side in (["old","new"] if pair%2==0 else ["new","old"]):
        bid = 'org.yamibo.latency.'+side
        movie = out/f'{pair}-{side}.mp4'
        ready,go = (docs[side]/('seeded.'+x) for x in ('ready','go'))
        trace=docs[side]/"stages.json"
        for flag in (ready,go,trace): flag.unlink(missing_ok=True)
        subprocess.run(sim+['launch',device,bid],check=True)
        limit=time.monotonic()+45
        while not ready.exists():
            if time.monotonic()>limit: raise TimeoutError('host startup')
            time.sleep(.1)
        log=out/f'{pair}-{side}.log'
        with log.open('w') as stream:
            rec = subprocess.Popen(sim+['io',device,'recordVideo','--codec=h264',str(movie)],stderr=stream,stdout=stream)
        try:
            limit=time.monotonic()+8
            while 'Recording started' not in log.read_text() and time.monotonic()<limit: time.sleep(.1)
            time.sleep(.25)
            go.touch()
            time.sleep(4.5)
        finally:
            rec.send_signal(signal.SIGINT)
            rec.wait(timeout=15)
        subprocess.run(sim+['terminate',device,bid],check=True)
        try:
            ms,prev=decode(movie)
        except ValueError as e:
            print(e)
            ms,prev=None,None
        row=dict(pair=pair,warmup=(pair<0 if combined else pair==0),side=side,ms=ms,previous_frame_ms=prev)
        if combined:
            row["events"] = json.loads(trace.read_text()) if trace.exists() else {}
            if ms is not None:
                row["events"]["visible"] = ms
                if "draw" in row["events"]:
                    row["events"]["draw..visible"] = ms-row["events"]["draw"]
        print(row)
        rows.append(row)
        (out/'latency.json').write_text(json.dumps(rows,indent=2))
assert all(x['ms'] is not None for x in rows), 'Missing marker in one or more observations'
if combined:
    from run_stages import paired
    assert all('draw' in x['events'] for x in rows), 'Missing native draw'
    (out/'paired-ms.json').write_text(json.dumps(paired(rows),indent=2))
