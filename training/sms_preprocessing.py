"""Offline SMS preprocessing shared by Android parity and validation tools."""
import re
import unicodedata

REVIEW_THRESHOLD = -0.15


def prepare(text):
    masked = ''.join('•' if unicodedata.category(c) == 'Nd' else c for c in text)
    return re.sub('•+', '[NUMBER]', masked)
