from pathlib import Path
import csv,json,re,statistics as st,math,os,subprocess,hashlib
import math_support as u
import inline_proof as ip
R=Path(__file__).resolve().parent
SIZES=[100000000];METHODS=['scalarPrice','vectorPrice'];MASK=json.loads((R/'ENVIRONMENT.json').read_text())['allowed_mask']
REQUIRED={'scalarPrice':['com.panamamatrix.ScalarMonteCarloPricer::simulateTerminalPrices','com.panamamatrix.ScalarMonteCarloPricer::priceEuropeanCall'],'vectorPrice':['com.panamamatrix.vector.VectorMonteCarloPricer::tryVectorPrice','com.panamamatrix.vector.VectorOperations::sumCallPayoffs','com.panamamatrix.vector.VectorMonteCarloPricer$PolarBlock::compute']}
EXPECTED={100003:'4024e3b660c51b92',1000000:'4024e388992f89c7',10000000:'4024e630894c257a',100000000:'4024e77b09e4f749'}
def read(p):return p.read_text(encoding='utf-8-sig',errors='replace') if p.exists() else ''
def load(p):
    # Recovery: JMH creates empty result files before aborted trials.
    if not p.exists():return None
    try:return json.loads(read(p))
    except json.JSONDecodeError:return None
def save(n,s):(R/n).write_text(s,encoding='utf8')
def csvout(n,rows):
    with (R/n).open('w',encoding='utf8',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=list(dict.fromkeys(k for row in rows for k in row)));writer.writeheader();writer.writerows(rows)
def cv(x):return 100*st.stdev(x)/st.mean(x) if len(x)>1 else None
def phases(err):
    rows=[(a,b,int(c),int(d),int(e),int(f)) for a,b,c,d,e,f in re.findall(r'^PHASE (START|END) ([WM]) (\d+) (\d+) (\d+) thread=(\d+)$',err,re.M)]
    expected=[(edge,p,i) for p,n in [('W',20),('M',10)] for i in range(1,n+1) for edge in ('START','END')]
    ok=[x[:3] for x in rows]==expected and len({x[5] for x in rows})==1 and all(a[3]<=b[3] and a[4]<=b[4] for a,b in zip(rows,rows[1:]))
    windows=[]
    for i in range(1,11):
        a=next((x for x in rows if x[:3]==('START','M',i)),None);b=next((x for x in rows if x[:3]==('END','M',i)),None)
        if a and b:windows.append((i,a[3],b[3],a[4],b[4],a[5]))
    return rows,windows,ok
