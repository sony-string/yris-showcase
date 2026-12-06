"""한도 계량(SPEC-FDH-12-chatbot-quota §2 「한도 확인과 차감」 · 「한도 단위」, ARCH LD-4).

`limit` · `kind`의 뜻을 아는 유일한 자리다 — 턴의 양(비용 또는 1) · 소진 판정 · 남은 비율. Redis 키와 만료는
모른다. 쿼터 수명 쪽(`quota.window`)과의 접점은 `used`에 더할 정수 하나라, 한도 단위를 바꿔도 수명 코드가
안 바뀐다(NFR-5).
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass

KINDS = ("cost", "turns")


class LimitInvalid(ValueError):
    """설정 값이 형식에 안 맞는다 → 한도를 확인할 수 없다(503 `quota-unavailable`)."""


@dataclass(frozen=True)
class Limit:
    limit: int  # `kind = cost`면 마이크로달러, `turns`면 턴 횟수
    kind: str  # cost | turns

    @classmethod
    def parse(cls, raw: Mapping[str, str]) -> Limit:
        """설정 원문 `{limit, kind}` → 한도. `limit`은 양의 정수, `kind`는 `cost` · `turns`여야 한다."""
        limit, kind = raw.get("limit", ""), raw.get("kind")
        if not (limit.isascii() and limit.isdigit() and int(limit) > 0) or kind not in KINDS:
            raise LimitInvalid
        return cls(int(limit), kind)

    def amount(self, cost: int) -> int:
        """턴 하나의 양 — 비용 한도면 그 턴의 비용(마이크로달러), 턴 횟수 한도면 1."""
        return cost if self.kind == "cost" else 1

    def exhausted(self, used: int) -> bool:
        return used >= self.limit

    def remaining_ratio(self, used: int) -> float:
        return max(0, self.limit - used) / self.limit
