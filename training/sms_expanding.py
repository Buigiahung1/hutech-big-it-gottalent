"""Expanding, stratified group development experiment. Does NOT access any test file."""
from pathlib import Path
import argparse,random,re,unicodedata,time,struct
import numpy as np
import torch
from torch import nn
from scipy.special import expit
from sklearn.feature_extraction.text import HashingVectorizer,TfidfTransformer
from sklearn.model_selection import StratifiedGroupKFold
from sklearn.linear_model import LogisticRegression
from sklearn.svm import LinearSVC
from sklearn.pipeline import make_pipeline
import joblib
import sms_transformer as st
from expanding_common import components,verify_split,sha,metrics,summary,select_threshold,lock,save

SEED=42017
CONFIGS={"original":(17,.005,1.6,.15,0.),"regularized":(15,.004,1.4,.25,.07),
         "recall":(18,.004,2.1,.22,.04)}
def normalized(s):
    s=unicodedata.normalize("NFKC",s).casefold()
    s=re.sub(r"\S+@\S+|(?:https?://|www\.)\S+"," link ",s)
    return re.sub(r"\s+"," ",re.sub(r"\d+","0",s)).strip()

def grouped(dev):
    data,meta=st.load(dev)
    if meta['source_sha256']!={
        "train":"9461a23fbc7de1b5392b1456706caabfd3cee652b57dc01293f305ac2b5848b5",
        "validation":"6fb9419875ebbc1f56b571921809ccef2808095ba1e01edb048a2985d994d574",
        "index":"bbbba4df1ab2a116cb8f57c67d01d414d372d7b2d0cb393c585735f4a9175f9d"}:
        raise ValueError("source drift")
    index=st.read_rows(dev/"sms-clean/indices.csv")
    text=[];sources=set()
    for split in ("train","validation"):
        rows={int(v["source_row"]):v for v in st.read_rows(dev/"rebuilt"/(split+".csv"))}
        for v in index:
            if v["part"]!=split:continue
            r=rows[int(v["source_row"])]
            if split=="train" and st.tokens(r["text"]) in {x for x,_ in data["validation"]}:continue
            text.append(r["text"]);sources.add(r["source_url"])
    ids,y=zip(*(data["train"]+data["validation"]))
    if [st.tokens(s) for s in text]!=list(ids):raise ValueError("misaligned data")
    # Accent/case/number-invariant template graph plus token-equivalent groups.
    x=np.array([normalized(s) for s in text])
    templates=[re.sub(r"[^a-z0-9]+","",unicodedata.normalize("NFKD",s.replace("đ","d"))) for s in x]
    groups=np.array(components(templates,ids))
    n=len(data["train"]);val=np.arange(n,len(y))
    tr=np.flatnonzero(~np.isin(groups[:n],groups[val]))
    verify_split(tr,val,groups)
    meta.update(sources=len(sources),date_available=False,extra_quarantine=int(n-len(tr)),
        train_after=len(tr),development_validation=len(val),groups_after=len(set(groups[tr])))
    return x,torch.tensor(ids),np.array(y),groups,tr,val,meta

def read_binary(path):
    b=path.read_bytes()
    m=st.TinyTransformer()
    if b[:24]!=st.binary(m)[:24]:raise ValueError("bad header")
    values=np.frombuffer(b[24:],dtype=">f4").astype(np.float32)
    offset=0
    with torch.no_grad():
        for p in m.parameters():
            p.copy_(torch.from_numpy(values[offset:offset+p.numel()]).view_as(p));offset+=p.numel()
    if offset!=len(values) or not np.isfinite(values).all():raise ValueError("weights")
    return m.eval()

def train_net(ids,y,tr,config,seed):
    epochs,lr,weight,drop,mask=CONFIGS[config]
    torch.manual_seed(seed)
    model=st.TinyTransformer()
    model.dropout.p=drop
    opt=torch.optim.AdamW(model.parameters(),lr=lr)
    lossfn=nn.BCEWithLogitsLoss(pos_weight=torch.tensor(weight))
    labels=torch.tensor(y,dtype=torch.float32)
    for e in range(epochs):
        total=0.
        for b in torch.tensor(tr)[torch.randperm(len(tr))].split(48):
            batch=ids[b]
            if mask:
                batch=batch.masked_fill((batch>=4)&(torch.rand(batch.shape)<mask),0)
            opt.zero_grad(set_to_none=True)
            loss=lossfn(model(batch),labels[b])
            loss.backward();nn.utils.clip_grad_norm_(model.parameters(),1.);opt.step()
            total+=float(loss.detach())*len(b)
        print("epoch",config,seed,e+1,total/len(tr),flush=True)
    return model.eval()

def predict(model,ids,val):
    with torch.no_grad():return model(ids[val]).sigmoid().numpy().astype(float)

