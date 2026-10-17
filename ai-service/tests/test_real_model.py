"""Opt-in (pytest -m model): the real embedding model on the seed. Needs the model in the cache
(regbridge-ai download-model); runs offline. Pins the cold-start suggestions for the seed as of 2026-10-17."""
from pathlib import Path

import pytest

from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.suggest import suggest

CACHE = Path(__file__).resolve().parent.parent / ".cache"

pytestmark = pytest.mark.model


@pytest.fixture(scope="module")
def embedder():
    if not CACHE.exists():
        pytest.skip("embedding model not downloaded (regbridge-ai download-model)")
    from regbridge_ai.retrieve.embedder import FastEmbedEmbedder
    return FastEmbedEmbedder("BAAI/bge-small-en-v1.5", str(CACHE), 4)


def test_cold_start_suggestions_on_the_seed(seed_catalog, embedder):
    model = cold_start_model(embedder.name, 0.5)
    suggestions = suggest(seed_catalog, FeatureBuilder(seed_catalog, embedder), model, top_k=3, retrieve_k=20)
    got = {(s.candidate.requirement.section, s.candidate.artifact.code, s.reason, s.flags) for s in suggestions}
    assert got == {
        ("Para 3.2", "CVP-W01", "threshold", ()),
        ("Regulation 14(5)", "CGL-G01", "threshold", ()),
        ("Regulation 8(4)", "ECP-S01", "threshold", ()),
        ("Regulation 11(1)", "CGL-G02", "conflict", ("unit_mismatch: 3 working days vs 3 days (acknowledge)",)),
    }


def test_the_seed_cgl_g02_pair_scores_low_with_its_flag(seed_catalog, embedder):
    model = cold_start_model(embedder.name, 0.5)
    shown = suggest(seed_catalog, FeatureBuilder(seed_catalog, embedder), model, top_k=3, retrieve_k=20,
                    include_existing=True)
    cgl_g02 = next(s for s in shown if s.candidate.artifact.code == "CGL-G02"
                   and s.candidate.requirement.section == "Regulation 11(3)")
    assert cgl_g02.flags == ("number_mismatch: 15 days vs 14 days",)
    assert cgl_g02.probability < 0.5
