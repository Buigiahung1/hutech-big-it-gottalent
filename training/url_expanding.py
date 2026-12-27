"""Date-ordered URL development stress test. Uses PhishVN url_train.csv only."""
from pathlib import Path
import csv,io,re,zipfile,ipaddress,collections,datetime,argparse,time,math
from urllib.parse import urlsplit
import numpy as np
from sklearn.feature_extraction.text import HashingVectorizer,TfidfTransformer
from sklearn.linear_model import LogisticRegression
from sklearn.svm import LinearSVC
from sklearn.preprocessing import StandardScaler
from sklearn.pipeline import make_pipeline,FeatureUnion
from scipy.special import expit
import joblib
from expanding_common import sha,lock,components,metrics,summary,gap_windows,select_threshold,verify_split,save

SEED=1442
EDGES=["2021-09-01","2021-11-01","2022-09-01","2023-01-01","2026-01-01"]
GAP=7
def ordinal(d):return datetime.date.fromisoformat(d).toordinal()
def ascii_host(h):
    return h.lower().strip('.').encode('idna').decode('ascii')
def host(u):
    try:
        h=urlsplit(u.strip() if '://' in u else '//'+u.strip()).hostname
        if not h:return None
        h=ascii_host(h)
        if h.startswith('www.'):h=h[4:]
        return h if '.' in h and len(h)<=253 and re.fullmatch('[a-z0-9.-]+',h) and '..' not in h else None
    except (ValueError,UnicodeError):return None

class PSL:
    def __init__(self,path):
        self.rules=set()
        with zipfile.ZipFile(path) as z:
            for name in z.namelist():
                for row in z.read(name).splitlines():
                    if not row:continue
                    rule=row[1:].decode('utf8')
                    prefix='!' if rule.startswith('!') else '*.' if rule.startswith('*.') else ''
                    self.rules.add(prefix+ascii_host(rule[len(prefix):]))
        if 'com.vn' not in self.rules or self.group('sub.example.com.vn')!='example.com.vn':
            raise ValueError("invalid PSL")
    def group(self,h):
        try:return str(ipaddress.ip_network(h+'/24',strict=False))
        except ValueError:pass
        parts=h.split('.'); suffix=1
        for n in range(1,len(parts)+1):
            tail='.'.join(parts[-n:])
            if '!'+tail in self.rules:suffix=n-1;break
            if tail in self.rules:suffix=max(suffix,n)
            if '*.'+tail in self.rules and n<len(parts):suffix=max(suffix,n+1)
        return '.'.join(parts[-(suffix+1):])

def shape(h):
    counts=collections.Counter(h); length=len(h)
    return [length,h.count('.'),h.count('-'),sum(c.isdigit() for c in h),max(map(len,h.split('.'))),
            int('xn--' in h), -sum(v/length*math.log2(v/length) for v in counts.values())]

