"""Strictly compare the replay, ignoring only elapsed durations and host paths."""
import json
from pathlib import Path
from expanding_common import sha,save

a=Path("qa15")
b=Path('qa15-replay/qa15')
def obj(f):return json.loads(f.read_bytes())
def clean(d):
    if isinstance(d,dict):
        return {key:clean(v) for key,v in d.items() if key not in ("seconds","refit_seconds")}
    if isinstance(d,list):return list(map(clean,d))
    return d
def check(x,msg):
    if not x:raise ValueError("INVALID "+msg)

def main():
    reports=['sms/report.json','sms/selection.json','sms2/report.json','sms2/selection.json',
        'sms3/report.json','sms3/freeze.json','qr/expanding/report.json','qr/expanding/selection.json',
        'qr/cycle2/report.json','qr/cycle2/freeze.json','url/report.json','url2/report.json']
    reports.extend('url/window%d.json'%i for i in range(4))
    for file in reports:
        check(clean(obj(a/file))==clean(obj(b/file)),file)
    files=[]
    for ext in ('*.pt','*.joblib','*.bin'):
        files+=[p.relative_to(a) for p in a.rglob(ext) if p.parent!=a/'export']
    for f in files:
        check(sha(a/f)==sha(b/f),str(f))
    print("matching result files",len(reports),"matching model/feature files",len(files))
    for f in sorted(a.glob("*.exit")):
        print(f.name,f.read_text(encoding="utf-8-sig").strip())
    for rel in ('sms3','sms2','sms','url','url2','qr/cycle2','qr/expanding'):
        for d in (a,b):
            check(sha(d/rel/'protocol.json')==(d/rel/'protocol.sha256').read_text().strip(),rel)
    # Old Android artifacts + split sources; don't silently accept deployment.
    for line in (a/"before.txt").read_text(encoding="utf-16").splitlines():
        digest,path=line.split(" ",1)
        check(sha(path).upper()==digest,"original drift "+Path(path).name)
    print("original Android raw model, source splits and pre-run backup hashes unchanged")
    result=dict(reports=reports,weights={str(f):sha(a/f) for f in files},deployment=False)
    save(a/"reproduced.json",result)
if __name__=='__main__':main()
