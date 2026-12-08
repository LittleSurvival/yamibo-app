import json
import math
import os
import random
import subprocess
import sys
import time
from pathlib import Path
from statistics import median


def paired(rows):
    trials = {}
    for row in rows:
        if not row['warmup']:
            events = dict(row['events'])
            for a,b in [('pageIO','localPageReady'), ('stateBegin','stateReady'), ('stateReady','postsReady'),
                        ('localPageReady','imageCompose'), ('imageCompose','imageIO'), ('imageIO','imageSourceReady'),
                        ('imageSourceReady','painterReady'), ('painterReady','draw'), ('bodyBegin','bodyReady')]:
                if a in events and b in events:
                    events[f'{a}..{b}'] = events[b]-events[a]
            trials.setdefault(row['pair'], {})[row['side']] = events
    keys = set.intersection(*(set(v) for pair in trials.values() for v in pair.values()))
    results = {}
    for key in sorted(keys):
        old = [pair['old'][key] for pair in trials.values()]
        new = [pair['new'][key] for pair in trials.values()]
        delta = [y-x for x, y in zip(old, new)]
        # Resample adjacent AB/BA blocks to preserve order balance.
        blocks = list(zip(delta[::2], delta[1::2]))
        rng = random.Random(140)
        dist = sorted(median(x for block in rng.choices(blocks,k=len(blocks)) for x in block) for _ in range(10000))
        results[key] = dict(old_median=median(old), new_median=median(new), paired_median=median(delta),
                            block_bootstrap95=[dist[250],dist[9749]], slower=sum(x>0 for x in delta),
                            old_first=median(delta[::2]), new_first=median(delta[1::2]), paired_deltas=delta)
    return results


def run(device, output):
    out = Path(output)
    sim = ['xcrun','simctl']
    rows = []
    ids = {s:'org.yamibo.latency.'+s for s in ('old','new')}
    docs = {s: Path(subprocess.check_output(sim+['get_app_container',device,bid,'data'],text=True).strip())/'Documents' for s,bid in ids.items()}
    tail = os.environ.get("LATENCY_TAIL") == "1"
    for pair in range(-1, 30 if tail else 24):
        early = pair >= 24
        for side in (['old','new'] if pair%2==0 else ['new','old']):
            bid = ids[side]
            ready,go,trace = (docs[side]/x for x in ('seeded.ready','seeded.go','stages.json'))
            for flag in (ready,go,trace):
                flag.unlink(missing_ok=True)
            early_flag = docs[side] / 'seeded.early'
            if early:
                early_flag.touch()
            elif tail:
                early_flag.unlink(missing_ok=True)
            launch_ms = time.time() * 1000
            subprocess.run(sim+['launch',device,bid],check=True)
            try:
                for path in ((trace,) if early else (ready,trace)):
                    limit=time.monotonic()+45
                    while not path.exists():
                        if time.monotonic()>limit:
                            subprocess.run(sim+['io',device,'screenshot',str(out/'timeout.png')])
                            raise TimeoutError(path.name)
                        time.sleep(.1)
                    if path == ready:
                        time.sleep(.25)
                        go.touch()
                events=json.loads(trace.read_text())
                assert events['draw']>0 and all(math.isfinite(v) for v in events.values()),events
                row=dict(pair=pair,warmup=pair<0,side=side,events=events)
                if tail:
                    events['launchToComposeFrame'] = events.pop('frameWallMs') - launch_ms
                    for name in ('deviceKeyBeginClock', 'deviceKeyEndClock'):
                        events[name + 'FromNavigation'] = events[name] - events['navigation']
                    events['keyReadDuration'] = events['deviceKeyEndClock'] - events['deviceKeyBeginClock']
                    row['cohort'] = 'early' if early else 'settled'
                print(row)
                rows.append(row)
                (out/'stages.json').write_text(json.dumps(rows,indent=2))
            finally:
                subprocess.run(sim+['terminate',device,bid],check=True)
    summary=json.dumps(paired([r for r in rows if r['pair'] < 24]),indent=2)
    if tail:
        results = {}
        for cohort in ('settled', 'early'):
            data = [r for r in rows if r['cohort'] == cohort and not r['warmup']]
            metrics = {}
            for side in ids:
                samples = [r['events'] for r in data if r['side'] == side]
                for metric in ('tagKeyAccessMs','keyReadDuration','deviceKeyEndClockFromNavigation',
                               'launchToComposeFrame','localPageReady','draw'):
                    values = sorted(s[metric] for s in samples)
                    n = len(values)
                    metrics.setdefault(metric, {})[side] = dict(
                        n=n, median=median(values), p90=values[math.ceil(n*.9)-1],
                        p95=values[math.ceil(n*.95)-1], maximum=max(values),
                        positive=sum(v>0 for v in values), over10=sum(v>10 for v in values),
                        over100=sum(v>100 for v in values))
            results[cohort] = metrics
        (out/'tail-ms.json').write_text(json.dumps(results,indent=2))
        (out/'early-paired-ms.json').write_text(json.dumps(paired([r for r in rows if r['pair']>=24]),indent=2))
    print(summary)
    (out/'paired-ms.json').write_text(summary)


if __name__ == '__main__':
    run(*sys.argv[1:])