def rows(archive,psl):
    counts=collections.Counter(); allrows=[]
    with zipfile.ZipFile(archive) as z:
        with z.open("data/splits/url_train.csv") as f:
            for row in csv.DictReader(io.TextIOWrapper(f,encoding="utf-8-sig")):
                if row['split']!='train':raise ValueError("unexpected input partition")
                if row['tier'] not in ('gold','silver') or row['is_llm']!='0':continue
                try:dt=datetime.datetime.strptime(row["collected_at"],"%d/%m/%Y").date().toordinal()
                except ValueError:counts['missing_date']+=1;continue
                h=host(row['url'])
                if not h:counts['invalid_host']+=1;continue
                if row['label'] not in ('phishing','benign'):raise ValueError("unknown label")
                allrows.append((dt,row['id'],h,int(row['label']=='phishing'),row['source']))
    # Chronological first observation only. Never consult a future label or
    # remove an earlier training row because its domain reappears later.
    allrows.sort(key=lambda row:row[:2])
    data=[]; prior=set();prior_templates=set();near_index=collections.defaultdict(list)
    for dt,_,h,y,source in allrows:
        g=psl.group(h)
        template=re.sub(r'[\d-]+','#',g)
        grams=set(template[i:i+4] for i in range(len(template)-3)) or {template}
        if g in prior:counts['repeated_domain']+=1;continue
        prior.add(g)
        if template in prior_templates:counts['repeated_template']+=1;continue
        prior_templates.add(template)
        prefix=sorted(grams)[:len(grams)-(4*len(grams)+4)//5+1]
        near=any(5*len(grams&x)>=4*len(grams|x) for a in prefix for x in near_index[a])
        for a in prefix:near_index[a].append(grams)
        if near:counts['near_prior']+=1;continue
        data.append((dt,g,h,y,source))
    return data,dict(counts)

def main(out,pslpath):
    start=time.monotonic()
    archive=Path('qa02/phishvn.zip')
    if sha(archive)!='308351e9d0c0fca13a81f2f63524a7dee08ccba6c775848d125b3da5525d0ab5':
        raise ValueError('source drift')
    data,rejections=rows(archive,PSL(pslpath))
    dates,g,h,y,sources=map(np.array,zip(*data))
    split=list(gap_windows(dates,list(map(ordinal,EDGES)),GAP))
    for tr,va in split:verify_split(tr,va,g)
    counts={s:np.bincount(y[sources==s],minlength=2).tolist() for s in set(sources)}
    variants=['host_lr','host_svm','shape_lr','host_lr_balanced']
    lock(out,seed=SEED,archive=sha(archive),psl=sha(pslpath),exclusions=rejections,
        boundaries=EDGES,gap_days=GAP,source_class_counts=counts,features="host only; no scheme/www/path/source",
        variants=variants,windows=[dict(train=tr.tolist(),val=va.tolist()) for tr,va in split],
        selection="Window 1 fixed 0.5. Later: threshold and model chosen only with PREVIOUS predictions and labels already observable before the gap. No test.")
    print('preflight',len(data),rejections,counts,flush=True)
    past={k:[] for k in variants};oof=[];reports=[]
    for i,(tr,va) in enumerate(split):
        if len(np.unique(y[tr]))<2:raise ValueError("single-class training")
        thresholds={k:.5 for k in variants}
        selected=variants[0]
        earlier=[j for j,idx in enumerate(oof) if dates[idx]<ordinal(EDGES[i])-GAP]
        if earlier:
            truth=y[np.array(oof)[earlier]]
            if len(np.unique(truth))==2:
                scores={}
                for k in variants:
                    prev=np.array(past[k])[earlier]
                    thresholds[k]=select_threshold(truth,prev)
                    scores[k]=metrics(truth,prev,thresholds[k])['f1']
                selected=max(scores,key=scores.get)
        save(out/f'plan{i}.json',dict(thresholds=thresholds,selected=selected,n_past=len(earlier)))
        fold=dict(start=EDGES[i],end_exclusive=EDGES[i+1],n_train=len(tr),n_val=len(va),
            train_max=datetime.date.fromordinal(int(dates[tr].max())).isoformat(),
            val_min=datetime.date.fromordinal(int(dates[va].min())).isoformat(),models={},selected=selected)
        for k in variants:
            if k=='shape_lr':
                values=np.array([shape(a) for a in h])
                estimator=make_pipeline(StandardScaler(),LogisticRegression(C=1,max_iter=1000,random_state=SEED))
            else:
                values=h
                linear=LinearSVC(C=1,dual=True,random_state=SEED) if k=='host_svm' else LogisticRegression(
                    C=2,solver='liblinear',random_state=SEED,class_weight='balanced' if k.endswith('balanced') else None)
                estimator=make_pipeline(HashingVectorizer(analyzer="char",ngram_range=(3,5),norm=None,
                    alternate_sign=False,n_features=65536),TfidfTransformer(sublinear_tf=True),linear)
            est=estimator.fit(values[tr],y[tr])
            p=expit(est.decision_function(values[va]))
            past[k].extend(p)
            f=out/f'{i}-{k}.joblib';joblib.dump(est,f,compress=3)
            fold['models'][k]=dict(hash=sha(f),fixed=metrics(y[va],p,.5),threshold=thresholds[k],
                adaptive=metrics(y[va],p,thresholds[k]),by_source={s:metrics(y[va][sources[va]==s],p[sources[va]==s],thresholds[k]) for s in set(sources[va])})
        oof.extend(va)
        reports.append(fold);save(out/f'window{i}.json',fold)
        print(i,len(tr),len(va),selected,fold['models'][selected]['adaptive'],flush=True)
    save(out/'report.json',dict(seconds=time.monotonic()-start,
        mean_fixed={k:summary([r['models'][k]['fixed'] for r in reports]) for k in variants},
        adaptive=summary([r['models'][r['selected']]['adaptive'] for r in reports]),
        caveat='No deployment: source determines class. No valid two-class source holdout. Dates are collection not incident timestamps.'))
if __name__=="__main__":
    parser=argparse.ArgumentParser();parser.add_argument('--out',type=Path,required=True)
    parser.add_argument('--psl',type=Path,required=True)
    args=parser.parse_args();main(args.out,args.psl)
