"""Frozen v002 postprocessor. No benchmark launch; extract JFR after timing only."""
from pathlib import Path
from statistics import median, mean, stdev
from collections import Counter
import csv, json, re, math, subprocess, os, hashlib, xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parent
METHODS=('scalarFloat','vectorMath')
P='com.panamamatrix.vector.'
COEFF='Lcom/panamamatrix/vector/VectorOperations$GbmCoefficients;'
KERNELS={'scalarFloat':(P+'MathBench','scalar','([F'+COEFF+')D'),
         'vectorMath':(P+'VectorOperations','sumCallPayoffs','([FI'+COEFF+')D')}
EXPECTED='419a30ed159af400'
TAILS=[7,8,9,15,16,17,4095,4096,4097]
MARKER=re.compile(r'^PHASE (START|END) ([WM]) (\d+) (\d+) (\d+) thread=(\d+)$')
SETTINGS={('jdk.ExecutionSample','enabled'):'true',('jdk.ExecutionSample','period'):'10 ms',
          ('jdk.Compilation','enabled'):'true',('jdk.Compilation','threshold'):'0 ms',
          ('jdk.Deoptimization','enabled'):'true',('jdk.DataLoss','enabled'):'true'}

def text(path):return path.read_text(encoding='utf-8-sig',errors='replace') if path.exists() else ''
def load(path):return json.loads(text(path)) if path.exists() else None
def sha(path):return hashlib.sha256(path.read_bytes()).hexdigest()
def cv(values):return 100*stdev(values)/mean(values) if len(values)>1 else None
def save(name,s):(ROOT/name).write_text(s,encoding='utf8')
def table(headers,rows):
    def fmt(x):return '—' if x is None else f'{x:.3f}' if isinstance(x,float) else str(x).replace('|',' / ')
    return '| '+' | '.join(headers)+' |\n|'+'---|'*len(headers)+'\n'+'\n'.join('| '+' | '.join(fmt(x) for x in r)+' |' for r in rows)+'\n'
def csvout(name,rows,fields=None):
    if fields is None:fields=list(dict.fromkeys(k for row in rows for k in row))
    with (ROOT/name).open('w',newline='',encoding='utf8') as f:
        w=csv.DictWriter(f,fieldnames=fields);w.writeheader();w.writerows(rows)

def name_of(method):
    if not method:return None
    return method.get('class','').replace('/','.'),method.get('name'),method.get('descriptor')
def hot_name(method):return '::'.join(KERNELS[method][:2])

def text_events(lines):
    events=[]
    for lineno,line in enumerate(lines,1):
        if '[jit,compilation]' not in line:continue
        head,body=line.split('[jit,compilation]',1)
        parts=body.split(); i=next((i for i,x in enumerate(parts) if '::' in x),None)
        if not parts or not parts[0].isdigit() or i is None or parts[i-1] not in ('0','1','2','3','4'):continue
        match=re.search(r'\[([\d.]+)s\]',head)
        if not match:continue
        detail=' '.join(parts[i+1:])
        events.append(dict(id=int(parts[0]),ms=round(float(match[1])*1000),level=int(parts[i-1]),
                           method=parts[i],osr='%' in parts[1:i-1],
                           invalid='made not entrant' in detail or 'made zombie' in detail,line=lineno,detail=detail))
    return events

def live_text(events,method,boundary,level=4):
    active={}
    for e in events:
        if e['ms']>=boundary or e['method']!=method:continue
        if e['invalid']:active.pop(e['id'],None)
        elif not e['osr'] and e['level']==level:active[e['id']]=e
    return active

def parse_xml(path):
    records=[]; root_done=False
    if not path.exists():return records,False
    try:
        for _,elem in ET.iterparse(path,events=('end',)):
            a=elem.attrib
            if elem.tag in ('nmethod','make_not_entrant','uncommon_trap','deoptimized') and a.get('compile_id','').isdigit() and 'stamp' in a:
                records.append(dict(tag=elem.tag,id=int(a['compile_id']),ms=round(float(a['stamp'])*1000),
                                    compiler=a.get('compiler'),level=a.get('level'),kind=a.get('compile_kind'),
                                    method=a.get('method'),reason=a.get('reason'),address=a.get('entry')))
            if elem.tag=='hotspot_log_done':root_done=True
            elem.clear()
        return records,root_done
    except (ET.ParseError,OSError,ValueError):return records,False

