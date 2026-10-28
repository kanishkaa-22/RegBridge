"""The backend over HTTP: the only way this service reads or writes RegBridge data."""
from typing import Any

import httpx

PAGE_SIZE = 100   # the backend's maximum page size


class BackendError(Exception):
    """A non-2xx answer; carries the Problem Details (RFC 9457) the backend sent."""

    def __init__(self, status: int, problem: dict[str, Any] | None, path: str):
        self.status = status
        self.problem = problem or {}
        detail = self.problem.get("detail") or self.problem.get("title") or "no details"
        super().__init__(f"{path}: HTTP {status}: {detail}")


class BackendClient:
    def __init__(self, base_url: str, api_key: str | None = None, timeout: float = 30.0,
                 transport: httpx.BaseTransport | None = None):
        # the service account's API key on every request (the backend answers no anonymous request)
        headers = {"X-API-Key": api_key} if api_key else {}
        self._http = httpx.Client(base_url=base_url, headers=headers, timeout=timeout, transport=transport)

    def close(self) -> None:
        self._http.close()

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()

    # ---------------- reads ----------------

    def environment(self) -> dict:
        """GET /api/environment: which environment the backend is (dataKind from its database)."""
        response = self._http.get("/api/environment")
        self._check(response, "/api/environment")
        return response.json()

    def products(self) -> list[dict]:
        return self._all("/api/products")

    def requirements(self, current: bool = True) -> list[dict]:
        return self._all("/api/requirements", {"current": str(current).lower()})

    def artifacts(self) -> list[dict]:
        """Every artifact version with body and attributes."""
        return self._all("/api/artifacts", {"includeBody": "true"})

    def mappings(self) -> list[dict]:
        """Every mapping, any status (to know which pairs already exist)."""
        return [m for status in ("pending", "approved", "rejected") for m in self._all("/api/mappings", {"status": status})]

    def confirmed_not_applicable(self) -> list[dict]:
        """Active confirmed not-applicable decisions (the backend skips these pairs)."""
        return self._all("/api/applicability", {"kind": "not_applicable", "status": "confirmed", "active": "true"})

    def training_examples(self) -> list[dict]:
        return self._all("/api/training-examples")

    def training_not_applicable(self) -> list[dict]:
        return self._all("/api/training-examples/not-applicable")

    def suggestion_runs(self) -> list[dict]:
        return self._all("/api/suggestion-runs")

    def document_pages(self, document_id: str, from_page: int | None = None, to_page: int | None = None) -> list[dict]:
        """A stored document's extracted text, page by page (pageNumber, textSource, text), optionally from..to."""
        params = {key: value for key, value in (("from", from_page), ("to", to_page)) if value is not None}
        return self._all(f"/api/documents/{document_id}/pages", params)

    # ---------------- writes ----------------

    def submit_run(self, body: dict) -> tuple[int, dict]:
        """POST /api/suggestion-runs: (201, result) for a new run, (200, original run) for an idempotent retry."""
        response = self._http.post("/api/suggestion-runs", json=body)
        self._check(response, "/api/suggestion-runs")
        return response.status_code, response.json()

    def create_import(self, body: dict) -> dict:
        """POST /api/imports as the AI service: a pending, ai_suggested import batch that a reviewer decides (201)."""
        response = self._http.post("/api/imports", json=body)
        self._check(response, "/api/imports")
        return response.json()

    # ---------------- helpers ----------------

    def _all(self, path: str, params: dict | None = None) -> list[dict]:
        """Every page of a paged list, in the backend's order."""
        items, page = [], 0
        while True:
            response = self._http.get(path, params={**(params or {}), "page": page, "size": PAGE_SIZE})
            self._check(response, path)
            body = response.json()
            items.extend(body["items"])
            if not body["hasNext"]:
                return items
            page += 1

    @staticmethod
    def _check(response: httpx.Response, path: str) -> None:
        if response.is_success:
            return
        try:
            problem = response.json()
        except ValueError:
            problem = None
        raise BackendError(response.status_code, problem, path)
