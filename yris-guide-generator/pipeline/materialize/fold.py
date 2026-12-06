"""fold 2레인 — 캐논 베이스 + 필러 구간 스코프 오버레이.

스포일러 1차 권위(스포일러 경계는 회차 스탬프 상한): `max_episode_touched ≤ N` 캐논 delta만 키별 최신으로
접는다. 필러 delta는
**캐논 키 상태를 절대 덮지 못한다**(상태 오염 0 — 통합 fold의 구조적 오염 경로 차단, 배지 필터로는
불충분). **'채점 미완 격리' 마커 delta는 fold 제외**(D3 ⓐ — 검역 fail-open 차단, 재채점 성공 시
마커 해제 → 재물질화). superseded(비활성) 버전 제외(델타는 추가 전용·과거 불변).

필러 오버레이: N이 필러 구간 A 안일 때만 A(그룹)의 필러 delta(≤N)를 **별도 레인**으로 접어 배지
섹션으로 추가. **N > 구간 끝이면 오버레이 즉시 드롭**(본편 복귀 시점부터 캐논만 — 물질화가 N별이라
추가 비용 0). 블록별 정책 = 표.

**소멸(dissipate) delta는 내용이 아니라 상태 신호다**: 종류를 읽지 않고 접으면 무효화된 사실이
그 키의 최신 '내용'으로 뷰에 남는다. 뜻은 블록마다 달라 정책 표의 소멸 축이 정한다 — 유지·항목
철회·종료 전이 셋이며, 종료 전이는 카드 본문을 소멸 delta로 덮지 않고 직전 delta에서 승계한다.

**강화(strengthen) delta는 증분이지 새 판이 아니다**: 추출이 "이전 회차에 이미 있던 사실은 다시
내지 않는다(누적은 물질화 fold 몫)"는 계약으로 증분만 내므로, 키별 최신 1건만 남기면 도입 delta가
쓴 「그게 무엇인가」가 사라진다. 그래서 이 모듈이 키별 **누적 payload**를 만든다 — 같은 항목이면
서술을 잇고 다른 항목이면 나란히 싣되, 레코드 좌표는 최신 delta 그대로다. 강화가 카드 전체를 다시
쓰는 블록(전투 기록)만 정책 표의 강화 축이 교체로 갈라 낸다.
"""

from __future__ import annotations

import copy
import unicodedata
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from pipeline.materialize.card_target import (
    FIELD_FIRST,
    FIELD_JOIN,
    FIELD_LAST,
    SOURCES_KEY,
    same_content_token,
    without_sources,
)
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
    CLOSED_AT_SLOT,
    DELTA_KIND_DISSIPATE,
    DELTA_KIND_NEW,
    REOPENED_KEY_SEP,
)

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.models import DeltaRecord, FillerArc

# ── 베이스 모드 ──────────────────────────────────────────────────────
BASE_ACCUMULATE = "accumulate"  # 키별 최신 ≤N 캐논 delta(대부분 블록)
BASE_EPISODE = "episode"  # 회차 단위 — 경계 N 회차 delta 그대로(episode-summary)
BASE_ROLLING = "rolling"  # 시즌 롤링 요약(season-summary — process SummaryRow 소비, delta 미투입)

# ── 오버레이 모드 ────────────────────────────────────────────────────
OVERLAY_BADGE = "badge"  # 구간 내 필러 항목 별도 배지 섹션
OVERLAY_NONE = "none"  # 오버레이 없음(자체 필러·방송 자산·롤링)
OVERLAY_EXCLUDED = "excluded"  # 구간 안이어도 오버레이 제외(clue/deduction — episode-summary가 커버)

# ── 소멸(dissipate) 처리 축 ──────────────────────────────────────────
# 소멸의 뜻은 블록마다 다르다. 어떤 블록에서는 그 사실이 **끝났다**는 상태 전이고(전투 = 종료 회차
# 확정), 어떤 블록에서는 그 항목이 **철회**된 것이다(단서·타임라인 = 캐논에서 제거). 축을 두지
# 않으면 둘 다 '그 키의 최신 내용'으로 접혀 무효화된 사실이 뷰에 남는다(실측 — 소멸 표시된 타임라인
# 항목이 컷오프 뷰에 그대로 실렸다).
DISSIPATE_KEEP = "keep"  # 상태 전이로 읽지 않는다 — 그 키의 최신 내용으로만 접힌다(기본)
DISSIPATE_WITHDRAW = "withdraw"  # 항목 철회 — 그 키를 캐논에서 뺀다(카드가 사라진다)
DISSIPATE_CLOSE = "close"  # 종료 전이 — 카드는 남고 종료 회차가 확정된다(본문은 승계)

# ── 강화(strengthen) 처리 축 ─────────────────────────────────────────
# 추출은 증분만 낸다 — 누적은 물질화 fold 몫이라는 것이 추출 프롬프트의 약속이다. 그 약속을 지키는 자리가 여기다. 키별 최신 1건만 남기면 도입 delta가 쓴 「그게
# 무엇인가」가 강화 delta의 증분으로 갈아끼워진다(실측: 1화 「고무 성질을 부여하는 악마의 열매」가
# 2화 「고무 몸으로 총알을 튕겨낸다」로 대체돼, 경계 2·3 사용자에게 그 열매의 정체를 설명하는 문장이
# 사라졌다. 세계관 메모·추론보드에서도 같은 손실이 났다).
#
# 추출 쪽에서 강화 delta가 누적본을 통째로 다시 쓰게 하는 대안은 구조적으로 막혀 있다 — 그 프롬프트는
# delta마다 **그 회차 줄거리의 줄 인용**을 요구하는데, 1화 사실은 4화 줄거리에 인용할 줄이 없다.
# 누적을 결정적 코드가 맡는 이유가 그것이고, 프롬프트가 그렇게 약속한 이유도 그것이다.
STRENGTHEN_MERGE = "merge"  # 누적 — 같은 항목은 서술을 잇고, 다른 항목은 나란히 싣는다(기본)
STRENGTHEN_REPLACE = "replace"  # 최신이 통째로 이긴다 — 강화가 카드 전체를 다시 쓰는 블록


@dataclass(frozen=True)
class BlockPolicy:
    """블록별 fold 정책(표). base·overlay·filler_in_base + 관련도 적용 여부 + 소멸 처리 5축.

    `applies_relevance` = 프로즈 bounded 선택 블록(관련도 공용 모듈로 N 뷰 노출분 선택). 키 fold
    블록(관련도 미적용)은 fold 캐논 전량 노출 — 재물질화 후보 = 변경 확정.
    `dissipate` = 그 블록에서 소멸 delta가 뜻하는 것(유지·철회·종료).
    `strengthen` = 그 블록에서 강화 delta가 앞선 내용에 대해 뜻하는 것(누적·교체).
    """

    base: str
    overlay: str
    filler_in_base: bool = False  # music-releases·episode-summary: 필러 delta가 베이스에 동거
    applies_relevance: bool = False  # 프로즈 블록 — 관련도 bounded 선택(FE 스키마 description 정합)
    dissipate: str = DISSIPATE_KEEP  # 소멸 처리 — 파괴적 해석(철회)은 명시 지정한 블록만
    strengthen: str = STRENGTHEN_MERGE  # 강화 처리 — 내용을 잃는 해석(교체)은 명시 지정한 블록만
    # 강화 병합 상한(`strengthen_cap`) 적용 여부. 상한은 프로즈 카드가 한없이 길어지는 것을 막는
    # 축인데, 능력표의 행은 (능력×사용자) 동일성으로 갈려 상한이 자르는 것은 길이가 아니라 **오래된
    # 사용자 행**이다(실측 진격거: 입체기동장치 강화 8건 중 최근 4건만 병합돼 3화의 에렌·아르민 행이
    # 사라짐). 행 설명의 길이는 능력 설명 압축(`ability_description_max_chars`)이 따로 잡는다.
    merge_cap: bool = True
    # 같은 항목의 서술 보존 축. None이면 종전대로 회차마다 문단을 잇는다. 값이 있으면 문자열 서술은
    # **도입분 + 최근 강화 n개**만 남기고(`prose_keep_recent`), 목록형 서술(관계도 `subDescription`
    # 처럼 제목·본문 쌍의 배열)은 **도입 항목 + 최근 n개**만 남긴다(`prose_list_keep_recent`).
    # 이 축이 필요한 블록은 추출이 회차마다 그 대상을 처음부터 다시 소개하는 블록이다 — 문단 잇기가
    # 그 재소개를 카드 안에 쌓는다(실측 체인소 맨 1~12화 관계도: 도입 뒤 문단 136개 중 124개가
    # 「A …Devil Hunter who…」 식 정체 재소개였고, 덴지의 목표가 한 카드에 네 번 실렸다).
    prose_keep_recent: int | None = None
    prose_list_keep_recent: int | None = None