def xml_method(record):
    fields=(record.get('method') or '').split(' ',2)
    return (fields[0].replace('/','.'),fields[1],fields[2]) if len(fields)==3 else None

def phase_data(stderr):
    rows=[]
    for line in stderr.splitlines():
        m=MARKER.fullmatch(line)
        if m:
            edge,phase,i,uptime,epoch,thread=m.groups();rows.append((edge,phase,int(i),int(uptime),int(epoch),int(thread)))
    expected=[(edge,phase,i) for phase,n in [('W',40),('M',10)] for i in range(1,n+1) for edge in ('START','END')]
    ok=([x[:3] for x in rows]==expected and len({x[5] for x in rows})==1 and
        all(a[3]<=b[3] and a[4]<=b[4] for a,b in zip(rows,rows[1:])))
    windows=[]
    for i in range(1,11):
        a=next((r for r in rows if r[:3]==('START','M',i)),None);b=next((r for r in rows if r[:3]==('END','M',i)),None)
        if a and b:windows.append((i,a[3],b[3],a[4],b[4],a[5]))
    return rows,windows,ok

def jfr_records(path):
    if not path.exists():return [],False
    try:
        events=[json.loads(line) for line in path.read_text(encoding='utf8').splitlines()]
        return events,bool(events and events[-1]['type']=='extract-complete')
    except (ValueError,OSError):return [],False

def settings_ok(events):
    ids={x['id']:x['name'] for x in events if x['type']=='metadata'}
    settings={}
    for event in events:
        if event['type']=='jdk.ActiveSetting':settings.setdefault((ids.get(event['id']),event['name']),set()).add(event['value'])
    return all(settings.get(k)=={v} for k,v in SETTINGS.items()), {f'{k[0]}#{k[1]}':sorted(settings.get(k,set())) for k in SETTINGS}

def kernel_proof(method,events,xml,xml_complete,jfr,windows):
    if len(windows)!=10:return dict(eligible=False,reasons=['missing complete measured windows'],id=None,active_text=[],active_xml=[],jfr_matches=[],transitions=[])
    start,end=windows[0],windows[-1];m1,m10=start[1],end[2];epoch1,epoch10=start[3],end[4]
    hot=hot_name(method); at_start=live_text(events,hot,m1); at_end=live_text(events,hot,m10+1)
    chosen=next(iter(at_start)) if len(at_start)==1 else None
    active_text=[x for x in events if x['method']==hot]
    transitions=[x for x in active_text if m1<=x['ms']<=m10]
    active_xml=[x for x in xml if xml_method(x)==KERNELS[method] or x['id']==chosen]
    normal=[x for x in active_xml if x['tag']=='nmethod' and xml_method(x)==KERNELS[method] and
            x['level']=='4' and x['compiler']=='c2' and x['kind']!='osr' and x['ms']<m1]
    xml_live={}
    for e in sorted(active_xml,key=lambda x:x['ms']):
        if e['ms']>=m1:continue
        if e['tag']=='make_not_entrant':xml_live.pop(e['id'],None)
        elif e in normal:xml_live[e['id']]=e
    xml_transitions=[x for x in active_xml if m1<=x['ms']<=m10 and x['tag'] in ('nmethod','make_not_entrant','uncommon_trap','deoptimized')]
    jf_comp=[x for x in jfr if x['type']=='jdk.Compilation' and (x['id']==chosen or name_of(x.get('method'))==KERNELS[method])]
    matching=[x for x in jf_comp if x['id']==chosen]
    jf_transition=[x for x in jfr if x['type'] in ('jdk.Compilation','jdk.Deoptimization') and
                   (x['id']==chosen or name_of(x.get('method'))==KERNELS[method]) and epoch1<=x['epoch_ms']<=epoch10]
    reasons=[]
    if chosen is None or set(at_end)!={chosen}:reasons.append('no unique stable normal C2 text entry')
    if not xml_complete or chosen is None or set(xml_live)!={chosen}:reasons.append('XML normal installed C2 identity/lifetime not established')
    if transitions or xml_transitions or jf_transition:reasons.append('measured active kernel compilation/deoptimization transition')
    if matching and (len(matching)!=1 or any(name_of(x['method'])!=KERNELS[method] or x['level']!=4 or x['compiler']!='c2' or not x['succeeded'] or x['osr'] or x['end_ms']>=epoch1 for x in matching)):
        reasons.append('JFR compilation contradicts active normal C2')
    return dict(eligible=not reasons,reasons=reasons,id=chosen,active_text=active_text,active_xml=active_xml,jfr_matches=matching,
                transitions=transitions+xml_transitions+jf_transition,normal_xml=normal)

