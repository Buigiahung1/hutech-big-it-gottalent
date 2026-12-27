"""Second cycle: training-only cross-fit calibration closer to final training size."""
import argparse, json, time, re, unicodedata
from pathlib import Path
import torch, joblib, numpy as np
from sklearn.model_selection import StratifiedGroupKFold
from sklearn.feature_extraction.text import HashingVectorizer,TfidfTransformer
from sklearn.pipeline import make_pipeline
from sklearn.svm import LinearSVC
from sklearn.linear_model import LogisticRegression
from scipy.special import expit
from scipy.sparse import hstack
import sms_expanding as first
from expanding_common import lock,save,sha,verify_split,metrics,select_threshold,summary

SEED=58196
LINEAR=[("letters",1),("letters",4),("letters",.25),("joint",1),("joint",4),("joint",.25)]
def unaccent(t):
    return ''.join(c for c in unicodedata.normalize('NFD',t.replace('đ','d')) if unicodedata.category(c)!='Mn')

def fit(x,ids,y,tr,va,folder,seed):
    folder.mkdir()
    result={}; hashes={}
    mats=[]
    for kind,analyzer,ngram,data in [
        ("letters","char",(2,5),x),("folded","char_wb",(3,5),np.array([unaccent(t) for t in x])),
        ("words","word",(1,2),x)]:
        pipe=make_pipeline(HashingVectorizer(analyzer=analyzer,ngram_range=ngram,n_features=131072,
            alternate_sign=False,norm=None),TfidfTransformer(sublinear_tf=True))
        mats.append((pipe.fit_transform(data[tr]),pipe.transform(data[va])))
        file=folder/(kind+'.joblib');joblib.dump(pipe,file,compress=3);hashes[file.name]=sha(file)
    for name,c in LINEAR:
        a,b=mats[0] if name=='letters' else [hstack(parts,format="csr") for parts in zip(*mats)]
        model=LinearSVC(C=c,class_weight='balanced',dual=True,random_state=seed,max_iter=4000).fit(a,y[tr])
        key=f'{name}_{c}'
        result[key]=expit(model.decision_function(b))
        file=folder/(key+'.joblib');joblib.dump(model,file,compress=3);hashes[file.name]=sha(file)
    three=[]
    for j in range(3):
        net=first.train_net(ids,y,tr,"regularized",seed+j)
        file=folder/f'reg_{j}.bin';file.write_bytes(first.st.binary(net));hashes[file.name]=sha(file)
        three.append(first.predict(first.read_binary(file),ids,va))
    result['attention3']=np.mean(three,axis=0)
    result['hybrid']=.85*result['joint_1']+.15*result['attention3']
    save(folder/'weights.json',hashes)
    return result

def paired(y,b,c,g):
    # Sample whole connected components, never individual near-duplicate rows.
    groups,inv=np.unique(g,return_inverse=True)
    rng=np.random.default_rng(SEED)
    counts=rng.multinomial(len(groups),np.repeat(1/len(groups),len(groups)),size=3000)[:,inv]
    def scores(pred):
        tp=counts@((y==1)&pred);fp=counts@((y==0)&pred)
        pos=counts@(y==1); neg=counts@(y==0)
        return dict(f1=2*tp/(pos+tp+fp),recall=tp/pos,fpr=fp/neg)
    old=scores(b);new=scores(c)
    return {k:np.quantile(new[k]-old[k],[.025,.975]).tolist() for k in old}

def main(out):
    torch.set_num_threads(2);torch.use_deterministic_algorithms(True)
    start=time.monotonic()
    x,ids,y,g,tr,va,meta=first.grouped(Path("qa02"))
    prev=Path("qa15/sms")
    protocol=json.loads((prev/"protocol.json").read_bytes())
    if protocol['script']!=sha(first.__file__) or protocol['encoder']!=sha(first.st.__file__):
        raise ValueError('original changed')
    if va.tolist()!=protocol['val'] or set(tr)!=set(sum(protocol['folds'],[])):raise ValueError('split drift')
    folds=[(tr[a],tr[b]) for a,b in StratifiedGroupKFold(n_splits=5,shuffle=True,random_state=SEED).split(x[tr],y[tr],g[tr])]
    if sorted(np.concatenate([v for _,v in folds]))!=sorted(tr):raise ValueError('OOF coverage invalid')
    for a,b in folds:verify_split(a,b,g)
    lock(out,seed=SEED,inputs=meta,torch=torch.__version__,architecture=sha(first.st.__file__),first=sha(first.__file__),
        protocol="5-fold group OOF for calibration, train pool only. FPR<=3%, highest pooled OOF F1. No tuning after freeze. No test.",
        validation=va.tolist(),folds=[v.tolist() for _,v in folds],linear=LINEAR)
    oof={};folds_half=[]
    for i,(a,b) in enumerate(folds):
        p=fit(x,ids,y,a,b,out/f'fold{i}',SEED+10*i)
        fixed={k:metrics(y[b],values,.5) for k,values in p.items()}
        folds_half.append(fixed)
        save(out/f'fold{i}'/'fixed.json',fixed)
        for k,v in p.items():oof.setdefault(k,np.full(len(y),np.nan))[b]=v
        print('FOLD',i,len(a),len(b),{k:m['f1'] for k,m in fixed.items()},flush=True)
    calibration={}
    for k,a in oof.items():
        if not np.isfinite(a[tr]).all() or np.isfinite(a[va]).any():raise ValueError('OOF leakage')
        cut=select_threshold(y[tr],a[tr])
        calibration[k]=dict(threshold=cut,metrics=metrics(y[tr],a[tr],cut))
    best=max(calibration,key=lambda k:calibration[k]['metrics']['f1'])
    save(out/'selection.json',dict(choice=best,calibration=calibration,
        fold_summary_fixed_half={k:summary([a[k] for a in folds_half]) for k in calibration}))
    result=fit(x,ids,y,tr,va,out/"refit",SEED+50)
    file=prev/'refit'/'original.bin'
    if sha(file)!=json.loads((prev/'refit'/'weights.json').read_bytes())['original']:raise ValueError('baseline')
    baseline=first.predict(first.read_binary(file),ids,va)
    cut=calibration[best]['threshold']
    save(out/'freeze.json',dict(selection=sha(out/'selection.json'),checkpoint_manifest=sha(out/'refit'/'weights.json'),
        comparison=sha(file),choice=best,threshold=cut))
    print("FROZEN",best,cut,sha(out/'freeze.json'),flush=True)
    old=baseline>=.5;candidate=result[best]>=cut
    report=dict(seconds=time.monotonic()-start,selected=best,threshold=cut,
        baseline=metrics(y[va],baseline,.5),candidate=metrics(y[va],result[best],cut),
        corrected=int(((old!=y[va])&(candidate==y[va])).sum()),regressions=int(((old==y[va])&(candidate!=y[va])).sum()),
        paired_95_percentile_delta=paired(y[va],old,candidate,g[va]),
        alternatives={k:metrics(y[va],p,calibration[k]['threshold']) for k,p in result.items()},
        deployment="NO: validation reused for development. No independent test. Do not pick a different candidate on this validation.")
    save(out/"report.json",report);print("FINAL",best,report['candidate'],flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--out',type=Path,required=True)
    main(p.parse_args().out)
