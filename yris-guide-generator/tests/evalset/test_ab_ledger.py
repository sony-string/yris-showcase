"""자막 줄거리 A/B 하네스 비용 장부 — 동시에 도는 단계가 서로의 지출·예약을 보는가.

후속 실측에서 사고 탐침과 줄거리 단계가 같은 장부를 각자 열고 돌았는데, 각자 시작할 때 읽은 누적만
보고 정지선을 쟀다. 그래서 한쪽이 쓴 돈을 다른 쪽이 못 봤다. 여기서는 장부 인스턴스 둘(= 서로 다른
단계)을 같은 파일에 열어, 예약·정산마다 파일을 다시 읽는지 확인한다. 실 LLM 호출은 없다.
"""

from __future__ import annotations

import json
import threading
from typing import TYPE_CHECKING

import pytest
from evalset.ab.subtitle_synopsis import common

if TYPE_CHECKING:
    from pathlib import Path


def _entry(cost: float) -> dict[str, object]:
    return {"stage": "test", "cost_usd": cost}


def test_ledger_reserve_after_other_stage_spent_refuses(tmp_path: Path) -> None:
    path = tmp_path / "ledger.jsonl"
    probe = common.Ledger(path, hard_stop_usd=1.0)
    synopsis = common.Ledger(path, hard_stop_usd=1.0)  # 탐침이 돈을 쓰기 전에 열렸다.

    probe.reserve(0.5)
    probe.settle(0.5, _entry(0.75))

    assert synopsis.spent == pytest.approx(0.75)
    with pytest.raises(common.BudgetExceeded):
        synopsis.reserve(0.25)  # 0.75 + 0.25 ≥ 1.0 — 시작 시점 누적(0)만 봤다면 통과했다.


def test_ledger_reserve_with_other_stage_in_flight_counts_it(tmp_path: Path) -> None:
    path = tmp_path / "ledger.jsonl"
    probe = common.Ledger(path, hard_stop_usd=1.0)
    synopsis = common.Ledger(path, hard_stop_usd=1.0)

    probe.reserve(0.625)
    with pytest.raises(common.BudgetExceeded):
        synopsis.reserve(0.5)
    probe.settle(0.625, _entry(0.125))
    synopsis.reserve(0.5)  # 예약이 풀리고 실측 0.125만 남았다.


def test_ledger_reserve_with_dead_process_reservation_ignores_it(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    path = tmp_path / "ledger.jsonl"
    ledger = common.Ledger(path, hard_stop_usd=1.0)
    ledger.reserved_path.write_text(json.dumps({"999999": 0.9}), encoding="utf-8")
    monkeypatch.setattr(common, "_pid_alive", lambda pid: pid != 999999)

    ledger.reserve(0.5)  # 죽은 프로세스의 예약 0.9는 영원히 안 풀리므로 세지 않는다.


def test_ledger_settle_cumulative_includes_other_stage(tmp_path: Path) -> None:
    path = tmp_path / "ledger.jsonl"
    first = common.Ledger(path, hard_stop_usd=5.0)
    second = common.Ledger(path, hard_stop_usd=5.0)

    first.reserve(0.5)
    first.settle(0.5, _entry(0.25))
    second.reserve(0.5)
    second.settle(0.5, _entry(0.5))

    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
    assert [row["cumulative_usd"] for row in rows] == pytest.approx([0.25, 0.75])


def test_ledger_concurrent_stages_grant_exactly_up_to_stop_line(tmp_path: Path) -> None:
    path = tmp_path / "ledger.jsonl"
    stages = [common.Ledger(path, hard_stop_usd=1.0) for _ in range(2)]
    granted: list[int] = []
    guard = threading.Lock()

    def call(ledger: common.Ledger) -> None:
        try:
            ledger.reserve(0.125)
        except common.BudgetExceeded:
            return
        with guard:
            granted.append(1)
        ledger.settle(0.125, _entry(0.125))

    threads = [threading.Thread(target=call, args=(stages[i % 2],)) for i in range(16)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()

    # 누적 + 예약 + 0.125 < 1.0 인 동안만 허락 — 끼어드는 순서와 무관하게 정확히 7건이다.
    assert len(granted) == 7
    assert stages[0].spent == pytest.approx(0.875)
