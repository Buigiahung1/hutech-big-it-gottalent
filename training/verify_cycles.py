"""Recheck development folds, weights and reported results. Only use trusted local model files."""
import argparse, json, sys
from pathlib import Path
import numpy as np
import joblib
from scipy.sparse import hstack
from scipy.special import expit
from expanding_common import sha,verify_split,metrics,components
import sms_cycle2 as sms
import url_expanding as url

def read(p):
    return json.loads(p.read_bytes())

def check(ok,msg):
    if not ok:raise ValueError("INVALID "+msg)

def verify():
    path=Path('qa15')
    scripts=Path(__file__).resolve().parent
    protocols={}
    for folder in ('sms','sms2','url','url2','qr/expanding','qr/cycle2'):
        d=path/folder;p=d/'protocol.json'
        check(sha(p)==(d/'protocol.sha256').read_text().strip(),folder+' protocol')
        prot=protocols[folder]=read(p)
        check(prot['script']==sha(scripts/Path(prot['command'][0]).name) and
              prot['common']==sha(scripts/'expanding_common.py'),folder+' source')
        print('LOCK',folder,sha(p),flush=True)
    x,ids,y,g,tr,va,metadata=sms.first.grouped(Path('qa02'))
    check(metadata==protocols['sms']['inputs']==protocols['sms2']['inputs'],'lineage')
    check(va.tolist()==protocols['sms']['val']==protocols['sms2']['validation'],'dev validation')
    for name in ['sms','sms2']:
        d=path/name
        folds=protocols[name]['folds']
        check(sorted(sum(folds,[]))==sorted(tr),'OOF partition')
        for i,fold in enumerate(folds):
            verify_split(fold,va.tolist()+sum(folds[:i]+folds[i+1:],[]),g)
        # Compare exact normalized feature rows, not just group IDs.
        count=0
        for f in d.glob('*/weights.json'):
            for key,digest in read(f).items():
                files=[p for p in f.parent.iterdir() if p.name==key or p.stem==key]
                check(len(files)==1 and sha(files[0])==digest,'weight '+key)
                count+=1
        print('SMS',name,'weight hashes',count,'group intersections=0',flush=True)
    d=path/'sms2';freeze=read(d/'freeze.json')
    check(sha(d/'selection.json')==freeze['selection'] and sha(d/'refit/weights.json')==freeze['checkpoint_manifest'],'SMS selection drift')
    check(freeze['choice']=='joint_1','unexpected selected pipeline, do not guess')
    blocks=[]
    for kind,inputs in [('letters',x),('folded',[sms.unaccent(s) for s in x]),('words',x)]:
        model=joblib.load(d/'refit'/(kind+'.joblib'))
        blocks.append(model.transform(inputs))
    features=hstack(blocks,format='csr')
    features.sort_indices()
    def key(i):
        a,b=features.indptr[i:i+2]
        return features.indices[a:b].tobytes(),features.data[a:b].tobytes()
    check(not {key(i) for i in tr}.intersection(key(i) for i in va),'feature collision')
    clf=joblib.load(d/'refit/joint_1.joblib')
    prob=expit(clf.decision_function(features[va]))
    recalculated=metrics(y[va],prob,freeze['threshold'])
    expected=read(d/'report.json')['candidate']
    for k,v in expected.items():check(np.isclose(v,recalculated[k]),'SMS metric '+k)
    print('SMS exact sparse feature overlap=0, rescored',recalculated,flush=True)
    up=protocols['url'];psl=Path(up['psl_path'] if 'psl_path' in up else up['command'][-1])
    check(sha(psl)==up['psl'],'suffix list')
    records,_=url.rows(Path('qa02/phishvn.zip'),url.PSL(psl))
    dates,groups,hosts,labels,_=map(np.array,zip(*records))
    for i,(w,w2) in enumerate(zip(up['windows'],protocols['url2']['windows'])):
        a,b=w['train'],w['val'];fit,cal=w2['fit'],w2['cal']
        check(b==w2['eval'] and set(fit+cal)<=set(a),'URL chronology')
        for left,right in [(a,b),(fit,cal),(cal,b)]:
            verify_split(left,right,groups)
            check(dates[left].max()+up['gap_days']<dates[right].min(),'URL gap')
        r=read(path/f'url/window{i}.json')
        for k,item in r['models'].items():
            check(sha(path/f'url/{i}-{k}.joblib')==item['hash'],'url weights')
        check(sha(path/f'url2/fold{i}.joblib')==read(path/f'url2/freeze{i}.json')['models'],'url2 weights')
    print("URL all training / calibration / future partitions separated and weights consistent")
    d=path/'qr/cycle2'
    check(sha(d/'candidate.pt')==read(d/'freeze.json')['checkpoint'],'QR checkpoint')
    for f in d.glob('fold*.json'):
        check(sha(f.with_suffix('.pt'))==read(f)['weights'],'QR fold')
    check(sha(path/'qr/expanding/candidate.pt')==read(path/'qr/expanding/report.json')['hash'],'old QR')
    for f in (path/'qr/expanding').glob('*.json'):
        if f.with_suffix('.pt').is_file():check(sha(f.with_suffix('.pt'))==read(f)['sha'],'QR fold 1')
    print("QR checkpoint and fold hashes consistent; no test images accessed")
    print("VERIFIED local consistency only. Not evidence of generalization or deployment.")
if __name__=='__main__': verify()
