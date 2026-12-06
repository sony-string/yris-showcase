"""인스턴스 슬롯(LD-12·LD-20) — 동시 작업 8개, 대기 GET 200개.

기다리지 않고 잡는다(`try_acquire`) — 없으면 호출자가 곧바로 429(작업) 또는 대기 없는 200(대기)을
낸다. 이벤트 루프 하나에서만 쓰므로 정수 카운터로 충분하다(uvicorn 프로세스 1개, ARCH §3).
"""

from __future__ import annotations

from collections.abc import Callable


class Slots:
    def __init__(self, capacity: int, *, on_change: Callable[[int], None] | None = None) -> None:
        self.capacity = capacity
        self._in_use = 0
        self._on_change = on_change

    @property
    def in_use(self) -> int:
        return self._in_use

    def try_acquire(self) -> bool:
        if self._in_use >= self.capacity:
            return False
        self._in_use += 1
        self._notify()
        return True

    def release(self) -> None:
        if self._in_use <= 0:
            raise RuntimeError("슬롯을 잡지 않고 돌려줌")
        self._in_use -= 1
        self._notify()

    def _notify(self) -> None:
        if self._on_change is not None:
            self._on_change(self._in_use)
