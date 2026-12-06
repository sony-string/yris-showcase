"""뷰 노출 상한 체계 — 항목(카드) 단위 선택·구조화 블록 절단·압축 그룹 분할.

**노출량의 축은 delta가 아니라 항목이다.** 관련도 상한 `k`는 delta 단위라 delta 하나가 항목 여럿을
실으면 그대로 늘어나고(실측: 경계 1화 단서 delta 5건 → 카드 9장), 최근 창은 임계 무관 통과라 경계
초반에는 선별 자체가 무력하다. 이 모듈이 두 구멍을 항목 축에서 닫는다.

- **프로즈 3블록**(04 단서·05 타임라인·07 세계관): 관련도 선택 순위를 그대로 따라가며 **항목 예산**을
  소진한다(`select_prose_items`). 남은 항목은 싣지 않는다 — 상한이 곧 압축 실패 시의 raw 폴백 상한이다.
- **구조화 블록**(02·06·08·09·10): LLM 무관여 결정적 절단(`apply_lane_limits`). 값은 전부 config.
- **압축 그룹**(`compaction_groups`): 코드가 항목을 **회차 경계**로 나눈다 — 카드의 회차 좌표를
  **코드가** 찍기 위한 전제이자(LLM이 낸 회차 숫자는 쓰지 않는다), 카드 좌표와 실제 회차를 1:1로
  묶는 축이다. 회차당 카드 수는 config 상한이고, **회차 좌표가 없는 블록(07)은 아예 묶지 않는다**
  — 위치로 자르면 주제가 무관해도 인접하면 한 카드가 된다(실측: 「악마의 열매」+「위대한 항로」).
- **요약 조각 권고**(`summary_fragment_advisory`): 01 회차 요약의 조각 수가 권고 범위 밖이면 검수
  신호를 세운다(계약 불변 — 개수를 강제하지 않고 사람에게 넘긴다).

⚠️ **선택 ≠ 순서**는 항목 축에서도 같다: 무엇을 실을지는 관련도 순위가 정하고, 배열 순서는
호출자가 fold 정렬키로 회차 오름차순 고정한다. 여기서 내는 `kept` 인덱스도 **원 payload 인덱스**라
순서를 바꾸지 않는다.

⚠️ 절단은 **결정적**이어야 재실행이 같은 뷰를 낸다 — 동률 tie-break까지 인덱스로 고정한다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    CANON,
)

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.config import MaterializeConfig
    from pipeline.materialize.models import DeltaRecord

# 프로즈 3블록 → 항목 배열 키(압축 카드가 **대체하는** 배열이자 항목 상한의 대상).
PROSE_ITEM_KEYS: dict[str, str] = {
    BLOCK_CLUE_BOARD: "clue",
    BLOCK_TIMELINE: "timeline",
    BLOCK_WORLD_MEMO: "worldMemo",
}

# 카드마다 회차 좌표가 붙는 프로즈 블록(07 세계관은 계약에 좌표가 없다 — 설정은 회차에 매이지 않는다).
_CARD_AXIS_KEYS: tuple[str, ...] = ("seasonNumber", "episodeNumber")

# 압축을 **탈 수 있는** 프로즈 블록 — 항목에 회차 좌표가 붙는 블록만이다.
#
# 압축 그룹은 회차 경계로 나뉘고(카드 좌표를 코드가 찍으려면 그룹이 회차 하나로 닫혀야 한다)
# 07 세계관은 계약상 항목 좌표가 없어 그 축을 세울 수 없다. 그래서 데이터와 무관하게 언제나
# 압축이 걸리지 않는다 — 그 사실을 **정적으로** 아는 자리가 필요하다. 입력 지문이 「소비하지 않는
# 값」을 담으면 압축 프롬프트 한 글자에 전 경계 뷰가 재물질화 후보로 올라오면서 산출은 바이트
# 동일인 헛일이 된다(같은 파일이 명시 금지한 양식이다).
# 07 세계관도 압축 대상이다 — 단 그룹 축이 다르다: 회차 좌표가 없어 회차 경계로는 못 나누고
# (위치 균등 분할은 무관 주제 인접 병합 사고의 원인이라 폐기됨), **의미 근접 클러스터**
# (`semantic_groups` — 완전연결·임계·크기 상한)로만 묶는다. 축 선택은 조립의 그룹 산출 진입점이 한다.
COMPACTABLE_PROSE_BLOCKS: frozenset[str] = frozenset(PROSE_ITEM_KEYS)

# 항목 단위 선택(`ItemSelection.kept`)이 조립에서 적용되는 배열 키 — 프로즈 3블록 + 능력표 행.
# 능력표는 압축 대상이 아니므로 `COMPACTABLE_PROSE_BLOCKS`에는 들지 않는다.
ITEM_ARRAY_KEYS: dict[str, str] = {**PROSE_ITEM_KEYS, BLOCK_ABILITY_TABLE: "rows"}

# 09 추론보드 열 순서(계약 `columns` 필수 4열) — 라운드로빈 배분의 결정적 축.
_DEDUCTION_COLUMNS: tuple[str, ...] = ("fact", "evidence", "inference", "suspicion")


@dataclass(frozen=True)
class ViewLimits:
    """뷰 노출 상한 스냅샷(전부 잡 설정 주입 — 코드 기본값 없음).

    잡 설정을 그대로 들고 다니지 않고 이 값 묶음으로 좁히는 이유는 소비 지점(프로젝션·core 조립)이
    관련도 임계·semantic 표본 같은 무관한 축까지 볼 이유가 없기 때문이다.
    """

    item_cap: int
    compaction_min_items: int
    compaction_max_cards: int
    compaction_cards_per_episode: int
    compaction_semantic_threshold: float
    compaction_semantic_max_group: int
    compaction_semantic_max_chars: int
    compaction_card_max_chars: int
    compaction_card_target_chars: int
    # 의미 묶음 블록(세계관·단서) 카드의 길이 판정 상한 — 설정 부재면 공용 상한과 같다.
    compaction_semantic_card_max_chars: int
    # 타임라인 카드의 길이 판정 상한 — 설정 부재면 공용 상한과 같다.
    compaction_timeline_card_max_chars: int
    battle_recent: int
    ability_rows: int
    deduction_column_total: int
    relation_nodes: int
    music_releases: int

    @classmethod
    def from_config(cls, config: MaterializeConfig) -> ViewLimits:
        return cls(
            item_cap=config.relevance_item_cap,
            compaction_min_items=config.compaction_min_items,
            compaction_max_cards=config.compaction_max_cards,
            compaction_cards_per_episode=config.compaction_cards_per_episode,
            compaction_semantic_threshold=config.compaction_semantic_threshold,
            compaction_semantic_max_group=config.compaction_semantic_max_group,
            compaction_semantic_max_chars=config.compaction_semantic_max_chars,
            compaction_card_max_chars=config.compaction_card_max_chars,
            compaction_card_target_chars=config.compaction_card_target_chars,
            compaction_semantic_card_max_chars=(
                config.compaction_semantic_card_max_chars or config.compaction_card_max_chars
            ),
            compaction_timeline_card_max_chars=(
                config.compaction_timeline_card_max_chars or config.compaction_card_max_chars
            ),
            battle_recent=config.battle_recent_limit,
            ability_rows=config.ability_row_limit,
            deduction_column_total=config.deduction_column_total,
            relation_nodes=config.relation_node_target,
            music_releases=config.music_release_limit,
        )


# ── 프로즈 항목 단위 선택 ────────────────────────────────────────────
@dataclass(frozen=True)
class ItemSelection:
    """항목 단위 선택 결과 — 실을 delta + delta별 항목 인덱스 + 입력 해시 서명.

    `kept`가 None이면 항목 축을 적용하지 않은 블록이다(delta 전량·항목 전량). `signature`는 입력 해시
    성분(`relevance_selection`)이라 **항목 상한 변경도 재물질화를 트리거**한다 — delta id만 담으면
    상한만 줄인 재튜닝이 뷰에 도달하지 못한다.
    """

    records: tuple[DeltaRecord, ...] = ()
    kept: Mapping[str, tuple[int, ...]] | None = None
    total_items: int = 0
    signature: tuple[str, ...] = ()

    def items_of(self, record: DeltaRecord, payload: Mapping[str, Any], array_key: str) -> list[Any]:
        """이 delta에서 실을 항목(원 순서 유지) — 항목 축 미적용이면 전량."""
        items = payload.get(array_key)
        if not isinstance(items, list):
            return []
        if self.kept is None:
            return list(items)
        indices = self.kept.get(record.delta_id, ())
        return [items[i] for i in indices if 0 <= i < len(items)]


def prose_item_count(block: str, record: DeltaRecord) -> int:
    """이 delta가 프로즈 뷰에 싣는 항목 수(관련도 항목 예산의 계량 함수).

    항목 배열이 없거나 비면 1로 센다 — 0으로 세면 빈 delta가 예산을 쓰지 않고 무한히 담겨 선택이
    "항목 0개 delta 전량 + 실 항목 소수"로 왜곡된다.
    """
    array_key = PROSE_ITEM_KEYS.get(block)
    if array_key is None:
        return 1
    items = record.payload.get(array_key)
    return max(1, len(items)) if isinstance(items, list) else 1


def select_prose_items(
    ranked: Sequence[DeltaRecord], *, block: str, item_cap: int
) -> ItemSelection:
    """관련도 순위(`ranked`)를 따라 **항목 예산**을 소진해 실을 항목을 고른다.

    관련도가 이미 항목 예산으로 후보를 줄였어도 여기서 한 번 더 자른다: delta 하나가 예산보다 많은
    항목을 실을 수 있고(그 delta는 관련도가 통째로 담는다 — 빈 배열 금지), 그 초과분을 자르는 것이
    항목 단위 상한의 실효 지점이다.

    반환 순서는 **회차 오름차순**(재정렬 후) — 선택 순위는 `ranked`가 이미 반영했다.
    """
    array_key = PROSE_ITEM_KEYS[block]
    kept: dict[str, list[int]] = {}
    remaining = max(0, item_cap)
    for record in ranked:
        if remaining <= 0:
            break
        items = record.payload.get(array_key)
        size = len(items) if isinstance(items, list) else 0
        if size == 0:
            # 항목 없는 delta도 선택분이다(병합 시 다른 필드를 실을 수 있다) — 예산은 쓰지 않는다.
            kept.setdefault(record.delta_id, [])
            continue
        take = min(size, remaining)
        kept[record.delta_id] = list(range(take))
        remaining -= take

    records = tuple(
        sorted(
            (d for d in ranked if d.delta_id in kept),
            # 회차 내 2차 키 = 최소 인용 줄(서사 순서) — 없으면 뒤로 보내고 종전 키로 떨어진다.
            # 슬러그 알파벳순이 2차 키면 같은 회차 사건이 서술 순서와 무관하게 섞인다(실측).
            key=lambda d: (
                d.max_episode_touched,
                min(d.citation_lines) if d.citation_lines else 10**9,
                d.fold_key,
                d.delta_id,
            ),
        )
    )
    signature = tuple(
        f"{d.delta_id}#{index}" for d in records for index in kept[d.delta_id]
    ) or tuple(d.delta_id for d in records)
    return ItemSelection(
        records=records,
        kept={did: tuple(idx) for did, idx in kept.items()},
        total_items=sum(len(idx) for idx in kept.values()),
        signature=signature,
    )


def whole_selection(records: Sequence[DeltaRecord]) -> ItemSelection:
    """항목 축 미적용 블록의 선택 — delta 전량·항목 전량(서명 = delta id 순서, 구 거동 그대로)."""
    ordered = tuple(records)
    return ItemSelection(
        records=ordered,
        kept=None,
        total_items=len(ordered),
        signature=tuple(d.delta_id for d in ordered),
    )


# ── 압축 그룹(카드 좌표를 코드가 찍기 위한 분할) ─────────────────────
def _even_split(indices: Sequence[int], parts: int) -> list[tuple[int, ...]]:
    """연속 인덱스 구간을 `parts`개로 균등 분할 — 나머지는 **앞 그룹부터**(재실행 안정)."""
    parts = min(max(1, parts), max(1, len(indices)))
    base, extra = divmod(len(indices), parts)
    groups: list[tuple[int, ...]] = []
    cursor = 0
    for index in range(parts):
        size = base + (1 if index < extra else 0)
        groups.append(tuple(indices[cursor : cursor + size]))
        cursor += size
    return [g for g in groups if g]


def _episode_runs(items: Sequence[Any]) -> list[list[int]] | None:
    """항목을 **회차 경계**로 자른 연속 구간 목록. 회차 좌표가 없는 블록이면 None.

    항목 배열은 fold 정렬키(회차 오름차순)로 조립되므로 같은 회차 항목은 이미 붙어 있다 — 연속
    구간으로 끊으면 그것이 곧 회차 경계다. 07 세계관처럼 계약에 회차 좌표가 없는 블록은 나눌 축이
    없으므로 None을 돌려준다 — 호출자는 그것을 「압축 없음」으로 읽는다(없는 축을 지어내지 않는다).
    """
    runs: list[list[int]] = []
    previous: tuple[Any, ...] | None = None
    seen_axis = False
    for index, item in enumerate(items):
        if isinstance(item, dict) and all(key in item for key in _CARD_AXIS_KEYS):
            axis: tuple[Any, ...] | None = tuple(item[key] for key in _CARD_AXIS_KEYS)
            seen_axis = True
        else:
            axis = None
        if runs and axis == previous:
            runs[-1].append(index)
        else:
            runs.append([index])
        previous = axis
    return runs if seen_axis else None


def _card_quota(runs: Sequence[Sequence[int]], *, max_cards: int, per_episode: int) -> list[int]:
    """회차별 카드 배분 — 회차당 ≤ `per_episode`, 총합이 `max_cards`를 넘으면 **오래된 회차부터** 1장.

    회차 하나를 카드 0장으로 만들지 않는다: 그러면 그 회차 항목이 이웃 회차 카드에 섞이고, 카드
    좌표가 실제 회차와 어긋난다(혼합 그룹이 표기를 거짓으로 만드는 지점). 그래서 **회차 수가 총
    상한을 넘으면 총 상한이 양보**하고 회차당 1장으로 수렴한다 — 총 상한은 밀도 목표지 회차를 지우는
    권한이 아니다.
    """
    quota = [min(max(1, per_episode), len(run)) for run in runs]
    index = 0
    while sum(quota) > max_cards and index < len(quota):
        quota[index] = 1
        index += 1
    return quota


def compaction_groups(
    items: Sequence[Any], *, max_cards: int, cards_per_episode: int
) -> list[tuple[int, ...]]:
    """항목 인덱스를 **회차 경계** 연속 구간으로 나눈다(회차당 ≤ `cards_per_episode`장, 결정적).

    카드가 덮는 구간을 코드가 정해야 카드의 회차 좌표를 코드가 찍을 수 있다(회차 좌표는 코드
    스탬프). LLM에게 "알아서 묶어라"라고 하면 어느 카드가 어느 회차인지 말할 근거가 사라지고,
    좌표를 LLM 출력에서 받으면 회차 숫자가 LLM 경유로 payload에 유입된다.

    **분할 축이 항목 개수에서 회차로 바뀌었다**: 균등 분할은 한 그룹에 여러 회차를 섞었고,
    `card_axes`가 그 그룹의 최신 항목 좌표를 찍으므로 카드가 실제로 담은 이전 회차 내용이 최신 회차
    것으로 표기됐다(실측: 경계 2에서 1화 항목 5개가 2화 좌표 카드로 눌림). 회차 경계로 자르면
    카드 좌표와 실제 회차가 1:1이다.

    회차 좌표가 없는 블록(07 세계관)은 **묶지 않는다**(빈 목록 = 압축 없음). 종전에는 그 블록만
    옛 균등 분할로 떨어졌는데, 균등 분할은 배열 **위치**로만 자르므로 주제가 무관해도 옆자리면 한
    카드가 된다 — 실측에서 「악마의 열매」와 「위대한 항로」가 인접했다는 이유만으로 한 카드
    (`Devil Fruit and the Grand Line`)로 붙었다. 회차 경계로 자르는 규칙에는 근거가 있지만
    (카드 좌표를 코드가 찍으려면 그룹이 회차 하나로 닫혀야 한다) 그 근거가 없는 블록에서 위치로
    자르는 것은 사실상 무작위 병합이고, 그 블록은 애초에 찍을 좌표가 없어(`card_axes`가 빈 dict)
    묶어서 얻는 것도 없다. 압축을 걸지 않으면 상한까지 잘린 원문 항목이 그대로 실린다.
    """
    if not items:
        return []
    runs = _episode_runs(items)
    if runs is None:
        return []
    quota = _card_quota(runs, max_cards=max_cards, per_episode=cards_per_episode)
    groups: list[tuple[int, ...]] = []
    for run, cards in zip(runs, quota, strict=True):
        groups.extend(_even_split(run, cards))
    return groups


def semantic_groups(
    vectors: Sequence[Sequence[float] | None],
    *,
    threshold: float,
    max_size: int,
    weights: Sequence[int] | None = None,
    max_weight: int = 0,
) -> list[tuple[int, ...]]:
    """의미 근접 클러스터 — 회차 좌표가 없는 블록(07 세계관)의 압축 그룹 축(결정적).

    이전 사고(「악마의 열매」+「위대한 항로」 한 카드)의 원인은 그룹 근거가 **배열 위치**였다는
    것이다 — 이 축은 위치를 입력으로 받지 않고 저장된 임베딩의 근접만 본다. 그 위의 방어:

    - **완전연결만 성립**: 클러스터 안 모든 쌍이 임계 이상일 때만 묶는다 — A≈B≈C 체인으로
      무관한 A·C가 붙는 전이 드리프트를 원천 차단한다.
    - **임계 있는 항목만**: 임베딩 없는 항목은 어떤 클러스터에도 못 든다(근거 없이 안 묶는다).
    - **크기 상한**: 대량 눌림(정보 소실) 방지. 홀로 남은 항목은 그룹이 아니다(카드 없이 원문).
    - **글자 예산**(`weights`·`max_weight`): 클러스터가 카드 한 장에 접어야 하는 텍스트 총량의
      상한. 항목 수 상한만으로는 카드가 흡수할 양을 통제하지 못한다 — 실측(진격의 거인 세계관
      메모)에서 초과 폐기는 전부 합계 950자 이상의 클러스터에서 났고, 생성 목표를 상한 아래로
      내린 뒤에도 1,200자대 클러스터 6개 중 2개가 재호출 뒤까지 상한을 넘겼다. 「사실을 빠뜨리지
      말고 접으라」는 요구는 압축률이 실현 가능할 때만 성립한다. 예산을 넘기는 후보는 그 클러스터에
      들지 않는다(뒤에 오는 다른 seed의 클러스터에는 들 수 있다). 0 = 예산 없음(픽스처 하위호환).
    - **결정성**: 배열 인덱스 오름차순 greedy — 같은 입력이면 같은 그룹(재실행 동형).
    """
    usable = {i: list(v) for i, v in enumerate(vectors) if v}
    order = sorted(usable)
    groups: list[tuple[int, ...]] = []
    assigned: set[int] = set()
    for seed in order:
        if seed in assigned:
            continue
        members = [seed]
        weight = weights[seed] if weights is not None and max_weight else 0
        for candidate in order:
            if candidate <= seed or candidate in assigned:
                continue
            if len(members) >= max_size:
                break
            if weights is not None and max_weight and weight + weights[candidate] > max_weight:
                continue
            if all(_cosine(usable[m], usable[candidate]) >= threshold for m in members):
                members.append(candidate)
                weight += weights[candidate] if weights is not None and max_weight else 0
        if len(members) >= 2:
            groups.append(tuple(members))
            assigned.update(members)
    return groups


def _cosine(a: Sequence[float], b: Sequence[float]) -> float:
    if len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=True))
    norm_a = sum(x * x for x in a) ** 0.5
    norm_b = sum(y * y for y in b) ** 0.5
    if norm_a == 0.0 or norm_b == 0.0:
        return 0.0
    return dot / (norm_a * norm_b)


# ── 01 회차 요약 조각 수 권고 ────────────────────────────────────────
# 권고 범위(확정 결정) — 회차 요약은 조각 2~3개로 쪼개 제공한다. 상한·하한이 아니라 **권고**라
# 계약(01 스키마)은 개수를 강제하지 않고, 여기서는 벗어난 뷰를 검수 신호로만 세운다.
SUMMARY_FRAGMENT_MIN = 2
SUMMARY_FRAGMENT_MAX = 3


def summary_fragment_advisory(block: str, view: Mapping[str, Any]) -> bool:
    """01 회차 요약의 조각 수가 권고(2~3) 밖인가 — 검수 신호 판정(결정적, 계약 불변).

    조각이 1개면 회차 전체가 한 문단으로 눌린 것이고 0개면 요약 본문이 통째로 비었는데, 계약은
    `summaryBase`를 배열로만 규정할 뿐 개수를 말하지 않아 **둘 다 무증상 통과**한다. 반대로 조각이
    과하게 많으면 사건 단위가 아니라 문장 단위로 쪼개진 산출이다. 개수를 코드가 강제하면 근거 없는
    조각을 지어내거나 실재하는 사실을 버려야 하므로, 판정 대신 사람에게 넘긴다.
    """
    if block == BLOCK_SEASON_SUMMARY:
        return _season_body_missing(view)
    if block != BLOCK_EPISODE_SUMMARY:
        return False
    fragments = view.get("summaryBase")
    if not isinstance(fragments, list):
        return True
    return not SUMMARY_FRAGMENT_MIN <= len(fragments) <= SUMMARY_FRAGMENT_MAX


def _season_body_missing(view: Mapping[str, Any]) -> bool:
    """03 시즌 카드에 본문이 빈 카드가 있는가 — 회차 요약 조각 판정과 같은 계열.

    시즌 본문은 가공 롤링 요약에서 오고, 그 요약이 없으면 조립은 **빈 본문으로 카드를 남긴다**
    (없는 요약을 지어내지 않는 것이 옳다). 그런데 그 빈 카드에 아무 신호도 안 붙어서 검수 화면이
    정상 산출로 읽는다 — 실측: 요약 콜이 타임아웃으로 죽은 실행에서 시즌 뷰 4장이 전부 빈 본문인
    채 `validated`로 나갔고 신호는 하나도 없었다.

    제목·구간은 코드가 채우므로 카드 자체는 서 있다. 사람이 봐야 하는 것은 **본문의 부재**다.
    """
    cards = view.get("season")
    if not isinstance(cards, list) or not cards:
        return True
    return any(
        not isinstance(card, dict) or not str(card.get("summaryDescription", "")).strip()
        for card in cards
    )


def item_text(item: Any) -> str:
    """항목 1건의 압축 입력 프로즈 — 제목·설명 우선, 나머지 문자열 필드는 키 정렬(결정적)."""
    if not isinstance(item, dict):
        return str(item) if isinstance(item, str) else ""
    parts = [
        item[key] for key in ("title", "description") if isinstance(item.get(key), str) and item[key]
    ]
    parts += [
        item[key]
        for key in sorted(item)
        if key not in ("title", "description")
        and isinstance(item.get(key), str)
        and item[key]
    ]
    return " — ".join(parts)


def card_axes(items: Sequence[Any], group: Sequence[int]) -> dict[str, Any]:
    """압축 카드의 회차 좌표 = 그 그룹 **마지막(최신) 항목의 코드 스탬프 좌표**(대표 회차).

    구간 표기(시작~끝)는 계약에 자리가 없고(항목 좌표는 단일 정수 2종), 그룹의 최신 회차가
    "이 카드 내용을 다 알게 되는 시점"이라 과거로 당기지 않는 방향이다 — 앞 회차 좌표를 쓰면
    아직 안 나온 내용을 이른 회차 것으로 표시하게 된다.

    좌표가 없는 블록(07 세계관)은 빈 dict — 없는 축을 지어내지 않는다.
    """
    for index in reversed(list(group)):
        item = items[index] if 0 <= index < len(items) else None
        if isinstance(item, dict) and all(key in item for key in _CARD_AXIS_KEYS):
            return {key: item[key] for key in _CARD_AXIS_KEYS}
    return {}


def split_groups_by_card_axis(
    items: Sequence[Any], groups: Sequence[Sequence[int]]
) -> list[tuple[int, ...]]:
    """의미 클러스터를 회차 좌표로 다시 가른다 — 회차 좌표가 있는 블록(04 단서)이 의미 축으로 묶일 때.

    카드의 회차 좌표는 그룹의 최신 항목 것이라(`card_axes`), 다른 회차 항목이 한 카드에 섞이면 이전
    회차 내용이 최신 회차 것으로 표기된다(회차 구간 분할이 생긴 이유). 의미 클러스터는 회차를 보지
    않으므로 여기서 같은 좌표끼리만 남기고, 홀로 남은 항목은 그룹이 아니다(카드 없이 원문).
    """
    out: list[tuple[int, ...]] = []
    for group in groups:
        by_axis: dict[tuple[Any, ...], list[int]] = {}
        for index in group:
            item = items[index] if 0 <= index < len(items) else None
            axis = (
                tuple(item[key] for key in _CARD_AXIS_KEYS)
                if isinstance(item, dict) and all(key in item for key in _CARD_AXIS_KEYS)
                else (None,)
            )
            by_axis.setdefault(axis, []).append(index)
        out.extend(tuple(members) for members in by_axis.values() if len(members) >= 2)
    return out


# ── 구조화 블록 결정적 절단 ──────────────────────────────────────────
def apply_lane_limits(
    block: str,
    core: dict[str, Any],
    *,
    pairs: Sequence[tuple[DeltaRecord, Mapping[str, Any]]],
    limits: ViewLimits,
    boundary_n: int,
    recent_window: int,
    first_ordinals: Mapping[str, int],
) -> None:
    """구조화 블록 노출 상한 적용 — core 제자리 수정, LLM 무관여.

    **게이트 앞**에서 자른다: 실리지 않을 항목을 마스킹·번역까지 태우면 비용도 크고, 게시본에 없는
    문자열이 마스킹 관측 스탬프에 잡혀 검수 화면의 수가 실제와 어긋난다.
    """
    if block == BLOCK_MUSIC_RELEASES:
        _limit_music(
            core,
            pairs,
            limit=limits.music_releases,
            first_ordinals=first_ordinals,
            boundary_n=boundary_n,
        )
    elif block == BLOCK_CHARACTER_GRAPH:
        _limit_relation_nodes(
            core, pairs, target=limits.relation_nodes, boundary_n=boundary_n, window=recent_window
        )
    elif block == BLOCK_BATTLE_RECORD:
        _keep_latest(core, "battle", limits.battle_recent)
    elif block == BLOCK_ABILITY_TABLE:
        # 행 = (능력 × 사용자)라 delta 하나가 사용자 수만큼 행을 싣는다(실측: 「거인화」 4행). 관련도
        # delta 상한(relevance_k)은 능력 수만 정하므로 행 수는 여기서 따로 자른다 — 배열 순서가
        # 회차 오름차순(fold 정렬키)이라 뒤쪽 = 최근에 갱신된 능력의 행이다.
        _keep_latest(core, "rows", limits.ability_rows)
    elif block == BLOCK_DEDUCTION_BOARD:
        _limit_deduction_columns(core, limits.deduction_column_total)


def _keep_latest(core: dict[str, Any], array_key: str, limit: int) -> None:
    """배열 뒤쪽(최신) N건만 남긴다 — 병합 순서가 fold 정렬키(회차 오름차순)라 뒤가 최신이다."""
    items = core.get(array_key)
    if isinstance(items, list) and limit > 0 and len(items) > limit:
        core[array_key] = items[-limit:]


def _aligned(
    core: Mapping[str, Any],
    pairs: Sequence[tuple[DeltaRecord, Mapping[str, Any]]],
    array_key: str,
) -> list[DeltaRecord] | None:
    """병합 배열 인덱스 → 출처 delta 정렬(병합이 순수 연결이라 성립). 길이가 어긋나면 None.

    None이면 출처를 모른다는 뜻이라, 출처가 필요한 규칙(첫 등장 회차 정렬·최근 창 인물)은 적용을
    포기하고 단순 최신 절단으로 떨어진다 — 틀린 축으로 자르느니 덜 자른다.
    """
    merged = core.get(array_key)
    if not isinstance(merged, list):
        return None
    owners: list[DeltaRecord] = []
    for record, payload in pairs:
        items = payload.get(array_key)
        if isinstance(items, list):
            owners.extend(record for _ in items)
    return owners if len(owners) == len(merged) else None


def _limit_music(
    core: dict[str, Any],
    pairs: Sequence[tuple[DeltaRecord, Mapping[str, Any]]],
    *,
    limit: int,
    first_ordinals: Mapping[str, int],
    boundary_n: int,
) -> None:
    """06 — **경계 N이 방영 범위 안에 든 곡만** 남기고 OP → ED → 삽입곡 순으로 세운 뒤 상한 M.

    fold accumulate는 "경계 N까지 첫 등장한 곡 전량"을 싣는다. 독자가 이 블록에서 찾는 건 그 회차에
    나온 노래라, 범위 끝(`lastEpisode`, 추출 전용)이 N보다 앞선 곡은 뺀다. 범위 안의 생략 회차는
    구분하지 않는다(범위 기준 — 한 시즌의 OP·ED는 대개 같고 빠지는 회차는 연출상 생략이다). 범위 끝이
    없는 곡(개방 범위·끝을 싣기 전 delta)은 남긴다 — 모르는 끝을 지난 것으로 읽어 조용히 빼지 않는다.

    순서는 종류(OP·ED·그 밖) → 첫 등장 회차 내림차순 → 병합 순서다. 한 회차에 실리는 곡은 대개 그
    회차의 OP·ED라 화면 순서도 그 순서를 따르고, 같은 종류가 둘 이상이면 최근에 시작한 곡이 먼저다.
    상한 M은 안전장치로 남긴다(원천은 전량 보존 — 상한을 늘리면 다음 물질화에서 더 실린다).
    """
    items = core.get("music")
    if not isinstance(items, list) or not items:
        return
    owners = _aligned(core, pairs, "music")
    keep = [i for i, item in enumerate(items) if _song_on_air(item, boundary_n)]

    def first(i: int) -> int:
        # 출처를 모르면(병합 배열과 출처가 어긋남) 병합 순서가 회차 오름차순이라 뒤쪽을 최신으로 본다.
        if owners is None:
            return i
        return first_ordinals.get(owners[i].fold_key, owners[i].max_episode_touched)

    order = sorted(keep, key=lambda i: (_song_kind_rank(items[i]), -first(i), i))
    core["music"] = [items[i] for i in order[:limit]] if limit > 0 else []


_SONG_KIND_ORDER: dict[str, int] = {"OP": 0, "ED": 1}


def _song_kind_rank(item: Any) -> int:
    kind = item.get("type") if isinstance(item, dict) else None
    return _SONG_KIND_ORDER.get(kind, len(_SONG_KIND_ORDER)) if isinstance(kind, str) else 2


def _song_on_air(item: Any, boundary_n: int) -> bool:
    """경계 N이 그 곡의 범위 끝 이하인가 — 시작 쪽은 fold가 이미 ≤N으로 걸렀다."""
    last = item.get("lastEpisode") if isinstance(item, dict) else None
    if isinstance(last, bool) or not isinstance(last, int):
        return True
    return boundary_n <= last


def fill_relation_hops(
    selected: Sequence[DeltaRecord],
    pool: Sequence[DeltaRecord],
    *,
    target: int,
    boundary_n: int,
) -> list[DeltaRecord]:
    """02 — 관련도가 고른 인물의 **1-hop 관계 대상**을 노드 목표까지 보충한다(선택 뒤·상한 앞).

    관련도 선택은 delta 상한(`relevance_k`)과 최근 창으로 인물을 고르는데 인물 delta는 한 회차에
    두세 건뿐이라 관계도가 서너 명에서 끝났다(실측: 35화 3명·37화 4명). 「목표 = 최근 창 인물 +
    1-hop」의 1-hop 절반은 `_limit_relation_nodes`가 **초과분을 자를 때만** 봤고 모자랄 때 채우는
    자리가 없어 목표가 도달 불가였다. 여기서 선택된 인물이 관계로 가리키는 인물의 delta를 최신
    회차 순으로 목표까지 담는다 — 관계선의 반대쪽 노드가 화면에 있어야 그 선이 그려진다.

    보충은 1-hop 한 번뿐이다(2-hop까지 가면 이번 흐름과 무관한 인물이 딸려 온다). 후보는 관련도와
    같은 술어(캐논·활성·미격리·≤N)만 본다 — 관련도가 뺀 이유를 여기서 되돌리지 않는다.
    """
    if target <= 0 or len(selected) >= target:
        return list(selected)
    chosen = {d.delta_id for d in selected}
    subjects = {_subject_entity(d) for d in selected}
    hop_targets: set[str] = set()
    for d in selected:
        for character in d.payload.get("characters") or ():
            if not isinstance(character, dict):
                continue
            for rel in character.get("relations") or ():
                if isinstance(rel, dict) and isinstance(rel.get("characterEntityId"), str):
                    hop_targets.add(rel["characterEntityId"])
    hop_targets -= subjects
    if not hop_targets:
        return list(selected)
    candidates = [
        d
        for d in pool
        if d.delta_id not in chosen
        and getattr(d, "lane", CANON) == CANON
        and getattr(d, "active", True)
        and not getattr(d, "score_quarantined", False)
        and d.max_episode_touched <= boundary_n
        and _subject_entity(d) in hop_targets
    ]
    candidates.sort(key=lambda d: (-d.max_episode_touched, d.delta_id))
    return [*selected, *candidates[: target - len(selected)]]


def _subject_entity(record: DeltaRecord) -> str:
    """관계도 delta의 주체 인물 id(`characters[0].entityId`) — 없으면 빈 문자열."""
    characters = record.payload.get("characters")
    if isinstance(characters, list) and characters and isinstance(characters[0], dict):
        entity = characters[0].get("entityId")
        if isinstance(entity, str):
            return entity
    return ""


def _limit_relation_nodes(
    core: dict[str, Any],
    pairs: Sequence[tuple[DeltaRecord, Mapping[str, Any]]],
    *,
    target: int,
    boundary_n: int,
    window: int,
) -> None:
    """02 — 최근 창 인물 + 그 인물의 1-hop 관계 대상, 노드 **목표** N.

    목표지 hard cap이 아니다: 최근 창 인물만으로 목표를 넘으면 **자르지 않는다**(이번 회차에 나온
    인물을 관계도에서 빼면 독자가 방금 본 인물이 화면에 없다). 반대로 최근 창 인물이 0인 경계
    (그 회차 delta가 없는 흔한 경우)는 pool 최신 회차 인물을 시드로 삼는다 — 빈 관계도는 정보
    소실이라 실패 방향이 아니다.
    """
    characters = core.get("characters")
    if not isinstance(characters, list) or len(characters) <= target:
        return
    owners = _aligned(core, pairs, "characters")
    if owners is None:
        _keep_latest(core, "characters", target)
        return

    floor = boundary_n - window
    seeds = [i for i, owner in enumerate(owners) if owner.max_episode_touched > floor]
    if not seeds:
        latest = max(owner.max_episode_touched for owner in owners)
        seeds = [i for i, owner in enumerate(owners) if owner.max_episode_touched == latest]

    keep = set(seeds)
    hop_targets = {
        rel.get("characterEntityId")
        for i in seeds
        if isinstance(characters[i], dict)
        for rel in (characters[i].get("relations") or [])
        if isinstance(rel, dict) and rel.get("characterEntityId")
    }
    room = target - len(keep)
    if room > 0 and hop_targets:
        hop = [
            i
            for i, ch in enumerate(characters)
            if i not in keep and isinstance(ch, dict) and ch.get("entityId") in hop_targets
        ]
        hop.sort(key=lambda i: (-owners[i].max_episode_touched, i))
        keep.update(hop[:room])
    core["characters"] = [ch for i, ch in enumerate(characters) if i in keep]


def _limit_deduction_columns(core: dict[str, Any], total: int) -> None:
    """09 — 4열 **합계** 상한. 열 순서 고정 라운드로빈으로 배분하고 각 열의 최신(뒤)을 남긴다.

    열별 상한이 아니라 합계인 이유는 계약이 열별 카운트를 `meta`로 노출해 화면 밀도가 합으로
    결정되기 때문이다. 라운드로빈이라 한 열이 다른 열을 굶기지 않고, 열 순서가 고정이라 결정적이다.

    배분 **전에** 본문(`detail`)이 빈 카드를 뺀다. 추론 보드는 열 항목의 본문 칸이 계약상 선택 필드라
    제목만 있는 항목이 추출 검증을 그대로 지난다. 체인소 맨 2화 추출 콜 하나가 낸 카드 8장이 전부
    제목뿐이었고, 그 카드들이 12칸 중 최대 8칸을 차지해 내용 있는 카드를 밀어냈다. 저장된 delta는
    다시 추출되지 않으므로 여기서 걸러야 이미 쌓인 빈 카드까지 소급해 사라진다. 카드 지목은 출처
    표시가 항목과 함께 이 절단을 지나 수거되므로(남은 카드의 지목이 밀리지 않는다) 영향이 없다.
    """
    columns = core.get("columns")
    if not isinstance(columns, dict):
        return
    for name, items in columns.items():
        if isinstance(items, list):
            columns[name] = [item for item in items if _deduction_card_has_detail(item)]
    names = [name for name in _DEDUCTION_COLUMNS if isinstance(columns.get(name), list)]
    names += [
        name
        for name in sorted(columns)
        if name not in _DEDUCTION_COLUMNS and isinstance(columns[name], list)
    ]
    if not names or sum(len(columns[name]) for name in names) <= total:
        return

    quota = dict.fromkeys(names, 0)
    remaining = max(0, total)
    while remaining > 0 and any(quota[name] < len(columns[name]) for name in names):
        for name in names:
            if remaining == 0:
                break
            if quota[name] < len(columns[name]):
                quota[name] += 1
                remaining -= 1
    for name in names:
        items = columns[name]
        columns[name] = items[len(items) - quota[name] :] if quota[name] else []


def _deduction_card_has_detail(item: Any) -> bool:
    """추론 보드 열 항목에 본문이 있는가 — 공백뿐인 본문은 빈 칸이다. 사전 아닌 항목은 판정하지 않고 둔다."""
    if not isinstance(item, dict):
        return True
    detail = item.get("detail")
    return isinstance(detail, str) and bool(detail.strip())
