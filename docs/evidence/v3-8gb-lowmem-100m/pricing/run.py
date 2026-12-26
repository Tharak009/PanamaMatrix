from pathlib import Path
import ctypes as ct, struct, csv, json, hashlib, os, subprocess as sp, time, sys, re, shutil
from datetime import datetime
import psutil

ROOT=Path(__file__).resolve().parent
JAVA=Path(os.environ['JAVA_HOME'])/'bin/java.exe'
FLAGS=json.loads((ROOT/'validation/JVM-FLAGS.json').read_text())
SIZES=[100000000]
ADMISSION_MIB=2560
ORDER=[(n,b,m) for n in SIZES for b in range(1,6) for m in (('scalarPrice','vectorPrice') if b%2 else ('vectorPrice','scalarPrice'))]
MASK=list(range(psutil.cpu_count()))
MIB=2**20

def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def save(p,obj): p.write_text(json.dumps(obj,indent=2),encoding='utf8')
def topology():
    k=ct.WinDLL('kernel32'); size=ct.c_uint32()
    k.GetSystemCpuSetInformation(None,0,ct.byref(size),None,0)
    buf=ct.create_string_buffer(size.value)
    if not k.GetSystemCpuSetInformation(buf,size.value,ct.byref(size),None,0): raise ct.WinError()
    out=[]; off=0
    while off<size.value:
        length,kind=struct.unpack_from('<II',buf,off)
        if not length: raise RuntimeError('invalid CPU set')
        if kind==0: out.append(dict(zip(['id','group','logical','core','cache','node','efficiency'],struct.unpack_from('<IH5B',buf,off+8))))
        off+=length
    return out

def check_topology():
    t=topology()
    assert {x['group'] for x in t}=={0} and len(t)>=8 and len({x['core'] for x in t})>=4
    assert sorted(x['logical'] for x in t)==MASK and psutil.Process().cpu_affinity()==MASK
    return t

def competing():
    return [p.pid for p in psutil.process_iter(['name']) if (p.info['name'] or '').lower() in ('java.exe','javaw.exe')]

def freeze():
    assert not competing(), 'existing Java JVM'
    t=check_topology()
    cpu_log=sp.check_output([str(JAVA),'-Xlog:os+cpu=info','-version'],stderr=sp.STDOUT).decode(errors='replace')
    assert re.search(r'\bavx2\b',cpu_log,re.I) and re.search(r'\bfma\b',cpu_log,re.I), 'AVX2/FMA required'
    java=sp.check_output([str(JAVA),'-version'],stderr=sp.STDOUT).decode(errors='replace')
    assert '25.0.5.1+2' in java and 'Microsoft' in java, java
    assert sha(ROOT/'archive/VectorOperations.java')=='17756c8314d4c8827b6de3f966eddc0c8d099d807c8dacd14262896eaad72d28'
    reference=json.loads((ROOT/'MATH-REFERENCE-MANIFEST.json').read_text())
    for p in (ROOT/'archive').glob('*.java'):assert sha(p)==reference[str(p.relative_to(ROOT))]
    for p in (ROOT/'classes/com/panamamatrix').rglob('*.class'):
        if str(p.relative_to(ROOT)) in reference:assert sha(p)==reference[str(p.relative_to(ROOT))]
    assert shutil.disk_usage(ROOT).free>=3*1024*MIB
    wpr=sp.run(['wpr','-status'],capture_output=True,text=True,timeout=10) if shutil.which('wpr') else None
    env={'java':java,'cpu_log':cpu_log,'allowed_mask':MASK,'topology':t,'battery':psutil.sensors_battery()._asdict(),'plan':sp.check_output(['powercfg','/getactivescheme']).decode(errors='replace'),'ram':psutil.virtual_memory()._asdict(),'wpr_status':wpr.stdout+wpr.stderr if wpr else 'unavailable','telemetry_limit':'WPR status only; no existing synchronized scheduler/power trace was active. No global trace started. Worker Java ID and epoch/uptime markers plus sampled process affinity/CPU/host load retained. No worker residency, ready time, effective frequency or thermal evidence.'}
    assert env['battery']['power_plugged'], 'AC required'
    save(ROOT/'ENVIRONMENT.json',env)
    env['large_initial_admitted']=env['ram']['available']>=ADMISSION_MIB*MIB
    env['protocol_label']='PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION'
    env['admission_mib']=ADMISSION_MIB
    env['heap_flags']=['-Xms256m','-Xmx1280m']
    save(ROOT/'ENVIRONMENT.json',env)
    files=[ROOT/name for name in ('run.py','analyze.py','CLIENT-FROZEN-PROTOCOL.md','inline_proof.py','preflight.json','math_support.py','JfrEvidence.java','PRICING-FROZEN-PROTOCOL.md','ENVIRONMENT.json','MATH-REFERENCE-MANIFEST.json','validation/JVM-FLAGS.json')]
    for d in ('src','archive','classes','generated','jars','offline-classes'):files.extend(p for p in (ROOT/d).rglob('*') if p.is_file())
    digest={str(p.relative_to(ROOT)):sha(p) for p in files}
    save(ROOT/'FROZEN-MANIFEST.json',digest)
    (ROOT/'PROTOCOL-SHA256.txt').write_text(digest['CLIENT-FROZEN-PROTOCOL.md']+'\n')

