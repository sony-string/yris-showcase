"""주제 키 근접 중복 감사 — 「후보를 놓쳐 갈라진 항목」을 사후에 세는 계측(비차단).

추출은 강화·소멸이 이어받을 대상을 **후보 목록에서 지목**하게 하고, 후보에 없으면 신규로 떨어뜨린다
(지목 채널). 후보 목록은 「직전 k화 + 이번 회차 줄거리가 표면을 쓴 기존 주제」로 뽑으므로, 표현이
완전히 달라 표면으로도 잡히지 않는 대상은 후보에 오르지 못하고 새 키를 받는다. 그 빈도가 얼마나
되는지가 「후보 뽑는 축에 의미 검색을 더해야 하는가」의 유일한 판단 재료다.

**모델에게 묻지 않는다.** 「강화하고 싶은데 후보에 없었다」를 모델이 자기보고하게 하면, 그 판단은
모델이 못 본 것에 대한 추측이라 신규까지 전부 그 통에 들어온다(입력으로 답할 수 없는 질문). 반면
같은 물음을 **산출이 나온 뒤 코드가** 물으면 결정적으로 답할 수 있다 — 새로 생긴 주제 키가 기존
주제 키와 지나치게 가까우면 후보를 놓친 것이다. 실측으로 이 축의 판별력이 확인됐다: 갈라진 3건
전부에서 정답 기존 키가 유사도 1등이었다(0.735·0.797·0.858).

임베딩이 필요하므로 이 감사는 임베딩이 만들어진 뒤(가공 단계)에 돈다. 추출 시점에는 같은 잡의
앞선 회차 임베딩이 아직 없어 이 판정을 할 수 없다 — 그래서 **후보 뽑기**는 표면 매칭(결정적,
추출 시점 가용)이 맡고 **감사**만 임베딩을 쓴다.

산출은 수(數)뿐이다. 무엇도 막지 않고 고치지 않는다 — 갈라진 키를 코드가 합치는 것은 접기 이력을
되쓰는 일이라 이 계측의 권한 밖이고, 병합 판단이 필요해지면 그 자리는 정합의 의심 큐다.
"""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence


# 블록당 견주는 주제 키 상한. 쌍 수가 키 수의 **제곱**이라 상한이 없으면 장편에서 계측이 본작업보다
# 오래 걸리는 역전이 난다(3072차원 기준 1000키면 블록 하나에 분 단위). 이 값은 추세를 읽는 표본이라
# 전수일 이유가 없다 — 넘치면 최근 회차 쪽을 남기고, 잘렸다는 사실은 호출부가 관측에 남긴다.
MAX_KEYS_PER_BLOCK = 300


@dataclass(frozen=True)
class TopicCollision:
    """근접 중복으로 의심되는 주제 키 한 쌍(늦게 생긴 쪽이 `later_key`)."""

    block: str
    later_key: str
    earlier_key: str
    similarity: float


def is_topic_key(fold_key: str, block: str) -> bool:
    """이 fold 키가 **블록 스코프 주제 키**인가 — 가운데 성분이 블록이면 주제 키다.

    엔티티 참조 키는 가운데가 엔티티 종류(character·ability·battle…)라 같은 자리에서 갈린다.
    민팅 규약이 정한 형태를 그대로 읽는 것이라 별도 어휘 목록을 두지 않는다.
    """
    parts = fold_key.split(":")
    return len(parts) >= 3 and parts[1] == block


# 계측 모수에 편입하는 엔티티 키 종류(블록별). 능력표 실측 — 이명 중복(같은 능력의 다른 표현이
# 회차를 건너 새 키로)이 엔티티 키에서 났는데, 주제 키만 재던 이 계측의 모수 밖이라 수에도 안
# 잡혔다. 인물은 출연 대조 게이트가 별도 권위이고 전투는 종료·재개 의미론상 유사 이름 재교전이
# 정상이라 잡음이 된다 — 실측이 있는 능력만 편입한다(여전히 계측뿐, 차단·수정 없음).
_AUDITED_ENTITY_SEGMENTS: dict[str, str] = {"ability-table": "ability"}


def is_audited_key(fold_key: str, block: str) -> bool:
    """이 fold 키가 이 블록의 근접 중복 계측 모수인가 — 주제 키 + 편입된 엔티티 키 종류."""
    if is_topic_key(fold_key, block):
        return True
    segment = _AUDITED_ENTITY_SEGMENTS.get(block)
    parts = fold_key.split(":")
    return segment is not None and len(parts) >= 3 and parts[1] == segment


