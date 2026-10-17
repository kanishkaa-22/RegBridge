"""Okapi BM25 keyword scoring (Robertson and Zaragoza): shared words count more when they are rare in the corpus,
and long documents don't win just by being long. Statistics come from the artifact texts only (no labels)."""
import math
from collections import Counter


class BM25:
    def __init__(self, documents: list[list[str]], k1: float = 1.5, b: float = 0.75):
        self.k1, self.b = k1, b
        self.doc_terms = [Counter(d) for d in documents]
        self.doc_len = [len(d) for d in documents]
        self.avg_len = (sum(self.doc_len) / len(documents)) if documents else 0.0
        df = Counter(t for d in documents for t in set(d))
        n = len(documents)
        # the "+1" variant keeps idf positive even for words in most documents
        self.idf = {t: math.log((n - f + 0.5) / (f + 0.5) + 1.0) for t, f in df.items()}

    def score(self, query: list[str], doc: int) -> float:
        tf, length = self.doc_terms[doc], self.doc_len[doc]
        total = 0.0
        for t in set(query):
            f = tf.get(t, 0)
            if f:
                norm = self.k1 * (1 - self.b + self.b * length / self.avg_len) if self.avg_len else self.k1
                total += self.idf[t] * f * (self.k1 + 1) / (f + norm)
        return total

    def shared_terms(self, query: list[str], doc: int, limit: int = 4) -> list[str]:
        """The query words in the document, rarest first (for the rationale)."""
        shared = set(query) & set(self.doc_terms[doc])
        return sorted(shared, key=lambda t: (-self.idf[t], t))[:limit]