def verify():
    manifest=json.loads((ROOT/'FROZEN-MANIFEST.json').read_text())
    assert all(sha(ROOT/p)==h for p,h in manifest.items()), 'frozen input changed'

def run_one(n,block,method,deadline,large_admitted):
    d=ROOT/f'{n}-block-{block}-{method}'; d.mkdir()
    state={'paths':n,'block':block,'method':method,'status':'not launched','exit':None,'free_start':psutil.virtual_memory().available}
    try:
        verify(); check_topology()
        assert not competing(), 'competing Java process'
        assert n!=100000000 or large_admitted,'large workload admission not met'
        assert state['free_start']>=ADMISSION_MIB*MIB,'RAM admission (2.50 GiB)'
        assert shutil.disk_usage(ROOT).free>=256*MIB,'disk evidence reserve'
        assert psutil.sensors_battery().power_plugged,'AC required'
        assert time.monotonic()<deadline,'aggregate deadline'
        cp=os.pathsep.join([str(ROOT/'classes'),*(str(p) for p in sorted((ROOT/'jars').glob('*.jar')))])
        flags=FLAGS.copy()
        if n==100000000:flags[:2]=['-Xms256m','-Xmx1280m']
        cmd=[str(JAVA),*flags,'-cp',cp,'com.panamamatrix.vector.PublicPricing',method,str(n)]
        state['command']=cmd
        paging_csv=d/'paging.csv'
        tp=sp.Popen(['typeperf','-si','1','-o',str(paging_csv),'-y',r'\Memory\Pages/sec',r'\Memory\Page Reads/sec'],stdout=sp.DEVNULL,stderr=sp.DEVNULL,creationflags=sp.NORMAL_PRIORITY_CLASS)
        self_proc=psutil.Process()
        with (d/'stdout.log').open('wb') as out,(d/'stderr.log').open('wb') as err,(d/'host.csv').open('w',newline='') as h,(d/'phase-affinity.csv').open('w',newline='') as ph,(d/'memory-samples.csv').open('w',newline='') as ms:
            proc=sp.Popen(cmd,cwd=d,stdout=out,stderr=err,creationflags=sp.NORMAL_PRIORITY_CLASS)
            start=time.monotonic(); limit=min(start+600,deadline); child=psutil.Process(proc.pid)
            try:
                state.update(pid=proc.pid,affinity=child.cpu_affinity(),priority=int(child.nice()),status='running')
                assert state['affinity']==MASK and state['priority']==32
                save(d/'launch.json',state)
                hw=csv.writer(h); hw.writerow(['epoch_ms','elapsed_s','free_bytes','cpu_seconds','affinity',*[f'logical_{i}_load' for i in range(len(MASK))]])
                pw=csv.writer(ph);pw.writerow(['marker','sample_epoch_ms','affinity'])
                mw=csv.writer(ms);mw.writerow(['elapsed_s','free_sys_bytes','jvm_ws_bytes','jvm_private_bytes','py_ws_bytes','py_private_bytes'])
                seen=set(); logical=set(); last_progress=start; last_capture=0; dumps=0; low=state['free_start']
                peak_ws=peak_priv=peak_py_ws=peak_py_priv=peak_sim_ws=peak_sim_priv=0
                while proc.poll() is None:
                    now=time.monotonic(); free=psutil.virtual_memory().available; low=min(low,free)
                    if now>=limit or free<256*MIB or shutil.disk_usage(ROOT).free<128*MIB:
                        state['status']='timeout' if now>=limit else 'memory safety stop' if free<256*MIB else 'disk safety stop';proc.kill();break
                    py_mi=self_proc.memory_info(); py_ws=py_mi.rss; py_priv=getattr(py_mi,'private',py_ws)
                    peak_py_ws=max(peak_py_ws,py_ws); peak_py_priv=max(peak_py_priv,py_priv)
                    try:affinity=child.cpu_affinity(); cpu=child.cpu_times(); cmi=child.memory_info()
                    except psutil.NoSuchProcess:break
                    jws=cmi.rss; jpriv=getattr(cmi,'private',jws)
                    peak_sim_ws=max(peak_sim_ws,jws+py_ws); peak_sim_priv=max(peak_sim_priv,jpriv+py_priv)
                    peak_ws=max(peak_ws,jws,getattr(cmi,'peak_wset',0)); peak_priv=max(peak_priv,jpriv,getattr(cmi,'peak_pagefile',0))
                    mw.writerow([round(now-start,2),free,jws,jpriv,py_ws,py_priv]);ms.flush()
                    hw.writerow([int(time.time()*1000),now-start,free,cpu.user+cpu.system,str(affinity),*psutil.cpu_percent(None,percpu=True)]);h.flush()
                    for line in (d/'stderr.log').read_text(errors='replace').splitlines():
                        if re.fullmatch(r'CALL (BEGIN|END) [A-Za-z-]+ -?\d+|PHASE (START|END) [WM] \d+ \d+ \d+ thread=\d+',line) and line not in logical:
                            logical.add(line);last_progress=now
                        if re.fullmatch(r'PHASE (START|END) [WM] \d+ \d+ \d+ thread=\d+',line) and line not in seen:
                            seen.add(line);pw.writerow([line,int(time.time()*1000),str(affinity)]);ph.flush()
                    if affinity!=MASK: state['status']='affinity changed';proc.kill();break
                    if now-last_progress>=8 and dumps<2 and now-last_capture>=5 and limit-now>6:
                        dumps+=1;last_capture=now
                        with (d/f'stall-threads-{dumps}.log').open('wb') as log:
                            log.write(f'elapsed={now-start} phase_age={now-last_progress} process_cpu={cpu.user+cpu.system}\n'.encode());log.flush()
                            try:sp.run([str(JAVA.with_name('jcmd.exe')),str(proc.pid),'Thread.print','-l'],stdout=log,stderr=sp.STDOUT,timeout=min(5,limit-now-1))
                            except Exception as ex:log.write(str(ex).encode())
                    if dumps and 6<limit-time.monotonic()<=12 and not (d/'stall-jfr.log').exists():
                        with (d/'stall-jfr.log').open('wb') as log:
                            try:sp.run([str(JAVA.with_name('jcmd.exe')),str(proc.pid),'JFR.dump','filename=stall.jfr'],stdout=log,stderr=sp.STDOUT,timeout=5)
                            except Exception as ex:log.write(str(ex).encode())
                    time.sleep(.25)
                proc.wait(); state['exit']=proc.returncode
                if state['status']=='running':state['status']='completed' if proc.returncode==0 else 'error'
                state.update(elapsed_seconds=time.monotonic()-start,min_free=low,sys_free_drop=state['free_start']-low,jvm_peak_ws=peak_ws,jvm_peak_private=peak_priv,py_peak_ws=peak_py_ws,py_peak_private=peak_py_priv,simultaneous_peak_ws=peak_sim_ws,simultaneous_peak_private=peak_sim_priv,phase_samples=len(seen))
            finally:
                if proc.poll() is None:proc.kill();proc.wait()
                if tp.poll() is None:
                    tp.terminate()
                    try:tp.wait(timeout=5)
                    except Exception:tp.kill()
    except Exception as e:state.update(status='controller/admission error',reason=repr(e))
    save(d/'status.json',state);print(block,method,state['status'],flush=True)
    return state