def cosine(left: Sequence[float], right: Sequence[float]) -> float:
    """두 벡터의 코사인 유사도. 길이가 다르거나 영벡터면 0.0(판정 불가를 '가깝다'로 읽지 않는다)."""
    if len(left) != len(right) or not left:
        return 0.0
    left_norm = math.sqrt(sum(a * a for a in left))
    right_norm = math.sqrt(sum(b * b for b in right))
    if left_norm == 0.0 or right_norm == 0.0:
        return 0.0
    dot = sum(a * b for a, b in zip(left, right, strict=True))
    return dot / (left_norm * right_norm)


def _unit(vector: Sequence[float]) -> tuple[float, ...] | None:
    """벡터를 미리 정규화한다 — 쌍마다 노름을 다시 재면 벡터 하나의 노름을 2(k-1)회 중복 계산한다."""
    norm = math.sqrt(sum(a * a for a in vector))
    if norm == 0.0:
        return None
    return tuple(a / norm for a in vector)


def audit_topic_keys(
    *,
    entries: Sequence[tuple[str, str, int]],
    vectors: Mapping[str, Sequence[float]],
    threshold: float,
    max_keys_per_block: int = MAX_KEYS_PER_BLOCK,
) -> tuple[TopicCollision, ...]:
    """블록별 주제 키 쌍 중 유사도가 임계 이상인 것 — 「갈렸을 수 있다」의 결정적 계량.

    `entries`는 (블록, fold 키, 첫 등장 회차) 목록이고 `vectors`는 fold 키별 대표 벡터다. 같은
    블록 안에서만 견준다 — 주제 키는 블록 스코프라 다른 블록의 같은 이름은 애초에 다른 키이고,
    합쳐질 수도 없다.

    쌍의 방향은 첫 등장 회차가 늦은 쪽을 `later_key`로 둔다(동률은 키 사전순 — 결정적). 늦게 생긴
    쪽이 「후보를 놓쳐 새로 판 키」 후보이기 때문이다.

    임계는 절대 판정선이 아니라 **관측선**이다. 실측 유사도가 0.45~0.82의 좁은 띠에 몰려 있어
    이 값 하나로 병합을 결정할 수는 없다 — 그래서 이 함수는 세기만 하고 아무것도 바꾸지 않는다.
    """
    by_block: dict[str, list[tuple[str, int]]] = {}
    for block, fold_key, first_episode in entries:
        if is_audited_key(fold_key, block) and fold_key in vectors:
            by_block.setdefault(block, []).append((fold_key, first_episode))

    collisions: list[TopicCollision] = []
    for block, keys in sorted(by_block.items()):
        ordered = sorted(set(keys))
        if len(ordered) > max_keys_per_block:
            # 쌍 수가 키 수의 제곱이라 장편에서 계측이 본작업보다 오래 걸리는 역전이 난다. 이 값은
            # 추세를 읽는 표본이라 전수일 이유가 없다 — **최근 회차 쪽**을 남긴다(갈림은 새로 생긴
            # 키에서 일어나고, 옛 키끼리의 근접은 이미 지난 라운드에 세어졌다).
            ordered = sorted(
                sorted(ordered, key=lambda pair: (-pair[1], pair[0]))[:max_keys_per_block]
            )
        units = {key: unit for key, _ in ordered if (unit := _unit(vectors[key])) is not None}
        for index, (left_key, left_ep) in enumerate(ordered):
            left_unit = units.get(left_key)
            if left_unit is None:
                continue
            for right_key, right_ep in ordered[index + 1 :]:
                right_unit = units.get(right_key)
                if right_unit is None or len(right_unit) != len(left_unit):
                    continue
                similarity = sum(a * b for a, b in zip(left_unit, right_unit, strict=True))
                if similarity < threshold:
                    continue
                later, earlier = (
                    (right_key, left_key) if (right_ep, right_key) > (left_ep, left_key)
                    else (left_key, right_key)
                )
                collisions.append(
                    TopicCollision(
                        block=block,
                        later_key=later,
                        earlier_key=earlier,
                        similarity=similarity,
                    )
                )
    return tuple(
        sorted(collisions, key=lambda c: (c.block, -c.similarity, c.later_key, c.earlier_key))
    )
