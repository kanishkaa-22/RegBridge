"""Sentence embeddings: the real model (fastembed, ONNX on CPU) and a deterministic stand-in for tests."""
import hashlib
from typing import Protocol

import numpy as np

from regbridge_ai.text.normalize import terms


class Embedder(Protocol):
    name: str

    def embed(self, texts: list[str]) -> np.ndarray:
        """One L2-normalised row per text, so a dot product is the cosine similarity."""


class FastEmbedEmbedder:
    """BAAI/bge-small-en-v1.5 (or another fastembed model). Downloaded once into the cache, then offline."""

    def __init__(self, model_name: str, cache_dir: str, threads: int):
        from fastembed import TextEmbedding   # imported here: tests never load the real model
        self.name = model_name.split("/")[-1].removesuffix("-en-v1.5")   # "bge-small"
        self._model = TextEmbedding(model_name=model_name, cache_dir=cache_dir, threads=threads)
        self._cache: dict[str, np.ndarray] = {}

    def embed(self, texts: list[str]) -> np.ndarray:
        missing = list(dict.fromkeys(t for t in texts if t not in self._cache))
        if missing:
            for text, vector in zip(missing, self._model.embed(missing, batch_size=64)):
                self._cache[text] = _normalise(np.asarray(vector, dtype=np.float64))
        return np.vstack([self._cache[t] for t in texts]) if texts else np.zeros((0, 1))


class HashingEmbedder:
    """Deterministic stand-in for tests: stemmed words and word pairs hashed into a fixed-size vector (blake2b, not
    Python's salted hash), so texts sharing words are similar. No model, no network."""

    name = "hashing"

    def __init__(self, dim: int = 512):
        self.dim = dim

    def embed(self, texts: list[str]) -> np.ndarray:
        rows = np.zeros((len(texts), self.dim))
        for i, text in enumerate(texts):
            ts = terms(text)
            for feature in ts + [a + " " + b for a, b in zip(ts, ts[1:])]:
                h = int.from_bytes(hashlib.blake2b(feature.encode("utf-8"), digest_size=8).digest(), "big")
                rows[i, h % self.dim] += 1.0
            rows[i] = _normalise(rows[i])
        return rows if texts else np.zeros((0, self.dim))


def _normalise(v: np.ndarray) -> np.ndarray:
    n = np.linalg.norm(v)
    return v / n if n > 0 else v