# 표 + FE 스키마 description(관련도 적용 블록)을 그대로 기계화(재서술 아님 — 표 → 코드 매핑).
# 소멸 축을 지정하지 않은 블록은 유지(keep)다: 철회·종료는 뷰에서 카드를 없애거나 상태를 바꾸는
# 파괴적 해석이라, 그 뜻이 확정된 블록에만 준다. 누적 표(능력·인물·삽입곡)에서 항목을 지우면 이미
# 보여 준 회차 정보가 사라지고, 회차 요약은 그 회차의 스냅샷이라 무효화의 대상 자체가 아니다.
BLOCK_POLICIES: dict[str, BlockPolicy] = {
    # 회차 단위 — 필러 회차 요약은 그 회차 delta 그대로(필러 배지), 오버레이=자체가 필러.
    BLOCK_EPISODE_SUMMARY: BlockPolicy(BASE_EPISODE, OVERLAY_NONE, filler_in_base=True),
    # 캐논만 + 구간 내 필러 인물·관계 배지 + 관련도 선택(스키마 02 description).
    # 서술은 도입 + 최신 강화 하나만 남긴다 — 추출이 회차마다 인물을 다시 소개해, 문단을 다 이으면
    # 같은 정체 소개가 카드에 쌓인다. 대신 강화 상한을 끈다: 상한 창이 밀리면 중간 회차 delta가
    # 통째로 빠지면서 그 delta에만 있던 **관계**까지 사라졌다(실측 체인소 맨 12화: 아키 카드에서 5화
    # delta가 밀려 「아키→파워」 관계가 끊기고, 1-hop 보충이 파워를 다시 부르지 못해 노드가 빠졌다).
    # 서술 길이는 위 보존 축이, 관계 수는 프로젝션의 노드 집합이 묶는다.
    BLOCK_CHARACTER_GRAPH: BlockPolicy(
        BASE_ACCUMULATE,
        OVERLAY_BADGE,
        applies_relevance=True,
        merge_cap=False,
        prose_keep_recent=1,
        prose_list_keep_recent=3,
    ),
    # 롤링에 필러 delta 미투입(캐논만) — 필러 회차 버전 = 직전 캐논 버전, 오버레이 없음.
    BLOCK_SEASON_SUMMARY: BlockPolicy(BASE_ROLLING, OVERLAY_NONE),
    # 캐논만(필러 떡밥은 본편 복선 아님) — 오버레이 제외 + 관련도(스키마 04).
    # 소멸 = 항목 철회: 해소된 떡밥은 더 이상 '아직 답이 나오지 않은 단서'가 아니다.
    BLOCK_CLUE_BOARD: BlockPolicy(
        BASE_ACCUMULATE, OVERLAY_EXCLUDED, applies_relevance=True, dissipate=DISSIPATE_WITHDRAW
    ),
    # 캐논만 + 구간 내 사건 포함('최근 흐름'의 실체) + 관련도(스키마 05).
    # 소멸 = 항목 철회: 무효화된 사건을 최근 흐름에 계속 실으면 뷰가 거짓을 말한다.
    BLOCK_TIMELINE: BlockPolicy(
        BASE_ACCUMULATE, OVERLAY_BADGE, applies_relevance=True, dissipate=DISSIPATE_WITHDRAW
    ),
    # 방송 자산 축 — 필러 회차 OP/ED도 포함(분리 불필요), 오버레이 없음.
    BLOCK_MUSIC_RELEASES: BlockPolicy(BASE_ACCUMULATE, OVERLAY_NONE, filler_in_base=True),
    # 캐논만(필러 설정 비정사) + 구간 내 설정 배지 + 관련도(스키마 07).
    BLOCK_WORLD_MEMO: BlockPolicy(BASE_ACCUMULATE, OVERLAY_BADGE, applies_relevance=True),
    # 캐논만(필러 능력·전투의 캐논 상태 오염 금지) + 구간 내 필러 항목 별도 표기.
    # 능력표는 사용자 행을 전 회차 누적한다 — 상한이 자르는 것이 길이가 아니라 사용자 행이다.
    BLOCK_ABILITY_TABLE: BlockPolicy(
        BASE_ACCUMULATE, OVERLAY_BADGE, applies_relevance=True, merge_cap=False
    ),
    # 소멸 = 종료 전이: 전투는 끝나도 카드가 남아야 한다(끝난 전투를 지우면 기록이 아니다).
    # 강화 = 교체: 이 블록의 강화 delta는 장소·발단·진영·결과를 통째로 다시 쓴다(실측). 진영 목록을
    # 누적으로 이으면 같은 전투에 세력이 중복으로 쌓인다 — 카드 전체가 최신 판이어야 정합이다.
    BLOCK_BATTLE_RECORD: BlockPolicy(
        BASE_ACCUMULATE,
        OVERLAY_BADGE,
        dissipate=DISSIPATE_CLOSE,
        strengthen=STRENGTHEN_REPLACE,
    ),
    # 캐논만 + 오버레이 제외.
    BLOCK_DEDUCTION_BOARD: BlockPolicy(BASE_ACCUMULATE, OVERLAY_EXCLUDED),
}


