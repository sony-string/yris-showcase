"""관련도 공용 결정적 모듈 — **정의 정본**(소유).

fold된 과거 delta 후보 중 경계 N 뷰에 노출할 것을 **경계 인접 최근 창 + 임베딩 유사도**로 선택한다
(프로즈 블록 대상, 무LLM·결정적). **process 블록요약이 동일 호출로 같은 선택을 재현**해
요약↔뷰 선택이 갈라지는 순환 의존을 제거한다 — divergence 0은 "동일 모듈·동일 호출"의 **구조
보장**이다.

**선택 ≠ 순서**: 이 모듈은 「무엇을 실을지」만 정한다. 반환 순서는 선택 순위(고정 창 → 유사도)
이며 **뷰 배열 순서가 아니다** — payload 배열 순서는 호출자가 fold 정렬키
(`max_episode_touched, fold_key, delta_id`)로 회차 오름차순 재정렬해 고정한다.

⚠️ **시그니처는 계약**: `select(candidates, *, boundary_n, k, similarity_threshold, recent_window,
item_cap, item_count, episode_item_cap, similarity_reserve)`. `pipeline/process/ports.py`
`Relevance` Protocol과 정합 — 통합 시 process의 로컬 프록시(recency-only)를 이 모듈로 치환한다.
기존 4개 인자의 변경은 크로스 슬라이스 파손이므로 금지하고, 나머지는 **가산 확장**(생략 = 각각
창 고정 없음·항목 예산 없음·회차 축 없음·예약 없음)이다. 물질화는 항상 잡 설정값을 주입한다.

- **항목(카드) 단위 상한**: delta 하나가 뷰 항목 여럿을 실으면 delta 상한 `k`가 노출량을
  정하지 못한다(실측: 단서 delta 5건 → 카드 9장). `item_cap`을 주면 선택이 **항목 예산**을 소진할
  때까지만 후보를 담는다 — 최근 창 고정분도 이 예산을 쓴다(창이 상한을 무력화하던 경계 초반 경로가
  닫힌다). 후보 하나가 예산보다 크면 **그 하나는 담는다**(빈 배열 금지 — 초과분 절단은 호출자 몫).

- **회차 커버리지 축**: 최근 창은 「회차 구간」인데 예산은 최신순으로만 소진돼, 회차 하나가 예산을
  전량 먹고 창 안의 이전 회차가 통째로 사라질 수 있었다(실측: 경계 3에서 3화 12건이 예산 12를
  소진해 1·2화 0건). 그래서 노출량 배분에 **회차 축**을 세운다 — 창 고정분을 회차별 버킷으로 나눠
  **회차당 상한 `episode_item_cap`의 라운드로빈**으로 담고, 남는 예산은 경계 N(현재 회차)부터
  되돌려 채운다. 회차가 몇 개 실리느냐가 최신 회차의 delta 밀도에 좌우되지 않는다.
- **유사도 몫 예약**: 창 고정분에 `similarity_reserve`만큼 낮춘 하위 예산을 줘 잔여 슬롯을
  「관련 있는 이전 회차」 몫으로 남긴다. 예약이 없으면 창이 예산을 다 쓴 경계에서 유사도 단계가
  아예 실행되지 않아, 산식이 있어도 영구히 도달 불가였다.
- **필러 결정적 제외**: 캐논 레인 후보군에서 필러 delta는 임베딩 유사도에 맡기지 않고
  결정적으로 뺀다. **채점-미완 격리 delta도 제외**(fold와 동일 D3 — 무검사 통과 0).
- **최근성 축 주입**(`recency_of`): 후보의 「마지막으로 닿은 회차」를 delta 좌표(`max_episode_touched`)
  대신 호출자가 준 함수로 잰다. 능력표는 새 사실이 있을 때만 delta가 나와, 이번 회차에 쓰였지만
  새 사실이 없는 능력이 최근 창에서 빠졌다(실측: 능력 조각 0건 회차의 능력표에 그 회차 능력 없음).
  호출자가 사용 기록(추출의 사용 보고)을 합쳐 넘기면 창·앵커·순위가 그 축으로 선다. 생략 = 좌표 그대로.
- **k·유사도 임계·창 크기·회차 상한·예약분**: 잡 설정 주입(🔴 운영 튜닝, 코드 기본값 금지).
- **산식**: ① 앵커 = 경계 N 회차 delta **집합의 평균 벡터**(단일 delta 사전순 최대는 임의 축
  이라 폐기 — 경계 변경 시 비단조 요동) ② 경계 인접 최근 창(`recent_window` 회차)의 delta를 임계와
  무관하게 **회차 라운드로빈으로 먼저 고정 포함**해 「최근 타임라인」 의미를 회복 ③ 예약된 슬롯을
  유사도 순으로(역시 회차당 상한) 채운다 ④ 그래도 예산이 남으면 상한에 걸려 밀린 후보를 현재 회차
  우선으로 되돌려 담는다. 임베딩 부재 시 순수 최근성(프록시와 동일 거동, 실 임베딩 0 테스트에서
  픽스처 벡터 주입).
"""

