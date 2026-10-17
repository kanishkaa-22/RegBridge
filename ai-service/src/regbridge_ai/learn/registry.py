"""Model versions on disk (REGBRIDGE_AI_MODEL_DIR, git-ignored): <dir>/registry.json plus one JSON file per model.
Statuses: champion (in use), retired (an earlier champion), rejected (a challenger that didn't beat the champion).
No champion yet = version 0 (cold start). A model trained on one data kind is never used on the other."""
import json
from pathlib import Path

from regbridge_ai.rank.model import LinearModel


class DataKindMismatch(ValueError):
    pass


class Registry:
    def __init__(self, directory: Path):
        self.dir = Path(directory)
        self.file = self.dir / "registry.json"

    def entries(self) -> list[dict]:
        if not self.file.exists():
            return []
        return json.loads(self.file.read_text(encoding="utf-8"))["versions"]

    def next_number(self) -> int:
        return 1 + max((int(e["version"].split("+")[0]) for e in self.entries()), default=0)

    def champion(self) -> LinearModel | None:
        entry = next((e for e in self.entries() if e["status"] == "champion"), None)
        return LinearModel.load(self.dir / entry["file"]) if entry else None

    def add(self, model: LinearModel, entry: dict, promote: bool) -> None:
        entries = self.entries()
        if promote:
            for e in entries:
                if e["status"] == "champion":
                    e["status"] = "retired"
        file = f"model-{model.version.split('+')[0]}.json"
        model.save(self.dir / file)
        entries.append({**entry, "version": model.version, "file": file,
                        "status": "champion" if promote else "rejected"})
        self.dir.mkdir(parents=True, exist_ok=True)
        self.file.write_text(json.dumps({"versions": entries}, indent=2) + "\n", encoding="utf-8")


def check_data_kind(model: LinearModel, data_kind: str) -> None:
    """A model trained on synthetic data must never rank real data (and the reverse)."""
    if model.trained_on not in ("none", data_kind):
        raise DataKindMismatch(f"model {model.version} was trained on {model.trained_on} data; this backend holds "
                               f"{data_kind} data. Train a model on {data_kind} decisions (or use the cold start).")
