"""시험 모듈 밖 assert 헬퍼 — 루트 conftest가 `register_assert_rewrite`로 등록한다."""

from __future__ import annotations

from typing import Any

import httpx

PROBLEM_KEYS = {"type", "title", "status", "detail", "instance"}


def assert_problem(
    response: httpx.Response, status: int, code: str, *, extra: set[str] | None = None
) -> dict[str, Any]:
    """RFC 9457 5필드(SPEC §3.4)·`application/problem+json`·`type` = 코드."""
    assert response.status_code == status, response.text
    assert response.headers["content-type"].startswith("application/problem+json")
    body = response.json()
    assert set(body) == PROBLEM_KEYS | (extra or set())
    assert body["type"] == code
    assert body["status"] == status
    assert body["instance"] == response.request.url.path
    assert isinstance(body["detail"], str)
    assert body["detail"]
    return body


def assert_snapshot_keys(snapshot: dict[str, Any]) -> None:
    """스냅샷 키 집합(SPEC §3.3 표). null은 `deadlineAt`·`resetsAt`만."""
    assert set(snapshot) == {"chatId", "nextSeq", "deadlineAt", "pollAfterMs", "last", "quota"}
    last = snapshot["last"]
    status = last["status"]
    if status in ("queued", "running"):
        assert set(last) == {"seq", "status"}
        assert snapshot["deadlineAt"] is not None
    elif status == "succeeded":
        assert set(last) == {"seq", "status", "result"}
        assert set(last["result"]) == {"status", "candidates", "canSubmit", "turn"}
        assert snapshot["deadlineAt"] is None
    else:
        assert status in ("failed", "timed_out")
        assert set(last) == {"seq", "status", "error"}
        assert set(last["error"]) == {"code"}
        assert snapshot["deadlineAt"] is None
    assert set(snapshot["quota"]) == {"remaining", "resetsAt"}
    _assert_no_null(snapshot, allowed={"deadlineAt", "resetsAt"})


def _assert_no_null(value: Any, *, allowed: set[str], key: str | None = None) -> None:
    if isinstance(value, dict):
        for k, v in value.items():
            _assert_no_null(v, allowed=allowed, key=k)
    elif isinstance(value, list):
        for v in value:
            _assert_no_null(v, allowed=allowed, key=key)
    elif value is None:
        assert key in allowed, f"null 필드 {key}"