from __future__ import annotations

import math
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from pipeline.materialize.models import CANON

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence


@runtime_checkable
class RelevanceCandidate(Protocol):
    """관련도가 읽는 delta 표면(구조적 — DeltaRecord 및 타 슬라이스 읽기 모델 공용).

    필수: `lane`·`active`·`max_episode_touched`·`delta_id`. 선택: `embedding`·`score_quarantined`·
    `entity_ids`(없으면 각각 순수 최근성·미격리·연결 0으로 간주 — DeltaRecord 호환).
    """

    lane: str
    active: bool
    max_episode_touched: int
    delta_id: str


def _cosine(a: Sequence[float], b: Sequence[float]) -> float:
    """코사인 유사도(결정적). 영벡터·길이 불일치는 0.0(방어)."""
    if len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=True))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na == 0.0 or nb == 0.0:
        return 0.0
    return dot / (na * nb)


def _touched(d: Any) -> int:
    """기본 최근성 축 — delta 좌표(마지막으로 건드린 회차)."""
    return d.max_episode_touched


def _by_recency(d: Any, *, touched: Callable[[Any], int] = _touched) -> tuple[int, str]:
    """최근성 정렬키(내림차순 정렬용 — 회차 DESC, 동률은 delta_id ASC)."""
    return (-touched(d), d.delta_id)


def _content_rank(anchor_vec: Sequence[float] | None) -> Callable[[Any], tuple[float, int, str]]:
    """**회차 안에서** 어느 후보가 먼저 실릴지 정하는 순위키(앵커 유사도 → 연결 엔티티 수 → id).

    회차 축을 세우기 전에는 같은 회차 안의 순위가 `delta_id`(= 좌표에 `fold_key`가 박힌 문자열)라
    **어느 항목이 남는지가 슬러그 사전순**으로 정해졌다 — 실측에서 2화 단서 7건 중 알파벳 앞 4건만
    살아남았고, 그 선별에는 내용이 관여하지 않았다. 여기서는 경계 앵커 대비 유사도를 1순위로,
    연결 엔티티 수(그 delta가 얼마나 많은 등장인물·용어에 닿는가)를 2순위로 둔다. 벡터가 없으면
    유사도는 전 후보 0.0이라 자연히 2순위가 승계한다 — 사전순은 최후의 동률 파쇄로만 남는다.
    """

    def key(d: Any) -> tuple[float, int, str]:
        vec = getattr(d, "embedding", None)
        sim = _cosine(anchor_vec, vec) if anchor_vec is not None and vec is not None else 0.0
        return (-sim, -len(getattr(d, "entity_ids", ()) or ()), d.delta_id)

    return key