def jit(method,d,windows):
    if len(windows)!=10:return False,{'reason':'missing measured windows'}
    m1=windows[0][1];m10=windows[-1][2];e1=windows[0][3];e10=windows[-1][4]
    ev=u.text_events(read(d/'jit.log').splitlines());xml,complete=u.parse_xml(d/'compilation.xml');jfr,jfr_complete=u.jfr_records(d/'jfr-evidence.jsonl');setting,settings=u.settings_ok(jfr)
    evidence={};allok=complete and jfr_complete and setting and not any(x['type']=='jdk.DataLoss' and x.get('amount',0)>0 for x in jfr)
    roots={}
    for entry in xml:
        sig=u.xml_method(entry); cid=entry['id']
        if entry['tag']!='nmethod' or not sig or entry['compiler']!='c2' or entry['level']!='4' or entry['kind']=='osr' or entry['ms']>=m1:continue
        key='::'.join(sig[:2])
        if set(u.live_text(ev,key,m1))!={cid} or set(u.live_text(ev,key,m10+1))!={cid}:continue
        if any(x['method']==key and m1<=x['ms']<=m10 for x in ev):continue
        if any(x['id']==cid and x['tag'] in ('make_not_entrant','uncommon_trap','deoptimized') and m1<=x['ms']<=m10 for x in xml):continue
        if any(x['type']=='jdk.Deoptimization' and x['id']==cid and e1<=x['epoch_ms']<=e10 for x in jfr):continue
        jf=[x for x in jfr if x['type']=='jdk.Compilation' and x['id']==cid]
        if jf and not all(x['compiler']=='c2' and x['level']==4 and x['succeeded'] and not x['osr'] and u.name_of(x['method'])==sig and x['end_ms']<e1 for x in jf):continue
        roots[sig]=cid
    try:verified=ip.chains(d/'compilation.xml',set(roots.values())) if complete else {}
    except Exception:verified={}
    for hot in REQUIRED[method]:
        live=u.live_text(ev,hot,m1);end=u.live_text(ev,hot,m10+1);chosen=next(iter(live)) if len(live)==1 else None
        # A hot method has a unique source signature in the frozen class; bind XML and JFR by exact owner/name and ID.
        cls,name=hot.split('::');xml_entries=[x for x in xml if x['tag']=='nmethod' and x['id']==chosen and x['compiler']=='c2' and x['level']=='4' and x['kind']!='osr' and x['ms']<m1 and (u.xml_method(x) or (None,None))[:2]==(cls,name)]
        transition=[x for x in ev if x['method']==hot and m1<=x['ms']<=m10]+[x for x in xml if x['id']==chosen and x['tag'] in ('make_not_entrant','uncommon_trap','deoptimized') and m1<=x['ms']<=m10]
        jf=[x for x in jfr if x['type']=='jdk.Compilation' and x['id']==chosen];jfok=not jf or all(x['compiler']=='c2' and x['level']==4 and x['succeeded'] and not x['osr'] and (u.name_of(x['method']) or (None,None))[:2]==(cls,name) and x['end_ms']<e1 for x in jf)
        deopt=[x for x in jfr if x['type']=='jdk.Deoptimization' and x['id']==chosen and e1<=x['epoch_ms']<=e10]
        samples=0;types={};threads=set();inlined=0;inline_evidence=set()
        for x in jfr:
            if x['type']!='jdk.ExecutionSample':continue
            window=next((w for w in windows if w[3]<=x['epoch_ms']<=w[4]),None)
            if not window:continue
            frames=x.get('frames') or [];fs=[f for f in frames if (u.frame_name(f) or (None,None))[:2]==(cls,name)]
            if not fs:continue
            caller=x['thread']==window[5]; in_stub=any((u.frame_name(f) or (None,None))[1]==method+'_avgt_jmhStub' for f in frames)
            # Common-pool compute is part of the sole public vector request; worker
            # stacks cannot contain the caller's timing stub. Sample only measured phases.
            if not ((caller and in_stub) or (method=='vectorPrice' and hot.endswith('$PolarBlock::compute') and not caller)):continue
            for f in fs:types[f['type']]=types.get(f['type'],0)+1
            if any(f['type']=='JIT compiled' and u.frame_name(f)==u.xml_method(xml_entries[0]) for f in fs) if xml_entries else False:samples+=1;threads.add(x['thread'])
            for index,f in enumerate(frames):
                if f in fs and f['type']=='Inlined' and xml_entries and u.frame_name(f)==u.xml_method(xml_entries[0]):
                    matched=ip.match_chain(frames,index,u.frame_name,roots,verified)
                    if matched:inlined+=1;inline_evidence.add(str(matched));threads.add(x['thread']);break
        ok=bool(chosen is not None and set(end)=={chosen} and xml_entries and jfok and not transition and not deopt and samples+inlined>0 and not types.get('Interpreted',0))
        evidence[hot]=dict(ok=ok,id=chosen,xml=xml_entries,jfr= jf,transitions=transition,deoptimizations=deopt,compiled_samples=samples,verified_inline_samples=inlined,inline_evidence=sorted(inline_evidence),frame_types=types,threads=sorted(t for t in threads if t is not None))
        allok=allok and ok
    return bool(allok),dict(methods=evidence,xml_complete=complete,jfr_complete=jfr_complete,settings=settings)
