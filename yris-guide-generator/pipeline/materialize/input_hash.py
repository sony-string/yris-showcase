"""입력 해시(재물질화 판별) + 재물질화 2단계 판별.

**렌더에 영향을 주는 모든 내용 입력이 해시 안에** — 하나라도 밖에 있으면 'stale 구조적 차단'이 거짓이
된다. 성분은 **이 뷰가 실제로 만든 산출**과 **절단선 뒤 단계가 읽는 내용 입력**, 그리고 축별 **산출
세대 번호**다: 프리픽스 payload(두 레인 gate① 산출) · 마스킹(적용 표면·gate② 표면·번역 보호 집합·표기
치환 규칙) · 카드 지목 좌표 · 신호 판정 // 압축 카드 본문 지문 · FE 계약 버전 · 프로젝션 입력 //
번역 원천 지문 // 산출 세대(번역·압축·루브릭).

**해시에는 내용만, 제조법은 기록으로**: 번역 프롬프트·모델, 심판 루브릭·모델, 압축 프롬프트·모델, 재수리
상한은 성분이 아니라 뷰 행의 제조 기록이다(`materialize.recipe`). 제조법을 성분에 두면 비용 최적화
하나가 기존 작품 전 뷰의 재번역·재채점을 부른다. 산출을 바꾸려는 변경만 그 축의 세대를 올린다.

절단선은 **무LLM 프리픽스**(fold → 관련도 선별 → 2레인 core 조립 → resolve → gate①)이고 그 뒤가
압축(LLM)·번역·gate②·프로젝션·심판이다. 이 선을 고른 이유는 여기가 LLM과 부수효과가 없는 마지막
지점이라 판별 ②단계의 무LLM 계약을 지키면서, 재료를 어떻게 썼는가의 대부분이 이미 확정되기 때문이다.

반대 방향의 규율도 같은 무게다: **소비하지 않는 값은 담지 않는다.** 담으면 산출이 그대로인데
해시만 움직여 과거 경계 뷰가 매 증분 재물질화된다(실측: 3~4화 증분에서 과거 경계 뷰 40장이
재생성됐고 그중 30장은 payload가 바이트 단위로 같았다). 상류 원천 행을 담던 종전 설계가 정확히 그
병이었다 — 성분 이름이 전부 상류 테이블 이름이라 "이 뷰가 그중 무엇을 쓰는가"를 **소비가 일어나기
전에** 추측으로 답해야 했고, 그 추측이 과포함·과소 양방향으로 틀렸다.

**해시 2층**: **전체 입력 해시**(전 성분 — 재물질화 판별 권위) ⊃ **프로즈 영향 해시**
(**데이터-only 성분 3종**(카드 지목 좌표·신호 판정·프로젝션 입력) 제외). 프로즈 영향 해시는 semantic
배치 판정의 콘텐츠 버전이라, 데이터-only 변경 재물질화가 자문을 재발화하지 않는 **구조적** 보장이다.
뷰층 하네스의 재채점 판단은 해시가 아니라 **심판 입력 지문**이다(`materialize.harness_loop`).

**재물질화 2단계**: ① 후보 = 스탬프 산술(변경 delta 블록 × 경계 N≥k × 언어 — **채점 상태 변경**
delta도 변경 취급, D3 ⓒ) + **원천 변경 종류별 결정적 산출 규칙**(`CHANGE_KIND_RULES`)
② 후보별 **무LLM 프리픽스만 재계산**해 입력 해시 비교 → 변경 뷰만 재생성.
재개 권위(FR-15)는 orchestration — 여기는 판별 산술까지.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from orchestration.hashing import input_hash as _sha256

from pipeline.materialize.models import (
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    ViewKey,
)

if TYPE_CHECKING:
    from collections.abc import Collection, Mapping, Sequence

    from pipeline.materialize.models import DeltaRecord

# 입력 해시 성분 키(완전성 계약 — 하나라도 빠지면 stale 구조적 차단이 거짓). 성분은 **이 뷰가 실제로
# 만든 산출**, **절단선 뒤 단계가 읽는 내용 입력**, **축별 산출 세대**로 갈린다. 절단선 = 무LLM
# 프리픽스(fold → 관련도 선별 → 2레인 core → resolve → gate①)이고, 그 뒤가 압축·번역·gate②·
# 프로젝션·심판이다.
HASH_COMPONENT_KEYS: tuple[str, ...] = (
    # Ⅰ. 프리픽스 산출 4종 — 이 뷰가 실제로 만든 것.
    "prefix_payload",
    "prefix_masking",
    "prefix_card_targets",
    "prefix_signals",
    # Ⅱ. 절단선 뒤 내용 입력 3종 — 프리픽스 산출로는 원리적으로 안 잡히는 축.
    "compaction_ref",
    "contract_version",
    "projection_inputs",
    # Ⅲ. 번역 뷰 전용 — 번역 원천(원어 확정본 원천 스냅샷)의 지문. 원어 뷰는 빈 값이 정확한 값이다
    # (그 뷰는 원천을 소비하지 않는다). 번역 뷰에서 이 값이 빠지면 원어가 수리·재조립돼도 번역
    # 해시가 한 비트도 안 움직여 「원어는 고쳐졌는데 번역은 옛 내용」이 무증상으로 굳는다.
    "source_view_ref",
    # Ⅳ. 축별 산출 세대 — 그 뷰가 실제로 태우는 축(번역·압축·루브릭)의 세대 번호만. 제조법 자체는
    # 성분이 아니다(`materialize.recipe`) — 세대는 「산출을 바꾸려는 변경」만 올린다.
    "output_generations",
)

# 정의 교체 **이전**(v1.2.0)의 성분 키 — 옛 행의 저장 해시를 알아보는 데만 쓴다(`legacy_input_hash`).
LEGACY_HASH_COMPONENT_KEYS: tuple[str, ...] = (
    "prefix_payload",
    "prefix_masking",
    "prefix_card_targets",
    "prefix_signals",
    "compaction_ref",
    "localize_identity",
    "judge_identity",
    "contract_version",
    "projection_inputs",
    "source_view_ref",
)

# **데이터-only 성분**(해시 2층 — 프로즈 영향 해시에서 제외되는 성분 정본). 이 셋만 제외한다:
# 값이 바뀌어도 심판·자문이 보는 문자열은 한 바이트도 안 바뀐다. 카드 지목 좌표는 payload 밖 컬럼이고,
# 신호는 뷰 행의 검수 라우팅이며, 프로젝션 입력은 gate② 뒤에 코드가 얹는 값이다.
# 목록을 넓히면 프로즈가 바뀐 뷰의 재채점이 조용히 스킵된다(자문·심판 스테일).
DATA_ONLY_COMPONENT_KEYS: tuple[str, ...] = (
    "prefix_card_targets",
    "prefix_signals",
    "projection_inputs",
)

# 프로즈 영향 해시 성분(전체 ∖ 데이터-only) — 순서는 전체 목록을 따른다(문서 대조 가독).
PROSE_COMPONENT_KEYS: tuple[str, ...] = tuple(
    key for key in HASH_COMPONENT_KEYS if key not in DATA_ONLY_COMPONENT_KEYS
)


@dataclass(frozen=True)
class InputHashComponents:
    """물질화 입력 해시 성분 전량. 필드 하나라도 누락되면 stale 구조적 차단이 거짓.

    dataclass가 전 필드를 요구해 **구조적으로** 누락을 막는다 — payload 직렬화(`to_payload`)는
    HASH_COMPONENT_KEYS 전량을 담고, 누락 시 `assert_complete`가 fail-loud.

    ⚠️ 성분은 상류 원천 행이 아니라 **산출과 소비 인자**다. 원천 행을 담던 종전 설계는 "이 뷰가
    그중 무엇을 쓰는가"를 조립보다 **앞에서** 답해야 했고(소비 대상 문자열이 아직 없는 시점이다),
    그 답이 대리 코퍼스 위의 추측이라 양방향으로 틀렸다 — 산출이 그대로인데 해시만 움직이거나
    (헛 재물질화), 산출이 달라지는데 해시가 가만히 있거나(무증상 스테일).

    ⚠️ **성분 하나를 늘릴 때는 소비 쪽 완전성 검사를 함께 본다**(`tests/test_input_hash_completeness.py`).
    절단선 뒤에 새 입력 채널이 조용히 생기면 그것이 곧 무증상 스테일이다.
    """

    # ── Ⅰ. 프리픽스 산출 4종 ────────────────────────────────────────
    # 두 레인 gate① payload 다이제스트(오버레이 부재는 명시 표식 — 배지 유무 전이가 보여야 한다).
    prefix_payload: tuple[str, ...] = ()
    # gate①이 실제로 적용한 표면 · 원문 근거로 좁힌 gate② 표면 2축 · 번역 보호 집합 · 이 뷰에 닿는
    # 등재 표기 치환 규칙. payload 다이제스트가 접어 버리는 「무엇을 가렸나」를 여기가 편다.
    prefix_masking: tuple[tuple[str, ...], ...] = ()
    # 두 레인 카드 지목 좌표 — payload 밖 컬럼이지만 레인 core 조립이 결정적으로 낸다.
    prefix_card_targets: tuple[tuple[str, ...], ...] = ()
    # 신호 **판정 자체**(LLM 이후 축 제외) + 검역 delta 집합 + 정본 미확보 표면.
    prefix_signals: tuple[tuple[str, ...], ...] = ()
    # ── Ⅱ. 절단선 뒤 내용 입력 3종 ──────────────────────────────────
    # 이 뷰가 실을 압축 카드의 (행 키, **본문 지문**). 압축 대상 밖 블록·임계 미만 뷰는 부재 표식.
    # 카드를 싣는지(재사용 판정)는 항목 선택·그룹 텍스트·압축 세대의 함수라, 그 셋이 바뀌면 저장 카드가
    # 재사용 판정에서 빠져 이 값이 부재 표식으로 바뀐다 — 버전을 따로 담지 않아도 전이가 보인다.
    compaction_ref: tuple[str, ...] = ()
    # 이 블록 FE 계약 스키마의 콘텐츠 해시. **프로즈 축이다** — 계약이 번역 대상 문자열 집합
    # (`non_translatable_paths`)과 심판 지적 자리 어휘(`view_sections`)를 정하므로, 데이터-only로
    # 두면 계약 개정 뒤 뷰가 재물질화돼도 자문 재실행이 조용히 스킵된다.
    contract_version: str = ""
    # project가 gate② **뒤에** 심는 값 중 이 블록이 실제로 심는 것만(축·회차 제목·곡 링크 URL).
    projection_inputs: tuple[tuple[str, ...], ...] = ()
    # 번역 뷰만 (원어 확정본 원천 스냅샷의 지문,) — **프로즈 성분**이다. 데이터-only로 내리면 원어
    # 본문이 바뀌어 번역본이 통째로 달라져도 프로즈 해시가 안 움직여 자문이 조용히 스킵된다.
    source_view_ref: tuple[str, ...] = ()
    # ── Ⅳ. 축별 산출 세대 ──────────────────────────────────────────
    # 그 뷰가 태우는 축만(번역 뷰의 번역 · 압축 대상 원어 뷰의 압축 · 심판 배선의 루브릭).
    output_generations: tuple[str, ...] = ()

    def to_payload(self) -> dict[str, Any]:
        """정규 직렬화용 dict — HASH_COMPONENT_KEYS 전량(정렬은 hashing이 담당)."""
        return {
            "prefix_payload": list(self.prefix_payload),
            "prefix_masking": [list(x) for x in self.prefix_masking],
            "prefix_card_targets": [list(x) for x in self.prefix_card_targets],
            "prefix_signals": [list(x) for x in self.prefix_signals],
            "compaction_ref": list(self.compaction_ref),
            "contract_version": self.contract_version,
            "projection_inputs": [list(x) for x in self.projection_inputs],
            "source_view_ref": list(self.source_view_ref),
            "output_generations": list(self.output_generations),
        }


def assert_complete(payload: dict[str, Any]) -> None:
    """입력 해시 payload가 성분 전량을 담았는지 fail-loud 검증(누락 = stale 거짓)."""
    missing = [k for k in HASH_COMPONENT_KEYS if k not in payload]
    if missing:
        msg = f"입력 해시 성분 누락(stale 구조적 차단 거짓 — FM-7): {missing}"
        raise ValueError(msg)


def compute_input_hash(components: InputHashComponents) -> str:
    """**전체 입력 해시** — 성분 전량 → content-addressed sha256(재물질화 판별 권위).

    담을 키를 명시로 고른다 — payload를 통째로 넘기면 병행 계산 중인 프리픽스 성분이 그 순간부터
    판별 권위에 실려, 정의 교체를 옛 성분 제거와 같은 릴리스에 묶어 둘 수가 없다.
    """
    payload = components.to_payload()
    assert_complete(payload)
    return _sha256({key: payload[key] for key in HASH_COMPONENT_KEYS})


def compute_prose_hash(components: InputHashComponents) -> str:
    """**프로즈 영향 해시** — 데이터-only 3종을 뺀 성분의 sha256(해시 2층).

    semantic 배치 판정의 콘텐츠 버전이다. 링크 승인·회차명 교정 같은 데이터-only 변경은 이 값을 바꾸지
    않으므로 자문 재호출이 0이다. 반대로 fold·관련도·번역·조립에 닿는 성분이 하나라도 바뀌면 값이
    바뀐다.
    """
    payload = components.to_payload()
    assert_complete(payload)
    return _sha256({key: payload[key] for key in PROSE_COMPONENT_KEYS})


@dataclass(frozen=True)
class LegacyIdentity:
    """옛 정의(v1.2.0)에만 있던 성분 3종 — 옛 산식 그대로의 값(`materialize.recipe.V120` 기준)."""

    compaction_ref: tuple[str, ...]
    localize_identity: tuple[str, ...]
    judge_identity: tuple[str, ...]


def legacy_prose_hash(components: InputHashComponents, legacy: LegacyIdentity) -> str:
    """정의 교체 **이전**의 프로즈 영향 해시 — 옛 판이 판정을 받던 조건(옛 멱등 키)을 다시 낸다.

    옛 판의 판정 승계 자격을 가리는 데 쓴다: 이 값이 옛 판에 적힌 프로즈 해시와 같으면 그 판을 채점할
    때의 프로즈 입력(원천 스냅샷 포함)이 지금과 같다.
    """
    payload = components.to_payload()
    payload["compaction_ref"] = list(legacy.compaction_ref)
    payload["localize_identity"] = list(legacy.localize_identity)
    payload["judge_identity"] = list(legacy.judge_identity)
    return _sha256(
        {key: payload[key] for key in LEGACY_HASH_COMPONENT_KEYS if key not in DATA_ONLY_COMPONENT_KEYS}
    )


def legacy_input_hash(components: InputHashComponents, legacy: LegacyIdentity) -> str:
    """정의 교체 **이전**의 전체 입력 해시 — 옛 행의 저장 해시를 알아보는 데만 쓴다.

    옛 정의는 내용 성분에 제조법 3종(압축 참조의 버전 · 번역 정체성 · 심판 정체성)을 섞었다. 내용
    성분은 지금 값 그대로 두고 그 셋만 v1.2.0 운영 제조법으로 채워 옛 산식을 다시 낸다 — 같으면 그 행은
    「그때 입력 그대로」다. 제조법을 지금 값이 아니라 v1.2.0 값으로 채우는 것이 요점이다: 지금 값으로
    채우면 제조법이 한 번 바뀐 뒤로 옛 행이 전부 어긋나 다시 만들어진다.
    """
    payload = components.to_payload()
    payload["compaction_ref"] = list(legacy.compaction_ref)
    payload["localize_identity"] = list(legacy.localize_identity)
    payload["judge_identity"] = list(legacy.judge_identity)
    return _sha256({key: payload[key] for key in LEGACY_HASH_COMPONENT_KEYS})


# ── 재물질화 2단계 판별 ──────────────────────────────────────────────
REASON_VERSION = "version"  # delta 활성 버전 변경(교정·재추출)
REASON_SCORE_STATE = "score_state"  # 채점 상태 변경(채점-미완 격리 마커 부여/해제 — D3 ⓒ)


@dataclass(frozen=True)
class ChangedDelta:
    """재물질화 트리거 delta — 활성 버전 변경 ∨ 채점 상태 변경(D3 ⓒ). 스탬프 산술의 축."""

    delta_id: str
    block: str
    source_episode: int  # 이 delta가 건드린 회차(k — 후보 경계 = N ≥ k)
    reason: str = REASON_VERSION


@dataclass(frozen=True)
class RematCandidate:
    """재물질화 후보 뷰(스탬프 산술 산출) — 4튜플. ②단계 무LLM 프리픽스 재계산 대상."""

    key: ViewKey
    trigger_delta_id: str


def candidate_views(
    changed: Sequence[ChangedDelta],
    *,
    anime_id: int,
    max_boundary: int,
    langs: Sequence[str],
) -> list[RematCandidate]:
    """① 후보 산술 — 변경 delta 블록 × 경계 N∈[k, max_boundary] × 언어. 다른 블록·이전 경계 제외.

    수학적으로 N < k 뷰는 이 delta를 포함하지 않으므로(fold ≤N) 후보에서 자동 배제 — 판별 비용 0.
    """
    seen: set[tuple[int, int, str, str]] = set()
    candidates: list[RematCandidate] = []
    for cd in changed:
        for n in range(cd.source_episode, max_boundary + 1):
            for lang in langs:
                marker = (anime_id, n, lang, cd.block)
                if marker in seen:
                    continue
                seen.add(marker)
                candidates.append(
                    RematCandidate(
                        key=ViewKey(anime_id=anime_id, boundary_n=n, lang=lang, block_type=cd.block),
                        trigger_delta_id=cd.delta_id,
                    )
                )
    return candidates


# ── 비-delta 후보 산출 규칙표(**원천 변경 종류** → 뷰 반경) ─────────────
# ①단계의 스탬프 산술은 **변경 delta**를 축으로 쓴다. delta 축이 없는 변경(글로서리 교정·정책 강화·
# 링크 승인·회차명 교정·계약 개정·요약 재생성)은 종류마다 자기 반경이 있고, 그 반경이 여기 규칙표다.
# 규칙이 실제 반경보다 넓으면 재물질화 비용이 폭발하고, 좁으면 낡은 뷰가 남는다.
#
# ⚠️ 키는 **원천 변경 종류**다(해시 성분 이름이 아니다). 성분이 상류 테이블에서 산출로 옮겨 간 뒤로
# "글로서리 교정 → 어느 성분?"이라는 물음 자체가 성립하지 않는다 — 한 교정이 여러 성분에 동시에
# 닿거나 아무 데도 안 닿는다. 발행처가 아는 것은 「무엇이 바뀌었나」뿐이고, 그 물음에 답이 있는
# 어휘가 이것이다. 종류와 반경을 따로 두는 이유는 둘이 1:1이 아니기 때문이다(곡 카탈로그 교정과
# 계약 개정은 다른 사건인데 반경은 같은 「그 블록 전 뷰」다).
#
# 짚어 둘 사실: ①의 실질은 「delta 축 + 전면 sweep + 이 표」이고 정밀도는 ②가 혼자 진다 — ①은
# **놓치지 않는 것**만 책임진다(축 미상이면 넓은 쪽으로 떨어진다).
RULE_DELTA_AXIS = "delta_axis"  # 스탬프 산술(변경 delta 블록 × 경계 N≥k × 언어)이 덮는 반경
RULE_ENTITY_FIRST_SEEN = "entity_first_seen"  # 해당 엔티티 등장 delta 보유 뷰(블록 × N ≥ 첫 등장)
RULE_SONG_APPEARANCE = "song_appearance"  # 06 블록 × N ≥ 곡 등장 경계 × 언어
RULE_EPISODE_TITLE = "episode_title"  # episode-summary 블록 × N ≥ 해당 회차 × 언어
RULE_SUMMARY_UNIT = "summary_unit"  # 시즌요약 = 유닛 구간 × N ≥ 유닛 시작 · 블록요약 = 해당 뷰 자신
RULE_EPISODE_STAMP = "episode_stamp"  # 해당 구간 회차 delta 보유 뷰(시즌 매핑·필러)
RULE_NAME_REVEAL = "name_reveal"  # 전 블록 × N ≥ 노출 시작 회차(해제 이전 경계는 마스킹 불변)
RULE_BLOCK_CONTRACT = "block_contract"  # 해당 블록 전 뷰
RULE_GLOBAL = "global"  # 전면(산출 세대·관련도 버전·작품 축)

# 원천 변경 종류(발행처가 쓰는 어휘 — 이 목록 밖 문자열은 전면으로 떨어진다).
CHANGE_DELTA_VERSION = "delta_version"  # delta 활성 버전·채점 상태 변경
CHANGE_ENTITY = "entity"  # 글로서리 표기·이름 노출 정책 등 엔티티 축 변경
CHANGE_SONG_APPEARANCE = "song_appearance"  # 곡별 링크 상태 변경(승인·기각·사멸)
CHANGE_SONG_CATALOG = "song_catalog"  # 곡 카탈로그 제목·가수 변경(렌더될 검색 URL의 재료)
CHANGE_EPISODE_TITLE = "episode_title"  # 회차 제목 교정
CHANGE_SUMMARY_UNIT = "summary_unit"  # 요약 유닛 재생성·교체(시즌요약·블록요약)
CHANGE_EPISODE_STAMP = "episode_stamp"  # 시즌 매핑·필러 분류 등 회차 스탬프 변경
CHANGE_NAME_REVEAL = "name_reveal"  # 이름 노출 회차 하향(마스킹 해제 — 근거 도달)
CHANGE_BLOCK_CONTRACT = "block_contract"  # FE 뷰 계약 개정
CHANGE_GLOBAL = "global"  # 산출 세대·작품 축 등 뷰를 가리는 축이 없는 변경

CHANGE_KIND_RULES: dict[str, str] = {
    # delta 축이 이미 덮는 종류 — 변경 delta가 곧 트리거다(별도 후보 산출 불요).
    CHANGE_DELTA_VERSION: RULE_DELTA_AXIS,
    # 엔티티 축 — 그 엔티티가 등장하는 delta를 가진 뷰만(첫 등장 이후 경계).
    CHANGE_ENTITY: RULE_ENTITY_FIRST_SEEN,
    # 곡 축 둘 — 링크 상태는 그 곡 등장 경계부터, 카탈로그 제목·가수는 **06 블록 전 뷰**다.
    # 카탈로그를 넓게 잡는 이유는 뷰 곡 행과 카탈로그 행을 잇는 축이 곡명뿐이라, 어느 경계의 뷰가
    # 어느 회차의 카탈로그 행에 걸리는지를 후보 산출 시점에 알 수 없기 때문이다
    # (`materialize.links.SongLinkIndex` — 색인이 작품 전역이다).
    CHANGE_SONG_APPEARANCE: RULE_SONG_APPEARANCE,
    CHANGE_SONG_CATALOG: RULE_BLOCK_CONTRACT,
    CHANGE_EPISODE_TITLE: RULE_EPISODE_TITLE,
    CHANGE_SUMMARY_UNIT: RULE_SUMMARY_UNIT,
    CHANGE_EPISODE_STAMP: RULE_EPISODE_STAMP,
    # 이름 노출 하향 — 해제 회차 k 이전 경계는 그 표면이 여전히 마스킹이라 렌더 입력이 그대로다.
    # 표면·활성 상태까지 함께 바뀐 변경은 이 종류로 발행하지 않는다(발행처가 전면으로 보낸다).
    CHANGE_NAME_REVEAL: RULE_NAME_REVEAL,
    CHANGE_BLOCK_CONTRACT: RULE_BLOCK_CONTRACT,
    # 전면 — 작품 축(타이틀·시즌/회차 표시값)은 뷰를 가리지 않고, 산출 세대 상향은 정의상 그 축을 쓰는
    # 전 뷰의 산출을 바꾼다. 프롬프트·모델 교체 자체는 트리거가 아니다(제조 기록 — `materialize.recipe`).
    CHANGE_GLOBAL: RULE_GLOBAL,
}

# 요약 유닛 종류(process `reading_summary.kind` 값과 1:1 — 뷰 소비 여부가 여기서 갈린다).
SUMMARY_KIND_SEASON = "season-summary"
SUMMARY_KIND_BLOCK = "block-summary"
SUMMARY_KIND_RECAP = "recap"


@dataclass(frozen=True)
class SourceChange:
    """delta 축이 없는 원천 변경 1건 — 변경 종류 + 그 종류의 뷰 반경 축(후보 산출 규칙표).

    축 필드는 종류마다 다르다: 엔티티 축 = `entity_id` · 회차/곡/유닛 축 = `episode`
    (요약은 **유닛 시작 k** — k 이후 롤링 체인이 반경) · 계약·블록요약·카탈로그 축 = `block` ·
    전면 변경은 축이 없다. 축을 못 채우면(원천이 값을 안 줌) 그 종류의 규칙은 **넓은 쪽**으로
    떨어진다 — 조용히 버리지 않는다(트리거 소실도 무증상 스테일이다).
    """

    kind: str
    entity_id: str = ""
    episode: int | None = None
    summary_kind: str = ""
    block: str = ""

    @property
    def rule(self) -> str:
        return CHANGE_KIND_RULES.get(self.kind, RULE_GLOBAL)


def _delta_touches_entity(deltas: Sequence[DeltaRecord], entity_id: str, boundary_n: int) -> bool:
    """그 엔티티가 등장하는 delta가 경계 N 뷰에 접히는가(첫 등장 ≤ N)."""
    return any(
        entity_id in d.entity_ids and d.max_episode_touched <= boundary_n for d in deltas
    )


def _known_entities(deltas_by_block: Mapping[str, Sequence[DeltaRecord]]) -> frozenset[str]:
    """delta 색인이 아는 엔티티 전량 — 모르는 엔티티는 반경을 좁힐 근거가 없다(넓은 쪽 판정 전제).

    후보 판정마다 전 delta를 훑지 않게 한 번만 만든다(뷰 × delta 이중 순회 방지).
    """
    return frozenset(eid for deltas in deltas_by_block.values() for d in deltas for eid in d.entity_ids)


def _delta_touches_episode(deltas: Sequence[DeltaRecord], episode: int, boundary_n: int) -> bool:
    """그 회차를 건드린 delta가 경계 N 뷰에 접히는가(구간 회차 delta 보유 뷰)."""
    return episode <= boundary_n and any(d.max_episode_touched == episode for d in deltas)


def _matches(
    change: SourceChange,
    key: ViewKey,
    *,
    deltas_by_block: Mapping[str, Sequence[DeltaRecord]],
    known_entities: frozenset[str],
) -> bool:
    """원천 변경이 이 뷰의 반경 안인가 — 규칙별 결정적 판정(규칙표 그대로)."""
    rule = change.rule
    deltas = deltas_by_block.get(key.block_type, ())

    if rule == RULE_GLOBAL:
        return True
    if rule == RULE_DELTA_AXIS:
        return False  # 스탬프 산술이 덮는다(여기서 중복 산출하지 않는다).
    if rule == RULE_ENTITY_FIRST_SEEN:
        if not change.entity_id or change.entity_id not in known_entities:
            # 축 미상 또는 **delta 색인이 그 엔티티를 모름**(표면 밖 이름·fold 키가 엔티티 id가 아닌
            # 블록) — 넓은 쪽으로 떨어진다. 여기서 0 후보를 내면 표기·정책 교정이 뷰에 영영 도달하지
            # 못한다(게이팅 회귀 방향). 과포함 비용은 ②의 무LLM 해시 비교가 흡수한다.
            return True
        return _delta_touches_entity(deltas, change.entity_id, key.boundary_n)
    if rule == RULE_SONG_APPEARANCE:
        return key.block_type == BLOCK_MUSIC_RELEASES and _at_or_after(change.episode, key)
    if rule == RULE_EPISODE_TITLE:
        return key.block_type == BLOCK_EPISODE_SUMMARY and _at_or_after(change.episode, key)
    if rule == RULE_EPISODE_STAMP:
        if change.episode is None:
            return True
        return _delta_touches_episode(deltas, change.episode, key.boundary_n)
    if rule == RULE_NAME_REVEAL:
        return _at_or_after(change.episode, key)
    if rule == RULE_BLOCK_CONTRACT:
        return not change.block or key.block_type == change.block
    if rule == RULE_SUMMARY_UNIT:
        return _matches_summary(change, key)
    return True


def _at_or_after(episode: int | None, key: ViewKey) -> bool:
    """경계 N ≥ 축 회차(축 미상이면 전 경계 — 넓은 쪽)."""
    return episode is None or episode <= key.boundary_n


def _matches_summary(change: SourceChange, key: ViewKey) -> bool:
    """요약 유닛 반경 — 시즌요약은 **k 이후 롤링 체인**, 블록요약은 그 뷰 자신, recap은 뷰 미소비.

    시즌요약 롤링은 '직전 버전 + 이번 회차 delta' 순차 구조라, 유닛 안에서 회차 k가 무효화되면
    k 이후 경계의 요약이 전부 새 값이다("재생성 반경 = 교정 회차 k 이후 롤링 체인만").
    그래서 시즌요약 뷰 후보는 N ≥ k다 — k 이전 경계는 옛 요약 그대로라 후보가 아니다.

    recap(챗봇 아크·K화 유닛)은 **가이드 뷰가 소비하지 않는다** — 후보 0이 정확한 반경이다.
    """
    if change.summary_kind == SUMMARY_KIND_RECAP:
        return False
    if change.summary_kind == SUMMARY_KIND_BLOCK:
        # 블록요약 = 해당 뷰 자신(경계 일치). 블록 축을 못 받으면 그 경계의 전 블록으로 넓힌다.
        if change.episode is not None and change.episode != key.boundary_n:
            return False
        return not change.block or key.block_type == change.block
    if change.summary_kind == SUMMARY_KIND_SEASON:
        return key.block_type == BLOCK_SEASON_SUMMARY and _at_or_after(change.episode, key)
    return True  # 유닛 종류 미상 — 넓은 쪽(②가 거른다).


def source_candidate_views(
    changes: Sequence[SourceChange],
    *,
    existing_views: Collection[tuple[int, int, str, str]],
    deltas_by_block: Mapping[str, Sequence[DeltaRecord]],
    anime_id: int,
) -> list[RematCandidate]:
    """① 비-delta 후보 산출 — 변경 종류별 규칙으로 **이미 산출된 뷰** 중 반경 안의 것만 고른다.

    후보 모수를 기존 뷰로 두는 것이 계약이다: 재물질화는 '낡았을 수 있는 뷰의 재생성'이고, 아직
    물질화한 적 없는 경계의 뷰를 여기서 만들면 요청 구간 계약을 넘어선다(신규 뷰 산출은 요청 구간
    plan의 몫). 결과는 뷰 키 사전순 — 같은 입력이면 같은 순서다.
    """
    if not changes:
        return []
    known = _known_entities(deltas_by_block)
    candidates: list[RematCandidate] = []
    for marker in sorted(existing_views):
        if marker[0] != anime_id:
            continue
        key = ViewKey(anime_id=marker[0], boundary_n=marker[1], lang=marker[2], block_type=marker[3])
        if any(
            _matches(change, key, deltas_by_block=deltas_by_block, known_entities=known)
            for change in changes
        ):
            candidates.append(RematCandidate(key=key, trigger_delta_id=""))
    return candidates


def needs_rematerialize(
    *, stored_hash: str | None, recomputed_hash: str | Collection[str]
) -> bool:
    """② 판별 — 저장된 입력 해시가 무LLM 프리픽스 재계산 해시와 다르면 재생성(같으면 스킵).

    재계산 쪽은 값 하나이거나 **받아들이는 값 목록**이다 — 정의 교체 이전에 찍힌 행은 옛 산식 값으로도
    알아본다(`legacy_input_hash`). 저장 뷰가 없으면(stored_hash None) 신규 산출 대상(재생성 True).
    """
    if stored_hash is None:
        return True
    accepted = (recomputed_hash,) if isinstance(recomputed_hash, str) else tuple(recomputed_hash)
    return stored_hash not in accepted


@dataclass(frozen=True)
class DiscriminateResult:
    """2단계 판별 산출 — 재생성 대상 + 스킵 대상(무LLM). 뷰당 밀리초급 판별.

    `pass1_settled` = **core를 조립하지 않고** 결론이 난 후보 수(1패스 조기 판정). 분할이 실제로
    일하고 있는지를 밖에서 볼 수 있는 유일한 축이라 산출에 싣는다 — 없으면 지문 정의가 갈려 매번
    패스2로 떨어져도 결과는 여전히 맞아서 아무도 모른다(조용한 성능 회귀).
    """

    regenerate: tuple[RematCandidate, ...] = ()
    skipped: tuple[RematCandidate, ...] = field(default_factory=tuple)
    pass1_settled: int = 0


def discriminate(
    candidates: Sequence[RematCandidate],
    *,
    stored_hashes: dict[tuple[int, int, str, str], str],
    recompute_prefix_hash,
    stored_pass1: dict[tuple[int, int, str, str], str] | None = None,
    recompute_pass1=None,
) -> DiscriminateResult:
    """②단계 — 후보별 무LLM 프리픽스 재계산 해시 비교. 변경분만 재생성.

    **2패스**다. 성분이 상류 원천 행에서 산출로 옮겨 가면서 프리픽스가 비싸졌다(2레인 core 조립·
    resolve·gate①까지 탄다). 증분의 지배적인 경우는 「이 뷰에 새 delta가 들어왔다」이고 그 경우는
    선별 서명만 봐도 답이 정해지므로, 그 판정을 core 조립 **앞**에서 끝낸다.

      패스1 — `recompute_pass1(candidate)`(값싼 축의 지문 + 중간 산출). 저장 지문이 받아들이는 값
              (`accepted` — 지금 정의와 옛 정의) 어디에도 없으면 그 자리에서 재생성으로 갈린다.
              core를 만들지 않는다.
      패스2 — `recompute_prefix_hash(candidate, pass1)`(전체 입력 해시). 패스1이 같거나 비교할 저장
              지문이 없을 때만 돈다. 패스1 산출을 그대로 넘겨 fold·선별을 두 번 돌지 않는다.

    ⚠️ 패스1이 같을 때 **스킵으로 결론 내지 않는다**. 마스킹·표기 치환·신호는 선별과 무관하게 움직여
    (정책 강화·표기 교정) 이 패스가 그 축을 안 본다 — 같다는 것은 「아직 모른다」다. 한쪽 방향으로만
    결론을 내는 것이 이 분할이 안전한 이유이고, 반대로 쓰면 교정이 뷰에 영영 도달하지 못한다.

    ⚠️ 뷰당 판별 비용이 예산을 넘으면 **②를 끄는 것이 아니라 ①을 좁힌다**. ②를 끄면 정밀도가 통째로
    사라져 후보 전량이 재생성되고, 그것이 바로 이 수술이 없애려던 상태다.

    두 인자를 안 넘기면 종전대로 1패스로 돈다(호출자가 저장 지문을 아직 안 실어 주는 경우).
    """
    regenerate: list[RematCandidate] = []
    skipped: list[RematCandidate] = []
    settled = 0
    for cand in candidates:
        marker = (cand.key.anime_id, cand.key.boundary_n, cand.key.lang, cand.key.block_type)
        previous_pass1 = (stored_pass1 or {}).get(marker)
        carried = None
        if recompute_pass1 is not None and previous_pass1:
            carried = recompute_pass1(cand)
            if previous_pass1 not in carried.accepted:
                regenerate.append(cand)
                settled += 1
                continue
        if needs_rematerialize(
            stored_hash=stored_hashes.get(marker),
            recomputed_hash=recompute_prefix_hash(cand, carried),
        ):
            regenerate.append(cand)
        else:
            skipped.append(cand)
    return DiscriminateResult(
        regenerate=tuple(regenerate), skipped=tuple(skipped), pass1_settled=settled
    )
