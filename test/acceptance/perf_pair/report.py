"""Read only pinned CodSpeed JMH walltime profile JSON, never raw benchmark timing."""
import json,sys,math,statistics
from pathlib import Path
ORDER=['walltime-1-A','walltime-2-B','walltime-3-B','walltime-4-A']
EXPECTED={
    'AdbWireBenchmark::push','AdbWireBenchmark::shell','GuestTarBenchmark::extract',
    'TorrentMagnetBenchmark::javaParser[single]','TorrentMagnetBenchmark::javaParser[season]',
    'TorrentMagnetBenchmark::jniParser[single]','TorrentMagnetBenchmark::jniParser[season]'}
def load(root):
    found={}
    for file in sorted((root/'profile').rglob('*.json')):
        try:data=json.loads(file.read_text())
        except (ValueError,UnicodeDecodeError):continue
        if not isinstance(data,dict) or data.get('instrument',{}).get('type')!='walltime':continue
        for row in data.get('benchmarks',[]):
            uri=row['uri'];short=uri.split('::')[-2].rsplit('.',1)[-1]+'::'+uri.split('::')[-1]
            if short not in EXPECTED or uri in found:raise AssertionError('Unexpected/duplicate benchmark URI '+uri)
            stats=row['stats'];n=int(stats['rounds'])
            median=float(stats['median_ns'])
            if n<1 or not math.isfinite(median) or median<=0:raise AssertionError('Invalid rounds/median '+uri)
            # Pinned JMH JSON exposes summary only (median, q1/q3, min/max,
            # rounds, stdev); it does NOT expose the individual round samples.
            if float(stats['min_ns'])<=0 or not all(math.isfinite(float(stats[k])) for k in ('q1_ns','q3_ns','mean_ns','min_ns','max_ns','stdev_ns')):
                raise AssertionError('Invalid statistics '+uri)
            found[uri]={'short':short,'stats':stats,'creator':data.get('creator'),'file':str(file.relative_to(root))}
    if set(x['short'] for x in found.values())!=EXPECTED or len(found)!=7:raise AssertionError('Missing CodSpeed JMH values in '+str(root))
    return found
def compare(base):
    all_runs=[load(base/tag) for tag in ORDER]
    names=set(all_runs[0])
    if not all(set(row)==names for row in all_runs):raise AssertionError('URI sets differ across ABBA')
    if not all((base/tag/'exit-code.txt').read_text().strip()=='0' for tag in ORDER):raise AssertionError('CodSpeed exit nonzero')
    rows=[]
    for uri in sorted(names):
        measurements=[row[uri] for row in all_runs]
        vals=[r['stats']['median_ns'] for r in measurements]
        a=statistics.median([vals[0],vals[3]]);b=statistics.median(vals[1:3])
        mins=[r['stats']['min_ns'] for r in measurements]
        ma=statistics.median([mins[0],mins[3]]);mb=statistics.median(mins[1:3])
        rows.append({'uri':uri,'samplesOfRunMediansNs':dict(zip(ORDER,vals)),'medianOfTwoRunMediansA_ns':a,'medianOfTwoRunMediansB_ns':b,
                     'delta_ns':b-a,'delta_percent':100*(b-a)/a,'headlineMinPerRunNs':dict(zip(ORDER,mins)),'medianOfTwoMinA_ns':ma,'medianOfTwoMinB_ns':mb,'minDelta_ns':mb-ma,'minDelta_percent':100*(mb-ma)/ma,'paired_delta_percent':[100*(vals[1]-vals[0])/vals[0],100*(vals[2]-vals[3])/vals[3]],
                     'roundsPerRun':[r['stats']['rounds'] for r in measurements],'source':measurements})
    return rows
def main():
    base=Path(sys.argv[1]);base.mkdir(parents=True,exist_ok=True)
    result={'scope':'one standard runner, CodSpeed CLI 5.8.3 --skip-upload; paired descriptive JMH summaries, not cloud-normalized results',
            'p95_p99':'unavailable: pinned JMH JSON stores only summary; two per-variant run medians are not operation samples',
            'rustProfiles':{},'walltime':[]}
    try:
        for mode in ('simulation','memory'):
            for tag in (mode+'-1-A',mode+'-2-B'):
                r=base/tag
                valid=(r/'exit-code.txt').exists() and (r/'exit-code.txt').read_text().strip()=='0' and (r/'profile-files.tsv').exists() and (r/'profile-files.tsv').stat().st_size>0
                result['rustProfiles'][tag]='raw present, use official CodSpeed run for semantic metrics' if valid else 'missing/failed'
        result['walltime']=compare(base)
        result['gate']='PASS' if all('raw present' in v for v in result['rustProfiles'].values()) else 'PARTIAL'
    except Exception as e:
        result['gate']='FAIL';result['reason']=str(e)
    finally:
        (base/'paired-summary.json').write_text(json.dumps(result,indent=2))
    print(json.dumps({k:v for k,v in result.items() if k!='walltime'},indent=2))
    if result['gate']!='PASS':raise SystemExit(1)
if __name__=='__main__':main()