@dataclass(frozen=True)
class FoldResult:
    """fold 산출 — 캐논 베이스 레인 + (선택) 필러 오버레이 레인. 캐논 오염 0(불변식).

    `canon` = 키별 최신 캐논 delta(≤N·미격리·활성). `overlay` = 필러 오버레이 delta(N∈구간일 때만,
    아니면 None). `arc_id` = 활성 오버레이 구간(진단·배지). `dropped_overlay` = N이 구간을 지나
    오버레이가 드롭됐음(관측 — 배지 미표시 근거).

    `canon_first`·`overlay_first` = 그 레인의 fold 키별 **첫 등장 통산 회차**(카드 시작 회차의 원천).
    키별 최신 하나만 접히므로 시작 회차는 접힌 delta가 아니라 **이력**에서 와야 하는데, 그 이력의
    모수는 레인 자격과 같아야 한다 — 레인을 안 보면 필러 회차의 delta가 캐논 카드의 시작 회차를
    앞당겨, 독자에게 **보여준 적 없는 회차를 시작으로 가리키는 카드**가 나간다(반대로 오버레이는
    필러 delta로 서는 레인이라 캐논 모수를 쓰면 배지 카드의 시작 회차가 비거나 캐논을 가리킨다).
    두 레인이 자격이 다르므로 집합도 둘이다. 자격 판정을 여기 두는 이유는 그 규칙의 소유가 fold
    하나이기 때문이다 — 밖에서 다시 쓰면 한쪽이 낡아도 산출은 그럴듯해 보인다.
    """

    block: str
    boundary_n: int
    canon: tuple[DeltaRecord, ...] = ()
    overlay: tuple[DeltaRecord, ...] | None = None
    arc_id: str | None = None
    dropped_overlay: bool = False
    canon_first: Mapping[str, int] = field(default_factory=dict)
    overlay_first: Mapping[str, int] = field(default_factory=dict)
    # 레인별 fold 키 → 그 카드 payload를 만든 delta 열(회차 오름차순). 접힌 레코드는 최신 delta 좌표에
    # 누적 payload만 실으므로, 「이 카드가 어느 회차 사실들로 이뤄졌나」는 여기서만 답할 수 있다
    # (어드민 원천 교정이 고칠 회차 사실을 고르는 재료).
    canon_runs: Mapping[str, tuple[DeltaRecord, ...]] = field(default_factory=dict)
    overlay_runs: Mapping[str, tuple[DeltaRecord, ...]] = field(default_factory=dict)

    def all_deltas(self) -> list[DeltaRecord]:
        """뷰에 들어간 전체 delta 집합(신호 집계 모수 — canon + overlay)."""
        deltas = list(self.canon)
        if self.overlay:
            deltas.extend(self.overlay)
        return deltas


def _eligible(candidates: Sequence[DeltaRecord]) -> list[DeltaRecord]:
    """fold 참여 자격: 활성(델타는 추가 전용·과거 불변) + 채점-미완 격리 아님(D3 ⓐ). 무검사 통과 0."""
    return [d for d in candidates if d.active and not d.score_quarantined]


def _recency(d: DeltaRecord) -> tuple[int, int, str]:
    """키 안에서의 최신 판정 축 — (회차, 버전, delta id). 동률에도 결정적."""
    return (d.max_episode_touched, d.version, d.delta_id)


# ── 누적 병합 축 ─────────────────────────────────────────────────────
# 항목 동일성 축·서술 축은 둘 다 **뷰 계약이 이미 쓰는 필드명**이다. 추출이 계약 유도 스키마로
# 강제되므로 delta payload 어휘가 곧 뷰 계약 어휘이고(프로젝션이 항등인 이유), 여기서 새 어휘를
# 만드는 게 아니라 그 계약을 읽는다.
#
# ⚠️ **내부 참조 필드가 먼저다**(`entityId`·`characterEntityId`·`userEntityId`). 계약만 읽고 표시명
# 필드(`name`)로 잡았다가 실측에서 걸렸다: 인물 항목은 fold 시점에 `name`이 **없다** — 표시명은
# resolve가 프로젝션에서 심고, 그때까지 항목이 들고 있는 것은 코드가 민팅한 참조 id뿐이다. 그래서
# 동일성이 안 잡혀 같은 인물이 경계 뷰에 카드 두 장으로 나왔다. 접기는 프로젝션 **이전** payload를
# 보므로 그 좌표의 필드명을 써야 한다.
#
# 동일성은 실린 것을 **전부 합쳐** 만든다(먼저 나온 하나만 보지 않는다). 능력표 행이 능력명과 사용자를
# 함께 지니는 자리가 그 이유다 — 같은 능력을 두 인물이 쓰면 능력명만으로는 서로 다른 두 행이 한 행으로
# 뭉개져 **없던 사실**이 만들어진다. 반대 방향의 실패(식별 필드가 없어 안 합쳐짐)는 같은 항목이 두 장
# 보이는 것이라 눈에 띄고 거짓말은 아니다. 실패 방향을 그쪽으로 둔다.
# 내부 참조(민팅 id) — fold 좌표에서 실제로 실려 있는 축. 접기 키가 주제를 정하는 배열에서도
# 이 축만은 남는다: 능력표의 키는 능력이고 행은 (능력×사용자)라, 키가 능력을 고정한 뒤에도
# 사용자가 다르면 서로 다른 행이다(합치면 없던 사실이 만들어진다).
_ITEM_REFERENCE_KEYS: tuple[str, ...] = ("entityId", "characterEntityId", "userEntityId")

_ITEM_IDENTITY_KEYS: tuple[str, ...] = (
    *_ITEM_REFERENCE_KEYS,
    # 표시·명칭 축 — 참조 id가 없는 블록(세계관·단서·타임라인·능력명)이 여기 걸린다.
    "title",
    "ability",
    "name",
    "characterName",
    "user",
)
# 서술 축만 잇고 나머지 스칼라는 최신이 이긴다. 서술 필드가 없는 계약(전투 기록)은 이 축이 비어
# 자동으로 최신 승계가 되는데, 그 블록은 강화 축 자체가 교체라 여기까지 오지 않는다.
_ITEM_PROSE_KEYS: tuple[str, ...] = ("description", "detail", "subDescription")

# 표시 이름 축 — 접기 키가 주제를 정하는 배열에서 **도입분이 이기는** 필드들. 참조 id는 여기 없다
# (그건 코드가 찍는 값이라 최신 승계가 옳다).
_ITEM_NAME_KEYS: tuple[str, ...] = ("title", "ability", "name", "characterName", "user")

# 한 접기 키가 곧 한 장의 카드인 항목 배열 — 그 키가 이미 항목의 정체성이라 제목이 흔들려도 같은
# 항목이다. 추론보드의 열 배열(fact·evidence…)은 여기 없다: 그 키는 **보드 하나**이고 열 안에는
# 서로 다른 항목이 여럿 쌓이는 것이 정상이라, 같은 규칙을 걸면 서로 다른 사실이 한 장으로 뭉개진다.
# 능력표 `rows`는 **여기 없다**: 계약이 한 delta에 행 여럿을 허용하고(같은 사용자의 다른 능력)
# 키는 능력 하나만 고정하므로 「한 키 = 한 행」이 성립하지 않는다. 추론보드의 열 배열도 같은
# 이유로 밖이다 — 그 키는 보드 하나이고 열 안에 서로 다른 항목이 쌓이는 것이 정상이다.
_KEY_SCOPED_ITEM_ARRAYS: frozenset[str] = frozenset({"worldMemo", "clue", "timeline"})


def _content_run(ordered: Sequence[DeltaRecord], *, policy: BlockPolicy) -> list[DeltaRecord]:
    """그 키에서 **누적 대상**인 delta 열(회차 오름차순).

    소멸을 어떻게 읽는지에 따라 갈린다. 유지 블록은 소멸도 그냥 내용이라 전량이고, 종료 블록은
    소멸이 "끝났다"는 신호일 뿐 앞선 내용을 무효로 만들지 않으므로 비소멸 전량이다. 철회 블록만
    소멸이 앞선 내용을 캐논에서 빼므로, 철회 뒤 다시 도입된 항목은 **그 이후만** 쌓는다 —
    무효화된 서술이 재도입분에 얹혀 되살아나면 뷰가 거짓을 말한다.
    """
    if policy.dissipate == DISSIPATE_KEEP:
        return list(ordered)
    if policy.dissipate == DISSIPATE_CLOSE:
        return [d for d in ordered if d.kind != DELTA_KIND_DISSIPATE]
    run: list[DeltaRecord] = []
    for record in ordered:
        if record.kind == DELTA_KIND_DISSIPATE:
            run = []
        else:
            run.append(record)
    return run


