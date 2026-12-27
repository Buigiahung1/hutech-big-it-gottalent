"""A second, predeclared experiment. No access to QR test files or Android assets."""
import argparse,json,time
from pathlib import Path
import numpy as np
import torch
import qr_yolo as q
import qr_expanding as prev
from expanding_common import sha,lock,save

SEED=85612
def predict(net,x):
    net.eval()
    with torch.no_grad():return torch.cat([net(b) for b in x.split(48)]).numpy()

def count(scores,y,threshold):
    tp=fp=fn=negfp=neg=0
    for image,truth in zip(scores,y):
        kept=[]
        for pos in np.argsort(-image[0].ravel(),kind='stable'):
            j,i=divmod(int(pos),q.GRID)
            if image[0,j,i]<np.log(threshold/(1-threshold)):break
            box=q.rect(image[:,j,i],i,j)
            if all(q.iou(box,b)<q.NMS for b in kept):kept.append(box)
            if len(kept)==3:break
        cells=np.argwhere(truth[0]>0)
        if len(cells)>1:raise ValueError("expected zero or one target")
        if not len(cells):
            neg+=1;negfp+=int(bool(kept));fp+=len(kept);continue
        j,i=map(int,cells[0])
        hit=int(any(q.iou(q.rect(truth[:,j,i],i,j),b)>=.5 for b in kept))
        tp+=hit;fp+=len(kept)-hit;fn+=1-hit
    return dict(tp=tp,fp=fp,fn=fn,f1=2*tp/max(1,2*tp+fp+fn),precision=tp/max(1,tp+fp),
        recall=tp/max(1,tp+fn),negatives=neg,negative_images_flagged=negfp,image_fpr=negfp/neg)

def main(out):
    start=time.monotonic()
    torch.set_num_threads(2);torch.set_num_interop_threads(1)
    torch.use_deterministic_algorithms(True);q.cv2.setNumThreads(1)
    base=Path('qa12/yolo')
    old=base/'best.pt'
    if sha(old)!='568777d3641c2d292e6f9ba80998d9b7281b3c5161be1e4be31c5103bac4d2f9':raise ValueError('old')
    if sha(q.__file__)!='91f8aef8cc4cae8e297cb026ac9422806a510659b99302627831f1d876064b10':raise ValueError('generator')
    manifest=json.loads((base/'manifest.json').read_bytes())
    pairs={};hashes={};known=set()
    for name,n,seed in [('train',1536,None),('validation',256,None),('additional',1536,SEED),
                        ('sealed',960,SEED+1)]:
        if seed is None:
            with np.load(base/(name+'.npz'),allow_pickle=False) as d:x,y=d['images'],d['labels']
        else:x,y=q.generate('cycle2-'+name,n,seed)
        hashes[name]=dict(image_sha256=q.sha(x.tobytes()),label_sha256=q.sha(y.tobytes()),n=len(y),seed=seed)
        if seed is None and any(hashes[name][k]!=manifest['splits'][name][k] for k in ('image_sha256','label_sha256')):
            raise ValueError('source drift')
        for img in x:
            k=min(q.sha(img.tobytes()),q.sha((255-img).tobytes()))
            if k in known:raise ValueError('duplicate')
            known.add(k)
        pairs[name]=torch.from_numpy(x[:,None]).float()/255,y
    steps=(1024,1792,2432,3072)
    thresholds=[.1,.15,.2,.25,.3,.35,.4,.45,.5,.55,.6,.65,.7]
    idx=np.random.default_rng(SEED+2).permutation(3072)
    lock(out,protocol="Synthetic only. Same generator; extra train scenes. Choose threshold with OOF only. One evaluation after freeze. Never upgrade automatically.",
         seed=SEED,inputs=hashes,baseline=sha(old),order=idx.tolist(),sizes=steps,thresholds=thresholds,
         generator=sha(q.__file__),trainer=sha(prev.__file__),torch=torch.__version__,cv2=q.cv2.__version__,
         config=prev.CANDIDATES['longer'])
    x=torch.cat([pairs[k][0] for k in ('train','additional')])[idx]
    y=np.concatenate([pairs[k][1] for k in ('train','additional')])[idx]
    predictions=[]
    for i,(left,right) in enumerate(zip(steps,steps[1:])):
        net,secs=prev.train(x[:left],torch.from_numpy(y[:left]),'longer',SEED+10+i)
        pred=predict(net,x[left:right]);predictions.append(pred)
        file=out/f'fold{i}.pt'
        torch.save(net.state_dict(),file)
        m=count(pred,y[left:right],.6)
        save(out/f'fold{i}.json',dict(n_train=left,n_eval=right-left,seconds=secs,metrics=m,weights=sha(file)))
        print("FOLD",i,m,flush=True)
    pooled=np.concatenate(predictions)
    grid=[dict(threshold=t,**count(pooled,y[steps[0]:],t)) for t in thresholds]
    viable=[v for v in grid if v["image_fpr"]<=.03]
    if not viable:raise ValueError("FPR constraint unsatisfied on OOF")
    cut=max(viable,key=lambda v:(v["f1"],v["recall"],v["threshold"]))['threshold']
    net,secs=prev.train(x,torch.from_numpy(y),'longer',SEED+20)
    file=out/'candidate.pt';torch.save(net.state_dict(),file)
    save(out/'freeze.json',dict(checkpoint=sha(file),cutoff=cut,calibration=grid,seconds=secs))
    print("FROZEN",cut,sha(out/'freeze.json'),flush=True)
    original=q.make_model();original.load_state_dict(torch.load(old,map_location='cpu',weights_only=True))
    result={}
    for split in ('validation','sealed'):
        features,truth=pairs[split]
        result[split]=dict(original=count(predict(original,features),truth,.6),
                            candidate=count(predict(net,features),truth,cut))
    save(out/'report.json',dict(seconds=time.monotonic()-start,results=result,
        limitation="Synthetic scene holdout only; not Zalo, QR decode, fraud or independent source evaluation."))
    print("FINAL",result,flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--out',type=Path,required=True)
    main(p.parse_args().out)
