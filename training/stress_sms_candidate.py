"""No tuning. Evaluate fixed development candidate on masked structural perturbations."""
from pathlib import Path
import json, re, numpy as np, joblib
from scipy.sparse import hstack
from scipy.special import expit
from expanding_common import sha, metrics, save
import sms_cycle2 as cycle

def main():
    run=Path('qa15/sms2')
    freeze=run/'freeze.json'
    if sha(freeze)!='24121111eb8f5a4e8ffa8c814450a9e782d4c2bbc3c9e040e511044357ee8c83':
        raise ValueError('unrecognized experiment')
    config=json.loads(freeze.read_bytes())
    manifest=run/'refit/weights.json'
    if sha(manifest)!=config['checkpoint_manifest']:raise ValueError('drift')
    weights=json.loads(manifest.read_bytes())
    def load(key):
        name=key+'.joblib';f=run/'refit'/name
        if sha(f)!=weights[name]:raise ValueError('hash failed')
        return joblib.load(f)
    x,_,y,g,train,valid,_=cycle.first.grouped(Path('qa02'))
    text=x[valid];truth=y[valid]
    clf=load(config['choice']);threshold=config['threshold']
    pipes=[load(k) for k in ('letters','folded','words')]
    def score(seq):
        mat=hstack([p.transform(d) for p,d in zip(pipes,[seq,[cycle.unaccent(r) for r in seq],seq])],format='csr')
        return expit(clf.decision_function(mat))
    original=score(text)
    if metrics(truth,original,threshold)!=json.loads((run/'report.json').read_bytes())['candidate']:
        raise ValueError('cannot reproduce baseline')
    out=dict(threshold=threshold,selection_sha=sha(freeze),note='Development diagnostics only; not independent test. No raw texts logged.',stress={},length={})
    for name,fn in [
        ('unchanged',lambda t:t),('without_diacritics',cycle.unaccent),
        ('zero_width_between_letters',lambda t:re.sub(r'(?<=\w)(?=\w)','\u200b',t)),
        ('punctuation_spacing',lambda t:re.sub(r'[^\w\s]+',' ',t)),
        ('notification_first_80_chars',lambda t:t[:80]),
        ('no_digit_or_link_markers',lambda t:re.sub(r'\b(number|link|0)\b',' ',t))]:
        changed=[fn(t) for t in text]
        affected=np.array([a!=b for a,b in zip(text,changed)])
        probs=score(changed)
        pred,old=probs>=threshold,original>=threshold
        m=metrics(truth,probs,threshold)
        out['stress'][name]=dict(scores=m,affected=int(affected.sum()),
            switched=int((pred!=old).sum()),extra_misses=int(((truth==1)&old&~pred).sum()),
            extra_false_alarms=int(((truth==0)&~old&pred).sum()))
        print(name,m['n'],m['tp'],m['fn'],m['fp'],round(m['f1'],5),round(m['recall'],5),round(m['fpr'],5))
    sizes=np.array(list(map(len,text)))
    for name,mask in [('short_1_60',sizes<=60),('medium_61_160',(sizes>60)&(sizes<=160)),('long_161_plus',sizes>160)]:
        if mask.any():out['length'][name]=metrics(truth[mask],original[mask],threshold)
    save(Path('qa15/stress.json'),out)
if __name__=='__main__':main()
