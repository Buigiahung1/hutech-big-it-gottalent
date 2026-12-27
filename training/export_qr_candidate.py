"""Export an isolated QY01 candidate; no writes to Android source or old weights."""
import argparse, json, time
import numpy as np
from pathlib import Path
import torch
import qr_yolo as q
from expanding_common import sha, lock, save

@torch.no_grad()
def main(source,out):
    torch.set_num_threads(2)
    freeze=json.loads((source/'freeze.json').read_bytes())
    if sha(source/'freeze.json')!="ba76c0a8c94eb67d8fe7864f0e870138d9b3373514eb6d3cbd5869475e2059b5":
        raise ValueError("not the locked candidate")
    ck=source/'candidate.pt'
    if sha(ck)!=freeze['checkpoint']:raise ValueError("weight drift")
    lock(out,checkpoint=sha(ck),cutoff=freeze['cutoff'],torch=torch.__version__,arch=sha(q.__file__))
    net=q.make_model()
    net.load_state_dict(torch.load(ck,map_location='cpu',weights_only=True))
    net.eval()
    blob=bytearray(b'QY01')
    layers=[]
    for i in range(0,len(net),3):
        conv=net[i]
        if i+1<len(net):conv=torch.nn.utils.fusion.fuse_conv_bn_eval(conv,net[i+1])
        for a in (conv.weight,conv.bias):blob.extend(a.numpy().astype('>f4').tobytes())
        layers.append(conv)
        if i+1<len(net):layers.append(torch.nn.ReLU())
    if len(blob)!=43520:raise ValueError('shape')
    x=np.arange(128*128)
    signal=torch.from_numpy(((x*37+(x//128)*53)%256).astype('float32')).reshape(1,1,128,128)/255
    ref=net(signal)
    torch.testing.assert_close(torch.nn.Sequential(*layers).eval()(signal),ref,atol=.0001,rtol=.0001)
    model=out/'candidate.bin'
    model.write_bytes(blob)
    (out/'reference.f32').write_bytes(ref.numpy().astype('>f4').tobytes())
    report=dict(candidate=sha(model),reference=sha(out/'reference.f32'),cutoff=freeze['cutoff'],
        warning="Not a drop-in replacement: production Android currently uses threshold 0.60.")
    save(out/'metadata.json',report);print(report)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--source",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    a=p.parse_args();main(a.source,a.out)