def _capped(run: Sequence[DeltaRecord], *, cap: int) -> list[DeltaRecord]:
    """도입분 고정 + 최근 강화 `cap`개.

    긴 시리즈에서 한 키에 강화가 수십 번 쌓이면 카드가 한없이 길어진다 — 상한 축이 전부 항목 **개수**
    기준이라(관련도 선택·압축) 항목 **안쪽**을 묶는 층이 여기 말고 없다. 잘려 나가는 것은 언제나
    오래된 강화지 도입분이 아니다: 지금 닫는 결함이 바로 「그게 무엇인지 설명하는 첫 문장이
    사라지는 것」이라, 도입분을 상한에 태우면 같은 사고를 다른 문으로 다시 여는 셈이다.
    """
    if len(run) <= cap + 1:
        return list(run)
    return [run[0], *run[len(run) - cap :]]


def _accumulate(
    latest: DeltaRecord, ordered: Sequence[DeltaRecord], *, policy: BlockPolicy, cap: int
) -> DeltaRecord:
    """키의 누적 payload를 실은 레코드 — **레코드는 최신 그대로**이고 payload만 갈린다.

    최신 레코드를 두고 payload만 바꾸는 것은 종료 전이가 이미 쓰는 모양이다. 회차 좌표·delta id·
    버전이 최신 것으로 남으므로 정렬·관련도 선별·신호 집계가 전부 종전과 같고, 파급이 payload
    안에 갇힌다.
    """
    run = _merge_run(latest, ordered, policy=policy, cap=cap)
    if len(run) <= 1:
        return latest
    retention = _Retention.of(policy)
    payload = _merge_payloads([d.payload for d in run], retention=retention)
    # 환각 자문만은 병합 구간의 합집합이다 — payload에 조상 delta의 서술이 그대로 실리므로
    # 조상의 환각 판정을 최신 플래그가 가리면 「도입 문장이 환각인데 뒤에 강화가 붙은」
    # 가장 흔한 형태가 자문에서 조용히 사라진다(거짓 음성). 다른 플래그(검역·격리)는 delta
    # 축 처리라 최신 그대로가 맞다 — 이 축만 payload와 같은 시야를 가져야 한다.
    # 인용도 플래그와 같은 시야다 — 플래그만 합집합하고 인용을 최신 레코드 값(대개 빈 값)으로
    # 두면, 조상 delta가 지목된 가장 흔한 형태에서 「어느 문장이 무근거인가」가 자문 상세에서
    # 도로 사라진다(이 축을 영속한 이유가 정확히 그 공백이다).
    # 서술 보존 축이 있는 블록은 같은 시야를 **반대 방향으로도** 지킨다: 잘려 나간 중간 문단의
    # 인용이 자문에 계속 따라오면, 게시본에 없는 문장을 무근거라고 지목하는 셈이다.
    flagged = (
        [(d, d.hallucination_claims) for d in run if d.hallucination]
        if retention is None
        else _claims_still_shown(run, payload)
    )
    return replace(
        latest,
        payload=payload,
        hallucination=bool(flagged),
        hallucination_claims=tuple(dict.fromkeys(c for _, claims in flagged for c in claims)),
    )


def _merge_run(
    latest: DeltaRecord, ordered: Sequence[DeltaRecord], *, policy: BlockPolicy, cap: int
) -> list[DeltaRecord]:
    """그 키의 payload를 만드는 delta 열 — 누적이면 내용 열(상한 적용), 교체면 최신 하나."""
    if policy.strengthen == STRENGTHEN_REPLACE:
        return [latest]
    run = _content_run(ordered, policy=policy)
    if policy.merge_cap:
        run = _capped(run, cap=cap)
    return run if len(run) > 1 else [latest]


def field_rule(array: str, name: str) -> str:
    """항목 필드 값이 병합에서 정해지는 방식(`_merge_item`과 같은 판정) — 카드 출처가 값을 내는 사실을 가린다.

    서술 필드는 회차 문단을 잇고, 주제를 정하는 배열(`_KEY_SCOPED_ITEM_ARRAYS`)의 이름 축은 도입분이
    이기며, 나머지는 최신이 이긴다. 병합 규칙이 바뀌면 이 판정도 함께 바뀌어야 한다 — 어긋나면 고쳐도
    화면이 안 바뀌는 사실을 어드민에게 고르게 한다.
    """
    if name in _ITEM_PROSE_KEYS:
        return FIELD_JOIN
    if array in _KEY_SCOPED_ITEM_ARRAYS and name in _ITEM_NAME_KEYS:
        return FIELD_FIRST
    return FIELD_LAST


def merge_run_payloads(payloads: Sequence[Mapping[str, Any]], *, block: str) -> dict[str, Any]:
    """키 하나의 delta 열 payload를 fold와 **같은 규칙**으로 합친다 — 출처를 단 사본을 접는 자리.

    누적 레코드가 싣는 payload(`_accumulate`)와 같은 산식이어야 출처가 화면 카드와 맞는다. 열이
    하나면 합칠 것이 없다(사본 그대로 — fold도 그 delta의 payload를 그대로 싣는다).
    """
    if len(payloads) == 1:
        return copy.deepcopy(dict(payloads[0]))
    return _merge_payloads(payloads, retention=_Retention.of(BLOCK_POLICIES[block]))


@dataclass(frozen=True)
class _Retention:
    """서술 보존 축(정책 표의 두 값) — 병합 함수들이 들고 다니는 형태. 축이 없는 블록은 None."""

    prose: int | None
    items: int | None

    @staticmethod
    def of(policy: BlockPolicy) -> _Retention | None:
        if policy.prose_keep_recent is None and policy.prose_list_keep_recent is None:
            return None
        return _Retention(prose=policy.prose_keep_recent, items=policy.prose_list_keep_recent)


@dataclass(frozen=True)
class _ProseRun:
    """병합 도중의 서술 — 회차별 조각을 문단 하나씩 들고 있다(병합이 끝나면 문자열로 접힌다).

    잇는 도중에 이미 이은 문자열을 문단 구분자로 다시 쪼개면, 한 delta의 서술이 스스로 문단을 나눈
    경우 도입분과 강화분의 경계를 잘못 짚는다. 조각을 따로 들고 있으면 「도입분」이 무엇인지 늘 안다.
    """

    segments: tuple[str, ...]

    @property
    def text(self) -> str:
        return "\n\n".join(self.segments)


def _extend_prose(current: str | _ProseRun, later: str, *, keep: int) -> _ProseRun:
    """서술 잇기(보존 축 판) — 포함 판정은 `_join_prose`와 같고, 남기는 것은 도입분 + 최근 `keep`개다.

    포함 판정을 같게 두는 이유는 남는 문단이 2개 이하인 카드에서 산출이 종전과 바이트 단위로 같아야
    하기 때문이다(그런 카드만 실린 뷰는 입력 해시가 움직이지 않는다).
    """
    if isinstance(current, _ProseRun):
        segments = current.segments
    else:
        segments = (current.strip(),) if current.strip() else ()
    shown = "\n\n".join(segments)
    second = later.strip()
    if not shown:
        return _ProseRun((second,) if second else ())
    if not second or second in shown:
        return _ProseRun(segments)
    if shown in second:
        return _ProseRun((second,))  # 누적본을 통째로 다시 쓴 판 — 그 판이 도입분까지 담고 있다.
    segments = (*segments, second)
    if len(segments) > keep + 1:
        segments = (segments[0], *segments[len(segments) - keep :]) if keep > 0 else (segments[0],)
    return _ProseRun(segments)