def _episode_round_robin(
    records: Sequence[Any],
    *,
    boundary_n: int,
    per_episode_cap: int | None,
    rank: Callable[[Any], Any],
    count: Callable[[Any], int] | None,
    touched: Callable[[Any], int] = _touched,
) -> tuple[list[Any], list[Any]]:
    """회차별 버킷 라운드로빈 배분 — (담을 순서, 상한에 밀린 잔여).

    한 바퀴에 회차마다 후보 하나씩 준다. 예산이 중간에 끊겨도 **모든 회차가 1건씩은 받은 뒤**
    2건째가 나가므로, 절단이 특정 회차를 통째로 지우지 않는다. 회차 순회 순서는 「현재 회차(경계 N)
    먼저, 그다음 최신순」이다 — 예산이 한 바퀴도 못 돌 만큼 좁을 때 살아남을 회차를 고정한다.

    상한을 넘긴 후보는 버리지 않고 **잔여**로 돌려준다: 예산이 남았는데 상한 때문에 빈 슬롯을
    남기는 것은 노출량 손실이라, 호출자가 현재 회차 우선으로 되돌려 채운다.

    `per_episode_cap`이 None이면 회차 축을 적용하지 않는다(입력 순서 그대로 — 구 거동).
    """
    if per_episode_cap is None or per_episode_cap <= 0:
        return list(records), []

    buckets: dict[int, list[Any]] = {}
    for d in records:
        buckets.setdefault(touched(d), []).append(d)
    for bucket in buckets.values():
        bucket.sort(key=rank)
    episodes = sorted(buckets, key=lambda ep: (ep != boundary_n, -ep))

    cursor = dict.fromkeys(episodes, 0)
    used = dict.fromkeys(episodes, 0)
    taken: list[Any] = []
    while True:
        progressed = False
        for ep in episodes:
            index = cursor[ep]
            if index >= len(buckets[ep]) or used[ep] >= per_episode_cap:
                continue
            candidate = buckets[ep][index]
            cursor[ep] = index + 1
            used[ep] += max(1, count(candidate) if count is not None else 1)
            taken.append(candidate)
            progressed = True
        if not progressed:
            break
    spill = [d for ep in episodes for d in buckets[ep][cursor[ep] :]]
    return taken, spill


class _Budget:
    """선택 예산 — delta 슬롯 `k`와 (선택적) 항목 슬롯을 **함께** 소진하는 결정적 담기.

    두 축을 한 객체로 묶는 이유는 최근 창 고정분과 유사도 잔여분이 **같은 예산**을 나눠 써야 하기
    때문이다. 창 고정분이 예산 밖에서 담기면 경계 초반(모든 후보가 창 안)에 상한이 무력해진다.

    `item_slots`가 None이면 항목 축은 없다(delta 상한만 — 구 거동 그대로). 예산이 **남아 있는 동안은
    후보를 담는다**(마지막 후보가 예산을 넘겨도 담는다): 여기서 미리 빼면 예산 3에 항목 2짜리 후보만
    담겨 상한을 못 채우고, 정확한 절단은 어차피 항목 단위 프로젝션이 한다. 빈 배열도 이 규칙에서
    구조적으로 나오지 않는다(정보 소실 금지 방향).
    """

    def __init__(
        self, *, delta_slots: int, item_slots: int | None, count: Callable[[Any], int] | None
    ) -> None:
        self._delta_slots = delta_slots
        self._item_slots = item_slots
        self._count = count
        self._taken = 0

    @property
    def exhausted(self) -> bool:
        return self._delta_slots <= 0 or (self._item_slots is not None and self._item_slots <= 0)

    def take(self, candidates: Sequence[Any]) -> list[Any]:
        """예산이 허락하는 만큼 순서대로 담는다(입력 순서 = 선택 순위)."""
        out: list[Any] = []
        for d in candidates:
            if self.exhausted:
                break
            self._delta_slots -= 1
            if self._item_slots is not None:
                self._item_slots -= max(1, self._count(d) if self._count is not None else 1)
            self._taken += 1
            out.append(d)
        return out


