"""Forensic supplement. Byte mismatch is reported even when all learned values agree."""
import json,joblib
import numpy as np
from pathlib import Path
from expanding_common import sha,save
from compare_replay import a,b,obj,check,clean
import url_expanding as u
from url_cycle2 import features

def main():
    reports=['sms/report.json','sms/selection.json','sms2/report.json','sms2/selection.json',
             'sms3/report.json','sms3/freeze.json','qr/expanding/report.json','qr/expanding/selection.json',
             'qr/cycle2/report.json','qr/cycle2/freeze.json','url/report.json','url2/report.json']
    reports.extend(f'url/window{i}.json' for i in range(4))
    for f in reports:check(clean(obj(a/f))==clean(obj(b/f)),f)
    files=sorted(p.relative_to(a) for p in a.rglob('*') if p.suffix in ('.bin','.pt','.joblib') and p.parent!=a/'export')
    mismatch=[f for f in files if sha(a/f)!=sha(b/f)]
    print("byte equality",len(files)-len(mismatch),"/",len(files),"reports",len(reports))
    check(all(f.parent==Path("url2") for f in mismatch),"unexpected drift")
    protocol=obj(a/'url/protocol.json')
    archive=Path('qa02/phishvn.zip')
    psl=Path(protocol['command'][-1])
    check(sha(archive)==protocol['archive'] and sha(psl)==protocol['psl'],'inputs')
    rows,_=u.rows(archive,u.PSL(psl))
    hosts=np.array([r[2] for r in rows])
    shape=np.array([features(h) for h in hosts])
    check(np.isfinite(shape).all(),'missing/nonfinite features invalidate this diagnostic')
    evidence={}
    for i in range(4):
        f=Path(f'url2/fold{i}.joblib')
        left,right=[obj(base/'url2'/f'freeze{i}.json') for base in [a,b]]
        check(left.pop('models')==sha(a/f) and right.pop('models')==sha(b/f),'hash per run')
        check(left==right,'threshold or split selection drift')
        (m1,t1),(m2,t2)=[joblib.load(base/f) for base in (a,b)]
        check(np.array_equal(m1.decision_function(hosts),m2.decision_function(hosts)),'SVM decisions')
        for attr in ('coef_','intercept_','classes_'):
            check(np.array_equal(getattr(m1[-1],attr),getattr(m2[-1],attr)),'SVM '+attr)
        check(np.array_equal(m1[1].idf_,m2[1].idf_),'idf')
        check(t1.get_params()==t2.get_params() and len(t1.estimators_)==len(t2.estimators_),'tree config')
        padding_diffs=nodes=missing_flags=0
        for t,r in zip(t1.estimators_,t2.estimators_):
            x=t.tree_.__getstate__();y=r.tree_.__getstate__()
            check(x.keys()==y.keys(),'tree fields')
            for k in x:
                if k!='nodes':check(np.array_equal(x[k],y[k]),'tree '+k)
            l,r=x['nodes'],y['nodes']
            check(l.dtype==r.dtype and l.shape==r.shape,'nodes')
            used=np.zeros(l.dtype.itemsize,dtype=bool)
            for col in l.dtype.names:
                dt,pos=l.dtype.fields[col][:2];used[pos:pos+dt.itemsize]=True
                if col=="missing_go_to_left":
                    missing_flags+=int((l[col]!=r[col]).sum())
                    continue
                check(np.array_equal(l[col],r[col]),'node field '+col)
            diff=l.view('u1').reshape(len(l),-1)!=r.view('u1').reshape(len(r),-1)
            padding_diffs+=int(diff[:,~used].sum());nodes+=len(l)
        check(np.array_equal(t1.predict_proba(shape),t2.predict_proba(shape)),'tree predictions')
        evidence[str(f)]=dict(nodes=nodes,trees=len(t1.estimators_),different_padding_bytes=padding_diffs,
            different_missing_value_routes=missing_flags,
            original=sha(a/f),repeat=sha(b/f),predictions_identical=len(hosts))
        print(f,nodes,'nodes; different missing routes',missing_flags,'different padding bytes',padding_diffs,'identical scores on',len(hosts))
    for rel in ('sms3','sms2','sms','url','url2','qr/cycle2','qr/expanding'):
        for d in (a,b):
            check(sha(d/rel/'protocol.json')==(d/rel/'protocol.sha256').read_text().strip(),rel)
    for line in (a/"before.txt").read_text(encoding="utf-16").splitlines():
        digest,path=line.split(" ",1)
        check(sha(path).upper()==digest,"original drift "+Path(path).name)
    print("Original hashes unchanged. Only finite-input scores verified; byte-exact and missing-value parity NOT established.")
    save(a/'equivalence.json',dict(byte_mismatches=list(map(str,mismatch)),reports=reports,
        original_hashes={str(f):sha(a/f) for f in files},url2=evidence,deploy=False))
if __name__=="__main__":main()
