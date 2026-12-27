"""Chronological, split calibration. Never fit or calibrate with the next window."""
import argparse,datetime,json,time,math
import numpy as np
from pathlib import Path
from sklearn.ensemble import ExtraTreesClassifier
from sklearn.feature_extraction.text import HashingVectorizer,TfidfTransformer
from sklearn.pipeline import make_pipeline
from sklearn.svm import LinearSVC
from scipy.special import expit
import joblib
import url_expanding as u
from expanding_common import verify_split,lock,metrics,sha,save,gap_windows,select_threshold

SEED=8827
CAL=["2021-06-01","2021-07-01","2021-11-01","2022-01-01"]
def features(h):
    # Use only characters in the hostname. Protocol, www, path & source omitted.
    stem=h.split(".")[0]
    return u.shape(h)+[sum(c.isdigit() for c in h)/len(h),h.count('-')/len(h),
        len(stem),len(set(stem))/len(stem),sum(c in "aeiou" for c in stem)/len(stem),
        sum(c.isdigit() for c in stem),len(h.split('.')[-1])]
def main(out,psl):
    start=time.monotonic()
    base=Path('qa15/url')
    old=json.loads((base/'protocol.json').read_bytes())
    archive=Path('qa02/phishvn.zip')
    if sha(base/'protocol.json')!=(base/'protocol.sha256').read_text() or sha(archive)!=old['archive'] or sha(psl)!=old['psl'] or sha(u.__file__)!=old['script']:
        raise ValueError('drift')
    data,_=u.rows(archive,u.PSL(psl))
    dates,g,h,y,sources=map(np.array,zip(*data))
    split=list(gap_windows(dates,list(map(u.ordinal,u.EDGES)),u.GAP))
    plans=[]
    for i,(prior,va) in enumerate(split):
        if prior.tolist()!=old['windows'][i]['train'] or va.tolist()!=old['windows'][i]['val']:raise ValueError('split drift')
        begin=u.ordinal(CAL[i])
        train=prior[dates[prior]<begin-u.GAP]
        calibration=prior[dates[prior]>=begin]
        for a,b in [(train,calibration),(train,va),(calibration,va)]:
            verify_split(a,b,g)
            if dates[a].max()+u.GAP>=dates[b].min():raise ValueError('gap')
        if any(len(set(y[ids]))!=2 for ids in [train,calibration]):raise ValueError('single class')
        plans.append(dict(fit=train.tolist(),cal=calibration.tolist(),eval=va.tolist()))
    lock(out,seed=SEED,base=sha(base/'protocol.json'),dates=CAL,windows=plans,
         protocol="Same dates as previous development run. Fixed 7-day gaps before calibration and evaluation. No refit after calibration, no test. Select max calibration F1 subject to empirical FPR <= 3%.")
    results=[]
    for i,plan in enumerate(plans):
        tr,ca,va=[np.array(idx) for idx in plan.values()]
        shape=np.array([features(host) for host in h])
        svm=make_pipeline(HashingVectorizer(analyzer='char',ngram_range=(2,5),n_features=65536,
                alternate_sign=False,norm=None),TfidfTransformer(sublinear_tf=True),
                LinearSVC(C=1,dual=True,class_weight='balanced',random_state=SEED))
        forest=ExtraTreesClassifier(n_estimators=128,min_samples_leaf=3,class_weight='balanced',
                                   n_jobs=1,random_state=SEED)
        svm.fit(h[tr],y[tr]);forest.fit(shape[tr],y[tr])
        def scores(ix):
            p=expit(svm.decision_function(h[ix]))
            q=forest.predict_proba(shape[ix])[:,1]
            return dict(svm=p,forest=q,average=(p+q)/2)
        calibration=scores(ca)
        thresholds={k:select_threshold(y[ca],v) for k,v in calibration.items()}
        candidates={k:metrics(y[ca],v,thresholds[k]) for k,v in calibration.items()}
        pick=max(candidates,key=lambda k:candidates[k]['f1'])
        file=out/f'fold{i}.joblib'
        joblib.dump((svm,forest),file,compress=3)
        save(out/f'freeze{i}.json',dict(choice=pick,thresholds=thresholds,models=sha(file),
             calibration=candidates,negatives=int((y[ca]==0).sum())))
        current=scores(va)
        report=dict(start=u.EDGES[i],n_fit=len(tr),n_cal=len(ca),n_eval=len(va),selection=pick,
             previous=json.loads((base/f'window{i}.json').read_bytes())['selected'],
             candidate=metrics(y[va],current[pick],thresholds[pick]),
             by_source={s:metrics(y[va][sources[va]==s],current[pick][sources[va]==s],thresholds[pick]) for s in set(sources[va])})
        results.append(report)
        print(i,pick,report['candidate'],flush=True)
    save(out/'report.json',dict(windows=results,seconds=time.monotonic()-start,
        note="These windows are development data. Date cuts designed after source audit. No unbiased next-period estimate."))
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--out',type=Path,required=True);p.add_argument('--psl',type=Path,required=True)
    args=p.parse_args();main(args.out,args.psl)