def frame_name(frame):return name_of((frame or {}).get('method'))
def classify_sample(method,event,window,proof):
    frames=event.get('frames'); truncated=event.get('truncated'); hot=KERNELS[method];other=KERNELS[next(m for m in METHODS if m!=method)]
    generated=P+'jmh_generated.CorrectedMath_'+method+'_jmhTest'
    stub=(generated,method+'_avgt_jmhStub');entry=(generated,method+'_AverageTime')
    if not frames:return 'd','missing stack',False,False,[]
    names=[frame_name(f) for f in frames]; stub_present=any(n and n[:2]==stub for n in names)
    active=[f['type'] for f,n in zip(frames,names) if n==hot]
    opposite=any(n==other for n in names); interpreted='Interpreted' in active
    if stub_present:
        if opposite or interpreted:return 'b','opposite/ interpreted active kernel',interpreted,opposite,active
        if proof and 'JIT compiled' in active:return 'a','timed compiled kernel with live C2 proof',False,False,active
        # An inline-only frame is not credited without separately verified live C2
        # caller/inlining path. No caller tier is inferred from frame labels.
        return 'b','timed context without confirmed compiled hot frame',False,False,active
    known_outside=any(n and (n[:2]==entry or (n[0]==P+'CorrectedMath' and n[1] in ('setup','finish','validate','start','end'))) for n in names)
    if known_outside and not truncated:return 'c','complete outside-stub phase stack',False,False,active
    return 'd','stub absent with unconfirmed timed scope',False,False,active

def sample_screen(method,jfr,complete,windows,proof):
    counts=Counter();per=Counter();samples=[];interpreted=opposite=False;native=0;missing_thread=0
    settings,settings_values=settings_ok(jfr)
    loss=[x for x in jfr if x['type']=='jdk.DataLoss' and x.get('amount',0)>0]
    for event in jfr:
        if event['type'] not in ('jdk.ExecutionSample','jdk.NativeMethodSample'):continue
        window=next((w for w in windows if w[3]<=event['epoch_ms']<=w[4] and (event['thread']==w[5] or event['thread'] is None)),None)
        if not window:continue
        if event['type']=='jdk.NativeMethodSample':native+=1;continue
        if event['thread'] is None:
            missing_thread+=1;counts['d']+=1
            samples.append(dict(iteration=window[0],epoch_ms=event['epoch_ms'],thread=None,category='d',reason='worker identity unavailable'))
            continue
        category,reason,inter,opp,active=classify_sample(method,event,window,proof)
        interpreted|=inter;opposite|=opp;counts[category]+=1
        if category in ('a','b'):per[window[0]]+=1
        frames=event.get('frames') or [];wrapper_types=[f['type'] for f in frames if frame_name(f) and frame_name(f)[:2]==(P+'CorrectedMath',method)]
        stub_types=[f['type'] for f in frames if frame_name(f) and frame_name(f)[1]==method+'_avgt_jmhStub']
        samples.append(dict(iteration=window[0],epoch_ms=event['epoch_ms'],thread=event['thread'],category=category,reason=reason,active_frame_types='|'.join(active),wrapper_types='|'.join(wrapper_types),stub_types='|'.join(stub_types),truncated=event.get('truncated'),top=str(frame_name(frames[0])) if frames else '',stack=' | '.join(str(frame_name(f))+':'+f['type'] for f in frames)))
    timed=counts['a']+counts['b'];denom=timed+counts['d'];share=counts['a']/denom if denom else 0
    reasons=[]
    if not complete:reasons.append('JFR extraction incomplete/missing')
    if not settings:reasons.append('effective JFR event settings not verified')
    if loss:reasons.append('JFR data loss')
    if missing_thread:reasons.append('missing Java thread ID in measured window')
    if timed<300 or any(per[i]<10 for i in range(1,11)):reasons.append('timed-context JFR coverage')
    if share<.99:reasons.append('confirmed active kernel share <99%')
    if interpreted or opposite:reasons.append('interpreted active or opposite kernel in timed context')
    return dict(eligible=not reasons,reasons=reasons,counts=dict(counts),per_iteration={i:per[i] for i in range(1,11)},timed=timed,share=share,
                interpreted=interpreted,opposite=opposite,native=native,settings=settings_values,loss=loss,samples=samples)

