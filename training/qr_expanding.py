"""CPU QR localization on synthetic development data, no Android export, no test access."""
from pathlib import Path
import argparse, json, time,io,hashlib
import numpy as np
import torch
from torch.nn import functional as F
import qr_yolo as q
from expanding_common import sha,lock,save,verify_split

SEED=73215
STAGES=(512,1024,1280)
CANDIDATES={"plain":(.003,14,0.),"contrast":(.003,16,.15),"longer":(.002,22,.08)}

def train(data,labels,cfg,seed):
    torch.manual_seed(seed)
    net=q.make_model()
    lr,epochs,contrast=CANDIDATES[cfg]
    opt=torch.optim.AdamW(net.parameters(),lr=lr)
    start=time.monotonic()
    for e in range(epochs):
        net.train();losses=[]
        if cfg!="plain" and e==int(epochs*.72):
            opt.param_groups[0]["lr"]*=.25
        for ids in torch.randperm(len(data)).split(48):
            x,y=data[ids],labels[ids]
            if contrast:
                # Jitter only fitting images. Never move labels or augment validation.
                x=((x-.5)*(1.-contrast*torch.rand(len(x),1,1,1))+.5+
                   .02*torch.randn_like(x)).clamp(0,1)
            out=net(x)
            obj,logit=y[:,0],out[:,0]
            err=(logit.sigmoid()-obj).abs()
            conf=(F.binary_cross_entropy_with_logits(logit,obj,reduction="none")*
                  (1+6*obj)*err.square()).sum()/len(ids)
            reg=(F.smooth_l1_loss(out[:,1:],y[:,1:],reduction="none",beta=.15)*obj[:,None]).sum()/obj.sum().clamp_min(1)
            loss=conf+3*reg
            opt.zero_grad(set_to_none=True);loss.backward();opt.step()
            losses.append(float(loss.detach()))
        print(cfg,len(data),e+1,float(np.mean(losses)),flush=True)
    return net.eval(),time.monotonic()-start

def evaluate(net,pair):
    return {str(k):float(v) if k not in ('tp','fp','fn') else int(v) for k,v in q.evaluate(net,pair).items()}

def main(out):
    torch.set_num_threads(2);torch.set_num_interop_threads(1)
    torch.use_deterministic_algorithms(True)
    base=Path("qa12/yolo")
    if sha(base/"manifest.json")!="328b5a289c267fd9ce8ddb4fbfb621a16ead9fd972d829935b003a0b4169984a":
        raise ValueError("manifest drift")
    meta=json.loads((base/"manifest.json").read_bytes())
    if sha(q.__file__)!=meta["script_sha256"]:raise ValueError("code drift")
    old=base/"best.pt"
    if sha(old)!="568777d3641c2d292e6f9ba80998d9b7281b3c5161be1e4be31c5103bac4d2f9":raise ValueError("baseline drift")
    seen=set();pairs={};hashes={}
    for split in ("train","validation"):
        path=base/(split+".npz")
        hashes[split]=sha(path)
        with np.load(path,allow_pickle=False) as source:
            x=source["images"];y=source["labels"]
        s=meta['splits'][split]
        if q.sha(x.tobytes())!=s["image_sha256"] or q.sha(y.tobytes())!=s["label_sha256"]:
            raise ValueError("split drift")
        for img in x:
            # Also catch exact contrast inversions without counting any image twice.
            key=min(q.sha(img.tobytes()),q.sha((255-img).tobytes()))
            if key in seen:raise ValueError("INVALID duplicate")
            seen.add(key)
        pairs[split]=(torch.from_numpy(x[:,None]).float()/255,torch.from_numpy(y))
    x,y=pairs['train']
    rand=np.random.default_rng(SEED)
    order=rand.permutation(len(x))
    lock(out,synthetic=True,dates=False,train_order=order.tolist(),inputs=hashes,seed=SEED,
         net=sha(q.__file__),baseline=sha(old),stages=STAGES,grid=CANDIDATES,torch=torch.__version__,
         protocol="independent generated scenes, unique incl. inversion. Expanding train from scratch, select mean F1 on next nonoverlapping training blocks. Last validation used previously; not a test.")
    hist={k:[] for k in CANDIDATES}
    for i,(n,end) in enumerate(zip(STAGES,STAGES[1:]+(len(order),))):
        tr,va=order[:n],order[n:end]
        verify_split(tr,va,np.arange(len(order)))
        for cfg in CANDIDATES:
            net,seconds=train(x[tr],y[tr],cfg,SEED+i)
            m=evaluate(net,(x[va],y[va]))
            ck=out/f"{i}-{cfg}.pt"
            torch.save(net.state_dict(),ck)
            record=dict(train=n,validation=len(va),seconds=seconds,sha=sha(ck),scores=m)
            save(ck.with_suffix(".json"),record);hist[cfg].append(m["f1"])
            print("FOLD",i,cfg,record,flush=True)
    mean={name:float(np.mean(a)) for name,a in hist.items()}
    choice=max(mean,key=mean.get)
    save(out/"selection.json",dict(choice=choice,fold_f1=hist,means=mean,sd={k:float(np.std(v,ddof=1)) for k,v in hist.items()}))
    net,sec=train(x,y,choice,SEED)
    ck=out/"candidate.pt";torch.save(net.state_dict(),ck)
    prev=q.make_model()
    prev.load_state_dict(torch.load(old,map_location="cpu",weights_only=True))
    baseline=evaluate(prev,pairs["validation"])
    current=evaluate(net,pairs["validation"])
    report=dict(baseline=baseline,candidate=current,refit_seconds=sec,choice=choice,hash=sha(ck),
                note="Previously seen synthetic validation only. No promotion or test.")
    save(out/"report.json",report);print("FINAL",report,flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--out",type=Path,required=True)
    main(p.parse_args().out)
