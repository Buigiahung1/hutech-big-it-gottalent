"""Export the trusted local sklearn model for the dependency-free Android JVM scorer."""
import gzip
import struct
import sys
import joblib

source, target = sys.argv[1:3]
pipeline = joblib.load(source)
vectorizer, classifier = pipeline.steps[0][1], pipeline.steps[1][1]
assert vectorizer.analyzer == "char" and vectorizer.ngram_range == (3, 5)
assert vectorizer.sublinear_tf and vectorizer.norm == "l2" and vectorizer.lowercase
assert len(classifier.classes_) == 2 and list(classifier.classes_) == [0, 1]
rows = sorted(vectorizer.vocabulary_.items(), key=lambda row: row[1])
with gzip.GzipFile(filename=target, mode="wb", mtime=0) as out:
    out.write(b"UTHSMS01")
    out.write(struct.pack(">Id", len(rows), float(classifier.intercept_[0])))
    for term, idx in rows:
        encoded = term.encode("utf-8")
        out.write(struct.pack(">H", len(encoded)))
        out.write(encoded)
        out.write(struct.pack(">dd", float(vectorizer.idf_[idx]), float(classifier.coef_[0, idx])))
print(f"Exported {len(rows)} features to {target}")