def fit(x,ids,y,tr,val,out,seed):
    out.mkdir(); preds={}; hashes={}
    for name,est in [('lr',LogisticRegression(C=4,class_weight='balanced',solver='liblinear',random_state=seed)),
                     ('svm',LinearSVC(C=1,class_weight='balanced',dual=True,random_state=seed))]:
        # Fixed hashed features; no raw vocabulary saved and IDF fit inside each fold.
        model=make_pipeline(HashingVectorizer(analyzer="char",ngram_range=(3,5),norm=None,
            n_features=131072,alternate_sign=False),TfidfTransformer(sublinear_tf=True),est)
        model.fit(x[tr],y[tr])
        preds[name]=expit(model.decision_function(x[val]))
        path=out/(name+'.joblib')
        joblib.dump(model,path,compress=3);hashes[name]=sha(path)
    for name in CONFIGS:
        model=train_net(ids,y,tr,name,seed)
        path=out/(name+'.bin')
        path.write_bytes(st.binary(model))
        hashes[name]=sha(path)
        preds[name]=predict(read_binary(path),ids,val)
    preds['mean_attention']=np.mean([preds[k] for k in CONFIGS],axis=0)
    preds['blend']=.55*preds['svm']+.45*preds['mean_attention']
    save(out/'weights.json',hashes)
    return preds

def main(out):
    start=time.monotonic()
    torch.set_num_threads(2);torch.use_deterministic_algorithms(True)
    torch.manual_seed(SEED);random.seed(SEED);np.random.seed(SEED)
    x,ids,y,groups,tr,val,meta=grouped(Path("qa02"))
    old=Path("project/zalo-app/src/main/res/raw/sms_transformer.bin")
    if sha(old)!="d4d21d81089ef20c16b4ac0d0d00012dfff8e8a3d224d48386c746db3d9af304":raise ValueError("baseline drift")
    splitter=StratifiedGroupKFold(n_splits=6,shuffle=True,random_state=SEED)
    blocks=[tr[b] for _,b in splitter.split(x[tr],y[tr],groups[tr])]
    if len(set(np.concatenate(blocks)))!=len(tr):raise ValueError("split")
    for i,block in enumerate(blocks):verify_split(block,np.concatenate(blocks[:i]+blocks[i+1:]+[val]),groups)
    lock(out,seed=SEED,inputs=meta,base=sha(old),torch=torch.__version__,encoder=sha(st.__file__),
        folds=[b.tolist() for b in blocks],val=val.tolist(),configs=CONFIGS,
        protocol="no timestamp; 2 initial blocks, then 4 expanding folds, fresh fit, labels from training pool only. Aggregate OOF threshold <=3% FPR, select max F1. Single development comparison after freeze. No test.")
    print(meta,flush=True)
    history=[];oof={};targets=[]
    for i in range(2,len(blocks)):
        train=np.concatenate(blocks[:i]); v=blocks[i]
        verify_split(train,v,groups)
        preds=fit(x,ids,y,train,v,out/f"fold{i-1}",SEED+i)
        fold={k:metrics(y[v],p,.5) for k,p in preds.items()}
        history.append(fold);targets.extend(y[v])
        for k,p in preds.items():oof.setdefault(k,[]).extend(p)
        save(out/f"fold{i-1}"/"results.json",dict(train=len(train),val=len(v),metrics=fold))
        print('fold',i-1,len(train),len(v),{k:m['f1'] for k,m in fold.items()},flush=True)
    truth=np.array(targets);thresholds={};cal={}
    for k,raw in oof.items():
        p=np.array(raw)
        thresholds[k]=select_threshold(truth,p)
        cal[k]=metrics(truth,p,thresholds[k])
    choice=max(cal,key=lambda k:(cal[k]['f1'],cal[k]['recall'],-cal[k]['fpr']))
    save(out/'selection.json',dict(choice=choice,thresholds=thresholds,oof_calibration=cal,
        fixed_half_fold_summary={k:summary([f[k] for f in history]) for k in oof}))
    print("FROZEN",choice,sha(out/'selection.json'),flush=True)
    final=fit(x,ids,y,tr,val,out/'refit',SEED)
    base=predict(read_binary(old),ids,val)
    all_scores={k:metrics(y[val],p,thresholds[k]) for k,p in final.items()}
    all_scores['packaged']=metrics(y[val],base,.5)
    all_scores['refit_original_fixed']=metrics(y[val],final['original'],.5)
    pred=final[choice]>=thresholds[choice]
    oldpred=base>=.5
    report=dict(seconds=time.monotonic()-start,selection=choice,threshold=thresholds[choice],metrics=all_scores,
        corrected=int(((oldpred!=y[val])&(pred==y[val])).sum()),
        regressions=int(((oldpred==y[val])&(pred!=y[val])).sum()),
        decision="NO PROMOTION: previously seen SMS spam development validation; no independent new test.")
    save(out/'report.json',report)
    print(report,flush=True)

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--out",type=Path,required=True)
    main(parser.parse_args().out)