def _keep_intro_and_recent(items: list[Any], *, keep: int) -> list[Any]:
    """목록형 서술 — 도입 항목(첫 항목) + 뒤에서 `keep`개. 상한 안이면 그대로."""
    if len(items) <= keep + 1:
        return items
    return [items[0], *items[len(items) - keep :]] if keep > 0 else [items[0]]


def _finalize(value: Any) -> Any:
    """병합 도중의 서술 조각을 문자열로 접는다(병합 결과에 내부 표현이 새지 않게)."""
    if isinstance(value, _ProseRun):
        return value.text
    if isinstance(value, dict):
        return {k: _finalize(v) for k, v in value.items()}
    if isinstance(value, list):
        return [_finalize(v) for v in value]
    return value


def _fold_text(text: str) -> str:
    """인용 대조용 정규화 — 채점기가 인용을 확인할 때 쓰는 것과 같은 축(NFC·casefold·공백 접기)."""
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def _claims_still_shown(
    run: Sequence[DeltaRecord], payload: Mapping[str, Any]
) -> list[tuple[DeltaRecord, tuple[str, ...]]]:
    """환각 판정 delta 중 그 인용이 병합 결과에 아직 남아 있는 것(인용 없는 옛 판정은 그대로 남긴다)."""
    leaves: list[str] = []

    def _collect(value: Any) -> None:
        if isinstance(value, str):
            leaves.append(value)
        elif isinstance(value, dict):
            for item in value.values():
                _collect(item)
        elif isinstance(value, list):
            for item in value:
                _collect(item)

    _collect(payload)
    shown = _fold_text("\n".join(leaves))
    out: list[tuple[DeltaRecord, tuple[str, ...]]] = []
    for d in run:
        if not d.hallucination:
            continue
        if not d.hallucination_claims:
            out.append((d, ()))
            continue
        kept = tuple(c for c in d.hallucination_claims if (f := _fold_text(c)) and f in shown)
        if kept:
            out.append((d, kept))
    return out


def _merge_payloads(
    payloads: Sequence[Mapping[str, Any]], *, retention: _Retention | None = None
) -> dict[str, Any]:
    """회차 순 payload들을 하나로 — 리스트는 항목 동일성으로 잇고, dict는 재귀, 스칼라는 최신 승계."""
    out: dict[str, Any] = {}
    for payload in payloads:
        _merge_into(out, payload, retention=retention)
    return out if retention is None else _finalize(out)


def _merge_into(
    dst: dict[str, Any], src: Mapping[str, Any], *, retention: _Retention | None = None
) -> None:
    for key, value in src.items():
        current = dst.get(key)
        if isinstance(current, list) and isinstance(value, list):
            dst[key] = _merge_items(
                current, value, key_scoped=key in _KEY_SCOPED_ITEM_ARRAYS, retention=retention
            )
        elif isinstance(current, dict) and isinstance(value, dict):
            _merge_into(current, value, retention=retention)
        else:
            dst[key] = copy.deepcopy(value)


def _merge_items(
    earlier: Sequence[Any],
    later: Sequence[Any],
    *,
    key_scoped: bool = False,
    retention: _Retention | None = None,
) -> list[Any]:
    """항목 배열 병합 — 같은 항목이면 합치고, 다른 항목이면 뒤에 잇는다(회차 순 유지).

    동일성이 같은 항목이 이어 붙으면 세계관 카드가 제목만 같은 두 장으로 갈리고, 동일성이 다른
    항목을 합치면 서로 다른 카드가 한 장으로 뭉개진다. 그래서 이 한 판정이 블록마다 알아서
    맞는 답을 낸다 — 추론보드의 강화는 다른 제목으로 오므로 나란히 남고, 세계관·능력표의 강화는
    같은 제목으로 오므로 서술이 이어진다.

    `key_scoped`는 **접기 키가 그 항목의 주제를 이미 정하는 배열**에서 켜진다. 그때는 동일성에서
    **키가 정하는 축**(제목·능력명 등 표시 이름)을 빼고 참조 id만 본다. 이 예외가 필요해진 이유는
    지목 채널이다: 종전에는 제목이 흔들리면 **다른 키**로 갈려 이 함수에 함께 오지도 않았는데,
    지금은 같은 키로 접히므로 제목 축을 그대로 두면 분열이 카드 밖에서 카드 안으로 옮겨올 뿐이다
    (실측: 고무고무 열매 한 키가 제목 3개로 3행).

    참조 id는 남긴다 — 그것이 「같은 능력을 두 인물이 쓰면 한 행으로 뭉개진다」를 막는 축이다.
    능력표의 키는 능력이고 행은 (능력×사용자)라, 키가 능력을 고정한 뒤에도 사용자는 여전히 갈라야
    한다. 추론보드의 열 배열은 아예 이 예외 밖이다(그 키는 보드 하나이고 열 안에 서로 다른 항목이
    쌓이는 것이 정상이라, 같은 규칙을 걸면 서로 다른 사실이 한 장으로 뭉개진다).
    """
    merged = [copy.deepcopy(item) for item in earlier]
    positions: dict[Any, int] = {}
    for pos, item in enumerate(merged):
        if (identity := _identity_of(item, key_scoped=key_scoped)) is not None:
            positions.setdefault(identity, pos)
    for item in later:
        identity = _identity_of(item, key_scoped=key_scoped)
        pos = positions.get(identity) if identity is not None else None
        if pos is None and key_scoped and identity is None and merged and len(later) == 1:
            # 키가 주제를 정하는 배열에서 식별 축이 없고 이번 delta가 **한 건만** 실었으면 가리킬
            # 다른 대상이 없다 — 뒤에 잇지 않고 앞선 항목에 서술을 잇는다. 다건을 실은 delta는
            # 그 안에서 서로 다른 항목이므로 종전 축(제목)으로 가른다.
            pos = 0
        if pos is not None:
            merged[pos] = _merge_item(merged[pos], item, key_scoped=key_scoped, retention=retention)
            continue
        if identity is None and (same := _same_content(merged, item)) is not None:
            # 동일성 축이 없는 항목(문자열 등)은 같은 내용이 두 회차에 실려도 한 번만. 출처 목록은
            # 이어 둔다 — 두 회차 사실이 모두 이 카드를 낸다(한쪽만 고치면 다른 쪽이 같은 값을 다시 낸다).
            _extend_sources(merged[same], item)
            continue
        if identity is not None:
            positions[identity] = len(merged)
        merged.append(copy.deepcopy(item))
    return merged


def _same_content(merged: Sequence[Any], item: Any) -> int | None:
    """동일성 축 없는 항목의 내용 같음 — 출처 목록은 내용이 아니다(회차마다 다르게 달린다).

    출처를 단 병합에서만 목록을 걷고 비교한다. 출처 없는 fold는 종전 그대로 항목 자체를 비교한다.
    """
    if isinstance(item, dict) and SOURCES_KEY in item:
        bare = without_sources(item)
        return next((pos for pos, m in enumerate(merged) if without_sources(m) == bare), None)
    return merged.index(item) if item in merged else None


def _extend_sources(target: Any, item: Any) -> None:
    if not isinstance(target, dict) or not isinstance(item, dict):
        return
    if isinstance(current := target.get(SOURCES_KEY), list) and isinstance(
        extra := item.get(SOURCES_KEY), list
    ):
        target[SOURCES_KEY] = [*current, *(same_content_token(t) for t in extra)]


