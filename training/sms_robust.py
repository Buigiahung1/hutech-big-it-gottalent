"""Round 3, after development errors: deal with invisible formatting and clipped previews.
Only train-fold augmentation. Do not read any test. No publication as a fraud model.
"""
from pathlib import Path
import json,re,unicodedata,argparse,time
import numpy as np
from scipy.sparse import hstack
from scipy.special import expit
from sklearn.feature_extraction.text import HashingVectorizer,TfidfTransformer
from sklearn.pipeline import make_pipeline
from sklearn.model_selection import StratifiedGroupKFold
from sklearn.svm import LinearSVC
import joblib
from expanding_common import sha,lock,save,metrics,select_threshold,verify_split,components
from sms_cycle2 import first,unaccent,paired

SEED=61412
GRID=(0.,.25,.5)
def clean(text):
    return first.normalized(''.join(c for c in text if unicodedata.category(c)!='Cf'))

def template(s):return re.sub('[^a-z0-9]+','',unaccent(s))
def forms(s):return {s,template(s)}
def augment(s,blocked=frozenset()):
    # Never transform a validation example into a training row.
    return sorted({s[:n].strip() for n in (60,80,120) if len(s)>n+8 and
                   not forms(s[:n].strip()).intersection(blocked)})

def perturb(s):return re.sub(r'(?<=\w)(?=\w)','\u200b',s)
def build(x,y,tr,va):
    # Only exclude overlapping train variants; never move validation or copy its labels.
    blocked=set().union(*(forms(x[j]) for j in np.concatenate([tr,va])))
    candidates={}
    for i in tr:
        for v in augment(x[i],blocked):
            candidates.setdefault(template(v),[]).append((v,i))
    items=[entries[0] for entries in candidates.values() if len(entries)==1]
    # Match augmented strings against validation templates using exactly the same similarity criterion.
    check=[template(x[i]) for i in va]+[template(s) for s,_ in items]
    groups=components(check,check)
    forbidden=set(groups[:len(va)])
    kept=[item for i,item in enumerate(items) if groups[i+len(va)] not in forbidden]
    if any(forms(v)&blocked for v,_ in kept):raise ValueError('augmentation leaked')
    return list(x[tr])+[v for v,_ in kept],np.r_[y[tr],np.array([y[i] for _,i in kept],dtype=int)]

def train(text,labels,weight):
    pipes=[];vectors=[]
    for name,analyzer,gram,values in [('letters','char',(2,5),text),
                ('folded','char_wb',(3,5),list(map(unaccent,text))),('words','word',(1,2),text)]:
        p=make_pipeline(HashingVectorizer(analyzer=analyzer,ngram_range=gram,n_features=131072,
                        alternate_sign=False,norm=None),TfidfTransformer(sublinear_tf=True))
        vectors.append(p.fit_transform(values));pipes.append(p)
    # Fix class weights on original training data, not augmented frequencies.
    orig=labels[weight==1]
    cw={k:len(orig)/(2*sum(orig==k)) for k in (0,1)}
    m=LinearSVC(C=1,dual=True,max_iter=4000,class_weight=cw,random_state=SEED)
    return pipes,m.fit(hstack(vectors,format='csr'),labels,sample_weight=weight)

def score(model,raw):
    pipes,m=model
    text=[clean(v) for v in raw]
    mat=hstack([p.transform(rows) for p,rows in zip(pipes,[text,list(map(unaccent,text)),text])],format='csr')
    result=expit(m.decision_function(mat))
    # A blank preview is an abstention, not evidence for either class.
    if any(not s for s in text):raise ValueError('empty preview: report as unverified')
    return result

def main(out):
    start=time.monotonic()
    original,_,y,original_groups,tr,va,meta=first.grouped(Path("qa02"))
    x=np.array([clean(s) for s in original])
    joined=np.r_[tr,va]
    newgroups=components([template(s) for s in x[joined]],original_groups[joined])
    g=np.full(len(y),-1);g[joined]=newgroups
    fit=tr[~np.isin(g[tr],g[va])]
    verify_split(fit,va,g)
    folds=[(fit[a],fit[b]) for a,b in StratifiedGroupKFold(n_splits=5,shuffle=True,random_state=SEED).split(x[fit],y[fit],g[fit])]
    for a,b in folds:verify_split(a,b,g)
    lock(out,inputs=meta,train=fit.tolist(),validation=va.tolist(),folds=[b.tolist() for _,b in folds],
        seed=SEED,weights=GRID,protocol="fresh grouped OOF, symmetric clean and 80-char macro-F1; constrain clean FPR first then penalize clipped FPR. Fit no IDF across folds. Development only.")
    pred={k:np.full((2,len(x)),np.nan) for k in GRID}
    for f,(a,b) in enumerate(folds):
        full,targets=build(x,y,a,np.r_[b,va])
        for weight in GRID:
            size=len(full) if weight else len(a)
            model=train(full[:size],targets[:size],np.r_[np.ones(len(a)),np.full(size-len(a),weight)])
            pred[weight][0,b]=score(model,x[b])
            pred[weight][1,b]=score(model,[s[:80] for s in x[b]])
            file=out/f'fold{f}-{weight}.joblib'
            joblib.dump(model,file,compress=3)
            print('FOLD',f,len(a),size,len(b),weight,sha(file),flush=True)
    plans=[]
    for w,pp in pred.items():
        if not np.isfinite(pp[:,fit]).all() or np.isfinite(pp[:,va]).any():raise ValueError("OOF leakage")
        for cut in np.arange(35,86,1)/100.:
            m,n=[metrics(y[fit],p[fit],float(cut)) for p in pp]
            if m['fpr']<=.03:
                plans.append(dict(weight=w,cut=float(cut),clean=m,clipped=n,
                    objective=(m['f1']+n['f1'])/2-max(0,n['fpr']-.03)))
    if not plans:raise ValueError('no candidate')
    plan=max(plans,key=lambda r:r['objective'])
    full,targets=build(x,y,fit,va)
    size=len(full) if plan['weight'] else len(fit)
    model=train(full[:size],targets[:size],np.r_[np.ones(len(fit)),np.full(size-len(fit),plan['weight'])])
    file=out/'candidate.joblib';joblib.dump(model,file,compress=3)
    save(out/'freeze.json',dict(choice=plan,all_viable=plans,hash=sha(file),train_count=len(fit),augmented_count=size-len(fit)))
    print('FROZEN',plan,sha(out/'freeze.json'),flush=True)
    cut=plan['cut']
    data=original[va]
    trials={'unchanged':data,'without_diacritics':[unaccent(s) for s in data],
        'zero_width_between_letters':[perturb(s) for s in data],
        'notification_first_80_chars':[s[:80] for s in data],
        'punctuation_spacing':[re.sub(r'[^\w\s]+',' ',s) for s in data],
        'no_digit_or_link_markers':[re.sub(r'\b(number|link|0)\b',' ',s) for s in data]}
    result={}
    for name,values in trials.items():
        p=score(model,values)
        result[name]=metrics(y[va],p,cut)
        print(name,result[name],flush=True)
    short=np.array([len(s)<=60 for s in data])
    p=score(model,data)
    result['short']=metrics(y[va][short],p[short],cut)
    if not np.array_equal(p,score(model,trials['zero_width_between_letters'])):raise ValueError('zero-width regression')
    save(out/'report.json',dict(scores=result,seconds=time.monotonic()-start,
        caution="Development-only regression after inspecting prior failures. Block promotion until a fresh independent source is available."))

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--out',type=Path,required=True)
    main(p.parse_args().out)
