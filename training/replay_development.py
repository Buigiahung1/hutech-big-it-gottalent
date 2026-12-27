"""Replay locked development cycles in an isolated root. Never write to the app or original runs."""
import argparse,hashlib,json,os,subprocess,sys,time
from pathlib import Path

BASE=Path(__file__).resolve().parents[2]
TRAINING=Path(__file__).resolve().parent
INPUTS=['qa02/rebuilt/train.csv','qa02/rebuilt/validation.csv','qa02/sms-clean/indices.csv',
        'qa02/phishvn.zip','qa12/yolo/train.npz','qa12/yolo/validation.npz',
        'qa12/yolo/manifest.json','qa12/yolo/best.pt',
        'project/zalo-app/src/main/res/raw/sms_transformer.bin']
def digest(path):return hashlib.sha256(path.read_bytes()).hexdigest()

def finalize(out):
    plan=json.loads((out/"plan.json").read_bytes())
    if set(plan['inputs'])!=set(INPUTS):raise ValueError('inputs changed')
    for name in INPUTS:
        if digest(BASE/name)!=plan['inputs'][name] or digest(out/name)!=plan['inputs'][name]:
            raise ValueError('source drift '+name)
    expected=['sms-run','sms2','url-run','url2','qr-run','qr2','verify']
    if [step[0] for step in plan['steps']]!=expected:raise ValueError('plan mismatch')
    for name in expected:
        if (out/'qa15'/(name+'.exit')).read_text().strip()!='0':raise ValueError('failed step '+name)
    print("REPLAY_COMPLETE. All input digests and 7 exit codes verified. No auto-promotion.")

def main(args):
    psl=args.psl.resolve(strict=True)
    out=args.out.resolve()
    if BASE not in out.parents or out.exists():
        raise ValueError("choose a fresh run directory inside the workspace")
    if out.relative_to(BASE).parts[0] in {'project','qa02','qa12','qa15'}:
        raise ValueError('use a new directory separate from code and previous evidence')
    reference=BASE/'qa15'
    def read(f):return json.loads(f.read_bytes())
    known={name:digest(BASE/name) for name in INPUTS}
    meta=read(reference/'sms/protocol.json')
    expected=[meta['inputs']['source_sha256'][k] for k in ('train','validation','index')]
    url=read(reference/'url/protocol.json')
    qr=read(reference/'qr/expanding/protocol.json')
    expected.extend([url['archive'],qr['inputs']['train'],qr['inputs']['validation'],
         '328b5a289c267fd9ce8ddb4fbfb621a16ead9fd972d829935b003a0b4169984a',qr['baseline'],meta['base']])
    if list(known.values())!=expected or digest(psl)!=url['psl']:raise ValueError("input drift")
    runs=[('sms-run','sms_expanding','sms'),('sms2','sms_cycle2','sms2'),
          ('url-run','url_expanding','url'),('url2','url_cycle2','url2'),
          ('qr-run','qr_expanding','qr/expanding'),('qr2','qr_cycle2','qr/cycle2')]
    steps=[]
    for log,name,folder in runs:
        src=TRAINING/(name+'.py')
        config=read(reference/folder/'protocol.json')
        if digest(src)!=config['script'] or digest(TRAINING/'expanding_common.py')!=config['common']:
            raise ValueError("source drift in "+name)
        cmd=[sys.executable,'-B','-u',str(src),'--out','qa15/'+folder]
        if name.startswith('url'):cmd.extend(['--psl',str(psl)])
        steps.append((log,cmd))
    steps.append(('verify',[sys.executable,'-B','-u',str(TRAINING/'verify_cycles.py')]))
    if digest(TRAINING/'sms_transformer.py')!=meta['encoder'] or digest(TRAINING/'qr_yolo.py')!=qr['net']:
        raise ValueError("encoder or generator drift")
    out.mkdir(parents=True,exist_ok=False)
    evidence=out/'qa15';evidence.mkdir()
    (out/'plan.json').write_text(json.dumps(dict(inputs=known,steps=steps,
        designation="Reproduction only. All previous results including synthetic benchmarks are already seen. No new test or deployment."),indent=2),encoding='utf8')
    if not args.execute:
        print("PRECHECK_OK; no training requested",out);return
    for rel in INPUTS:
        dest=out/rel
        dest.parent.mkdir(parents=True,exist_ok=True)
        # Static inputs on the same volume, read-only operations by the verified scripts.
        os.link(BASE/rel,dest)
    env=dict(os.environ,PYTHONHASHSEED="0",PYTHONUTF8="1",OMP_NUM_THREADS="2",MKL_NUM_THREADS="2",OPENBLAS_NUM_THREADS="1")
    for log,cmd in steps:
        start=time.monotonic()
        with (evidence/(log+'.log')).open('xb') as f:
            code=subprocess.run(cmd,cwd=out,stdout=f,stderr=subprocess.STDOUT,env=env).returncode
        (evidence/(log+'.exit')).write_text(str(code),encoding="ascii")
        print(log,code,round(time.monotonic()-start,3),flush=True)
        if code:raise SystemExit(code)
    finalize(out)

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--psl',type=Path,required=True)
    p.add_argument('--out',type=Path,required=True)
    p.add_argument('--execute',action='store_true',help="Run training; without this only write a preflight plan.")
    main(p.parse_args())
