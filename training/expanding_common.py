"""Shared development-only evaluation and append-only run evidence."""
import hashlib,json,sys,platform,time
from collections import defaultdict
from pathlib import Path
import numpy as np
import sklearn
from sklearn.metrics import average_precision_score,roc_auc_score

def sha(p):return hashlib.sha256(Path(p).read_bytes()).hexdigest()

def save(file,data):
    with Path(file).open("x",encoding="utf8") as f:
        json.dump(data,f,indent=2,allow_nan=False,ensure_ascii=False)
        f.write("\n")

def lock(out,**kwargs):
    out.mkdir(parents=True,exist_ok=False)
    save(out/"protocol.json",dict(command=sys.argv,python=sys.version,platform=platform.platform(),
        numpy=np.__version__,sklearn=sklearn.__version__,common=sha(__file__),script=sha(sys.argv[0]),
        start_utc=time.strftime("%Y-%m-%dT%H:%M:%SZ",time.gmtime()),scope="development only",**kwargs))
    digest=sha(out/"protocol.json")
    (out/"protocol.sha256").write_text(digest,encoding="ascii")
    print("LOCKED",digest,flush=True)

def components(text,keys):
    """Exact keys + transitive 4-gram Jaccard >= 0.8. No fitted vocabulary."""
    if len(text)!=len(keys):raise ValueError("misaligned")
    parents=list(range(len(text)))
    def root(i):
        while i!=parents[i]:
            parents[i]=parents[parents[i]]
            i=parents[i]
        return i
    def union(a,b):
        a,b=root(a),root(b)
        parents[max(a,b)]=min(a,b)
    groups={}; index=defaultdict(list)
    for i,(s,k) in enumerate(zip(text,keys)):
        union(i,groups.setdefault(k,i))
        grams=set(s[j:j+4] for j in range(len(s)-3)) or {s}
        checked=set()
        for piece in sorted(grams)[:len(grams)-(4*len(grams)+4)//5+1]:
            for j,g in index[piece]:
                if j in checked:continue
                checked.add(j)
                if 5*min(len(g),len(grams))<4*max(len(g),len(grams)):continue
                if 5*len(g&grams)>=4*len(g|grams):union(i,j)
            index[piece].append((i,grams))
    return [root(i) for i in range(len(text))]

def verify_split(train,val,groups):
    if not len(train) or not len(val):raise ValueError("empty fold")
    if set(groups[i] for i in train)&set(groups[i] for i in val):raise ValueError("INVALID group leakage")

def gap_windows(dates,edges,gap):
    for a,b in zip(edges,edges[1:]):
        fit=np.flatnonzero(dates<a-gap)
        val=np.flatnonzero((dates>=a)&(dates<b))
        if len(fit) and len(val) and max(dates[fit])+gap>=min(dates[val]):raise ValueError("INVALID chronology")
        yield fit,val

def metrics(y,p,t):
    y=np.asarray(y);p=np.asarray(p)
    if y.shape!=p.shape or not len(y) or not np.isfinite(p).all() or not np.isin(y,[0,1]).all():
        raise ValueError("invalid classification arrays")
    pred=p>=t
    tn,fp,fn,tp=[int(((pred==i)&(y==j)).sum()) for j in (0,1) for i in (0,1)]
    def ratio(a,b):return a/b if b else None
    two=bool((tn+fp) and (tp+fn))
    return dict(n=len(y),tn=tn,fp=fp,fn=fn,tp=tp,precision=ratio(tp,tp+fp),
        recall=ratio(tp,tp+fn),f1=ratio(2*tp,2*tp+fp+fn),fpr=ratio(fp,tn+fp),fnr=ratio(fn,fn+tp),
        average_precision=float(average_precision_score(y,p)) if two else None,
        roc_auc=float(roc_auc_score(y,p)) if two else None)

def select_threshold(y,p,budget=.03):
    if len(set(y))!=2:raise ValueError("calibration requires both classes")
    # Fixed grid. Never silently relax the FPR budget if no useful point remains.
    grid=np.arange(1,101,dtype=float)/100
    grid=np.append(grid,1.000001)
    pred=np.asarray(p)[:,None]>=grid
    tp=pred[y==1].sum(0); fp=pred[y==0].sum(0)
    f1=2*tp/(tp+fp+(y==1).sum())
    ok=fp<=(y==0).sum()*budget
    pos=max(np.flatnonzero(ok),key=lambda i:(f1[i],tp[i],-fp[i],-abs(grid[i]-.5)))
    return float(grid[pos])

def summary(rows):
    result={}
    for k in ("f1","recall","fpr","precision","average_precision","roc_auc"):
        v=[r[k] for r in rows if r[k] is not None]
        result[k]=dict(mean=float(np.mean(v)) if v else None,sd=float(np.std(v,ddof=1)) if len(v)>1 else None,folds=len(v))
    return result