def _identity_of(item: Any, *, key_scoped: bool = False) -> tuple[tuple[str, str], ...] | None:
    """항목의 동일성 — 계약이 쓰는 식별 필드 전량. 하나도 없으면 None(내용 자체로 본다).

    `key_scoped`면 **표시 이름 축을 뺀다**(접기 키가 이미 그 주제를 정한 자리라 이름이 흔들려도
    같은 항목이다). 참조 id 축은 그대로 남는다 — 키가 능력을 고정한 뒤에도 사용자는 갈라야 한다.
    """
    if not isinstance(item, dict):
        return None
    keys = _ITEM_REFERENCE_KEYS if key_scoped else _ITEM_IDENTITY_KEYS
    parts = tuple(
        (key, value.strip())
        for key in keys
        if isinstance(value := item.get(key), str) and value.strip()
    )
    return parts or None


def _merge_item(
    earlier: Mapping[str, Any],
    later: Mapping[str, Any],
    *,
    key_scoped: bool = False,
    retention: _Retention | None = None,
) -> dict[str, Any]:
    """같은 항목의 두 회차분 — 서술은 잇고, 리스트는 항목 병합, 나머지는 최신이 이긴다.

    `key_scoped`면 **표시 이름은 도입분이 이긴다**(최신 승계에서 뺀다). 주제를 이름 짓는 것은 그
    항목을 처음 낸 delta이고 강화 delta의 제목은 그 회차 증분을 가리킬 뿐이라, 최신이 이기면 카드
    이름이 증분 쪽으로 좁아진다(실측: 「악마의 열매」 카드가 4화 강화분 제목인 「악마의 열매의
    약점」으로 바뀌었다 — 본문은 열매 소개 + 약점 둘 다인데 이름만 약점이 됐다).
    """
    out = dict(earlier)
    for key, value in later.items():
        current = out.get(key)
        if key == SOURCES_KEY and isinstance(current, list) and isinstance(value, list):
            out[key] = [*current, *copy.deepcopy(value)]  # 출처는 잇는다 — 이 항목을 낸 사실이 하나 더다.
            continue
        if key_scoped and key in _ITEM_NAME_KEYS and isinstance(current, str) and current.strip():
            continue  # 도입분이 지은 이름을 증분이 덮지 않는다.
        keep_prose = retention.prose if retention is not None else None
        if (
            key in _ITEM_PROSE_KEYS
            and keep_prose is not None
            and isinstance(current, (str, _ProseRun))
            and isinstance(value, str)
        ):
            out[key] = _extend_prose(current, value, keep=keep_prose)
        elif key in _ITEM_PROSE_KEYS and isinstance(current, str) and isinstance(value, str):
            out[key] = _join_prose(current, value)
        elif isinstance(current, list) and isinstance(value, list):
            merged = _merge_items(current, value, key_scoped=key_scoped, retention=retention)
            if key in _ITEM_PROSE_KEYS and retention is not None and retention.items is not None:
                merged = _keep_intro_and_recent(merged, keep=retention.items)
            out[key] = merged
        elif isinstance(current, dict) and isinstance(value, dict):
            child = dict(current)
            _merge_into(child, value, retention=retention)
            out[key] = child
        else:
            out[key] = copy.deepcopy(value)
    return out


def _join_prose(earlier: str, later: str) -> str:
    """서술 잇기 — 한쪽이 다른 쪽을 이미 담고 있으면 담은 쪽만 쓴다.

    모델이 계약과 달리 누적본을 통째로 다시 쓴 강화 판이 실제로 섞여 온다(실측 — 같은 키의 강화 두
    건 중 하나는 증분, 하나는 전체 재서술이었다). 포함 관계를 양방향으로 보지 않으면 그 판에서 같은
    문장이 카드에 두 번 실린다.

    ⚠️ 부분 겹침(앞 서술의 절반만 되풀이하는 판)은 여기서 못 거른다 — 문장 단위로 쪼개 대조하려면
    언어별 종결 규칙이 필요한데, 이 단계의 서술은 아직 원어(영어)이고 번역은 하류라 그 규칙을 여기
    두면 좌표가 갈린다. 겹친 만큼이 중복으로 남는 것은 과잉이지 거짓이 아니다.
    """
    first, second = earlier.strip(), later.strip()
    if not first:
        return second
    if not second or second in first:
        return first
    if first in second:
        return second
    # 회차 경계에서 **문단**을 나눈다 — 도입 서술이 첫 문단, 이후 회차의 추가분이 다음 문단이다.
    # 공백으로 이어 붙이면 여러 회차의 증분이 한 덩어리가 돼 읽기 어렵다(실측 진격거 인물 설명 6~7
    # 문장). 문단 구분은 원어 뷰에서 정해지고 번역이 그대로 옮긴다(localize의 문단 수 검증).
    return f"{first}\n\n{second}"


def _split_new_battles(pool: Sequence[DeltaRecord], *, policy: BlockPolicy) -> list[DeltaRecord]:
    """뒤 회차의 **new** delta를 신규 키로 갈라낸다(종료 전이 블록만) — 카드 경계는 new만 만든다.

    종전에는 종료점(소멸 delta 또는 결판 표시) 뒤 회차의 delta가 곧 새 전투였다. 그런데 결판 표시는
    모델이 회차를 뽑을 때 찍는 값이라 국면이 정리된 회차마다 찍혔고, 다음 회차가 같은 전투를 잇는
    delta를 내면 fold가 그것을 새 전투로 갈랐다(실측 진격거: 트로스트·여성형 거인·스토헤스·거대 나무·
    평원 전투가 같은 제목 여러 장으로). 이제 「별개 전투」는 모델이 new로 선언한 것뿐이다 —
    같은 이름을 다시 new로 낸 뒤 회차 delta가 새 카드고, 강화·소멸은 어느 회차에 오든 같은 카드다.

    새 키는 `원키#2` 순번 접미(new마다 +1 — `REOPENED_KEY_SEP`)다. 접미 키는 fold 산출 전용이고
    저장소 사실은 원 키 그대로라, 값 교정 소화기가 조회 전에 접미를 벗긴다(`base_fold_key`).
    첫 등장 회차 산출도 같은 분리를 봐야 새 카드의 시작 회차가 그 new 회차로 잡힌다 — 호출자가
    fold 풀과 이력 풀 **양쪽에** 이 함수를 먼저 적용하는 이유다. 같은 회차 안의 new는 가르지 않는다
    (한 버전 안의 재료는 같은 교전이다).
    """
    if policy.dissipate != DISSIPATE_CLOSE:
        return list(pool)
    by_key: dict[str, list[DeltaRecord]] = {}
    for d in pool:
        by_key.setdefault(d.fold_key, []).append(d)
    out: list[DeltaRecord] = []
    for key, records in by_key.items():
        segment, segment_start = 1, None
        for d in sorted(records, key=_recency):
            if segment_start is None:
                segment_start = d.max_episode_touched
            elif d.kind == DELTA_KIND_NEW and d.max_episode_touched > segment_start:
                segment += 1
                segment_start = d.max_episode_touched
            out.append(d if segment == 1 else replace(d, fold_key=f"{key}{REOPENED_KEY_SEP}{segment}"))
    return out