def main():
    recordings=[str(d/'worker.jfr') for d in sorted(R.glob('*-block-*')) if (d/'worker.jfr').exists() and (d/'worker.jfr').stat().st_size>0]
    if recordings:
        with (R/'JFR-EXTRACTION.log').open('wb') as log:subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java.exe'),'-cp',str(R/'offline-classes'),'JfrEvidence',*recordings],stdout=log,stderr=subprocess.STDOUT,timeout=300)
    raw=[];methods=[];correct=[];jitreport=[]
    for n in SIZES:
      for b in range(1,6):
       for m in METHODS:
        d=R/f'{n}-block-{b}-{m}';s=load(d/'status.json') or {};err=read(d/'stderr.log');warm,console=u.scores(read(d/'stdout.log'));result=load(d/'result.json');values=[];jsonok=False
        if result:
            r=result[0];values=r['primaryMetric']['rawData'][0];flags=load(R/'validation/JVM-FLAGS.json');flags=flags.copy();
            if n==100000000:flags[:2]=['-Xms256m','-Xmx1280m']
            ef=[x for x in flags if x not in ('--add-modules','jdk.incubator.vector')]+['--add-modules=jdk.incubator.vector']
            jsonok=(r['benchmark']=='com.panamamatrix.vector.PublicPricing.'+m and r['params']['paths']==str(n) and len(values)==10 and r['threads']==1 and r['forks']==0 and r['warmupIterations']==20 and r['warmupTime']=='500 ms' and r['measurementIterations']==10 and r['measurementTime']=='500 ms' and r['primaryMetric']['scoreUnit']=='ms/op' and set(r['jvmArgs'])==set(ef))
        for phase,seq,source in [('warmup',warm,'console'),('measurement',list(enumerate(values,1)) if values else console,'JSON' if values else 'partial console')]:
            for i,v in seq:raw.append(dict(paths=n,block=b,method=m,phase=phase,iteration=i,ms=v,source=source,status=s.get('status')))
        vals=values or [v for _,v in console];w=[v for _,v in warm];wc=cv(w[-5:]) if len(w)==20 else None;drift=100*abs(st.median(w[-10:-5])-st.median(w[-5:]))/st.median(w[-5:]) if len(w)==20 else None
        markers,windows,phaseok=phases(err);jok,je=jit(m,d,windows); checks=re.findall(r'^VALIDATE (PRE|POST) (\d+) ([\d.eE+-]+) ([\d.eE+-]+) ([\da-f]+) ([\da-f]+) ([\da-f]+) ([\d.eE+-]+) (true|false)$',err,re.M);fb=re.findall(r'^FALLBACK ([\da-f]+) ([\da-f]+) (true|false)$',err,re.M)
        numerical=len(checks)==2 and [x[0] for x in checks]==['PRE','POST'] and all(int(x[1])==n and x[5]==EXPECTED[n] and x[6]==EXPECTED[n] and float(x[7])<=.0001 and x[8]=='true' for x in checks) and checks[0][4]==checks[1][4] and fb==[('3ee1e39cee3e7d64','3ee1e39cee3e7d64','true')]
        aff=list(csv.DictReader((d/'phase-affinity.csv').open())) if (d/'phase-affinity.csv').exists() else [];host=list(csv.DictReader((d/'host.csv').open())) if (d/'host.csv').exists() else []
        proc=s.get('status')=='completed' and s.get('exit')==0 and s.get('affinity')==MASK and s.get('priority')==32 and len({x['marker'] for x in aff})==60 and all(x['affinity']==str(MASK) for x in aff+host)
        reasons=[why for ok,why in [(proc,'process/affinity'),(jsonok,'JSON/flags'),(phaseok,'phase markers'),(numerical,'financial correctness'),(wc is not None and wc<=20,'warmup CV'),(drift is not None and drift<=10,'warmup drift'),(jok,'JIT readiness evidence')] if not ok]
        row=dict(paths=n,block=b,method=m,status=s.get('status','missing'),launch_reason=s.get('reason',''),median_ms=st.median(vals) if vals else None,mean_ms=st.mean(vals) if vals else None,measured_cv_pct=cv(vals),warm_cv_pct=wc,warm_drift_pct=drift,jit=jok,correct=numerical,eligible=not reasons,reasons='; '.join(reasons));methods.append(row)
        if d.exists():(d/'analysis.json').write_text(json.dumps({'outcome':row,'jit':je,'checks':checks,'fallback':fb},indent=2),encoding='utf8')
        correct.append(f'- {n} / {b} {m}: {"PASS" if numerical else "unverified/failed"}; {checks}; fallback {fb}. [Raw]({d.name}/stderr.log).')
        jitreport.append(f'- {n} / {b} {m}: {jok}; {je}. [Process evidence]({d.name}/analysis.json).')
    pairs=[]
    for n in SIZES:
      for b in range(1,6):
        s,v=[x for x in methods if x['paths']==n and x['block']==b];rat=s['median_ms']/v['median_ms'] if s['median_ms'] is not None and v['median_ms'] else None
        pairs.append(dict(paths=n,block=b,scalar_ms=s['median_ms'],vector_ms=v['median_ms'],ratio=rat,eligible=s['eligible'] and v['eligible'],scalar_warm_cv=s['warm_cv_pct'],vector_warm_cv=v['warm_cv_pct'],scalar_drift=s['warm_drift_pct'],vector_drift=v['warm_drift_pct'],scalar_jit=s['jit'],vector_jit=v['jit'],financial_correct=s['correct'] and v['correct'],reasons=s['reasons']+' / '+v['reasons'],status=s['status']+' / '+v['status']))
    if raw:csvout('PRICING-RAW-TRIALS.csv',raw)
    else:save('PRICING-RAW-TRIALS.csv','paths,block,method,phase,iteration,ms,source,status\n')
    csvout('PRICING-FORK-STATISTICS.csv',pairs);csvout('PRICING-PROCESS-OUTCOMES.csv',methods);save('PRICING-FINANCIAL-CORRECTNESS.md','# Financial correctness\n\n'+'\n'.join(correct));save('PRICING-JIT-EVIDENCE.md','# Pricing hot-path JIT and direct samples\n\n'+'\n'.join(jitreport))
    agg=[]
    for n in SIZES:
        p=[x for x in pairs if x['paths']==n];eligible=[x['ratio'] for x in p if x['eligible']];allr=[x['ratio'] for x in p if x['ratio'] is not None];verdict='FAIL' if any(x<4 for x in eligible) else 'PASS' if len(eligible)==5 else 'INCONCLUSIVE';ci='unavailable'
        if len(eligible)==5:
            h=2.776445*st.stdev(eligible)/math.sqrt(5);ci=f'[{st.mean(eligible)-h:.3f}, {st.mean(eligible)+h:.3f}]'
        agg.append([n,len(allr),len(eligible),st.median(allr) if allr else None,verdict,ci])
    tbl=u.table(['Paths','Completed pairs','Eligible pairs','Descriptive median Ã—','â‰¥4Ã—','Eligible mean ratio 95% CI'],agg); details=u.table(['Paths','Block','Scalar ms','SIMD public ms','Ratio','Eligible','Reasons'],[[x[k] for k in ('paths','block','scalar_ms','vector_ms','ratio','eligible','reasons')] for x in pairs]); overall='FAIL' if any(x[4]=='FAIL' for x in agg) else 'PASS' if all(x[4]=='PASS' for x in agg) else 'INCONCLUSIVE';manifest=load(R/'FROZEN-MANIFEST.json');intact=all(hashlib.sha256((R/f).read_bytes()).hexdigest()==h for f,h in manifest.items());large=load(R/'LARGE-ADMISSION.json');
    report=f'# PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION — 100M Pricing\n\n**100M pricing >=4x verdict: {overall}.** Heap: `-Xms256m -Xmx1280m` (both arms). Admission: `2.50 GiB` (`2560 MiB`). Normal all-core 0xfff on i5-12450HX, Java 25 SuperWord ON, full JFR/JIT/GC checks preserved (NO NMT/jcmd inside timing arms). Byte-identical `v3-first-demo-pass` Java sources. NOT a replacement for FIRST demonstration.\n\n{tbl}\n{details}\nLarge workload admission record `{large}`. Completed JVMs {sum(x["status"]=="completed" for x in methods)}/10 planned; financial/exact gates {sum(x["correct"] for x in methods)}; pricing JIT gates {sum(x["jit"] for x in methods)}. Raw observations {len(raw)}. Frozen files intact {intact}. No replacement.\n'
    save('PRICING-FINAL-REPORT.md',report);save('PRICING-ACCEPTANCE-DECISION.md',report+'\nNo production changes. Protected baseline: v3-first-demo-pass (2ed467f7c7b788514f29df76940612b155724ddc).\n');print(overall,agg)
if __name__=='__main__':main()
