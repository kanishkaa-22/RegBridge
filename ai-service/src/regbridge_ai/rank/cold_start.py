"""Version 0: hand-set weights, used until a trained model beats it (no labels needed).

Reasoning, not fitted to any data: meaning (emb_cover, the requirement's sentences on average) carries most weight;
keywords (BM25) and insurance terms (glossary) support it; artifact types are neutral (nothing is known yet); a
requirement written for this line helps, one that excludes it nearly rules it out; agreeing figures help a little,
conflicting ones count clearly against approval (approved = addresses AND complies), so a conflicting pair
only reaches the reviewer through the conflict rule, with that reason stated. Raw features (mean 0, scale 1).
"""
from regbridge_ai.rank.features import FEATURE_SCHEMA, FEATURES
from regbridge_ai.rank.model import LinearModel

WEIGHTS = {
    "emb_cover": 9.0,
    "bm25": 3.0,
    "glossary": 3.0,
    "line_fit": 2.0,
    "exclusion": -6.0,
    "qty_agree": 0.5,
    "qty_conflict": -3.0,
}
INTERCEPT = -11.0


def cold_start_model(embedder_name: str, threshold: float) -> LinearModel:
    return LinearModel(
        version=f"0+cold.{embedder_name}.{FEATURE_SCHEMA}",
        features=list(FEATURES),
        mean=[0.0] * len(FEATURES),
        scale=[1.0] * len(FEATURES),
        coef=[WEIGHTS.get(f, 0.0) for f in FEATURES],
        intercept=INTERCEPT,
        threshold=threshold,
        trained_on="none",
    )
