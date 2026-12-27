"""Validation-only experiment. Never accepts or opens a test dataset."""
import argparse
import hashlib
import json
from pathlib import Path
import sys

import joblib
import numpy as np
import pandas as pd
from sklearn.metrics import confusion_matrix

from train_sms_experiment import key, make_model

from sms_preprocessing import prepare


def measure(y, scores, known, threshold):
    # Abstentions are not silent negatives; missed positive abstentions count as FN.
    prediction = known & (scores >= threshold)
    tn, fp, fn, tp = map(int, confusion_matrix(y, prediction, labels=[0, 1]).ravel())
    return {'n': len(y), 'tp': tp, 'fp': fp, 'fn': fn, 'tn': tn,
            'abstentions': int((~known).sum()),
            'precision': tp / (tp + fp) if tp + fp else 0,
            'recall': tp / (tp + fn) if tp + fn else 0,
            'f1': 2 * tp / (2 * tp + fp + fn) if 2 * tp + fp + fn else 0,
            'fpr': fp / (fp + tn) if fp + tn else 0}


def run(train_path, validation_path, output):
    if output.exists():
        raise ValueError('Refusing to overwrite experiment output')
    train = pd.read_csv(train_path, encoding='utf-8-sig')
    val = pd.read_csv(validation_path, encoding='utf-8-sig')
    for frame in (train, val):
        if not {'text', 'label', 'group_id'}.issubset(frame.columns):
            raise ValueError('Expected text,label,group_id')
        if frame.text.isna().any() or set(frame.label.unique()) != {0, 1}:
            raise ValueError('Expected nonempty text and both binary labels')
    if set(train.group_id) & set(val.group_id):
        raise ValueError('Train/validation group overlap')
    # Check duplicates after actual runtime masking, not only raw text.
    train_keys = set(train.text.map(prepare).map(key))
    overlap = val.text.map(prepare).map(key).isin(train_keys)
    clean = val.loc[~overlap].copy()
    if clean.empty:
        raise ValueError('No non-overlapping validation rows')
    prepared = clean.text.map(prepare)
    thresholds = [-0.30, -0.20, -0.15, -0.10, -0.05, 0.0, 0.05, 0.10, 0.15, 0.20]
    experiments = {}
    models = {}
    for name, texts in [('raw_train', train.text), ('masked_train', train.text.map(prepare))]:
        model = make_model('linear_svm_balanced')
        model.fit(texts, train.label)
        models[name] = model
        scores = model.decision_function(prepared)
        known = np.asarray(model[0].transform(prepared).getnnz(axis=1) > 0)
        for threshold in thresholds:
            experiments[f'{name}:{threshold}'] = measure(clean.label, scores, known, threshold)
    baseline = experiments['raw_train:-0.15']
    # Prefer candidates that improve at least one error count without worsening the other.
    eligible = [name for name, row in experiments.items()
                if row['fp'] <= baseline['fp'] and row['fn'] <= baseline['fn']
                and (row['fp'] < baseline['fp'] or row['fn'] < baseline['fn'])]
    selected = max(eligible, key=lambda name: (experiments[name]['f1'], -experiments[name]['fp'])) if eligible else None
    output.mkdir(parents=True)
    result = {'purpose': 'validation-only; no test read or claimed',
              'train_sha256': hashlib.sha256(train_path.read_bytes()).hexdigest(),
              'validation_sha256': hashlib.sha256(validation_path.read_bytes()).hexdigest(),
              'train_rows': len(train), 'validation_rows': len(val),
              'masked_duplicate_validation_rows_excluded': int(overlap.sum()),
              'baseline': baseline, 'experiments': experiments, 'selected': selected,
              'deployed': False,
              'limitations': ['Existing historical validation, not independent new test',
                             'Spam/scam share positive label; no Zalo accuracy claim',
                             'Selection on validation is optimistic; new independent test required',
                             'Supplied model unchanged; baseline refit on this train split only']}
    if selected:
        artifact = output / 'candidate.joblib'
        joblib.dump(models[selected.split(':')[0]], artifact, compress=3)
        result['candidate_sha256'] = hashlib.sha256(artifact.read_bytes()).hexdigest()
        result['candidate_threshold'] = float(selected.split(':')[1])
        result['after_validation'] = experiments[selected]
    (output / 'validation.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    print(json.dumps({k: result[k] for k in ('train_rows', 'validation_rows', 'masked_duplicate_validation_rows_excluded', 'baseline', 'selected', 'deployed')}))
    if selected:
        print(json.dumps(result['after_validation']))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--train', type=Path, required=True)
    parser.add_argument('--validation', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    run(args.train, args.validation, args.out)