def scores(stdout):
    # External Windows PDH warnings may interrupt JMH's printed iteration line.
    # Remove only the known timestamped OS warning lines from a parsing view.
    clean=re.sub(r'\[[\d.]+s\]\[warning\]\[os\s*\][^\r\n]*(?:\r?\n|$)','',stdout)
    warm=[(int(i),float(v)) for i,v in re.findall(r'# Warmup Iteration\s+(\d+):\s*([\d.]+) ms/op',clean)]
    measured=[(int(i),float(v)) for i,v in re.findall(r'^Iteration\s+(\d+):\s*([\d.]+) ms/op',clean,re.M)]
    return warm,measured

def process(block,method):
    d=ROOT/f'block-{block}-{method}';s=load(d/'status.json') or {};std=text(d/'stdout.log');err=text(d/'stderr.log')
    warm,console=scores(std);result=load(d/'result.json');v=[];jsonok=False
    flags=load(ROOT/'validation/JVM-FLAGS.json'); expected_flags=[x for x in flags if x not in ('--add-modules','jdk.incubator.vector')]+['--add-modules=jdk.incubator.vector']
    if result:
        try:
            r=result[0];v=r['primaryMetric']['rawData'][0]
            jsonok=(r['benchmark']==P+'CorrectedMath.'+method and r['jmhVersion']=='1.37' and r['threads']==1 and r['forks']==0 and r['warmupIterations']==40 and r['warmupTime']=='500 ms' and r['measurementIterations']==10 and r['measurementTime']=='500 ms' and r['primaryMetric']['scoreUnit']=='ms/op' and len(v)==10 and set(r['jvmArgs'])==set(expected_flags) and r['vmVersion']=='25.0.5.1+2-LTS')
        except (KeyError,IndexError,TypeError):pass
    raw=[dict(block=block,method=method,phase='warmup',iteration=i,ms_op=t,source='console rounded',status=s.get('status')) for i,t in warm]
    raw.extend(dict(block=block,method=method,phase='measurement',iteration=i,ms_op=t,source='JSON' if v else 'console partial',status=s.get('status')) for i,t in (list(enumerate(v,1)) if v else console))
    phases,windows,phaseok=phase_data(err);m1=windows[0][1] if windows else None;m10=windows[-1][2] if windows else None
    tails=re.findall(r'^TAIL (\d+) ([\da-f]+) ([\da-f]+)',err,re.M);eq=re.findall(r'^EQUIV (PRE|POST) ([\da-f]+) ([\da-f]+)',err,re.M)
    numerical=([int(x[0]) for x in tails]==TAILS and all(a==b for _,a,b in tails) and eq==[('PRE',EXPECTED,EXPECTED),('POST',EXPECTED,EXPECTED)])
    w=[t for _,t in warm];warmok=len(w)==40 and [i for i,_ in warm]==list(range(1,41));wc=cv(w[-5:]) if warmok else None;drift=100*abs(median(w[-10:-5])-median(w[-5:]))/median(w[-5:]) if warmok else None
    events=text_events(text(d/'jit.log').splitlines());xml,xml_complete=parse_xml(d/'compilation.xml');jfr,complete=jfr_records(d/'jfr-evidence.jsonl')
    proof=kernel_proof(method,events,xml,xml_complete,jfr,windows);screen=sample_screen(method,jfr,complete,windows,proof['eligible'])
    affinity=list(csv.DictReader((d/'phase-affinity.csv').open())) if (d/'phase-affinity.csv').exists() else []
    verified={x['marker']:x['affinity'] for x in affinity if MARKER.fullmatch(x['marker'])}
    host=list(csv.DictReader((d/'host.csv').open())) if (d/'host.csv').exists() else []
    procok=(s.get('status')=='completed' and s.get('exit')==0 and s.get('affinity')==[4] and s.get('priority')==32 and len(verified)==100 and set(verified.values())=={'[4]'} and host and all(x['affinity']=='[4]' for x in host))
    checks=[(procok,'process outcome/affinity'),(jsonok,'JMH JSON/flags'),(phaseok,'phase markers'),(numerical,'mathematical bits/tails'),(wc is not None and wc<=20,'warmup CV'),(drift is not None and drift<=10,'warmup drift')]
    reasons=[message for okay,message in checks if not okay]+proof['reasons']+screen['reasons']
    values=v or [x[1] for x in console]
    wraps=P+'CorrectedMath::'+method;stub=method+'_avgt_jmhStub'
    wrapper_events=[e for e in events if e['method']==wraps or e['method'].endswith('::'+stub)]
    gc=[x for x in text(d/'gc.log').splitlines() if re.match(r'^\[([\d.]+)s\]',x) and 'Pause' in x and m1 is not None and m1<=float(re.match(r'^\[([\d.]+)s\]',x)[1])*1000<=m10 and re.search(r'\[gc\s*\]',x)]
    outcome=dict(block=block,method=method,status=s.get('status','not launched'),exit=s.get('exit'),median_ms=median(values) if values else None,mean_ms=mean(values) if values else None,sd_ms=stdev(values) if len(values)>1 else None,min_ms=min(values) if values else None,max_ms=max(values) if values else None,measured_cv_pct=cv(values),early_median_ms=median(values[:5]) if values else None,late_median_ms=median(values[-5:]) if values else None,paths_per_second=1e10/median(values) if values else None,warm_cv_pct=wc,warm_drift_pct=drift,numerical_integrity=numerical,hot_c2=proof['eligible'],compile_id=proof.get('id'),jfr_screen=screen['eligible'],timed_samples=screen['timed'],confirmed_share=screen['share'],a=screen['counts'].get('a',0),b=screen['counts'].get('b',0),c=screen['counts'].get('c',0),d=screen['counts'].get('d',0),native_samples=screen['native'],method_eligible=not reasons,reasons='; '.join(reasons),m1_uptime_ms=m1,m10_end_uptime_ms=m10,phase_markers=len(phases),phase_affinity_samples=len(verified),gc_pause_count=len(gc),min_free_bytes=s.get('min_free'),wall_seconds=s.get('elapsed_seconds'),last_process_cpu_seconds=host[-1]['cpu_seconds'] if host else None)
    data=dict(outcome=outcome,proof=proof,screen={k:x for k,x in screen.items() if k!='samples'},wrapper_events=wrapper_events,eq=eq,tails=tails,phase_windows=windows,gc_pauses=gc)
    (d/'analysis.json').write_text(json.dumps(data,indent=2),encoding='utf8')
    csvout(f'{d.name}/JFR-SAMPLE-CLASSIFICATION.csv',screen['samples'],fields=['iteration','epoch_ms','thread','category','reason','active_frame_types','wrapper_types','stub_types','truncated','top','stack'])
    return data,raw