if __name__=='__main__':
    if sys.argv[1]=='freeze':freeze()
    else:
        verify(); deadline=time.monotonic()+5400
        stop=False;large=False
        for n,b,m in ORDER:
            if n==100000000 and b==1 and m=='scalarPrice':
                large=bool(json.loads((ROOT/'ENVIRONMENT.json').read_text())['large_initial_admitted'] and psutil.virtual_memory().available>=ADMISSION_MIB*MIB)
                save(ROOT/'LARGE-ADMISSION.json',{'admitted':large,'available':psutil.virtual_memory().available,'required':ADMISSION_MIB*MIB})
            if stop:
                d=ROOT/f'{n}-block-{b}-{m}';d.mkdir();save(d/'status.json',{'paths':n,'block':b,'method':m,'status':'not launched — prior correctness failure','exit':None});continue
            state=run_one(n,b,m,deadline,large)
            err=ROOT/f'{n}-block-{b}-{m}'/'stderr.log';out=err.with_name('stdout.log')
            stop='PRICING_CORRECTNESS_FAILURE' in ((err.read_text(errors='replace') if err.exists() else '')+(out.read_text(errors='replace') if out.exists() else ''))
        save(ROOT/'CAMPAIGN-STATUS.json',{'status':'finished','completed_at':datetime.now().astimezone().isoformat(),'attempts':10,'correctness_stop':stop})