def _reserve_split(
    order: Sequence[Any],
    *,
    item_cap: int | None,
    reserve: int | None,
    k: int,
    count: Callable[[Any], int] | None,
) -> tuple[list[Any], list[Any]]:
    """창 고정분에 하위 예산(`item_cap - reserve`)을 물려 (담을 몫, 예약에 밀린 몫)으로 가른다.

    예약이 없으면 창 고정분이 예산을 전부 소진할 수 있고, 그러면 「이번 회차와 관련된 이전 회차」를
    찾는 유사도 단계가 **아예 실행되지 않는다**(실측: 회차당 delta가 예산에 육박하면 영구 미실행).
    밀린 몫은 버리지 않고 잔여 단계로 넘어간다 — 유사도 통과분이 없으면 그 슬롯을 창이 되찾는다.
    """
    if item_cap is None or reserve is None or reserve <= 0:
        return list(order), []
    kept = _Budget(delta_slots=k, item_slots=max(1, item_cap - reserve), count=count).take(order)
    return kept, list(order[len(kept) :])


class SharedRelevance:
    """관련도 공용 결정적 모듈(정의 정본). 무상태·순수 — 동일 입력 → 동일 선택(구조 보장)."""

    def select(
        self,
        candidates: Sequence[Any],
        *,
        boundary_n: int,
        k: int,
        similarity_threshold: float,
        recent_window: int | None = None,
        item_cap: int | None = None,
        item_count: Callable[[Any], int] | None = None,
        episode_item_cap: int | None = None,
        similarity_reserve: int | None = None,
        recency_of: Callable[[Any], int] | None = None,
    ) -> list[Any]:
        """경계 N 뷰 노출분 선택(결정적, 무LLM). 캐논·미격리 후보만·≤N·상한 k(+ 항목 예산).

        ① 최근 창 고정: `boundary_n - recent_window < max_episode_touched ≤ boundary_n` 후보를
        임계와 무관하게 먼저 담는다 — `episode_item_cap`을 주면 회차별 버킷 라운드로빈이라 창 안의
        이전 회차가 최신 회차에 밀려 전멸하지 않는다. 창이 쓸 수 있는 항목은
        `item_cap - similarity_reserve`까지다(나머지는 ②의 몫으로 예약). ② 예약 슬롯: 앵커(경계 회차
        delta 집합의 평균 벡터) 대비 유사도 ≥ 임계인 후보를 (유사도 DESC, 회차 DESC, delta_id ASC)
        순위로 세운 뒤 역시 회차 라운드로빈으로 담는다. 임베딩 부재 = 순수 최근성. ③ 잔여: 회차 상한에
        밀린 후보를 **현재 회차 우선**으로 되돌려 채운다(예산을 비워 두지 않는다 — 경계 1처럼 회차가
        하나뿐인 구간이 이 경로로 산다).

        `item_cap`을 주면 세 단계 모두 **항목 예산**을 함께 소진한다 — 최근 창이 임계 무관 통과라도
        예산을 넘겨 담지는 못한다(경계 초반에 창이 상한을 무력화하던 경로 차단).

        반환 순서는 **선택 순위**다 — 뷰 배열 순서는 호출자가 회차 오름차순으로 재정렬한다.
        """
        pool = [
            d
            for d in candidates
            if getattr(d, "lane", CANON) == CANON
            and getattr(d, "active", True)
            and not getattr(d, "score_quarantined", False)
            and d.max_episode_touched <= boundary_n
        ]
        if not pool or k <= 0:
            return []
        touched = recency_of or _touched

        budget = _Budget(delta_slots=k, item_slots=item_cap, count=item_count)
        pinned_pool, rest = self._split_recent_window(
            pool, boundary_n=boundary_n, window=recent_window, touched=touched
        )
        anchor_vec = self._anchor_embedding(pool, boundary_n=boundary_n, touched=touched)

        # ① 최근 창 — 회차 라운드로빈 + 유사도 예약분을 뺀 하위 예산.
        window_order, window_spill = _episode_round_robin(
            pinned_pool,
            boundary_n=boundary_n,
            per_episode_cap=episode_item_cap,
            rank=_content_rank(anchor_vec),
            count=item_count,
            touched=touched,
        )
        window_order, trimmed = _reserve_split(
            window_order, item_cap=item_cap, reserve=similarity_reserve, k=k, count=item_count
        )
        pinned = budget.take(window_order)

        # ② 창 밖 후보 — 유사도(또는 임베딩 부재 시 최근성) 순위 위에서 다시 회차 라운드로빈.
        ranked_rest = self._rank_rest(
            rest, anchor_vec=anchor_vec, similarity_threshold=similarity_threshold, touched=touched
        )
        order = {d.delta_id: index for index, d in enumerate(ranked_rest)}
        similar_order, similar_spill = _episode_round_robin(
            ranked_rest,
            boundary_n=boundary_n,
            per_episode_cap=episode_item_cap,
            rank=lambda d: order[d.delta_id],
            count=item_count,
            touched=touched,
        )
        selected = pinned + budget.take(similar_order)

        # ③ 회차 상한·예약에 밀린 잔여 — 현재 회차 몫이 앞선다(창 잔여가 유사도 잔여보다 먼저).
        residual = trimmed + window_spill + similar_spill
        return selected + budget.take(residual)

    @staticmethod
    def _rank_rest(
        rest: Sequence[Any],
        *,
        anchor_vec: list[float] | None,
        similarity_threshold: float,
        touched: Callable[[Any], int] = _touched,
    ) -> list[Any]:
        """창 밖 후보 순위 — 앵커 유사도 ≥ 임계(유사도 DESC, 최근성). 벡터 부재 = 순수 최근성."""
        if anchor_vec is None:
            return sorted(rest, key=lambda d: _by_recency(d, touched=touched))
        scored = []
        for d in rest:
            vec = getattr(d, "embedding", None)
            sim = _cosine(anchor_vec, vec) if vec is not None else 0.0
            if sim >= similarity_threshold:
                scored.append((sim, d))
        scored.sort(key=lambda sd: (-sd[0], *_by_recency(sd[1], touched=touched)))
        return [d for _, d in scored]

    @staticmethod
    def _split_recent_window(
        pool: Sequence[Any],
        *,
        boundary_n: int,
        window: int | None,
        touched: Callable[[Any], int] = _touched,
    ) -> tuple[list[Any], list[Any]]:
        """(창 고정분 최근성 순, 잔여) 분할 — 창 결손/0이면 고정분 없음(구 거동).

        창 크기 w = 경계 인접 w개 회차(`boundary_n - w` 초과 ~ `boundary_n` 이하). 최근 창은
        「최신 회차 중 1건」이 아니라 **회차 구간**이라 경계가 한 화 밀려도 노출 집합이 단조롭게
        움직인다(앵커 임의성으로 생기던 비단조 요동 제거).
        """
        if not window or window <= 0:
            return [], list(pool)
        floor = boundary_n - window
        pinned = sorted(
            (d for d in pool if touched(d) > floor), key=lambda d: _by_recency(d, touched=touched)
        )
        rest = [d for d in pool if touched(d) <= floor]
        return pinned, rest

    @staticmethod
    def _anchor_embedding(
        pool: Sequence[Any], *, boundary_n: int, touched: Callable[[Any], int] = _touched
    ) -> list[float] | None:
        """앵커 = **경계 N 회차 delta 집합의 평균 벡터**. 벡터 보유분 0이면 None(순수 최근성).

        경계 회차에 delta가 없으면(키별 최신 fold라 흔하다) **pool 내 최신 회차 집합**으로 폴백한다
        — 집합 기준을 유지해 "임의 1건" 회귀를 막는다. 차원 불일치 벡터는 평균에서 배제(첫 벡터
        차원 기준·방어) — 코사인 쪽 길이 방어와 같은 취급이다.
        """
        at_boundary = [d for d in pool if touched(d) == boundary_n]
        if not at_boundary:
            latest = max(touched(d) for d in pool)
            at_boundary = [d for d in pool if touched(d) == latest]

        vectors = [
            vec
            for vec in (
                getattr(d, "embedding", None)
                for d in sorted(at_boundary, key=lambda d: _by_recency(d, touched=touched))
            )
            if vec
        ]
        if not vectors:
            return None
        dim = len(vectors[0])
        same_dim = [vec for vec in vectors if len(vec) == dim]
        return [sum(vec[i] for vec in same_dim) / len(same_dim) for i in range(dim)]


# 프로세스·물질화가 공유하는 단일 인스턴스(무상태라 재사용 안전 — 동일 호출 구조 보장).
SHARED_RELEVANCE = SharedRelevance()