def extract_all():
    recordings=[str(d/'worker.jfr') for d in sorted(ROOT.glob('block-*')) if (d/'worker.jfr').exists()]
    if recordings:
        java=Path(os.environ['JAVA_HOME'])/'bin/java.exe'
        with (ROOT/'JFR-EXTRACTION.log').open('wb') as f:
            result=subprocess.run([str(java),'-cp',str(ROOT/'offline-classes'),'JfrEvidence',*recordings],stdout=f,stderr=subprocess.STDOUT,timeout=180)
        save('JFR-EXTRACTION-STATUS.json',json.dumps({'exit':result.returncode,'recordings':len(recordings)}))

def main():
    extract_all();all_data=[];raw=[]
    for b in range(1,6):
        for method in METHODS:
            d,r=process(b,method);all_data.append(d);raw.extend(r)
    ms=[d['outcome'] for d in all_data]; pairs=[]
    for b in range(1,6):
        s,v=(r for r in ms if r['block']==b);ratio=s['median_ms']/v['median_ms'] if s['median_ms'] is not None and v['median_ms'] else None
        pairs.append(dict(block=b,scalar_ms=s['median_ms'],vector_ms=v['median_ms'],ratio=ratio,scalar_warm_cv_pct=s['warm_cv_pct'],vector_warm_cv_pct=v['warm_cv_pct'],scalar_drift_pct=s['warm_drift_pct'],vector_drift_pct=v['warm_drift_pct'],scalar_c2=s['hot_c2'],vector_c2=v['hot_c2'],scalar_samples=s['timed_samples'],vector_samples=v['timed_samples'],scalar_confirmed_share=s['confirmed_share'],vector_confirmed_share=v['confirmed_share'],scalar_jfr=s['jfr_screen'],vector_jfr=v['jfr_screen'],s_minus_4v_ms=s['median_ms']-4*v['median_ms'] if ratio else None,s_minus_6v_ms=s['median_ms']-6*v['median_ms'] if ratio else None,numerical=s['numerical_integrity'] and v['numerical_integrity'],eligible=s['method_eligible'] and v['method_eligible'],reasons=' / '.join(x for x in (s['reasons'],v['reasons']) if x)))
    elig=[p['ratio'] for p in pairs if p['eligible']];desc=[p['ratio'] for p in pairs if p['ratio'] is not None]
    verdict=lambda t:'FAIL' if any(x<t for x in elig) else 'PASS' if len(elig)==5 else 'INCONCLUSIVE'
    official,personal=verdict(4),verdict(6);ci='Unavailable, fewer than five eligible pairs.'
    if len(elig)==5:
        center=mean(elig);h=2.776445*stdev(elig)/math.sqrt(5);ci=f'[{center-h:.6f}, {center+h:.6f}] for mean of eligible fork-median ratios under this configuration (not a future minimum).'
    csvout('MATH-V002-RAW-TRIALS.csv',raw,fields=['block','method','phase','iteration','ms_op','source','status']);csvout('MATH-V002-FORK-STATISTICS.csv',pairs);csvout('MATH-V002-PROCESS-OUTCOMES.csv',ms)
    correct=['# Exact mathematical correctness\n','Both selected benchmark states check both pre/post full sums and nine tail prefixes outside timing.\n']
    jit=['# C2 compilation and actual worker execution evidence\n','Actual M1/M10 markers bracket each iteration. The sample screen classifies actual timed stub stacks; generic JIT frame type is joined to live normal C2 text and XML evidence. All raw events/compilation records and decisions retained. Sample shares describe sampled Java execution only.\n']
    for d in all_data:
        o=d['outcome'];b=o['block'];m=o['method'];path=f'block-{b}-{m}';p=d['proof'];j=d['screen'];correct.append(f'- {b} {m}: **{"PASS" if o["numerical_integrity"] else "FAIL / unverified"}**. PRE/POST `{d["eq"]}`; {len(d["tails"])} prefix checks. [Raw]({path}/stderr.log).')
        jit.append(f'## Block {b} {m}\n\nRegular C2 gate {o["hot_c2"]}, compile ID {o["compile_id"]}, M1 {o["m1_uptime_ms"]} ms, M10 end {o["m10_end_uptime_ms"]} ms. XML installed records `{p.get("normal_xml",[])}`; JFR compilation cross-check `{p["jfr_matches"]}`. Measured kernel transitions `{p["transitions"]}`. Gate reasons `{p["reasons"]}`. Caller/stub compilation records `{d["wrapper_events"]}`.\n\nTimed samples {j["timed"]}, per-iteration `{j["per_iteration"]}`. Counts `{j["counts"]}`; confirmed share {j["share"]:.6%}; interpreted active={j["interpreted"]}; opposite={j["opposite"]}; native sample events (reported separately)={j["native"]}; data-loss events `{j["loss"]}`; active settings `{j["settings"]}`. Screen {j["eligible"]}; reasons `{j["reasons"]}`. [Exact analysis]({path}/analysis.json), [raw JIT]({path}/jit.log), [XML]({path}/compilation.xml), [JFR]({path}/worker.jfr), [classified samples]({path}/JFR-SAMPLE-CLASSIFICATION.csv).\n')
    save('MATH-V002-JIT-EVIDENCE.md','\n'.join(jit));save('MATH-V002-CORRECTNESS.md','\n'.join(correct))
    summary=table(['Block','Scalar ms','SIMD ms','Ratio','Eligible','Reason'],[[p[k] for k in ('block','scalar_ms','vector_ms','ratio','eligible','reasons')] for p in pairs]);coverage=table(['Block','Method','Hot C2','Timed samples','Confirmed %','Warm CV %','Warm drift %','Measured CV %','Eligible'],[[r['block'],r['method'],r['hot_c2'],r['timed_samples'],100*r['confirmed_share'],r['warm_cv_pct'],r['warm_drift_pct'],r['measured_cv_pct'],r['method_eligible']] for r in ms]);stability=[]
    for m in METHODS:
        values=[r['median_ms'] for r in ms if r['method']==m and r['median_ms'] is not None];stability.append([m,min(values) if values else None,max(values) if values else None,cv(values)])
    digest=text(ROOT/'PROTOCOL-SHA256.txt').strip();manifest=load(ROOT/'FROZEN-MANIFEST.json');intact=bool(manifest and all(sha(ROOT/f)==h for f,h in manifest.items()));completed=sum(r['status']=='completed' for r in ms)
    report=f'''# Stage 1 — mathematical v002 acceptance\n\n**Official ≥4× {official}. Personal ≥6× {personal}.** {completed}/10 successful JVM processes; {len(elig)}/5 eligible pairs. Source commit 241006ef78cb2d43e4d20edc9b163af67f84888c, normal-JVM SuperWord ON, fixed logical P CPU 4, 10M prepared float paths. Instrumented JMH 1.37 embedded in isolated external processes. All frozen hashes intact: {intact}. Protocol SHA-256 `{digest}`.\n\n{summary}\nObserved median pair ratio {median(desc) if desc else 'unavailable'}× (descriptive). CI: {ci}\n\n{coverage}\n\n## Stability\n\n{table(['Method','Min fork ms','Max fork ms','Fork-median sample CV %'],stability)}\n\nRaw rows {len(raw)} ({sum(x['phase']=='warmup' for x in raw)} warmup, {sum(x['phase']=='measurement' for x in raw)} measured); math bits {sum(r['numerical_integrity'] for r in ms)}/10; hot C2 {sum(r['hot_c2'] for r in ms)}/10; caller screen {sum(r['jfr_screen'] for r in ms)}/10. Total benchmark process lifetime {sum(r['wall_seconds'] or 0 for r in ms):.2f}s. No retries. GC, host, process CPU and phases retained per process.\n\nJFR/compilation instrumentation is identical across arms. Sampling measures Java execution, not a strict overhead bound or every wall-time wait; the host counters do not provide migration/frequency/thermal attribution. No pooling with v001 and no all-core/project-wide claim. See [frozen protocol](MATH-V002-FROZEN-PROTOCOL.md), [raw trials](MATH-V002-RAW-TRIALS.csv), [pairs](MATH-V002-FORK-STATISTICS.csv), [process outcomes](MATH-V002-PROCESS-OUTCOMES.csv), [JIT evidence](MATH-V002-JIT-EVIDENCE.md), [correctness](MATH-V002-CORRECTNESS.md).\n'''
    save('MATH-V002-FINAL-REPORT.md',report);save('MATH-V002-ACCEPTANCE-DECISION.md',f'# Stage 1 engineering decision\n\n**Official ≥4× {official}. Personal ≥6× {personal}.**\n\n'+summary+'\n'+coverage+f'\nAll-five eligibility {len(elig)}/5. Mathematical exactness {sum(r["numerical_integrity"] for r in ms)}/10. CI: {ci}\n\nThe decision is scoped to this instrumented fixed-CPU 10M mathematical workload. All historical outcomes including v001 INCONCLUSIVE and all-core ON FAIL remain separate. No production optimization authorized. Stage 2 is a distinct public complete-pricing acceptance campaign requiring explicit CONTINUE. Remaining workloads, cross-hardware scope and final signoff are pending later authorization.\n')
    print(official,personal,'eligible',len(elig),'completed',completed,'bits',sum(r['numerical_integrity'] for r in ms),'pairs',[(p['block'],p['ratio'],p['eligible']) for p in pairs])

if __name__=='__main__':main()