def _latest_per_key(
    pool: Sequence[DeltaRecord],
    *,
    policy: BlockPolicy,
    strengthen_cap: int,
    boundary_n: int | None = None,
    battle_open_window: int | None = None,
) -> tuple[tuple[DeltaRecord, ...], dict[str, tuple[DeltaRecord, ...]]]:
    """키별 누적 접기 + 소멸 처리(표) — fold_key별 max(회차, 버전, delta id)에 누적 payload. 결정적.

    레코드 좌표는 최신 delta 그대로이고 payload만 그 키의 누적본으로 갈린다(강화 축이 교체인
    블록은 최신 payload 그대로). 추출이 증분만 내기로 한 계약의 반대편이 여기다.

    최신 delta가 소멸이면 그 키의 뜻이 갈린다: 철회면 키를 빼고, 종료면 카드를 남긴 채 종료
    회차를 확정한다. 유지면 종전대로 최신 내용으로 접힌다.

    철회·종료 어느 쪽이든 **소멸은 이미 제시된 항목에 대한 상태 신호**라, 그 키를 도입한 delta가
    이 모수 안에 하나도 없으면 소멸로 읽지 않는다. 도입 없는 소멸을 철회로 집행하면 그 회차에
    처음이자 마지막으로 나온 사실이 뷰에서 통째로 사라지는데, 없앨 항목이 애초에 없었으므로 그건
    철회가 아니라 결손이다(실측 — 경계 회차 타임라인 항목 하나가 그렇게 빠졌다). 종료 축이 같은
    상황에서 소멸 delta 자신을 본문으로 삼는 것과 같은 판단이다.
    """
    by_key: dict[str, list[DeltaRecord]] = {}
    for d in pool:
        by_key.setdefault(d.fold_key, []).append(d)
    folded: list[DeltaRecord] = []
    runs: dict[str, tuple[DeltaRecord, ...]] = {}
    for records in by_key.values():
        ordered = sorted(records, key=_recency)
        latest = ordered[-1]
        if policy.dissipate == DISSIPATE_CLOSE:
            folded.append(
                _close_battle(
                    ordered,
                    policy=policy,
                    cap=strengthen_cap,
                    boundary_n=boundary_n,
                    open_window=battle_open_window,
                )
            )
            body = _body_delta(ordered)
            runs[latest.fold_key] = tuple(
                [latest] if body is None else _merge_run(body, ordered, policy=policy, cap=strengthen_cap)
            )
        elif latest.kind != DELTA_KIND_DISSIPATE or policy.dissipate == DISSIPATE_KEEP:
            folded.append(_accumulate(latest, ordered, policy=policy, cap=strengthen_cap))
            runs[latest.fold_key] = tuple(_merge_run(latest, ordered, policy=policy, cap=strengthen_cap))
        elif _body_delta(ordered) is None:
            # 도입 없는 소멸 — 철회할 항목이 없으니 이 delta 자신이 그 키의 유일한 내용이다.
            folded.append(latest)
            runs[latest.fold_key] = (latest,)
        # 철회 — 이 키는 캐논에서 빠진다(무효화된 사실이 뷰에 남지 않게).
    return (
        tuple(sorted(folded, key=lambda d: (d.max_episode_touched, d.fold_key, d.delta_id))),
        runs,
    )


def _concluded_in_episode(record: DeltaRecord) -> bool:
    """항목이 스스로 「이 회차 안 결판」을 선언했는가 — 추출 전용 필드(뷰에는 안 실린다)."""
    items = record.payload.get("battle")
    if not isinstance(items, list) or not items:
        return False
    return all(item.get("concluded") is True for item in items if isinstance(item, dict))


def _body_delta(ordered: Sequence[DeltaRecord]) -> DeltaRecord | None:
    """그 키를 도입한 가장 최근 비소멸 delta — 소멸이 말하는 '이미 제시된 항목'의 실체.

    없으면 이 키는 소멸 delta로만 이뤄져 있다: 승계할 본문도, 철회할 항목도 없다.
    """
    return next((d for d in reversed(ordered) if d.kind != DELTA_KIND_DISSIPATE), None)


def _fought(record: DeltaRecord) -> bool:
    """이 delta의 회차에 교전이 있었는가 — 추출 전용 `battle[].fought`. 표시가 없는 옛 delta는 교전이다."""
    items = record.payload.get("battle")
    rows = [item for item in items if isinstance(item, dict)] if isinstance(items, list) else []
    if not rows:
        return True
    return any(item.get("fought", True) is not False for item in rows)


def _close_battle(
    ordered: Sequence[DeltaRecord],
    *,
    policy: BlockPolicy,
    cap: int,
    boundary_n: int | None,
    open_window: int | None,
) -> DeltaRecord:
    """전투 한 키의 카드 — 본문은 누적본, 끝 회차는 **마지막 교전 회차**, 종료 여부는 최신 delta의 말.

    종료(내부 슬롯 = 끝 회차)는 세 경우다: 최신 delta가 「회차 끝 시점에 끝남」을 찍었거나(잠정 —
    다음 회차에 교전이 이어지면 그 회차 fold에서 다시 열린다), 옛 규약의 소멸 delta가 왔거나,
    창(`open_window`)만큼 교전 없이 지났다(모델이 끝남을 빠뜨려도 영원한 진행 중이 되지 않게).
    끝 회차가 마지막 delta가 아니라 마지막 **교전** 회차인 이유는 뒷정리·회상만 실은 delta가 종료를
    뒤로 밀지 않게 하기 위해서다(실측 원피스: 1화 안에 끝난 전투가 2화 delta로 [1~2]가 됐다).

    소멸 delta는 신호지 새 본문이 아니다 — 본문은 앞선 비소멸 delta의 누적본이다(승계할 것이 없으면
    소멸 delta 자신). 레코드 좌표는 최신 delta 그대로다(정렬·관련도·신호 집계 불변).
    """
    latest = ordered[-1]
    body = _body_delta(ordered)
    if body is None:
        accumulated = latest
    else:
        merged = _accumulate(body, ordered, policy=policy, cap=cap)
        accumulated = merged if latest is body else replace(latest, payload=merged.payload, text=body.text)
    # 교전 회차 열 — 옛 규약의 소멸 delta는 교전 표시가 없어 교전으로 보되, **이미 닫힌 전투에 다시 온
    # 소멸**은 교전이 아니다(끝난 전투를 한 번 더 끝내는 신호에 싸움은 없다). 실측 진격거: 5화에 끝난
    # 월 로제 대치에 10화 소멸이, 25화에 끝난 스토헤스 습격에 26화 소멸이 와서 끝 회차가 그리로 밀렸다.
    fought: list[DeltaRecord] = []
    closed = False
    for d in ordered:
        if d.kind == DELTA_KIND_DISSIPATE and closed:
            continue
        if _fought(d):
            fought.append(d)
            closed = False
        if d.kind == DELTA_KIND_DISSIPATE or _concluded_in_episode(d):
            closed = True
    if not fought:
        fought = [ordered[0]]
    last_fought = fought[-1].max_episode_touched
    # 끝남의 증언은 최신 delta 또는 **마지막 교전 delta**다 — 결판 뒤에 뒷정리만 실은 delta가 와도
    # 그 결판은 유효하고(교전이 없었으니 번복할 근거가 없다), 뒷정리 delta가 끝남을 말해도 유효하다.
    ended = (
        latest.kind == DELTA_KIND_DISSIPATE
        or _concluded_in_episode(latest)
        or _concluded_in_episode(fought[-1])
    )
    aged = (
        open_window is not None
        and boundary_n is not None
        and boundary_n - last_fought >= open_window
    )
    if not (ended or aged):
        return accumulated
    payload = dict(accumulated.payload)
    payload[CLOSED_AT_SLOT] = last_fought
    return replace(accumulated, payload=payload)


def containing_arc(arcs: Sequence[FillerArc], boundary_n: int) -> FillerArc | None:
    """N을 포함하는 필러 구간(구간은 회차 구간이 서로소 — 최대 1개). 없으면 None(캐논 회차)."""
    for arc in arcs:
        if arc.start <= boundary_n <= arc.end:
            return arc
    return None


