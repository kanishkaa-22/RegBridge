import math

import numpy as np

from regbridge_ai.retrieve.bm25 import BM25
from regbridge_ai.retrieve.embedder import HashingEmbedder
from regbridge_ai.text.glossary import coverage, glossary_terms


def test_bm25_matches_a_hand_computed_score():
    docs = [["grievanc", "resolv"], ["claim"], ["claim", "claim", "settl", "day"]]
    bm = BM25(docs, k1=1.5, b=0.75)
    # "grievanc" is in 1 of 3 documents: idf = ln((3 - 1 + 0.5) / (1 + 0.5) + 1); doc 0 has length 2, average 7/3
    idf = math.log(2.5 / 1.5 + 1)
    norm = 1.5 * (1 - 0.75 + 0.75 * 2 / (7 / 3))
    assert math.isclose(bm.score(["grievanc"], 0), idf * 1 * 2.5 / (1 + norm))
    assert bm.score(["grievanc"], 1) == 0.0
    assert bm.shared_terms(["claim", "settl", "x"], 2) == ["settl", "claim"]   # rarest first
    same_length = BM25([["claim", "claim"], ["claim", "settl"], ["day", "day"]])
    assert same_length.score(["claim"], 0) > same_length.score(["claim"], 1)   # term frequency counts
    longer = BM25([["claim"], ["claim", "a", "b", "c"], ["day"]])
    assert longer.score(["claim"], 0) > longer.score(["claim"], 1)             # a long document doesn't win by length


def test_bm25_rare_words_weigh_more_than_common_ones():
    bm = BM25([["premium", "grievanc"], ["premium"], ["premium"]])
    assert bm.score(["grievanc"], 0) > bm.score(["premium"], 0)


def test_hashing_embedder_is_deterministic_normalised_and_meaningful():
    e = HashingEmbedder()
    texts = ["Resolve every grievance within 14 days", "Resolve grievances within 15 days", "Hazardous goods are excluded"]
    a, b = e.embed(texts), e.embed(texts)
    assert np.array_equal(a, b)
    assert np.allclose(np.linalg.norm(a, axis=1), 1.0)
    assert a[0] @ a[1] > a[0] @ a[2]


def test_glossary_finds_terms_variants_and_phrases():
    assert glossary_terms("The insurer shall resolve every complaint") == {"grievance", "resolution"}
    assert "customer_information_sheet" in glossary_terms("a Customer Information Sheet in simple language")
    assert "customer_information_sheet" not in glossary_terms("customer sheet of information")   # phrase order
    assert "tax" in glossary_terms("show separately the goods and services tax and the stamp duty")


def test_glossary_coverage():
    assert coverage({"grievance", "resolution"}, {"grievance"}) == 0.5
    assert coverage(set(), {"grievance"}) == 0.0
