"""물질화 잡 설정 — 관련도·뷰 노출 상한 체계·K_view·semantic 표본 비율(🔴 운영 튜닝, 코드 기본값 금지).

값 자체는 🔴 운영 튜닝이나 **위치·주입 채널은 이 슬라이스가 강제**하고 값은 config가
공급한다(잡 설정 주입). 활성 프로파일에 결손이면 명시 거부(JobRejected —
빈 실행 금지). 스캐폴드 `orchestration.config`와 동형 검증(코드 기본값 금지).

**뷰 노출 상한 체계**: 프로즈 3블록은 **항목(카드) 단위** 상한(`relevance_item_cap`)으로
선택하고, 선택 결과가 `compaction_min_items` 이상이면 LLM 압축 카드 `compaction_max_cards`장이
항목 배열을 **대체**한다. 구조화 블록은 LLM 무관여 결정적 상한(전투·추론보드·능력표·관계도) —
값은 전부 여기서 공급되고 코드에는 기본값이 없다.
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import Any

from orchestration.errors import JobRejected

from pipeline.extract.vocab import Block


@dataclass(frozen=True)
class MaterializeConfig:
    """물질화 운영 파라미터(잡 설정 주입 스냅샷 — 감사·재현).

    - `relevance_k`                  : 관련도 delta 단위 선택 상한(**구조화 관련도 블록 02·10 전용**).
    - `relevance_similarity_threshold`: 관련도 임베딩 유사도 임계(0~1).
    - `relevance_recent_window`      : 관련도 최근 창 회차 수(경계 인접 고정 포함).
    - `relevance_item_cap`           : 프로즈 3블록 **항목 단위** 선택 상한 = 압축 실패 raw 폴백 상한.
    - `relevance_episode_item_cap`   : **회차당** 항목 상한(라운드로빈 배분 — 회차 커버리지 축).
    - `relevance_similarity_reserve` : 창 고정분이 못 쓰는 예약 슬롯(관련 이전 회차 몫).
    - `strengthen_merge_cap`         : 한 fold 키에 누적할 **강화 delta 수** 상한(도입분은 상한 밖 —
                                       잘리는 것은 언제나 오래된 강화다. 항목 안쪽 길이를 묶는 유일한 축).
    - `compaction_min_items`         : 압축 발동 임계(선택 항목 수 ≥ 이 값이면 카드가 배열을 대체).
    - `compaction_max_cards`         : 압축 카드 상한(회차 경계가 하한을 정한다 — 아래 주의).
    - `compaction_cards_per_episode` : **회차당** 압축 카드 상한(카드 좌표 ↔ 실제 회차 1:1).
    - `battle_recent_limit`          : 08 전투 카드 최신 N건.
    - `battle_open_window_episodes`  : 08 전투가 마지막 교전 뒤 이 회차 수만큼 언급 없이 지나면 그
                                       교전 회차로 자동 종료(추출의 「최근 사건」 목록 창도 같은 값).
    - `ability_row_limit`            : 10 능력표 행 상한(최신 우선). delta 하나가 사용자 수만큼 행을
                                       실으므로 관련도 delta 상한이 행 수를 정하지 못한다.
    - `deduction_column_total`       : 09 추론보드 4열 **합계** 항목 상한.
    - `relation_node_target`         : 02 관계도 노드 **목표**(hard cap 아님 — 최근 창 인물 우선).
    - `music_release_limit`          : 06 삽입곡 상한 M(그 회차 방영 범위 곡 · OP → ED 순 절단 — 안전장치).
    - `k_view`                       : 뷰층 하네스 재수리 상한(기본 보수).
    - `semantic_clean_sample_rate`   : semantic clean 뷰 표본 비율(0~1 — 신호 뷰는 전수).
    - `semantic_enabled`             : 의미 누수 자문 실행 여부(콜 비용 축 — 끌 수 있어야 한다).
    - `compaction_semantic_threshold`: 07 세계관 압축의 의미 클러스터 임계(완전연결 코사인, 0~1).
    - `compaction_semantic_max_group`: 07 클러스터 크기 상한(대량 눌림 방지).
    - `compaction_card_max_chars`    : 압축 카드 description 길이 상한(초과 시 재호출 1회 후 폐기→raw).
    - `compaction_card_target_chars` : 압축 카드 생성 목표 길이(프롬프트 요구치 — 상한 미만).
    - `compaction_semantic_max_chars`: 07 의미 클러스터 글자 예산(카드 한 장이 접는 항목 텍스트 합계 상한).

    `relevance_k`와 `relevance_item_cap`이 **갈라진 축**인 이유: 프로즈 블록은 delta 하나가
    항목 여럿을 실어 delta 상한이 노출량을 못 정한다(실측: 단서 delta 5건 → 카드 9장). 프로즈는
    항목 상한 하나만 보고(그 값이 delta 상한도 겸한다 — delta는 최소 1항목이라 그 이상 필요 없다),
    delta 상한은 항목이 곧 delta인 02·10에만 남는다.

    `relevance_episode_item_cap`·`relevance_similarity_reserve`가 필요한 이유: 항목 예산만으로는
    **어느 회차가** 그 예산을 쓰는지가 정해지지 않아, 최신 회차의 delta 밀도가 높으면 그 회차 하나가
    예산을 전량 먹고 창 안의 이전 회차도 유사도 단계도 전멸한다(실측: 경계 3에서 3화 12건이 예산 12를
    소진 → 1·2화 0건 + 유사도 미실행). 회차당 상한이 배분을 회차 축으로 세우고, 예약분이 「관련 있는
    이전 회차」 슬롯을 창으로부터 지킨다.

    `compaction_max_cards`와 `compaction_cards_per_episode`의 관계: 카드 좌표가 실제 회차와 1:1이어야
    하므로 **회차 경계가 카드 수의 하한**이다(회차 하나 = 최소 카드 하나). 총 상한을 넘기면 오래된
    회차부터 회차당 1장으로 낮추고, 그래도 회차 수가 총 상한을 넘으면 총 상한이 양보한다 — 회차를
    합쳐 카드 하나로 만들면 그 카드의 회차 표기가 거짓이 되기 때문이다(혼합 그룹 금지).

    `semantic_enabled`가 별도 키인 이유: 표본 비율 0은 "clean 뷰 표본 없음"이지 "자문 정지"가 아니다
    (신호 뷰는 비율 무관 전수다). 자문을 통째로 끄는 축은 그래서 따로 서야 하고, 기본값을
    코드에 두지 않는다(결손 시 명시 거부).
    """

    relevance_k: int
    relevance_similarity_threshold: float
    relevance_recent_window: int
    relevance_item_cap: int
    relevance_episode_item_cap: int
    relevance_similarity_reserve: int
    # 타임라인이 싣는 회차 창(경계 포함 최근 K화). 다른 프로즈 블록과 달리 타임라인은 **누적이
    # 아니라 최근 흐름**을 보여 주는 자리라, 관련도 선별에 맡기면 경계마다 앞 회차가 밀려나
    # 「1화만 남고 2·3화가 사라지는」 배열이 된다(실측 원피스 경계 3·4). 창으로 못 박는다.
    timeline_window_episodes: int
    strengthen_merge_cap: int
    compaction_min_items: int
    compaction_max_cards: int
    compaction_cards_per_episode: int
    battle_recent_limit: int
    battle_open_window_episodes: int
    ability_row_limit: int
    deduction_column_total: int
    relation_node_target: int
    music_release_limit: int
    k_view: int
    semantic_clean_sample_rate: float
    semantic_enabled: bool
    # 출연 대조율 fail-safe 임계 — 확신 인물 중 출연 목록 대조 성공 비율이 이 값 미만이면 표출
    # 게이트를 끈다(부실 목록에 화면이 인질로 잡히는 사고 차단). 발동·해제가 프리픽스 산출을
    # 바꾸므로 조립·판별이 같은 값을 읽어야 한다(다른 설정 키와 같은 스냅샷 규율).
    cast_match_ratio_min: float
    # 능력표 설명 길이 임계(문자) — 강화 병합으로 이어 붙은 설명이 이 값을 넘으면 원어 조립이
    # 핵심 위주로 압축한다(능력표는 배열 압축 카드 대상이 아니라 행 설명만 자라는 축).
    ability_description_max_chars: int
    # 07 세계관 압축의 의미 클러스터 축 — 회차 좌표가 없는 블록이라 회차 경계 대신 임베딩 근접
    # (완전연결)으로만 묶는다. 임계·크기 상한이 오병합(무관 주제 병합 사고의 의미 축 재래)을 막는
    # 두 손잡이다. 카드 길이 상한은 전 압축 카드 공통(병합 카드가 사실 합본으로 길어지는 축 통제).
    compaction_semantic_threshold: float
    compaction_semantic_max_group: int
    # 07 의미 클러스터의 글자 예산 — 카드 한 장이 접어야 하는 항목 텍스트 합계 상한. 항목 수 상한만으로는
    # 압축률을 통제하지 못한다(실측: 1,200자대 클러스터가 생성 목표를 내린 뒤에도 상한을 넘겼다).
    compaction_semantic_max_chars: int
    compaction_card_max_chars: int
    # 카드 생성 목표 길이(프롬프트 요구치) — 상한(`compaction_card_max_chars`)보다 작아야 한다.
    # 생성기는 글자를 세지 않아 요구치를 중심으로 ±10% 흔들리므로, 상한을 그대로 요구하면 재호출
    # 뒤에도 몇 자 차이로 폐기된다(실측 15쌍 중 6쌍). 판정은 여전히 상한이 한다.
    compaction_card_target_chars: int
    # 블록별 관련도 유사도 임계 — 앵커(경계 회차 delta 평균 벡터)와의 코사인 분포가 블록마다 다르다.
    # 실측(진격의 거인, text-embedding-3-large): 단서정리는 0.50에서 무관 항목(37화 기준 20화 「숲속
    # 엘빈」 0.45)이 빠지고 이번 흐름 항목(0.52~0.62)이 남는다. 세계관 메모는 설정 사실이라 사건
    # 앵커와 원래 덜 닮아(37화 최대 0.59) 같은 값이면 창 밖 항목이 거의 사라진다. 없는 블록은
    # 공용값(`relevance_similarity_threshold`)을 쓴다 — 관계도·능력표는 종전 그대로다.
    relevance_similarity_threshold_by_block: Mapping[str, float] = field(default_factory=dict)
    # 의미 묶음 블록(세계관·단서) 카드의 길이 **판정** 상한 — 0이면 `compaction_card_max_chars`와 같다.
    # 같은 주제 항목의 사실을 합치는 카드라 원문 합계가 묶음 예산(1,000자) 가까이 오면 첫 시도가
    # 600자를 넘는다(실측 진격거: 840자 이상 묶음 53장 중 39장, 최대 782자 — 세계관 24뷰 중 8뷰가
    # 재호출 뒤에도 넘어 원문 나열로 떨어졌다). 판정에만 쓰이고 카드 버전·프롬프트에는 들어가지
    # 않아, 값을 바꿔도 기존 카드는 재생성되지 않는다. 그 대가로 낮춰도 이미 저장된 긴 카드는
    # 그대로 실리고, 올려도 같은 입력으로 폐기 한도에 이른 뷰는 다시 시도되지 않는다.
    compaction_semantic_card_max_chars: int = 0
    # 타임라인 카드의 길이 **판정** 상한 — 0이면 `compaction_card_max_chars`와 같다. 자막 기반 회차는
    # 줄거리보다 사건이 촘촘해 한 회차를 접은 카드가 600자를 넘기 쉽다(실측 괴수 8호 2기: 14~23화 중
    # 7뷰가 재호출 뒤에도 넘어 원문 나열로 떨어졌고, 그 뷰가 오히려 카드 뷰보다 길었다). 생성 목표는
    # 그대로라 평소 카드 길이는 변하지 않고 폐기선만 물러난다. 의미 묶음 상한과 같이 카드 버전 밖이다.
    compaction_timeline_card_max_chars: int = 0

    def similarity_threshold_for(self, block: str) -> float:
        """그 블록의 관련도 유사도 임계 — 블록별 값이 있으면 그것, 없으면 공용값."""
        return self.relevance_similarity_threshold_by_block.get(
            block, self.relevance_similarity_threshold
        )


def load_materialize_config(doc: dict[str, Any], profile: str) -> MaterializeConfig:
    """활성 프로파일의 [profiles.<p>.materialize] 섹션 로드·검증. 결손 = JobRejected(코드 기본값 금지)."""
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    section = body.get("materialize") if isinstance(body, dict) else None
    if not isinstance(section, dict):
        raise JobRejected(f"프로파일 {profile!r} materialize 섹션 결손(코드 기본값 금지)")

    return MaterializeConfig(
        relevance_k=_require_positive_int(section, "relevance_k", profile),
        relevance_similarity_threshold=_require_ratio(section, "relevance_similarity_threshold", profile),
        relevance_recent_window=_require_positive_int(section, "relevance_recent_window", profile),
        relevance_item_cap=_require_positive_int(section, "relevance_item_cap", profile),
        relevance_episode_item_cap=_require_positive_int(
            section, "relevance_episode_item_cap", profile
        ),
        relevance_similarity_reserve=_require_positive_int(
            section, "relevance_similarity_reserve", profile
        ),
        timeline_window_episodes=_require_positive_int(
            section, "timeline_window_episodes", profile
        ),
        compaction_min_items=_require_positive_int(section, "compaction_min_items", profile),
        ability_description_max_chars=_require_positive_int(
            section, "ability_description_max_chars", profile
        ),
        strengthen_merge_cap=_require_positive_int(section, "strengthen_merge_cap", profile),
        compaction_max_cards=_require_positive_int(section, "compaction_max_cards", profile),
        compaction_cards_per_episode=_require_positive_int(
            section, "compaction_cards_per_episode", profile
        ),
        battle_recent_limit=_require_positive_int(section, "battle_recent_limit", profile),
        battle_open_window_episodes=_require_positive_int(
            section, "battle_open_window_episodes", profile
        ),
        ability_row_limit=_require_positive_int(section, "ability_row_limit", profile),
        deduction_column_total=_require_positive_int(section, "deduction_column_total", profile),
        relation_node_target=_require_positive_int(section, "relation_node_target", profile),
        music_release_limit=_require_positive_int(section, "music_release_limit", profile),
        k_view=_require_positive_int(section, "k_view", profile),
        semantic_clean_sample_rate=_require_ratio(section, "semantic_clean_sample_rate", profile),
        semantic_enabled=_require_bool(section, "semantic_enabled", profile),
        cast_match_ratio_min=_require_ratio(section, "cast_match_ratio_min", profile),
        compaction_semantic_threshold=_require_ratio(
            section, "compaction_semantic_threshold", profile
        ),
        compaction_semantic_max_group=_require_positive_int(
            section, "compaction_semantic_max_group", profile
        ),
        compaction_semantic_max_chars=_require_positive_int(
            section, "compaction_semantic_max_chars", profile
        ),
        compaction_card_max_chars=_require_positive_int(
            section, "compaction_card_max_chars", profile
        ),
        compaction_card_target_chars=_require_target_below_cap(section, profile),
        relevance_similarity_threshold_by_block=_optional_ratio_table(
            section, "relevance_similarity_threshold_by_block", profile
        ),
        compaction_semantic_card_max_chars=_optional_card_cap(
            section, "compaction_semantic_card_max_chars", profile
        ),
        compaction_timeline_card_max_chars=_optional_card_cap(
            section, "compaction_timeline_card_max_chars", profile
        ),
    )


def _optional_ratio_table(section: dict[str, Any], key: str, profile: str) -> dict[str, float]:
    """블록 슬러그 → 0~1 실수 표(선택 키). 부재 = 빈 표(공용값 사용), 모르는 블록·범위 밖 = 거부."""
    raw = section.get(key)
    if raw is None:
        return {}
    if not isinstance(raw, dict):
        raise JobRejected(f"프로파일 {profile!r} materialize.{key} 무효(블록별 표 필요)")
    known = {block.value for block in Block}
    out: dict[str, float] = {}
    for block in raw:
        if block not in known:
            raise JobRejected(f"프로파일 {profile!r} materialize.{key} 모르는 블록: {block!r}")
        out[block] = _require_ratio(raw, block, profile)
    return out


def _require_target_below_cap(section: dict[str, Any], profile: str) -> int:
    """카드 생성 목표는 상한 **미만**이어야 한다 — 같거나 크면 목표를 둔 이유가 사라진다(잡 거부)."""
    target = _require_positive_int(section, "compaction_card_target_chars", profile)
    cap = _require_positive_int(section, "compaction_card_max_chars", profile)
    if target >= cap:
        raise JobRejected(
            f"프로파일 {profile!r} materialize.compaction_card_target_chars({target})는 "
            f"compaction_card_max_chars({cap}) 미만이어야 한다"
        )
    return target


def _optional_card_cap(section: dict[str, Any], key: str, profile: str) -> int:
    """블록별 카드 판정 상한(선택 키) — 부재 = 공용 상한. 있으면 생성 목표보다 커야 한다."""
    if section.get(key) is None:
        return 0
    cap = _require_positive_int(section, key, profile)
    target = _require_positive_int(section, "compaction_card_target_chars", profile)
    if target >= cap:
        raise JobRejected(
            f"프로파일 {profile!r} materialize.compaction_card_target_chars({target})는 "
            f"{key}({cap}) 미만이어야 한다"
        )
    return cap


def _require_bool(section: dict[str, Any], key: str, profile: str) -> bool:
    value = section.get(key)
    if not isinstance(value, bool):
        raise JobRejected(f"프로파일 {profile!r} materialize.{key} 결손/무효(true|false 필요)")
    return value


def _require_positive_int(section: dict[str, Any], key: str, profile: str) -> int:
    value = section.get(key)
    if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
        raise JobRejected(f"프로파일 {profile!r} materialize.{key} 결손/무효(양의 정수 필요)")
    return value


def _require_ratio(section: dict[str, Any], key: str, profile: str) -> float:
    value = section.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise JobRejected(f"프로파일 {profile!r} materialize.{key} 결손/무효(0~1 실수 필요)")
    if not 0.0 <= float(value) <= 1.0:
        raise JobRejected(f"프로파일 {profile!r} materialize.{key} 범위 위반(0~1)")
    return float(value)