def _arc_scope(arc: FillerArc, arcs: Sequence[FillerArc]) -> set[str]:
    """오버레이 스코프 arc_id 집합 — 그룹이면 그룹 전 구간(크로스오버 연속성), 아니면 단일 구간."""
    if arc.group_id is None:
        return {arc.arc_id}
    return {a.arc_id for a in arcs if a.group_id == arc.group_id}


def fold(
    candidates: Sequence[DeltaRecord],
    *,
    boundary_n: int,
    block: str,
    strengthen_cap: int,
    filler_arcs: Sequence[FillerArc] = (),
    battle_open_window: int | None = None,
) -> FoldResult:
    """2레인 fold — 캐논 베이스 + 필러 오버레이(N∈구간). 캐논 오염 0·격리 제외(D3).

    베이스 모드(표): accumulate(키별 누적 ≤N 캐논) / episode(경계 회차 delta) / rolling
    (캐논만 — SummaryRow는 projection 소비). 오버레이: badge(구간 내 배지) / none / excluded.
    소멸 처리(표): keep(최신 내용) / withdraw(키 철회) / close(종료 회차 확정·본문 승계).
    강화 처리(표): merge(항목 누적) / replace(최신 판 전체).

    `strengthen_cap` = 한 키에 누적할 강화 delta 수 상한(도입분은 상한 밖 — `_capped`).
    `battle_open_window` = 전투가 마지막 교전 뒤 이 회차 수만큼 언급 없이 지나면 자동 종료(None =
    자동 종료 없음 — 종전 거동).
    """
    policy = BLOCK_POLICIES[block]
    eligible = _eligible(candidates)

    canon, canon_runs = _fold_base(
        eligible,
        boundary_n=boundary_n,
        policy=policy,
        strengthen_cap=strengthen_cap,
        battle_open_window=battle_open_window,
    )
    overlay, overlay_runs, arc_id, dropped = _fold_overlay(
        eligible,
        boundary_n=boundary_n,
        policy=policy,
        filler_arcs=filler_arcs,
        strengthen_cap=strengthen_cap,
        battle_open_window=battle_open_window,
    )
    return FoldResult(
        block=block,
        boundary_n=boundary_n,
        canon=canon,
        overlay=overlay,
        arc_id=arc_id,
        dropped_overlay=dropped,
        # 이력 풀에도 new 분리를 먼저 적용한다 — 접미 키의 첫 등장 회차가 그 new 회차로 잡혀야
        # 새 카드의 시작 회차가 원 전투의 시작을 가리키지 않는다.
        canon_first=_first_ordinals(
            _split_new_battles(
                _base_pool(eligible, boundary_n=boundary_n, policy=policy), policy=policy
            )
        ),
        overlay_first=_first_ordinals(
            _split_new_battles(
                _overlay_pool(
                    eligible, boundary_n=boundary_n, policy=policy, filler_arcs=filler_arcs
                ),
                policy=policy,
            )
        ),
        canon_runs=canon_runs,
        overlay_runs=overlay_runs,
    )


def _first_ordinals(pool: Sequence[DeltaRecord]) -> dict[str, int]:
    """fold 키별 첫 등장 통산 회차 — 모수는 **호출자가 정한 레인 자격**이다.

    자격 판정을 인자로 받는 것이 계약이다: 여기서 다시 거르면 레인 규칙이 두 벌이 되고, 한쪽이 낡아도
    산출은 그럴듯해 보인다(카드가 그냥 다른 회차를 가리킬 뿐이다).
    """
    first: dict[str, int] = {}
    for d in pool:
        current = first.get(d.fold_key)
        if current is None or d.max_episode_touched < current:
            first[d.fold_key] = d.max_episode_touched
    return first


def _base_pool(
    eligible: Sequence[DeltaRecord], *, boundary_n: int, policy: BlockPolicy
) -> list[DeltaRecord]:
    """캐논 레인의 **이력 모수** — 접기 전, ≤N·캐논(또는 베이스 동거 허용 블록).

    베이스가 회차 단위인 블록도 여기서는 ≤N이다: 접히는 것은 경계 회차 delta 하나지만 「이 키가 언제
    처음 나왔나」는 그 이력에서만 답할 수 있고, 그것이 카드 시작 회차의 뜻이다.
    """
    return [
        d
        for d in eligible
        if d.max_episode_touched <= boundary_n and (d.is_canon or policy.filler_in_base)
    ]


def _overlay_pool(
    eligible: Sequence[DeltaRecord],
    *,
    boundary_n: int,
    policy: BlockPolicy,
    filler_arcs: Sequence[FillerArc],
) -> list[DeltaRecord]:
    """오버레이 레인의 이력 모수 — `_fold_overlay`가 접는 것과 **같은 자격**(구간·필러·≤N)."""
    if policy.overlay != OVERLAY_BADGE:
        return []
    arc = containing_arc(filler_arcs, boundary_n)
    if arc is None:
        return []
    scope = _arc_scope(arc, filler_arcs)
    return [
        d
        for d in eligible
        if not d.is_canon and d.filler_arc_id in scope and d.max_episode_touched <= boundary_n
    ]


def _fold_base(
    eligible: Sequence[DeltaRecord],
    *,
    boundary_n: int,
    policy: BlockPolicy,
    strengthen_cap: int,
    battle_open_window: int | None = None,
) -> tuple[tuple[DeltaRecord, ...], dict[str, tuple[DeltaRecord, ...]]]:
    """캐논 베이스 레인 — 필러 delta는 베이스에 절대 유입 금지(filler_in_base 예외 블록만 허용)."""
    if policy.base == BASE_EPISODE:
        # 회차 단위 — 경계 N 회차 delta 그대로(필러 회차면 그 필러 delta, 배지는 projection).
        pool = [
            d
            for d in eligible
            if d.max_episode_touched == boundary_n and (d.is_canon or policy.filler_in_base)
        ]
        return _latest_per_key(pool, policy=policy, strengthen_cap=strengthen_cap)

    # accumulate·rolling 공통: ≤N. filler_in_base면 필러도 베이스 동거(music-releases 방송 자산 축).
    pool = [
        d
        for d in eligible
        if d.max_episode_touched <= boundary_n and (d.is_canon or policy.filler_in_base)
    ]
    return _latest_per_key(
        _split_new_battles(pool, policy=policy),
        policy=policy,
        strengthen_cap=strengthen_cap,
        boundary_n=boundary_n,
        battle_open_window=battle_open_window,
    )


def _fold_overlay(
    eligible: Sequence[DeltaRecord],
    *,
    boundary_n: int,
    policy: BlockPolicy,
    filler_arcs: Sequence[FillerArc],
    strengthen_cap: int,
    battle_open_window: int | None = None,
) -> tuple[
    tuple[DeltaRecord, ...] | None, dict[str, tuple[DeltaRecord, ...]], str | None, bool
]:
    """필러 오버레이 레인 — N∈구간일 때만(badge 정책). N>구간 끝이면 드롭(오버레이 None)."""
    if policy.overlay != OVERLAY_BADGE:
        return None, {}, None, False

    arc = containing_arc(filler_arcs, boundary_n)
    if arc is None:
        # 캐논 회차(구간 밖) — 오버레이 드롭. 필러 구간이 있었으면 '지나서 드롭'으로 관측.
        dropped = any(a.end < boundary_n for a in filler_arcs)
        return None, {}, None, dropped

    pool = _overlay_pool(eligible, boundary_n=boundary_n, policy=policy, filler_arcs=filler_arcs)
    folded, runs = _latest_per_key(
        _split_new_battles(pool, policy=policy),
        policy=policy,
        strengthen_cap=strengthen_cap,
        boundary_n=boundary_n,
        battle_open_window=battle_open_window,
    )
    return folded, runs, arc.arc_id, False
