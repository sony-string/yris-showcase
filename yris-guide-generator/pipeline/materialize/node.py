"""물질화 노드 — fold→관련도→resolve→gate①→localize→gate②→project→signals→하네스 조립 지휘.

파이프라인 순서: fold(2레인) → 관련도(공용 모듈) → resolve → gate①(번역 전) → localize →
gate②(번역 후) → project(FE view 검증) → 위험 신호 집계 → 뷰층 하네스. 안전 권위는 전부 결정적
코드. 노드 인터페이스로 감싼다 — 재개·오케스트레이션은 러너 몫, 이 슬라이스는 멱등
단위·입력 해시까지. 상태 전이는 **draft 산출까지**(validated 이후는 publish 소관).

payload 형태 = `{"view": <블록 view>}` (+ 필러 오버레이 시 `{"filler_overlay": {"view": ...}}`).
FE view README가 정본이다. 두 view 모두 `contracts/fe-view/` 스키마로 결정적 검증(불통과 = 격리).

**배열 순서도 이 노드의 책임**(「선택 ≠ 순서」): 관련도가 유사도 랭킹으로 내놓은 선별을 fold
정렬키로 회차 오름차순 재정렬해 조립한다(`_select_ordered`). FE는 payload를 무변환 복사로 렌더하므로
여기서 순서를 고정하지 않으면 게시본이 「3화 먼저·1화 뒤」가 된다.

**노출 상한 체계도 이 노드의 책임**: 프로즈 3블록은 관련도를 **항목(카드) 예산**으로 돌려
선택하고(delta 상한은 노출량을 못 정한다 — delta 하나가 항목 여럿을 싣는다), 선택 항목이 임계 이상
이면 `process.summary.compact_block`이 낸 **압축 카드 배열이 raw 항목 배열을 대체**한다. 구조화
블록(02·06·08·09·10)은 LLM 무관여 결정적 절단이다(`materialize.limits`).

압축 카드는 core에 실려 gate①→localize→gate②→project의 **기존 문자열 리프 경로**를 원문과 똑같이
탄다(압축 전용 게이트·번역 배선 없음). 압축 실패·카드 형태 위반·누출 게이트 폐기는 전부 **raw 항목
배열 폴백**이다 — 정보 소실 없는 실패 방향이고, 그 raw도 항목 상한으로 이미 잘려 있다.

압축 근거와 뷰 항목의 divergence 0은 이제 **항등**이다(「관련도 동일 호출 재현」 규약에서 강화):
물질화가 항목 단위 선택·정렬·좌표 스탬프를 끝낸 뒤 그 항목을 그룹으로 잘라 넘기므로 압축이 근거를
스스로 다시 고를 여지가 없다.
"""

from __future__ import annotations

import contextlib
import copy
import json
import logging
import re
import unicodedata
from collections.abc import Mapping  # 수리 보존분·게시본 모양 검사가 런타임에 쓴다.
from dataclasses import dataclass, field
from dataclasses import replace as dc_replace
from typing import TYPE_CHECKING, Any
from weakref import WeakKeyDictionary

from gates.name_exposure import NameExposurePolicyTable
from gates.sourced_names import SourceCorpus, SourceUpto, is_latin_surface
from harness.vocab import ViewCriterion
from orchestration.hashing import input_hash
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.cast import (
    MATCH_PATH_ADMIN,
    CastGate,
    CastGateEntity,
    CastGateOutcome,
    build_cast_gate,
    is_confident_person_id,
    token_equivalents,
)
from pipeline.materialize.ability_select import gated_users, select_ability_rows
from pipeline.materialize.card_target import (
    CardTarget,
    harvest,
    mark_payload,
    remap_targets,
    source_payload,
    sources_rows,
    targets_of,
    targets_payload,
    without_sources,
)
from pipeline.materialize.finding_ledger import (
    repair_regressions,
    standing_findings,
    unresolved_findings,
)
from pipeline.materialize.fold import BLOCK_POLICIES, field_rule, fold, merge_run_payloads
from pipeline.materialize.gates import (
    UNSOURCED_KO_NOTE,
    CastNames,
    Gate1Result,
    Gate2Result,
    MaskedSurfaces,
    apply_gate1,
    apply_gate2,
    calls_name,
    clear_masked_name_fields,
    count_mask_tokens,
    current_notations,
    gate2_text,
    grounded_surfaces,
    injectable_glossary,
    leak_group_surfaces,
    masked_name_surfaces,
    mentions_group_variant,
    payload_text,
    possible_surfaces,
    present_surfaces,
    superseded_rule,
    translation_name_leaks,
)
from pipeline.materialize.harness_loop import (
    JUDGED_VIEW_STOP_REASONS,
    STOP_K_REACHED,
    STOP_PASS,
    STOP_UNREPAIRABLE,
    ViewFinding,
    has_prose_leaf,
    judge_input_digest,
    judge_view_body,
    run_view_harness,
    view_has_judge_input,
)
from pipeline.materialize.input_hash import (
    InputHashComponents,
    LegacyIdentity,
    compute_input_hash,
    compute_prose_hash,
    legacy_input_hash,
    legacy_prose_hash,
)
from pipeline.materialize.limits import (
    COMPACTABLE_PROSE_BLOCKS,
    ITEM_ARRAY_KEYS,
    PROSE_ITEM_KEYS,
    ItemSelection,
    ViewLimits,
    apply_lane_limits,
    card_axes,
    compaction_groups,
    fill_relation_hops,
    item_text,
    prose_item_count,
    select_prose_items,
    semantic_groups,
    split_groups_by_card_axis,
    summary_fragment_advisory,
    whole_selection,
)
from pipeline.materialize.links import SongLinkIndex, resolve_song_urls
from pipeline.materialize.localize import (
    TranslationCache,
    TranslationCacheStore,
    glossary_injection_terms,
    judge_glossary_terms,
    name_form_surfaces,
    promoted_real_name_rows,
    script_allowed,
    translation_namespace,
)
from pipeline.materialize.localize_canon import (
    build_canon_index,
    foreign_script_runs,
    surface_in_source,
)
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    CLOSED_AT_SLOT,
    GLOSSARY_LLM_GENERATED,
    LANG_EN,
    LANGS,
    REVEAL_MASK,
    STACKED,
    IsolationMarker,
    MaterializedView,
    NameSource,
    ViewKey,
    ViewStatus,
    base_fold_key,
)
from pipeline.materialize.project import (
    AXIS_STAMP_BLOCKS,
    MAX_PAYLOAD_BYTES,
    RELATION_TYPE_LABELS,
    DeltaAxes,
    build_season_cards,
    field_text,
    payload_bytes,
    project,
    resolve_ability_users,
    resolve_characters,
    stamp_delta_axes,
)
from pipeline.materialize.recipe import (
    AXIS_COMPACTION,
    AXIS_RUBRIC,
    AXIS_TRANSLATION,
    GENERATIONS,
    V120,
    CurrentRecipe,
    build_record,
    compaction_origin,
    recipe_origin,
    recorded_compaction,
    recorded_k_view,
    recorded_rubric,
)
from pipeline.materialize.relevance import SHARED_RELEVANCE
from pipeline.materialize.resolve import Resolver
from pipeline.materialize.review_reason import (
    BleedingDelta,
    CanonSignals,
    HarnessTrace,
    ViewReviewReason,
    advisory_reason,
    canon_reason,
    forward_bleed_reason,
    harness_reason,
    isolation_reason,
)
from pipeline.materialize.schema_registry import (
    non_translatable_paths,
    schema_content_hash,
    schema_declared_code_owned_paths,
    validate_view,
    view_sections,
)
from pipeline.materialize.signals import RiskSignals, aggregate_signals, delta_harness_marker
from pipeline.process import summary as summary_mod
from pipeline.process.models import ReadingSummary, SummaryKind

if TYPE_CHECKING:
    from collections.abc import Callable, Collection, Sequence

    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext

    from pipeline.materialize.config import MaterializeConfig
    from pipeline.materialize.harness_loop import HarnessResult
    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.models import (
        DeltaRecord,
        GlossaryRow,
        NamePolicyRow,
        NameRevealPendingRow,
        RetiredNotation,
        SummaryRow,
    )
    from pipeline.materialize.ports import (
        MaterializeRepository,
        QualityReviewSink,
        ViewJudge,
        ViewRepairBinder,
    )
    from pipeline.materialize.review_reason import ViewReviewReasonSink
    from pipeline.materialize.signals import RiskSignals

    # 검역 근거 판독 — (작품, delta id) → 인용 앵커·검증 결과. 미주입이면 사유가 근거 없이 남는다
    # (그 사실도 코드로 기록한다 — `evidence_unavailable`).
    BleedEvidenceReader = Callable[[int, str], "BleedingDelta | None"]

NODE_ID = "materialize"

# 프로즈 영향 해시의 **정의 세대** — 뷰 행에 남기는 기록 스탬프다. 성분 목록·분류가 바뀌어 저장된 해시와
# 비교가 성립하지 않게 될 때 올린다. 한때 하네스 승계가 이 값을 보고 게시본 대조로 떨어졌지만, 재채점
# 판단이 심판 입력 지문으로 옮겨 간 뒤로는 판정에 쓰이지 않는다(`_inherits_previous_judgment`).
# 세대는 **레인별**이다(`prose_hash_epoch`).
# 원어 뷰: 3 = EN-first 전환(성분에 source_view_ref 합류). 4 = 제조법을 성분에서 빼고 산출 세대를 넣음.
PROSE_HASH_EPOCH = 4
# 번역 뷰: 3 = EN-first 전환. 4 = 후처리 규칙 버전(`RENDER_RULES_VERSION`) 합류. 5 = 은퇴 표기 신선도
# 규칙(narrow-1). 6 = 줄어든 표기의 캐시 판정 수정·번역 뒤 긴 옛 표기 줄이기(narrow-2).
# 7 = 제조법을 성분에서 빼고 산출 세대를 넣음.
TRANSLATED_PROSE_HASH_EPOCH = 7
# 번역 뒤 결정적 후처리(정본 치환·gate② 표기 교체) **규칙 버전** — **번역 뷰**의 마스킹 성분에만
# 실린다(EN 뷰는 이 규칙이 산출을 바꿀 수 없다 — 정본 치환은 번역에만, 폐용 표기 행은 한국어 전용).
# 규칙이 바뀌면 같은 입력에서 다른 산출이 나오는데, 규칙은 프롬프트도 글로서리 행도 아니라 다른
# 성분이 못 잡는다. 값을 올리면 번역 뷰 전량이 다시 조립되고, 산출이 바이트 동일한 판은 심판 입력
# 지문이 같아 직전 판정을 물려받는다(재채점 없음).
RENDER_RULES_VERSION = "canon-particle-1|gate2-hangul-boundary-1|narrow-2|shield-2"

# 물질화가 **실제로 태우는** 모델 역할. 잡 설정의 모델 배정은 4역할(생성·채점·자막 derive·임베딩)
# 인데, 물질화 뷰의 산출에 닿는 것은 번역·압축을 도는 생성 티어와 심판·자문을 도는 채점 티어뿐이다.
# 제조 기록도 이 둘만 남긴다 — 자막 derive·임베딩 모델은 뷰를 만드는 콜에 들어가지 않는다.
MATERIALIZE_MODEL_ROLES: frozenset[str] = frozenset({"generation", "scoring"})
# 압축 카드가 태우는 역할은 생성 티어 하나다(`PromptedSummaryLlm` — 압축은 번역 전 원어 산출).
COMPACTION_MODEL_ROLES: frozenset[str] = frozenset({"generation"})

# 블록요약 compaction 대상 = 프로즈 3블록(단서 정리·타임라인·세계관 메모 — 정본은
# `limits.COMPACTABLE_PROSE_BLOCKS`). 단서·타임라인은 회차 경계로, 세계관 메모는 항목에 회차 좌표가
# 없어 의미 근접 클러스터로 그룹을 나눈다. 관련도 적용 블록이라도 구조 항목 위주인 02(관계도)·
# 10(능력표)은 대상이 아니다 — 압축할 산문이 없다(그쪽은 관련도 delta 상한과 구조화 상한이 맡는다).


# 내용 확정 언어(EN-first) — fold·선별·압축·수리 판단이 이 언어에서 1회 일어나고, 다른 언어는
# 이 언어 판이 영속한 원천 스냅샷을 번역 + 언어별 데이터 부착으로만 소비한다.
SOURCE_LANG = LANG_EN


# 게이트 잡 단위 메모 — 저장소 객체 키(수명 = 조립 1개 = 잡 1개 프로세스). 뷰 계획이 회차×언어×
# 블록이고 뷰마다 판별·조립이 각각 게이트를 재계산하면 EN 이름 조회(N+1)×2가 뷰 수만큼 반복된다.
# 값이 같은 입력의 결정적 산출이라 병렬 유닛 경합 덮어쓰기가 무해하다(동일 값 — score 캐시 선례).
# 무효화는 노드 plan 경계(아래 invalidate_cast_gate_cache) — 게이트 입력(출연 목록·EN 표면)을
# 쓰는 노드는 전부 DAG상 materialize보다 앞이라 노드 실행 중 입력 변화가 없고, 테스트가 한
# 프로세스에서 여러 잡을 돌려도 plan이 경계마다 비운다.
_CAST_GATE_MEMO: WeakKeyDictionary = WeakKeyDictionary()
# N 이하 원천 메모 — 저장소 객체 키 → 작품 → 말뭉치(경계별 원천 한 벌과 표면별 판정을 품는다). 수명·
# 무효화는 게이트 메모와 같다(원천을 쓰는 수집 노드는 DAG상 물질화보다 앞이다).
_NAME_SOURCE_MEMO: WeakKeyDictionary = WeakKeyDictionary()
_CAST_NAMES_MEMO: WeakKeyDictionary = WeakKeyDictionary()


def invalidate_cast_gate_cache(repo: MaterializeRepository) -> None:
    """노드 실행 경계의 게이트·원천 메모 무효화 — plan 진입 시 한 번 비운다.

    해시 불가 레포는 메모 대상이 아니므로 무효화도 무연산이다 — dict.pop이 비어 있지 않은
    사전에서 해시를 요구하므로 가드 없이는 그 조합이 TypeError로 터진다(반증 확인).
    """
    with contextlib.suppress(TypeError):
        _CAST_GATE_MEMO.pop(repo, None)
    with contextlib.suppress(TypeError):
        _NAME_SOURCE_MEMO.pop(repo, None)
    with contextlib.suppress(TypeError):
        _CAST_NAMES_MEMO.pop(repo, None)


def cast_names_for(repo: Any, anime_id: int) -> tuple[CastNames, ...]:
    """출연 목록 1인마다 라틴 이름(본명·별칭)과 레지스트리 키 — 원어 없는 한국어 표기의 번역 누출 판정 닻
    재료(작품별 메모).

    정체 별칭(`alt_spoiler_names`)은 싣지 않는다. 라틴 이름이 없는 인물은 뺀다. 본명이 아닌 이름은 별칭으로
    따로 적는다(한 낱말 일반어 별칭은 닻 재료에서 빠진다). 저장소가 출연 목록을 공급하지 않으면 빈 튜플(종전
    동작).
    """
    try:
        memo = _CAST_NAMES_MEMO.get(repo)
    except TypeError:  # WeakKey 불가 객체(테스트 더블 등) — 메모 없이 매번 만든다.
        memo = None
    if memo is not None and anime_id in memo:
        return memo[anime_id]
    reader = getattr(repo, "character_cast", None)
    members = reader(anime_id) if reader is not None else ()
    names = tuple(
        CastNames(member.entity_ref, latin, tuple(name for name in latin if name != member.name_full))
        for member in members
        if (
            latin := tuple(
                dict.fromkeys(
                    name for name in (member.name_full, *member.alt_names) if name and is_latin_surface(name)
                )
            )
        )
    )
    with contextlib.suppress(TypeError):
        _CAST_NAMES_MEMO.setdefault(repo, {})[anime_id] = names
    return names


def name_source_for(repo: Any, anime_id: int, boundary_n: int) -> SourceUpto | None:
    """N 이하 원천(살균 줄거리) 한 벌 — 저장소가 원천을 공급하지 않으면 None(원천 대조가 꺼져 종전 그대로).

    가림 표면 계산(능력·전투 이름 해제)과 번역 누출 검사가 이 함수로 같은 값을 받는다. 조립·판별·재조립이
    뷰마다 부르므로 작품별 말뭉치를 메모한다 — 말뭉치가 표면마다 처음 불린 회차를 기억하므로, 원천 검색은
    표면 하나당 잡 전체에서 한 번이다.
    """
    reader = getattr(repo, "name_source_prose", None)
    if reader is None:
        return None
    try:
        memo = _NAME_SOURCE_MEMO.get(repo)
    except TypeError:  # WeakKey 불가 객체(테스트 더블 등) — 메모 없이 매번 만든다.
        memo = None
    corpus = memo.get(anime_id) if memo is not None else None
    if corpus is None:
        corpus = SourceCorpus(
            reader(anime_id), token_equivalents(repo.character_cast(anime_id))
        )
        with contextlib.suppress(TypeError):
            _NAME_SOURCE_MEMO.setdefault(repo, {})[anime_id] = corpus
    return corpus.upto(boundary_n)


def view_masked_surfaces(
    repo: Any,
    config: MaterializeConfig,
    anime_id: int,
    boundary_n: int,
    *,
    policy_rows: Sequence[Any],
    names: Sequence[Any],
    glossary: Sequence[Any],
) -> MaskedSurfaces:
    """뷰 한 장의 가림 표면 — 조립·번역 조립·번역 판별·판별 프리픽스 네 자리가 이 함수 하나를 부른다.

    가림 집합은 입력 해시의 마스킹 성분이라, 네 자리 가운데 하나라도 다른 재료(출연 목록·원천)를 쓰면
    판별이 조립과 다른 것을 비교한다.
    """
    return masked_name_surfaces(
        policy_rows,
        boundary_n,
        entity_names=names,
        glossary_rows=glossary,
        cast_gate=cast_gate_for(repo, anime_id, config),
        name_source=name_source_for(repo, anime_id, boundary_n),
        cast_members=cast_names_for(repo, anime_id),
    )


def view_glossary(
    repo: MaterializeRepository,
    config: MaterializeConfig,
    anime_id: int,
    lang: str,
    *,
    policy_rows: Sequence[Any] | None = None,
) -> list[GlossaryRow]:
    """뷰 한 장이 쓰는 글로서리 — 저장 행 + 번역 레인이면 승격 애칭 인물의 본명 표기 행.

    조립·번역 조립·판별 세 자리가 이 함수 하나를 부른다. 글로서리는 해시 성분(표기 치환·주입 규칙)이라
    한 자리라도 저장 행만 읽으면 판별이 조립과 다른 것을 비교한다. 원어 레인은 저장 행 그대로다 — 본명
    표기 행은 번역 입력의 몫이다(`promoted_real_name_rows`).
    """
    rows = list(repo.glossary(anime_id, lang))
    if lang == LANG_EN:
        return rows
    policy = repo.name_policy(anime_id) if policy_rows is None else policy_rows
    extra = promoted_real_name_rows(
        rows, policy, cast_gate_for(repo, anime_id, config), anime_id=anime_id, lang=lang
    )
    return [*rows, *extra]


def cast_gate_for(repo: MaterializeRepository, anime_id: int, config: MaterializeConfig) -> CastGate:
    """출연 표출 게이트 — 조립·판별·번역 레인이 **같은 함수로 같은 값**을 만든다(판별 정합).

    게이트 발동·드롭이 프리픽스 산출(관계도 인물 집합)을 바꾸므로, 어느 자리가 다른 게이트를
    만들면 판별이 조립과 다른 것을 비교한다 — resolver·마스킹과 같은 규율이다. 대조 표면은 항상
    EN 이름 행이다: 레인마다 그 언어 표면으로 대조하면 EN·KO 판정이 갈려 두 게시본 내용이
    어긋난다(게이트는 언어 무관 축). 같은 잡 안에서는 메모가 같은 객체를 돌려주므로 이 등식이
    구조적으로 유지된다(호출 4지점 무수정).
    """
    try:
        cached = _CAST_GATE_MEMO.get(repo)
    except TypeError:  # WeakKey 불가 객체(테스트 더블 등) — 메모 없이 종전 동작.
        cached = None
    key = (anime_id, config.cast_match_ratio_min)
    if cached is not None and key in cached:
        return cached[key]
    surfaces: dict[str, list[str]] = {}
    redirects: dict[str, str] = {}
    non_persons: set[str] = set()
    # 이름 행의 `entity_id`는 병합 대표라 무리의 이름이 한 사람의 대조 표면으로 모인다.
    for row in repo.entity_names(anime_id, LANG_EN):
        if row.owner_id != row.entity_id:
            redirects[row.owner_id] = row.entity_id
        if not is_confident_person_id(row.entity_id):
            continue
        if row.is_person:
            surfaces.setdefault(row.entity_id, []).append(row.surface)
        else:
            non_persons.add(row.entity_id)
    # 원어 이름 호출 회차(단독 별칭 초상의 하한)도 여기서 한 번 읽는다 — 메모가 잡 단위라 뷰마다 자막
    # 사실을 다시 훑지 않고, 조립·판별이 같은 값을 본다. 이 표면을 모르는 저장소는 빈 값(초상 없음).
    native_calls = getattr(repo, "cast_native_calls", None)
    # 사람이 정한 출연 목록 짝(FDH-355)도 여기서 한 번 읽는다 — 이 표면을 모르는 저장소는 지정 없음.
    designations = getattr(repo, "cast_designations", None)
    gate = build_cast_gate(
        repo.character_cast(anime_id),
        surfaces,
        min_match_ratio=config.cast_match_ratio_min,
        redirects=redirects,
        non_persons=non_persons - set(surfaces),
        native_calls=native_calls(anime_id) if native_calls is not None else None,
        designations=designations(anime_id) if designations is not None else None,
    )
    with contextlib.suppress(TypeError):
        _CAST_GATE_MEMO.setdefault(repo, {})[key] = gate
    return gate


# 경계와 무관하게 초상 공개 회차를 계산할 때 쓰는 경계 — 어떤 공개 회차보다 크다(「언젠가는 붙는가」만 본다).
_ANY_BOUNDARY = 2**31 - 1


def cast_gate_entities(
    repo: MaterializeRepository, anime_id: int, gate: CastGate, universe: set[str]
) -> list[CastGateEntity]:
    """대표 인물 엔티티마다 출연 짝·후보·신호 3종(FDH-355 `cast_gate_entity` 재료) — 작품 전체 기준.

    출연 대조 실패는 출연 목록이 있는 작품의 짝 없는 확신 인물이다(「해당 없음」·사람 아닌 지칭 제외).
    게이트가 꺼졌는지와 무관하다 — 꺼진 작품에서도 짝이 없으면 초상이 없다. 초상은 관계도 노드로 서는
    인물만 본다(게이트가 뺀 인물의 초상 신호는 뜻이 없다). 초상 못 붙임은 연결된 초상의 공개 회차를 경계와
    무관하게 계산해 정할 수 없을 때다 — 사람이 「안 보임」으로 정한 초상은 신호가 아니라 그 결정이라 빠지고,
    어느 초상인지(`portrait_cast`)는 남는다.
    """
    has_cast = bool(repo.character_cast(anime_id))
    resolver = Resolver(
        boundary_n=_ANY_BOUNDARY,
        lang=LANG_EN,
        names=repo.entity_names(anime_id, LANG_EN),
        assets=repo.assets(anime_id),
        cast_gate=gate,
    )
    rows: list[CastGateEntity] = []
    for entity_id in sorted(universe):
        match = gate.match_of(entity_id)
        kind = None
        if match is not None:
            kind = MATCH_PATH_ADMIN if match.path == MATCH_PATH_ADMIN else match.kind
        dropped = not gate.allows(entity_id)
        portrait = None if dropped else resolver.portrait_of(entity_id)
        rows.append(
            CastGateEntity(
                anime_id=anime_id,
                entity_id=entity_id,
                cast_match=match.member.anilist_id if match is not None else None,
                match_kind=kind,
                candidates=tuple(
                    m.anilist_id for m in gate.candidates.get(entity_id, ()) if m.anilist_id
                )
                if match is None
                else (),
                unmatched=(
                    has_cast
                    and match is None
                    and entity_id not in gate.designated_none
                    and entity_id not in gate.non_persons
                ),
                dropped=dropped,
                portrait_cast=portrait[0].cast_id if portrait is not None else None,
                portrait_reveal=portrait[1] if portrait is not None else None,
                portrait_gap=portrait is not None and portrait[1] is None and not portrait[0].hidden,
            )
        )
    return rows


def _retired_notations(repo: MaterializeRepository, anime_id: int) -> tuple[RetiredNotation, ...]:
    """은퇴 표기 규칙 — 저장소가 이 표면을 모르는 픽스처면 없음(종전 거동)."""
    reader = getattr(repo, "retired_notations", None)
    return tuple(reader(anime_id)) if reader is not None else ()


REGISTRY_DIGEST_VERSION = "identity-1"


def registry_digest(
    repo: MaterializeRepository, anime_id: int, config: MaterializeConfig | None = None
) -> str | None:
    """병합 간선 + 사람 아닌 지칭 + 단독 별칭 초상 하한 — 원어 뷰의 노드·카드·가림·초상을 바꾸는
    레지스트리·자막 상태의 지문.

    셋 다 없으면 None(반영할 것이 없다 — 표식이 없는 작품과 같다). 이름 행은 담지 않는다: 새 회차가
    이름을 더할 때마다 전 뷰가 후보가 되는 것은 delta 축이 이미 맡는 반경이다. 초상 하한은 `config`를
    받을 때만 담고(게이트가 설정을 읽는다), 하한이 없는 작품은 종전 지문 그대로다.
    """
    edges: set[tuple[str, str]] = set()
    non_persons: set[str] = set()
    registry = getattr(repo, "registry", None)
    if registry is not None and hasattr(registry, "identity"):
        # 병합 지도가 정본이다 — 이름 행이 없는 구성원(복구한 옛 격리 행)의 간선도 카드를 바꾼다.
        edges.update(registry.identity(anime_id).roots.items())
    for row in repo.entity_names(anime_id, LANG_EN):
        if row.owner_id != row.entity_id:
            edges.add((row.owner_id, row.entity_id))
        if not row.is_person and is_confident_person_id(row.entity_id):
            non_persons.add(row.entity_id)
    floors = sole_alias_portrait_floors(repo, anime_id, config) if config is not None else {}
    if not edges and not non_persons and not floors:
        return None
    payload: dict[str, Any] = {
        "version": REGISTRY_DIGEST_VERSION,
        "edges": sorted(list(e) for e in edges),
        "non_persons": sorted(non_persons),
    }
    if floors:
        payload["portrait_floors"] = sorted([entity, floor] for entity, floor in floors.items())
    return input_hash(payload)


def sole_alias_portrait_floors(
    repo: MaterializeRepository, anime_id: int, config: MaterializeConfig
) -> dict[str, int | None]:
    """단독 별칭 노드 → 출연 목록 초상의 하한 회차(원어 이름 첫 호출, 없으면 None) — 초상 후보 노드만.

    자막 사실은 delta 축이 없는 렌더 입력이라, 재처리로 호출 회차가 바뀌어도(늦어지는 쪽이 정체 노출 방향)
    요청 구간 밖의 원어 뷰는 후보가 되지 않는다 — 번역 뷰는 매 잡 전 좌표를 다시 재므로 두 언어의 초상이
    갈린다. 그래서 이 지도를 레지스트리 지문에 실어, 바뀌면 이미 산출된 뷰 전체를 무LLM 해시 비교에 올린다.
    작품 전체의 호출 지도가 아니라 실제로 초상을 가르는 값만 담는다 — 무관한 인물의 새 호출마다 스윕이
    돌지 않게. 자산이 레지스트리 id로 바로 잡히는 노드는 다리를 타지 않으므로 뺀다(`Resolver`와 같은 조건).
    """
    gate = cast_gate_for(repo, anime_id, config)
    if not gate.sole_aliases:
        return {}
    assets = {row.entity_id for row in repo.assets(anime_id)}
    return {
        entity_id: gate.native_calls.get(match.member.entity_ref)
        for entity_id, match in gate.matched.items()
        if entity_id in gate.sole_aliases
        and entity_id not in assets
        and match.member.entity_ref in assets
    }


def translates_lang(lang: str) -> bool:
    """그 언어 뷰에 번역기가 도는가 — 원어 뷰는 localize 자체를 건너뛴다.

    읽는 곳이 셋이라 판별식을 여기 한 곳에 둔다: 레인 실행(번역을 걸지 말지)·수리 라우팅(번역 축
    지적을 재번역으로 보낼지)·입력 해시(번역 세대를 성분에 실을지). 조건이 갈리면 원어 뷰가
    돌리지도 않는 번역기의 세대 상향에 재물질화된다.
    """
    return lang != SOURCE_LANG


def prose_hash_epoch(lang: str) -> int:
    """그 언어 뷰의 프로즈 해시 정의 세대 — 기록 스탬프와 승계 판단이 같은 값을 읽는다."""
    return TRANSLATED_PROSE_HASH_EPOCH if translates_lang(lang) else PROSE_HASH_EPOCH


@dataclass(frozen=True)
class RenderPrompts:
    """물질화가 태우는 프롬프트 버전 — 입력 해시 성분이 아니라 **제조법**이다(`materialize.recipe`).

    이 값들은 뷰 행의 제조 기록과 심판 입력 지문(루브릭)에 들어간다. 해시에 두던 시절에는 프롬프트 한
    줄 편집이 기존 작품 전 뷰의 재번역·재채점이었다 — 작품을 많이 뽑아 둔 뒤의 비용 최적화가 곧 전면
    재지출이라는 뜻이었다. 산출을 바꾸려는 편집이면 그 축의 산출 세대를 올린다.

    자문(semantic)은 여기 없다. 판정만 남기고 payload를 바꾸지 않으며, 프롬프트 편집 시의 재실행은
    자기 검수 키(`materialize.semantic.review_key`)가 프롬프트 버전을 직접 담아 이미 트리거한다.
    """

    localize: str = ""  # 번역 프롬프트 — 번역되는 뷰만
    compaction: tuple[str, ...] = ()  # 압축 카드 프롬프트 + 블록 의미 카탈로그 — 압축 가능 블록만
    ability_compress: str = ""  # 능력 설명 압축 프롬프트 — 능력표 뷰만(임계 초과 행이 태운다)
    # 뷰층 심판 루브릭 버전(조립 프롬프트 전문 + 퓨샷의 해시). 심판 입력 지문의 성분이다 — 루브릭을
    # 고치면 다시 조립되는 뷰가 옛 판정을 물려받지 않는다.
    judge: str = ""

    def for_view(self, *, block: str, lang: str) -> tuple[str, ...]:
        """이 뷰가 실제로 태우는 프롬프트 버전(순서 고정) — 번역·압축·능력 설명 압축."""
        versions: list[str] = []
        if self.localize and translates_lang(lang):
            versions.append(self.localize)
        if block in COMPACTABLE_PROSE_BLOCKS:
            versions.extend(self.compaction)
        if self.ability_compress and block == BLOCK_ABILITY_TABLE:
            versions.append(self.ability_compress)
        return tuple(versions)


def _translation_recipe(localizer: Any, *, repair: bool = False) -> str:
    """번역기의 제조법 표기(「모델|프롬프트 버전」) — 번역기가 그 값을 안 내면 빈 값.

    `repair` = 지적·지침이 실린 재번역의 출처 — 번역기가 수리 티어 모델을 따로 두면 그 모델로 옮긴다.
    """
    model = getattr(localizer, "model", "")
    if repair:
        model = getattr(localizer, "repair_model", "") or model
    version = getattr(localizer, "prompt_version", "")
    return recipe_origin(model, version) if model or version else ""


def current_recipe(
    *,
    render_prompts: RenderPrompts,
    model_identity,
    localizer: Localizer | None = None,
    config: MaterializeConfig | None = None,
) -> CurrentRecipe:
    """지금 배선의 제조법 — 새로 만드는 산출의 출처 표기(제조 기록·「옛 제조법」 판정의 기준).

    번역 출처는 번역기 자신에게 묻는다(캐시 행이 같은 값을 찍는다). 압축·루브릭은 그 축을 태우는 역할의
    모델 배정과 프롬프트 버전이다.
    """
    translation = _translation_recipe(localizer) if render_prompts.localize else ""
    translation_repair = _translation_recipe(localizer, repair=True) if render_prompts.localize else ""
    compaction = ""
    if render_prompts.compaction:
        compaction = compaction_origin(
            _model_of(model_identity, "generation"),
            render_prompts.compaction,
            config.compaction_card_max_chars if config is not None else None,
        )
    rubric = ""
    scoring = _model_of(model_identity, "scoring")
    if scoring or render_prompts.judge:
        rubric = recipe_origin(scoring, render_prompts.judge)
    return CurrentRecipe(
        translation=translation,
        compaction=compaction,
        rubric=rubric,
        translation_repair=translation_repair,
    )


def _produce_conditional_prose(
    key, prefix, *, summaries, repo, config, policy_rows, summary_llm, ability_compressor
):
    """원어 조립의 조건부 생산 2단계 — 압축 카드(3b′) + 능력 설명 압축(3b″)을 한 자리에서.

    둘 다 해시·렌더보다 앞이어야 성분·산출이 정합하고, 실패 방향은 각각 원문 폴백이다.
    """
    prefix, summaries, discard_reason, leaks = _ensure_compaction_card(
        key,
        prefix,
        summaries=summaries,
        repo=repo,
        config=config,
        policy_rows=policy_rows,
        summary_llm=summary_llm,
    )
    _compress_ability_descriptions(key, prefix, config=config, compressor=ability_compressor)
    return prefix, summaries, discard_reason, leaks


def _compress_ability_descriptions(key, prefix, *, config, compressor) -> None:
    """능력표 행 설명이 임계(`ability_description_max_chars`)를 넘으면 핵심 위주로 압축한다.

    능력표는 배열 압축 카드 대상이 아니라(구조 항목) 행 **설명만** 강화 병합으로 자란다 — 임계
    초과 행만 생성 티어 1콜로 줄이고, 실패·미주입·무단축 산출은 원문 유지다(폴백 정상 게시).
    """
    if key.block_type != BLOCK_ABILITY_TABLE or compressor is None:
        return
    limit = config.ability_description_max_chars
    rows = prefix.main_core.get("rows")
    if not isinstance(rows, list):
        return
    for row in rows:
        if not isinstance(row, dict):
            continue
        description = row.get("description")
        if not isinstance(description, str) or len(description) <= limit:
            continue
        shorter = compressor(description)
        if isinstance(shorter, str) and shorter.strip() and len(shorter) < len(description):
            row["description"] = shorter


# ── core 병합(delta payload 조각 → 블록 view core) ────────────────────
def merge_cores(fragments: Sequence[dict[str, Any]]) -> dict[str, Any]:
    """delta payload 조각을 블록 view core로 병합 — 리스트 연결·스칼라 last-wins·dict 재귀."""
    out: dict[str, Any] = {}
    for frag in fragments:
        _merge_into(out, copy.deepcopy(dict(frag)))
    return out


def _merge_into(dst: dict[str, Any], src: dict[str, Any]) -> None:
    for k, v in src.items():
        if isinstance(dst.get(k), list) and isinstance(v, list):
            dst[k] = dst[k] + v
        elif isinstance(dst.get(k), dict) and isinstance(v, dict):
            _merge_into(dst[k], v)
        else:
            dst[k] = v


def _collect_entity_refs(value: Any, acc: set[str]) -> None:
    """core의 내부 참조(entityId·characterEntityId·userEntityId)를 수집 — localize 번역 대상 보호."""
    if isinstance(value, dict):
        for k, v in value.items():
            if k in ("entityId", "characterEntityId", "userEntityId") and isinstance(v, str):
                acc.add(v)
            else:
                _collect_entity_refs(v, acc)
    elif isinstance(value, list):
        for item in value:
            _collect_entity_refs(item, acc)



def _timeline_window(
    candidates, *, block: str, boundary_n: int, config: MaterializeConfig
):
    """타임라인은 **경계 포함 최근 K화**만 싣는다 — 다른 프로즈 블록은 그대로 전량 후보다.

    타임라인의 쓰임이 「지금 흐름이 어디까지 왔나」라, 누적 전량을 관련도로 고르면 경계마다 실리는
    회차가 갈린다 — 실측(원피스)에서 경계 2는 1·2화였는데 경계 3은 1화만, 경계 4는 1·4화만 남고
    2·3화가 사라졌다. 창으로 못 박으면 그 요동이 원리적으로 없어진다.

    창의 기준은 `max_episode_touched`다(그 항목을 마지막으로 건드린 회차) — 1화에 시작해 4화에
    이어진 사건은 4화 항목으로 창 안에 남는다. 도입 회차로 자르면 이어지는 사건이 창을 벗어나
    「진행 중인데 안 보이는」 자리가 생긴다.
    """
    if block != BLOCK_TIMELINE:
        return candidates
    floor = boundary_n - config.timeline_window_episodes + 1
    return [d for d in candidates if d.max_episode_touched >= floor]


def _fold_order_key(block: str, d) -> tuple:
    """조립 배열 순서 키 — 회차 오름차순, 전투기록만 회차 안 2차 키가 최소 인용 줄(서사 순서).

    전투기록은 구조화 블록이라 프로즈의 인용 줄 정렬 반경 밖이었고, 같은 회차에 끝난 전투가
    슬러그 알파벳순으로 섞였다(실측: 2화에서 「면접」이 「10초 테스트」보다 먼저 실렸다 — 서사
    역순). 프로즈와 같은 규칙을 쓴다: 최소 인용 줄이 2차 키, 무인용은 회차 안 맨 뒤, 그다음
    종전 키(fold_key·delta_id)로 결정성이 유지된다. 다른 블록은 종전 키 그대로다 — 순서는 입력
    해시 성분이라 반경을 넓히면 무관 블록까지 재물질화된다(전투로 한정).
    """
    if block == BLOCK_BATTLE_RECORD:
        line = min(d.citation_lines) if d.citation_lines else 10**9
        return (d.max_episode_touched, line, d.fold_key, d.delta_id)
    return (d.max_episode_touched, d.fold_key, d.delta_id)


def _select_ordered(
    folded,
    *,
    policy,
    block: str,
    boundary_n: int,
    config: MaterializeConfig,
    usage: Mapping[str, tuple[int, ...]] | None = None,
    presence: Mapping[int, frozenset[str]] | None = None,
    known: frozenset[str] | None = None,
) -> ItemSelection:
    """관련도 선별 + **회차 오름차순 결정적 재정렬**(「선택 ≠ 순서」).

    관련도는 「무엇을 실을지」만 정한다(반환 순서 = 선택 순위). 그 순서를 그대로 조립하면 3화가
    1화보다 먼저 실리는 payload가 게시되므로, 선별 후 **조립 순서 키(`_fold_order_key`)로 회차
    오름차순 재정렬**한다. 기본은 fold.py `_latest_per_key`와 같은 키(`max_episode_touched`,
    `fold_key`, `delta_id`)이고, 전투기록만 회차 안 2차 키가 최소 인용 줄이다(프로즈 서사 정렬과
    같은 규칙). 오버레이 레인도 fold가 같은 기본 키로 낸다 — 배열 순서 보장이 두 레인에 균질하다.

    **프로즈 3블록의 상한 축은 항목**이다: delta 상한 `k` 대신 항목 예산
    `relevance_item_cap`을 주고, 그 값이 delta 상한도 겸한다(delta는 최소 1항목이라 그보다 많은
    delta가 필요할 수 없다). 선택 순위를 따라 예산을 소진하고 남는 항목은 싣지 않는다 —
    delta 하나가 예산보다 큰 항목을 실어도(관련도가 통째로 담는다) 여기서 잘린다.

    **회차 배분 축도 함께 주입한다**: 항목 예산만으로는 그 예산을 어느 회차가 쓰는지가 안 정해져,
    최신 회차의 delta 밀도가 높으면 이전 회차가 전멸한다. 회차당 상한과 유사도 예약분이 그 배분을
    회차 축으로 세운다(값은 config — 코드 기본값 없음).

    ⚠️ `assemble_view`와 `prefix_input_hash`가 **같은 함수를 부른다**: 선별 결과는 입력 해시 성분
    (`relevance_selection` — 순서 민감·**항목 단위 서명**)이라 한쪽만 정렬하면 두 해시가 영구히
    갈려 재물질화 판별이 거짓이 된다.
    """
    if block == BLOCK_ABILITY_TABLE:
        # 능력표는 관련도 delta 상한이 아니라 「이번 회차」 우선순위로 행 예산을 채운다 — 사용 기록과
        # 자막 등장 인물이 축이다(`ability_select`). 행 상한이 곧 선택 예산이라 뒤 `_keep_latest`는
        # 항등이다.
        return select_ability_rows(
            folded.canon,
            boundary_n=boundary_n,
            usage=usage,
            present=(presence or {}).get(boundary_n),
            row_limit=config.ability_row_limit,
            known=known,
        )
    if block in PROSE_ITEM_KEYS:
        cap = config.relevance_item_cap
        candidates = _timeline_window(folded.canon, block=block, boundary_n=boundary_n, config=config)
        # 타임라인은 **창 = 싣기로 한 구간**이라 그 안에서 유사도로 다시 거르지 않는다. 고정 포함 창을
        # 창 크기에 맞추지 않으면 창을 4화로 열어도 고정분은 종전 2화뿐이고 나머지 2화는 유사도
        # 임계를 넘어야 해서, 「최근 4화」라고 해 놓고 화면엔 2화만 뜨는 자리가 생긴다.
        recent_window = (
            config.timeline_window_episodes
            if block == BLOCK_TIMELINE
            else config.relevance_recent_window
        )
        ranked = SHARED_RELEVANCE.select(
            candidates,
            boundary_n=boundary_n,
            k=cap,
            similarity_threshold=config.similarity_threshold_for(block),
            recent_window=recent_window,
            item_cap=cap,
            item_count=lambda d: prose_item_count(block, d),
            episode_item_cap=config.relevance_episode_item_cap,
            similarity_reserve=config.relevance_similarity_reserve,
        )
        return select_prose_items(ranked, block=block, item_cap=cap)

    if policy.applies_relevance:
        selected = SHARED_RELEVANCE.select(
            folded.canon,
            boundary_n=boundary_n,
            k=config.relevance_k,
            similarity_threshold=config.similarity_threshold_for(block),
            recent_window=config.relevance_recent_window,
        )
        if block == BLOCK_CHARACTER_GRAPH:
            # 관계도는 고른 인물의 1-hop 대상을 노드 목표까지 보충한다 — delta 상한과 최근 창만으로는
            # 서너 명에서 끝나 목표가 도달 불가였다(보충분도 선택 서명에 실려 입력 해시가 움직인다).
            selected = fill_relation_hops(
                selected, folded.canon, target=config.relation_node_target, boundary_n=boundary_n
            )
    else:
        selected = list(folded.canon)
    return whole_selection(sorted(selected, key=lambda d: _fold_order_key(block, d)))


def rendered_deltas(
    prefix: ViewPrefix, *, block: str, cast_gate: CastGate | None
) -> list[DeltaRecord]:
    """신호·검역·해시 성분의 모수 — **게시본에 실리는 delta**(접힌 전량이 아니라).

    접힌 delta 전량을 모수로 쓰면 선별·게이트가 뺀 사실이 신호를 켠다. 실측(진격거 1화 능력표): 유일한
    delta의 사용자가 조직이라 사용자 게이트가 행을 전부 비웠는데, 실리지도 않은 능력 용어의 LLM 표기로
    「임시 이름 표기」가, 그 delta의 delta층 하네스 표식으로 「품질 지적」이 빈 표에 섰다. 렌더 진실에
    맞춘다 — 항목 선별을 통과한 delta(항목 축 블록은 남은 항목이 있는 것)와 오버레이 delta만 세고,
    관계도는 출연 게이트가 떨어뜨리는 노드를 뺀다(프로젝션 `cast_allows`와 같은 판정식).

    조립(`assemble_view`)과 판별(`prefix_components`)이 **같은 함수**를 부른다 — 한쪽만 바꾸면 입력
    해시가 영구히 갈려 재물질화 판별이 거짓이 된다.
    """
    selection = prefix.selection
    out: list[DeltaRecord] = []
    for record in selection.records:
        if selection.kept is not None and not selection.kept.get(record.delta_id):
            continue
        if (
            block == BLOCK_CHARACTER_GRAPH
            and cast_gate is not None
            and not cast_gate.allows(record.fold_key)
        ):
            continue
        out.append(record)
    if prefix.folded.overlay:
        out.extend(prefix.folded.overlay)
    return out


def _usage_marks(
    repo: MaterializeRepository, anime_id: int, block: str
) -> Mapping[str, tuple[int, ...]] | None:
    """능력표 사용 기록(추출의 새 사실 없는 사용 보고) — 다른 블록은 읽지 않는다(축 자체가 없다).

    저장소가 이 표면을 모르는 픽스처면 기록 없음으로 본다(종전 거동).
    """
    if block != BLOCK_ABILITY_TABLE:
        return None
    reader = getattr(repo, "usage_marks", None)
    if reader is None:
        return None
    marks = reader(anime_id, block)
    return marks or None


def _ability_presence(
    repo: MaterializeRepository, anime_id: int, block: str, config: MaterializeConfig
) -> Mapping[int, frozenset[str]] | None:
    """회차 → 등장 인물(레지스트리 id) — 자막 근거(수집 캐릭터 참조)를 출연 대조로 잇는다.

    능력표만 읽는다. 저장소가 이 표면을 모르거나 근거가 없으면 None — 선택은 인물 필터 없이
    최근성으로만 채운다(근거 부재로 표가 비지 않는다). 이어진 인물이 하나도 없는 회차도 「근거 없음」이다.
    조립·판별이 같은 함수를 부르므로 두 해시가 같은 집합을 본다.
    """
    if block != BLOCK_ABILITY_TABLE:
        return None
    reader = getattr(repo, "episode_presence", None)
    if reader is None:
        return None
    rows = reader(anime_id)
    if not rows:
        return None
    by_member: dict[str, set[str]] = {}
    for entity_id, match in cast_gate_for(repo, anime_id, config).matched.items():
        by_member.setdefault(match.member.entity_ref, set()).add(entity_id)
    out: dict[int, frozenset[str]] = {}
    for episode, refs in rows.items():
        ids = frozenset(eid for ref, _evidence in refs for eid in by_member.get(ref, ()))
        if ids:
            out[episode] = ids
    return out or None


def _ability_known_users(
    repo: MaterializeRepository, anime_id: int, block: str, config: MaterializeConfig
) -> frozenset[str] | None:
    """능력표 사용자 게이트 — 출연 대조에 이어진(본명·별칭) 인물 엔티티 집합, 비활성이면 None.

    능력표만 읽는다. 능력 사용자는 LLM 자유 문자열이 인물로 민팅된 것이라 조직·당국·무명 지칭이
    사용자로 선다(실측 진격거 — 「Scout Regiment」·「authorities」·「mysterious Titan」). 정의 문면으로는
    막히지 않아(재추출 6/6 집단 사용자) 출연 목록이 아는 인물만 화면 행이 된다. 정체 별칭(가면)은 목록
    인물의 다른 이름이라 통과하고, 관계도의 `allows`와 달리 단역(BACKGROUND)도 통과한다 — 능력 행은
    노드가 아니다. 사실은 남는다(챗봇 재료) — 조립·판별이 같은 함수를 부르므로 두 해시가 같은 집합을 본다.
    """
    if block != BLOCK_ABILITY_TABLE:
        return None
    gate = cast_gate_for(repo, anime_id, config)
    if not gate.active:
        return None
    return frozenset(gate.matched)


# ── 압축 카드 구동 ────────────────────────────────────────────
def block_view_key(boundary_n: int) -> str:
    """블록요약 유닛 키 — **언어 축 없음**(경계 N만).

    요약은 EN 프로즈(추출 언어)로 생산되고 ko 뷰의 한국어 문단은 localize가 만든다 — 같은 (작품×블록×
    경계)의 두 언어 뷰가 **같은 요약 행**을 공유한다는 뜻이다. 언어를 키에 넣으면 같은 영어 문단을 두 번
    생산하게 된다(콜 2배). 재사용 판정도 이 키로 돌므로 두 번째 언어 뷰는 LLM 콜 0이다.
    """
    return f"n={boundary_n}"


def summary_version_salt(
    compaction_versions: Sequence[str], model_identity: Sequence[tuple[str, str]]
) -> str:
    """**옛** 카드 버전의 생성 정체성 성분 — 압축 프롬프트 버전 + 모델 배정.

    새 카드 버전에는 들어가지 않는다(`card_salt` — 압축 세대뿐이다). 제조법이 카드 버전에 들어 있으면
    압축 프롬프트를 비용 때문에 손보는 것만으로 전 작품의 카드가 다시 만들어지고, 카드 문장이 바뀌니
    원어 재채점 → 한국어 재번역 → 한국어 재채점이 줄줄이 따라온다. 남아 있는 이유는 v1.2.0 운영
    제조법으로 찍힌 저장 행을 알아보는 것 하나다(`V120_CARD_SALT`).

    모델은 **압축이 태우는 역할만** 담는다(생성 티어) — 그 시절 산식 그대로다.
    """
    burned = sorted((r, m) for r, m in model_identity if r in COMPACTION_MODEL_ROLES)
    return "|".join(compaction_versions) + "#" + "|".join(f"{r}={m}" for r, m in burned)


def card_salt() -> str:
    """새 카드 버전의 생성 축 — **압축 산출 세대**뿐이다(제조법은 제조 기록 — `materialize.recipe`).

    같은 그룹 텍스트·같은 세대면 같은 카드다. 압축 프롬프트·모델·길이 상한을 바꿔도 기존 카드는 그대로
    실리고, 새로 만드는 카드부터 새 제조법을 쓴다. 산출을 바꾸려는 변경이면 세대를 올린다.
    """
    return f"compaction-gen={GENERATIONS[AXIS_COMPACTION]}"


# v1.2.0 운영 제조법의 옛 카드 salt — 그 시절 찍힌 카드 행을 알아보는 값(1세대 동안만 받아들인다).
V120_CARD_SALT = summary_version_salt(V120.compaction, V120.model_identity)


def _v120_limits(limits: ViewLimits) -> ViewLimits:
    """옛 산식을 다시 낼 때의 한도 — 길이 상한은 v1.2.0 운영 값이다(지금 설정으로 채우면 상한을 손보는
    것만으로 옛 카드가 전부 어긋난다). 나머지 한도는 그룹을 가르는 내용 축이라 지금 값 그대로다."""
    return dc_replace(limits, compaction_card_max_chars=V120.compaction_card_max_chars)


def summary_policy_version(
    policy_rows: Sequence[NamePolicyRow], *, anime_id: int, boundary_n: int
) -> str:
    """옛 카드 버전 산식의 **이름 노출 정책 성분** — 이 경계에서 마스킹 대상인 표면 집합의 지문.

    새 카드 버전(`card_version`)에는 들어가지 않는다. 카드 프롬프트가 정책을 싣지 않아 정책이
    바뀌어도 모델 입력이 그대로인데, 이 성분이 버전을 갈라 같은 입력으로 카드를 다시 쓰게 했다.
    남아 있는 이유는 옛 산식으로 찍힌 저장 행을 알아보는 것 하나다(`_compaction_plan`).
    """
    table = NameExposurePolicyTable.from_rows(policy_rows)
    return input_hash(sorted(set(table.masked_surfaces_at(anime_id, boundary_n))))


def _legacy_card_version(
    key: ViewKey,
    selection: ItemSelection,
    *,
    limits: ViewLimits,
    salt: str,
    policy_rows: Sequence[NamePolicyRow],
) -> str:
    """옛 산식으로 찍힌 카드 행을 알아보는 값 — 새 카드에는 쓰지 않는다(`card_version`이 정본).

    옛 산식의 salt에는 클러스터·길이 파라미터와 단서 블록의 축 이름이 실려 있었다. 새 산식은 그룹
    텍스트를 직접 담으므로 그 파라미터가 그룹을 바꾸면 버전도 따라 바뀌어, 따로 실을 필요가 없다.
    """
    salt = (
        f"{salt}|cards2"
        f"|sem={limits.compaction_semantic_threshold}:{limits.compaction_semantic_max_group}"
        f"|chars={limits.compaction_card_max_chars}"
    )
    if key.block_type == BLOCK_WORLD_MEMO:
        salt = f"{salt}|semchars={limits.compaction_semantic_max_chars}"
    if key.block_type == BLOCK_CLUE_BOARD:
        salt = f"{salt}|sem-axis|semchars={limits.compaction_semantic_max_chars}"
    view_key = block_view_key(key.boundary_n)
    return summary_mod.block_summary_version(
        block=key.block_type,
        view_key=view_key,
        boundary_n=key.boundary_n,
        source_delta_ids=selection.signature,
        salt=salt,
        policy_version=summary_policy_version(
            policy_rows, anime_id=key.anime_id, boundary_n=key.boundary_n
        ),
    )


def _compaction_plan(
    key: ViewKey,
    selection: ItemSelection,
    items: Any,
    *,
    limits: ViewLimits,
    policy_rows: Sequence[NamePolicyRow],
    summaries: Sequence[SummaryRow],
) -> tuple[tuple[str, str, str] | None, str, int, tuple[str, str, str] | None]:
    """이 뷰가 실을 압축 카드의 참조 (행 키, 버전, **실재 본문 지문**)와 **지금 만들면 찍을 버전**,
    그 버전으로 폐기된 횟수, 그리고 **옛 산식의 참조** — **LLM 없이** 결정적. 압축 대상 밖이면
    (None, "", 0, None).

    참조 셋째 값이 「그 카드가 지금 있는가, 있다면 무슨 본문인가」다. 해시 성분은 이 셋 가운데 행 키와
    본문 지문만 쓴다(`_compaction_ref_component`) — 버전은 재사용 판정의 재료이지 내용이 아니다.

    지금 만들면 찍을 버전은 `card_version` — 카드 콜에 실제로 실리는 그룹 텍스트와 **압축 세대**의
    함수다(`card_salt`). 저장 행이 그 버전이면 싣는다. v1.2.0 운영 제조법으로 찍힌 행(옛 salt의 같은 산식,
    또는 그보다 앞선 선택 서명 + 이름 정책 산식)도 1세대 동안은 싣는다 — 그 행들은 같은 그룹 텍스트로
    만든 카드라, 새 버전으로 다시 만들면 같은 입력에 돈만 한 번 더 든다. 더 앞선 산식은 카드 수가 지금
    그룹 수와 맞을 때만 싣는다(그 산식이 그룹 축을 못 봐서다 — 임베딩이 바뀌어 그룹이 다시 묶이면 옛
    행이 재사용 판정을 받고도 실리지 못해, 그 뷰가 원문 나열로 굳고 재생산도 안 됐다).

    넷째 값은 **옛 정의의 해시 성분**이다(`legacy_input_hash` — 옛 행의 저장 해시를 알아보는 재료).
    그 시절 산식 그대로 v1.2.0 salt로 계산한다.

    선택 항목이 압축 임계 미만이면 **None**이다: 그 뷰는 raw 항목 배열이 게시본이라 실을 요약 행이
    없다. 임계 판정이 선택 결과만의 함수라 프리픽스도 같은 값을 낸다(해시 정합).

    ⚠️ **다른 뷰의 블록요약은 성분에 넣지 않는다**: 규칙표가 정한 블록요약 변경의 반경이 「해당 뷰
    자신」(`CHANGE_SUMMARY_UNIT` → `RULE_SUMMARY_UNIT`)인데 작품 전량을 담으면 성분이 그 반경보다
    넓어져, 한 뷰의 요약 생산이 나머지 전 뷰의 해시를 흔들고 전량 재물질화가 매 라운드 반복된다.
    """
    if key.block_type not in COMPACTABLE_PROSE_BLOCKS:
        # 압축을 탈 수 없는 블록은 압축 콜이 아예 없으므로 그 정체성을 지문에 담지 않는다 —
        # 소비하지 않는 값은 성분이 아니다.
        return None, "", 0, None
    if selection.total_items < limits.compaction_min_items:
        return None, "", 0, None
    view_key = block_view_key(key.boundary_n)
    summary_key = summary_mod.block_summary_key(key.anime_id, key.block_type, view_key)
    groups = (
        _compaction_item_groups(key.block_type, items, selection=selection, limits=limits)
        if isinstance(items, list) and len(items) >= limits.compaction_min_items
        else []
    )
    group_texts = [[item_text(items[index]) for index in group] for group in groups]

    def _version(salt: str) -> str:
        return summary_mod.card_version(
            block=key.block_type,
            view_key=view_key,
            boundary_n=key.boundary_n,
            groups=group_texts,
            # 클러스터 파라미터는 그룹 텍스트가 대신 담는다. 길이 상한은 제조법이라 여기 없다(옛 산식에만).
            salt=salt,
        )

    target = _version(card_salt())
    v120_limits = _v120_limits(limits)
    v120_target = _version(f"{V120_CARD_SALT}|chars={v120_limits.compaction_card_max_chars}")
    v120_legacy = _legacy_card_version(
        key, selection, limits=v120_limits, salt=V120_CARD_SALT, policy_rows=policy_rows
    )
    stored = _stored_summary(summaries, summary_key)
    legacy_ref = _v120_compaction_ref(
        summary_key, stored, target=v120_target, legacy=v120_legacy, groups=len(groups)
    )
    first_generation = GENERATIONS[AXIS_COMPACTION] == 1
    if stored is not None and (
        stored.version == target or (first_generation and stored.version == v120_target)
    ):
        return (summary_key, stored.version, _row_digest(stored)), target, _discards(stored), legacy_ref
    if (
        first_generation
        and stored is not None
        and stored.version == v120_legacy
        and _card_count(stored.text) == len(groups)
    ):
        return (summary_key, v120_legacy, _row_digest(stored)), target, 0, legacy_ref
    return (summary_key, target, _ABSENT), target, 0, legacy_ref


def _v120_compaction_ref(
    summary_key: str, stored: SummaryRow | None, *, target: str, legacy: str, groups: int
) -> tuple[str, str, str]:
    """v1.2.0 산식이 냈을 압축 참조 — 옛 정의의 해시 성분(옛 행의 저장 해시를 알아보는 재료)."""
    if stored is not None and stored.version == target:
        return (summary_key, target, _row_digest(stored))
    if stored is not None and stored.version == legacy and _card_count(stored.text) == groups:
        return (summary_key, legacy, _row_digest(stored))
    return (summary_key, legacy, _ABSENT)


def _card_count(text: str) -> int:
    cards = summary_mod.decode_cards(text)
    return len(cards) if cards is not None else -1


def _row_digest(row: SummaryRow) -> str:
    """카드 행 본문 지문 — 폐기 기록은 카드가 아니므로 부재 표식이다(해시에서 「카드 없음」과 같은 값)."""
    if summary_mod.decode_discard(row.text) is not None:
        return _ABSENT
    return summary_mod.compaction_body_digest(row.text)


def _discards(row: SummaryRow) -> int:
    record = summary_mod.decode_discard(row.text)
    return record[1] if record is not None else 0


# 같은 입력(카드 버전)으로 카드가 폐기된 횟수가 이 값에 이르면 더 시도하지 않는다. 모델 표집 탓의
# 일시 폐기는 다음 잡이 다시 만들고, 입력 탓으로 매번 폐기되는 카드(그룹이 커서 길이 상한을 못
# 지키는 경우)는 잡마다 같은 콜을 되풀이하지 않는다. 입력이 바뀌면 새 버전이라 처음부터 센다.
CARD_DISCARD_RETRY_LIMIT = 3


def _pass1_compaction_marker(
    key: ViewKey,
    selection: ItemSelection,
    *,
    limits: ViewLimits,
    summaries: Sequence[SummaryRow],
) -> tuple[str, ...] | None:
    """1패스 지문의 압축 성분 — 그 좌표에 **지금 저장된 카드 행**의 (행 키, 본문 지문).

    1패스는 core를 만들지 않아 카드 버전(그룹 텍스트의 함수)을 계산할 수 없다. 그래서 여기서는
    「행이 바뀌었는가」만 본다 — 생산·폐기 기록이 이 값을 움직이고, 입력이 바뀌었는지는
    선택 서명(같은 지문 안)과 패스2가 본다.
    """
    if key.block_type not in COMPACTABLE_PROSE_BLOCKS:
        return None
    if selection.total_items < limits.compaction_min_items:
        return None
    summary_key = summary_mod.block_summary_key(
        key.anime_id, key.block_type, block_view_key(key.boundary_n)
    )
    stored = _stored_summary(summaries, summary_key)
    if stored is not None:
        return (summary_key, summary_mod.compaction_body_digest(stored.text))
    return (summary_key, _ABSENT)


def _v120_pass1_compaction_marker(
    key: ViewKey,
    selection: ItemSelection,
    *,
    limits: ViewLimits,
    policy_rows: Sequence[NamePolicyRow],
    summaries: Sequence[SummaryRow],
) -> tuple[str, ...] | None:
    """v1.2.0 정의의 1패스 압축 성분 — 옛 행의 저장 1패스 지문을 알아보는 재료(그 시절 산식 그대로)."""
    if key.block_type not in COMPACTABLE_PROSE_BLOCKS:
        return None
    if selection.total_items < limits.compaction_min_items:
        return None
    summary_key = summary_mod.block_summary_key(
        key.anime_id, key.block_type, block_view_key(key.boundary_n)
    )
    stored = _stored_summary(summaries, summary_key)
    if stored is not None:
        return (summary_key, stored.version, summary_mod.compaction_body_digest(stored.text))
    legacy = _legacy_card_version(
        key, selection, limits=_v120_limits(limits), salt=V120_CARD_SALT, policy_rows=policy_rows
    )
    return (summary_key, legacy, _ABSENT)


def card_present(ref: tuple[str, str, str] | None) -> bool:
    """그 좌표의 카드 행이 **그 버전으로** 지금 있는가 — 참조 셋째 값이 부재 표식이 아니면 있다.

    생산 단계(있으면 만들지 않는다)와 조립 단계(있으면 싣는다)가 같은 물음을 같은 값으로 묻게 하는
    단일 정의다. 두 자리가 각자 판정하면 「생산은 있다고 보고 건너뛰는데 조립은 없다고 보고 원문으로
    떨어지는」 조합이 생기고, 그 조합이 정확히 이번에 굳은 뷰의 모양이다.

    폐기 기록 행은 「없다」다(`_row_digest`) — 재시도 여부는 기록에 남은 폐기 횟수가 따로 정한다.
    """
    return ref is not None and ref[2] != _ABSENT


def stored_card_digest(
    summaries: Sequence[SummaryRow], summary_key: str, version: str
) -> str:
    """그 버전으로 저장된 카드 본문의 지문 — 없으면 부재 표식.

    부재를 빈 문자열이 아니라 표식으로 두는 이유는 「카드가 아직 없다」와 「카드가 비어 있다」가
    해시에서 같은 값이 되면 안 되기 때문이다(오버레이 부재 표기와 같은 규율).
    """
    for row in summaries:
        if row.summary_key == summary_key:
            return _row_digest(row) if row.version == version else _ABSENT
    return _ABSENT


@dataclass(frozen=True)
class _Compaction:
    """압축 산출 — 적용 여부 + raw 폴백 재료 + 카드 결손 관측.

    `raw_items` = 압축이 대체하기 **전**의 항목 배열(항목 상한까지 적용된 값). 재수리가 카드 지적을
    받았을 때 되돌릴 곳이라 게시본과 함께 살아 있어야 한다. `missing` = 이 뷰가 실어야 할 카드가
    앞 단계에 없어 원문으로 폴백했다는 뜻이다 — 생산이 앞 단계로 나간 뒤로 이것은 정상 경로가 아니라
    앞 단계가 그 카드를 못 만들었다는 신호다(조용한 성공 금지).

    `body_digest` = 실제로 실은 카드 행 **본문**의 지문. 판에 남겨, 다음 잡의 후보 산출이 「그 행이
    아직 같은 본문인가」를 물을 수 있게 한다.
    """

    array_key: str = ""
    raw_items: tuple[Any, ...] = ()
    cards: tuple[Any, ...] = ()
    applied: bool = False
    missing: bool = False
    body_digest: str = ""


def _compaction_item_groups(block: str, items, *, selection, limits: ViewLimits):
    """압축 그룹 축의 단일 진입점 — 생산·소비가 같은 함수를 봐야 카드 수와 그룹 수가 맞는다.

    단서·타임라인은 회차 경계(카드 좌표를 코드가 찍는 전제), 07 세계관은 **의미 클러스터**다 —
    회차 좌표가 없어 위치로 자르면 무관 주제 인접 병합 사고가 재래한다(그래서 위치는 입력이 아니다).
    항목→벡터 대응이 어긋나면 빈 목록(근거 없이 안 묶는다 — 원문 그대로가 실패 방향).
    """
    if block not in SEMANTIC_COMPACTION_BLOCKS:
        return compaction_groups(
            items,
            max_cards=limits.compaction_max_cards,
            cards_per_episode=limits.compaction_cards_per_episode,
        )
    vectors = _selection_item_vectors(selection, PROSE_ITEM_KEYS[block])
    if len(vectors) != len(items):
        return []
    groups = semantic_groups(
        vectors,
        threshold=limits.compaction_semantic_threshold,
        max_size=limits.compaction_semantic_max_group,
        # 예산의 단위는 카드 콜에 실리는 항목 텍스트 그대로다(제목·설명 렌더 — 모델이 접는 양).
        weights=[len(item_text(item)) for item in items],
        max_weight=limits.compaction_semantic_max_chars,
    )
    if block == BLOCK_WORLD_MEMO:
        return groups
    # 단서는 회차 좌표가 있다 — 의미로 묶여도 카드 좌표(최신 항목)가 거짓이 되지 않게 같은 회차끼리만.
    return split_groups_by_card_axis(items, groups)


# 의미 클러스터로만 압축하는 블록. 07 세계관은 회차 좌표가 없어서, 04 단서는 검수 결정(후보는 유지하고
# 유사 주제만 합친다 — 회차 구간으로 항목을 카드에 눌러 담지 않는다)으로. 05 타임라인은 회차 구간
# 카드가 의도된 형태라 그대로다.
SEMANTIC_COMPACTION_BLOCKS: frozenset[str] = frozenset({BLOCK_WORLD_MEMO, BLOCK_CLUE_BOARD})


def _card_max_chars(block: str, limits: ViewLimits) -> int:
    """그 블록 압축 카드의 길이 판정 상한."""
    if block in SEMANTIC_COMPACTION_BLOCKS:
        return limits.compaction_semantic_card_max_chars
    if block == BLOCK_TIMELINE:
        return limits.compaction_timeline_card_max_chars
    return limits.compaction_card_max_chars


def _selection_item_vectors(selection, array_key: str) -> list:
    """core 배열과 같은 순서의 항목별 임베딩 — 프리픽스의 배열 조립(records 순 × items_of)을 거울로.

    항목의 벡터는 그 항목을 실은 delta의 저장 임베딩이다(항목 단위 벡터는 없다 — delta가 항목
    하나를 싣는 07의 실측 형태에서 이 근사는 항등이고, 여럿을 실어도 같은 delta 항목은 같은 주제라
    같은 클러스터 후보가 되는 방향으로만 치우친다).
    """
    out: list = []
    for record in selection.records:
        count = len(selection.items_of(record, record.payload, array_key))
        out.extend([getattr(record, "embedding", None)] * count)
    return out


def _compact_view_items(
    key: ViewKey,
    core: dict[str, Any],
    *,
    ref: tuple[str, str, str] | None,
    summaries: Sequence[SummaryRow],
    limits: ViewLimits,
    selection,
) -> _Compaction:
    """앞 단계가 만들어 둔 압축 카드로 raw 항목 배열을 **대체**한다 — 조회만, 생산은 없다.

    생산이 여기 있던 시절에는 먼저 도착한 뷰가 카드 만드는 심부름을 떠맡았고, 그래서 두 언어가
    같은 행을 동시에 만들어 덮는 경합과, 생산 실패가 조용한 raw 폴백으로 묻히는 두 병이 함께 있었다.
    지금 생산은 앞선 압축 단계가 단위로 수행하고 여기는 그 산출을 싣기만 한다 — 이 함수가 저장소를
    아예 안 만지는 것이 그 분리의 표현이다(읽는 카드도 조립이 이미 읽어 둔 요약 행 목록에서 온다).

    코드가 항목을 **회차 경계** 그룹으로 나눈 축은 생산 단계와 같은 함수를 쓰므로 카드 수와 그룹 수가
    맞는다. 회차 좌표는 코드가 그룹의 최신 항목에서 찍는다(그룹이 회차 하나로 닫혀 있어 그 좌표가 곧
    그 카드가 담은 회차다).

    실패 방향은 전부 **raw 항목 배열**이다(빈 배열 아님) — 카드가 없거나 형태가 어긋나면 상한까지
    잘린 원문이 그대로 게시되고, 그 사실이 `missing`으로 남는다.
    """
    array_key = PROSE_ITEM_KEYS.get(key.block_type)
    if array_key is None:
        return _Compaction()
    items = core.get(array_key)
    if not isinstance(items, list):
        return _Compaction(array_key=array_key)
    raw = tuple(copy.deepcopy(items))
    if ref is None or len(items) < limits.compaction_min_items:
        return _Compaction(array_key=array_key, raw_items=raw)

    groups = _compaction_item_groups(key.block_type, items, selection=selection, limits=limits)
    if not groups:
        # 나눌 회차 축이 없는 블록 — 묶지 않고 원문 항목을 그대로 싣는다(결손이 아니라 미적용이다:
        # 앞 단계가 못 만든 게 아니라 애초에 만들 것이 없으므로 관측을 오염시키지 않는다).
        return _Compaction(array_key=array_key, raw_items=raw)
    summary_key, expected_version, _digest = ref
    stored = _stored_summary(summaries, summary_key)
    cards = (
        summary_mod.decode_cards(stored.text)
        if stored is not None and stored.version == expected_version
        else None
    )
    if cards is None or len(cards) != len(groups):
        return _Compaction(array_key=array_key, raw_items=raw, missing=True)

    # 부분 대체 — 그룹은 전 항목을 덮지 않을 수 있다(07 의미 클러스터: 홀로 남은 항목은 원문 그대로).
    # 카드는 클러스터 첫 멤버 자리에 선다. 회차 경계 블록은 그룹이 연속·전량 커버라 종전과 항등이다.
    card_at = {group[0]: (card, group) for card, group in zip(cards, groups, strict=True)}
    grouped = {index for group in groups for index in group}
    replaced = []
    for index, item in enumerate(items):
        if index in card_at:
            card, group = card_at[index]
            replaced.append({**card, **card_axes(items, group)})
        elif index not in grouped:
            replaced.append(item)
    core[array_key] = replaced
    return _Compaction(
        array_key=array_key,
        raw_items=raw,
        cards=tuple(copy.deepcopy(replaced)),
        applied=True,
        body_digest=summary_mod.compaction_body_digest(stored.text) if stored is not None else "",
    )


def _stored_summary(summaries: Sequence[SummaryRow], summary_key: str) -> SummaryRow | None:
    for row in summaries:
        if row.summary_key == summary_key:
            return row
    return None


def _ensure_compaction_card(
    key: ViewKey,
    prefix: ViewPrefix,
    *,
    summaries: Sequence[SummaryRow],
    repo: MaterializeRepository,
    config: MaterializeConfig,
    policy_rows: Sequence[NamePolicyRow],
    summary_llm,
) -> tuple[ViewPrefix, Sequence[SummaryRow], str, int]:
    """카드가 그 버전으로 없으면 **원어 조립이 이 자리에서** 만든다(EN-first — 생산 주체 단일).

    반환 = (카드 실재가 갱신된 프리픽스, 갱신된 요약 행 목록, 폐기 사유, 카드가 품은 마스킹 대상
    이름 수). 해시(성분 구성)보다 앞에서 불러야 성분의 카드 실재가 항상 산출과 정합한다 — 카드가
    조립 도중에 생기던 옛 구조는 담는 순간 뷰마다 재물질화가 한 라운드씩 덧붙었다.

    번역 뷰·LLM 미주입·압축 대상 밖·이미 실재는 아무것도 하지 않는다. 별도 생산 노드 시절의
    「두 언어가 같은 행을 동시에 만들어 덮는 경합」은 생산 주체가 원어 조립 하나가 되면서 구조적으로
    소멸했다. 실패 방향은 원문(capped raw) 폴백 + `summary_missing` 관측이다(격리 아님 — 카드 한
    장 실패로 물질화를 막는 쪽이 실패 모드가 더 나쁘다). 폐기 사유는 산출로 남긴다(조용한 폴백 금지).

    카드가 마스킹 대상 이름을 품어도 폐기하지 않는다 — 카드는 원문 항목과 같은 배열에 실려 gate①·②를
    문자열 리프 전수 경로로 지나므로 게시본에서는 원문 폴백과 같은 자리가 같은 토큰으로 가려진다. 그
    수는 관측으로만 올린다(`compaction_leaks` — 정책 과차단이 카드에 닿은 실측치).

    형태 위반·길이 초과 폐기는 **그 버전의 폐기 기록**(폐기 횟수 포함)을 행으로 남기고, 같은 버전으로
    `CARD_DISCARD_RETRY_LIMIT`번 폐기되면 더 만들지 않는다. 기록이 없으면 다음 잡이 같은 입력으로 같은
    폐기를 끝없이 되풀이한다(카드 부재가 매번 「만들어야 하는데 없다」로 읽힌다). 전송 실패는 입력
    탓이 아니므로 기록하지 않고 다음 잡이 다시 시도한다.

    옛 산식으로 찍힌 카드는 새 버전으로 바꿔 적지 않는다. 바꿔 적으면 참조 버전이 바뀌어 카드도 게시본도
    그대로인 판이 심판을 다시 타고, 옛 산식이 못 보는 본문 교정(같은 delta의 새 판)이 있었던 경우에는
    교정 전 본문으로 만든 카드를 교정 후 입력의 카드로 굳힌다. 옛 행은 이름 정책이 그 경계에서 바뀔 때
    한 번 다시 만들어지고, 그때부터 새 버전이다.
    """
    ref = prefix.compaction_ref
    target = prefix.compaction_version
    if key.lang != SOURCE_LANG or summary_llm is None or ref is None or card_present(ref):
        return prefix, summaries, "", 0
    if prefix.compaction_discards >= CARD_DISCARD_RETRY_LIMIT:
        return prefix, summaries, "", 0
    array_key = PROSE_ITEM_KEYS.get(key.block_type)
    items = prefix.main_core.get(array_key) if array_key is not None else None
    limits = ViewLimits.from_config(config)
    if not isinstance(items, list) or len(items) < limits.compaction_min_items:
        return prefix, summaries, "", 0
    groups = _compaction_item_groups(
        key.block_type, items, selection=prefix.selection, limits=limits
    )
    if not groups:
        return prefix, summaries, "", 0
    view_key = block_view_key(key.boundary_n)
    source_delta_ids = tuple(record.delta_id for record in prefix.selection.records)
    try:
        outcome = summary_mod.compact_block(
            anime_id=key.anime_id,
            block=key.block_type,
            view_key=view_key,
            boundary_n=key.boundary_n,
            groups=[[item_text(items[index]) for index in group] for group in groups],
            source_delta_ids=source_delta_ids,
            llm=summary_llm,
            name_policy=NameExposurePolicyTable.from_rows(policy_rows),
            version=target,
            # 판정 상한은 블록별이다(의미 묶음 블록·타임라인은 따로 둔다) — 카드 버전의 `|chars=`는 공용
            # 상한을 그대로 써서, 이 값을 바꿔도 기존 카드가 재생성되지 않는다.
            card_max_chars=_card_max_chars(key.block_type, limits),
            # 생성 목표는 상한 아래다 — 카드 정체성(재사용 키 salt)에는 넣지 않는다: 목표는 생성기를
            # 상한 안으로 데려오는 힌트일 뿐 카드가 만족해야 하는 계약(그룹·상한)은 그대로라, 이미
            # 상한을 지키는 옛 카드를 목표 재튜닝 때문에 다시 만들 이유가 없다.
            card_target_chars=limits.compaction_card_target_chars,
        )
    except Exception as exc:
        if getattr(exc, "aborts_run", False):
            # 런 중단 사유(콜 예산 소진·provider 계정 차단)는 카드 한 장의 실패가 아니다 — 원문 폴백으로
            # 흡수하면 남은 뷰 전부가 같은 차단을 맞으며 압축 없이 게시된다.
            raise
        # 압축 콜의 전송 실패(타임아웃·쿼터·채널 위반)를 여기서 흡수한다 — 새어 나가면 러너가
        # **뷰 유닛 전체**를 실패·격리로 적어 카드 한 장의 429가 그 좌표의 두 언어 게시본을 통째로
        # 날린다(별도 생산 노드 시절에는 예외가 카드 단위의 실패였지만, 생산이 뷰 유닛 안으로
        # 들어온 지금 같은 전파는 정반대 의미가 된다). 원문 비저장 — 예외 종류만 사유로 남긴다.
        return prefix, summaries, f"transport:{type(exc).__name__}", 0
    if outcome.summary is None:
        # 카드 형태 위반·길이 상한 잔존 — 원문 폴백으로 게시하되 사유를 산출에 남기고, 같은 입력으로
        # 다시 시도하지 않도록 폐기 기록을 그 버전으로 적는다.
        reason = outcome.reason or "discarded"
        written, refreshed = _write_card_row(
            key,
            prefix,
            repo,
            text=summary_mod.encode_discard(reason, attempts=prefix.compaction_discards + 1),
            source_delta_ids=source_delta_ids,
        )
        return written, refreshed, reason, 0
    repo.write_block_summary(outcome.summary)
    written, refreshed = _refreshed_ref(key, prefix, repo)
    return written, refreshed, "", len(outcome.leaked_names)


def _write_card_row(
    key: ViewKey,
    prefix: ViewPrefix,
    repo: MaterializeRepository,
    *,
    text: str,
    source_delta_ids: Sequence[str],
) -> tuple[ViewPrefix, Sequence[SummaryRow]]:
    """폐기 기록 행을 **지금 버전**으로 적는다."""
    repo.write_block_summary(
        ReadingSummary(
            summary_key=prefix.compaction_ref[0],
            anime_id=key.anime_id,
            kind=SummaryKind.BLOCK,
            unit_id=block_view_key(key.boundary_n),
            boundary_n=key.boundary_n,
            text=text,
            source_delta_ids=tuple(source_delta_ids),
            version=prefix.compaction_version,
        )
    )
    return _refreshed_ref(key, prefix, repo)


def _refreshed_ref(
    key: ViewKey, prefix: ViewPrefix, repo: MaterializeRepository
) -> tuple[ViewPrefix, Sequence[SummaryRow]]:
    """행을 방금 적었다 — 참조를 새 버전·새 본문 지문으로 갱신한다(지문·대체가 같은 목록을 봐야 한다)."""
    refreshed = repo.summaries(key.anime_id)
    summary_key, target = prefix.compaction_ref[0], prefix.compaction_version
    row = _stored_summary(refreshed, summary_key)
    return (
        dc_replace(
            prefix,
            compaction_ref=(summary_key, target, stored_card_digest(refreshed, summary_key, target)),
            compaction_discards=_discards(row) if row is not None else 0,
        ),
        refreshed,
    )


@dataclass(frozen=True)
class AssembleOutcome:
    """물질화 조립 산출 — 산출 뷰 레코드 + 진단(격리 사유·하네스 결과·번역 성패).

    `harness_skipped` = 프로즈 영향 해시 불변이라 뷰층 하네스 재채점을 건너뛴 재물질화 —
    LLM 콜 0을 단정하는 축이다(직전 판정 스탬프는 승계한다).
    """

    record: MaterializedView
    localize_ok: bool
    harness: HarnessResult | None = None
    projection_errors: tuple[str, ...] = field(default_factory=tuple)
    # 기록 직전 FE 계약 재검증의 위반 목록 — 비어 있지 않으면 payload는 미게시(빈 값)로 남는다.
    contract_errors: tuple[str, ...] = field(default_factory=tuple)
    # 이 뷰에 적재된 검수 사유(신호가 「무엇 때문에」 켜졌는가) — 기록 축과 같은 값.
    review_reasons: tuple[ViewReviewReason, ...] = field(default_factory=tuple)
    harness_skipped: bool = False
    # 압축 관측 — 게시본이 카드를 안 실은 두 경로를 조용히 지나보내지 않는다(조용한 성공 금지).
    # `summary_discarded` = 심판 수리가 카드를 원문으로 되돌렸다 · `summary_missing` = 앞 단계가
    # 그 카드를 못 만들어 원문으로 폴백했다(생산이 앞 단계로 나간 뒤로 이것은 정상 경로가 아니다).
    # `compaction_applied` = 게시본이 실제로 카드 배열인가.
    summary_discarded: bool = False
    summary_missing: bool = False
    compaction_applied: bool = False
    # 원어 조립 안 카드 생산이 산출을 폐기한 사유(형태 위반·길이 잔존·전송 실패) — 빈 값 = 폐기 없음.
    # 원문 폴백은 게시를 막지 않으므로 이 사유가 조용한 폴백과 생산 실패를 가르는 유일한 관측이다.
    compaction_discard_reason: str = ""
    # 이번에 만든 카드가 품은 마스킹 대상 이름 수 — 폐기가 아니라 관측이다(게시 게이트가 가린다).
    # 0이 아니면 정책이 이 경계에서 가리는 이름이 카드 본문에 닿았다는 뜻이고, 원문 폴백이었어도
    # 같은 이름이 같은 토큰으로 가려졌을 자리다(정책 과차단의 실측 재료).
    compaction_leaks: int = 0
    # 이미지 reveal을 행에서도 이름 축 유도로도 못 얻은 활성 자산의 엔티티 — 조용한 미노출 금지
    # (이미지 비용은 나가는데 영영 안 나가는 자산이 관측 없이 늘지 않게).
    image_reveal_gaps: tuple[str, ...] = ()
    # 출연 표출 게이트 관측 — 떨어뜨린 엔티티(조용한 드롭 금지)와 발동 상태·대조율. 비활성 사유는
    # 둘(목록 부재·대조율 임계 미만)인데 그 구분은 대조율 값이 답한다(목록 부재 = 대조율 무의미).
    cast_gate_drops: tuple[str, ...] = ()
    cast_gate_active: bool = False
    cast_match_ratio: float = 1.0


def assemble_view(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    localizer: Localizer,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
    judge: ViewJudge | None = None,
    repair_binder: ViewRepairBinder | None = None,
    quality_sink: QualityReviewSink | None = None,
    translation_cache: TranslationCache | None = None,
    reason_sink: ViewReviewReasonSink | None = None,
    bleed_reader: BleedEvidenceReader | None = None,
    summary_llm=None,
    ability_compressor=None,
) -> AssembleOutcome:
    """단일 (작품×N×언어×블록) 물질화 — 전 파이프라인 조립 → draft 뷰 레코드 산출(멱등 입력 해시).

    EN-first: 이 함수는 **원어 뷰**의 조립이다(내용 확정 — fold·선별·압축·수리 판단 전부).
    번역 뷰는 이 함수가 아니라 `assemble_translated_view`가 원어 판의 원천 스냅샷에서 만든다.
    `summary_llm` = 압축 카드 생산 경계(원어 조립의 조건부 단계) — 미주입이면 카드를 만들지
    않고 원문 폴백으로 게시된다.
    """
    anime_id, boundary_n, lang, block = key.anime_id, key.boundary_n, key.lang, key.block_type
    policy = BLOCK_POLICIES[block]
    limits = ViewLimits.from_config(config)

    # 1. fold 2레인 — 캐논 베이스(≤N·미격리) + 필러 오버레이(N∈구간).
    deltas = repo.active_deltas(anime_id, block)
    arcs = repo.filler_arcs(anime_id)
    folded = fold(
        deltas,
        boundary_n=boundary_n,
        block=block,
        strengthen_cap=config.strengthen_merge_cap,
        battle_open_window=config.battle_open_window_episodes,
        filler_arcs=arcs,
    )

    # 2. 관련도 — 프로즈 블록은 **항목 예산** 선택, 02·10은 delta 상한 k(키 fold 블록은 캐논 전량)
    #    → 회차 오름차순 재정렬.
    selection = _select_ordered(
        folded,
        policy=policy,
        block=block,
        boundary_n=boundary_n,
        config=config,
        usage=_usage_marks(repo, anime_id, block),
        presence=_ability_presence(repo, anime_id, block, config),
        known=_ability_known_users(repo, anime_id, block, config),
    )

    # 3. resolve — 언어별 reveal ≤ N 표시명·이미지 + 출연 표출 게이트(언어 무관 축).
    names = repo.entity_names(anime_id, lang)
    assets = repo.assets(anime_id)
    resolver = Resolver(
        boundary_n=boundary_n,
        lang=lang,
        names=names,
        assets=assets,
        cast_gate=cast_gate_for(repo, anime_id, config),
        # 능력표 사용자 게이트가 떨어뜨린 사용자 — 관계도 드롭과 같은 관측 채널(조용한 드롭 금지).
        cast_drops=gated_users(
            folded.canon,
            boundary_n=boundary_n,
            known=_ability_known_users(repo, anime_id, block, config),
        ),
    )

    policy_rows = repo.name_policy(anime_id)
    glossary = view_glossary(repo, config, anime_id, lang, policy_rows=policy_rows)
    ctx = repo.projection_context(key)
    song_rows = repo.song_links(anime_id)
    song_links = SongLinkIndex.build(song_rows) if block == BLOCK_MUSIC_RELEASES else None
    summaries = repo.summaries(anime_id)
    # 시작 회차는 **접히기 전 delta 이력**에서 낸다(키별 최신만 접히므로 뷰 delta에는 없다).

    # 마스킹 표면 = 정책 다표면 + union 과차단 엔티티의 resolve 표시명·글로서리 KO(게이팅 회귀 금지 백스톱).
    masked = view_masked_surfaces(
        repo, config, anime_id, boundary_n, policy_rows=policy_rows, names=names, glossary=glossary
    )

    # 3b. 무LLM 프리픽스 — 2레인 core·resolve·gate①. **판별(`prefix_input_hash`)이 부르는 것과 같은
    #     함수**라 두 자리의 산출이 갈릴 수 없다. 압축 카드 id도 여기서 생산 없이 계산된다.
    prefix = build_prefix(
        key,
        repo=repo,
        config=config,
        model_identity=model_identity,
        render_prompts=render_prompts,
        folded=folded,
        selection=selection,
        resolver=resolver,
        masked_surfaces=masked,
        ctx=ctx,
        summaries=summaries,
    )
    # 신호·검역·해시 성분의 모수 = 게시본에 실리는 delta(선별·게이트 통과분). 판별(`prefix_components`)과
    # 같은 함수로 낸다.
    rendered = rendered_deltas(prefix, block=block, cast_gate=cast_gate_for(repo, anime_id, config))
    # 3b′. 압축 카드 생산(원어 조립의 조건부 단계 — EN-first). 해시(3c)보다 앞이라 성분의 카드
    #      실재가 항상 이 조립의 산출과 정합한다(생산 후 지문이 프리픽스에 반영된다).
    ref_before = prefix.compaction_ref
    prefix, summaries, compaction_discard_reason, compaction_leaks = _produce_conditional_prose(
        key,
        prefix,
        summaries=summaries,
        repo=repo,
        config=config,
        policy_rows=policy_rows,
        summary_llm=summary_llm,
        ability_compressor=ability_compressor,
    )
    summary_ref = prefix.compaction_ref
    # 이번 조립이 카드를 새로 만들었는가 — 실린 카드의 출처(제조 기록)가 지금 제조법인지 직전 판의 것인지.
    card_made_now = summary_ref != ref_before and card_present(summary_ref)

    # 직전 게시본은 성분 구성보다 **앞에서** 읽는다. 표기 치환 좁히기의 근거가 그 본문과 그 행에
    # 누적된 엔티티 집합이고(하네스도 같은 행을 재채점 승계 판정에 쓴다), 이번 라운드에서 새로
    # 관측된 엔티티를 얹은 값이 다시 이 뷰의 행으로 나간다.
    previous = repo.get_view(key)
    grounded_entities, term_surfaces = _grown_grounding(prefix, glossary=glossary, previous=previous)

    # 3c. 입력 해시 2층 — **조립 전에** 낸다(프로즈 영향 해시가 하네스 재채점 여부를 가르므로).
    components = _build_components(
        folded_deltas=rendered,
        glossary=glossary,
        ctx=ctx,
        policy_rows=policy_rows,
        song_rows=song_rows,
        key=key,
        model_identity=model_identity,
        render_prompts=render_prompts,
        config=config,
        prefix=prefix,
        grounded_entities=grounded_entities,
        term_surfaces=term_surfaces,
    )
    view_input_hash = compute_input_hash(components)
    prose_hash = compute_prose_hash(components)
    # 판별 ②의 1패스 비교 기준 — 조립과 판별이 **같은 함수**로 낸다(정의가 갈리면 매 후보가 패스1
    # 불일치로 떨어져 분할이 비용만 남기고, 산출은 여전히 맞아서 그 사실이 안 보인다).
    view_pass1 = pass1_digest(
        key,
        selection=prefix.selection,
        compaction_ref=_pass1_compaction_marker(
            key, prefix.selection, limits=ViewLimits.from_config(config), summaries=summaries
        ),
        render_prompts=render_prompts,
        model_identity=model_identity,
    )

    lane_pipeline = LanePipeline(
        block=block,
        boundary_n=boundary_n,
        lang=lang,
        resolver=resolver,
        ctx=ctx,
        glossary=glossary,
        withdrawn_notations=repo.withdrawn_notations(key.anime_id),
        retired_notations=_retired_notations(repo, key.anime_id),
        masked_surfaces=masked,
        localizer=localizer,
        cache=translation_cache,
        song_links=song_links,
        name_source=name_source_for(repo, key.anime_id, boundary_n),
    )

    # 3d. 메인 레인 core는 프리픽스가 이미 만들었다(항목 축 스탬프 + 항목 단위 선택분 + 구조화 상한).
    #     아래 압축이 이 dict를 제자리에서 갈아끼우는데, 해시가 본 값은 프리픽스가 뜬 사본이라
    #     영향받지 않는다(`gate_prefix`가 deepcopy로 받는다).
    main_core, main_targets = prefix.main_core, prefix.main_targets

    # 3e. 압축 카드 대체 — 앞선 압축 단계가 만들어 둔 카드를 싣는다(여기서 생산하지 않는다).
    #     카드는 core에 실려 gate①·localize·gate②를 **문자열 리프 전수 경로로** 원문과 똑같이
    #     탄다(압축 전용 우회로 금지).
    compaction = _compact_view_items(
        key,
        main_core,
        ref=summary_ref,
        summaries=summaries,
        limits=limits,
        selection=prefix.selection,
    )

    # 4~8. 메인 뷰 조립(resolve→gate①→localize→gate②→project).
    main = run_lane(main_core, lane_pipeline)


    # 오버레이 레인(필러 배지) — 같은 블록 스키마 재사용. 실패 시 조용히 드롭 금지(배지 누락 관측).
    # **하네스보다 앞**에 조립한다: 400KB는 게시본 아이템(두 레인 합산)으로 판정되므로, 수리 반려
    # 판정도 같은 축을 봐야 한다(메인 단독으로만 재면 수리가 합산 상한을 넘겨 격리시킬 수 있다).
    # 오버레이는 압축 대상이 아니라 프리픽스 산출을 그대로 태운다(gate① 재실행 없이 승계).
    overlay: _LaneResult | None = None
    overlay_targets: tuple[CardTarget, ...] = prefix.overlay_targets
    if prefix.overlay_core is not None:
        overlay = run_lane(prefix.overlay_core, lane_pipeline, gated=prefix.overlay)
        # overlay.ok False → 오버레이 드롭 + 격리 산정 반영(F — 배지 누락이 조용히 새지 않게).
    companion: dict[str, Any] = (
        {"filler_overlay": {"view": overlay.view}} if overlay is not None and overlay.ok else {}
    )

    # 8c. 채택된 수리 되살리기 + 뷰층 하네스 — 심판↔자기 도구 교대(needs-human = signal_harness 성분).
    #     **payload 조립 앞**에 둔다: 재수리가 게시본을 실제로 고치려면 수리본이 payload·격리 판정·마스킹
    #     스탬프에 실려야 한다(수리해 놓고 원본을 게시하면 판정 pass와 게시본이 갈린다).
    main, harness_run, build_recipe, repair_memo = _judge_source_lane(
        key,
        main,
        lane_pipeline,
        previous=previous,
        judge=judge,
        repair_binder=repair_binder,
        config=config,
        quality_sink=quality_sink,
        prose_hash=prose_hash,
        companion=companion,
        compaction=compaction,
        # 검수자 수리 지침(블록 재생성 명령의 예약에 실린 값) — 절 재작성기가 사람 지적 포맷으로 받는다.
        instruction=(repo.regen_instruction(key) or "").strip(),
        reserved=_regen_reserved(repo, key, previous),
        recipe=current_recipe(
            render_prompts=render_prompts,
            model_identity=model_identity,
            localizer=localizer,
            config=config,
        ),
        render_prompts=render_prompts,
        model_identity=model_identity,
        card_made_now=card_made_now,
        card_from_v120=prefix.compaction_card_v120,
        compacts=summary_ref is not None,
    )
    localize_ok = main.ok
    # 번역 실패 사유(`main.failure_reasons`)는 기록 호출이 그대로 나른다 — 사유가 없으면 격리 행이
    # 「번역 실패」 한 마디로만 남아 한도 초과·스키마 거부·파싱 실패가 갈리지 않는다(실측 168건).
    payload: dict[str, Any] = {"view": main.view, **companion}

    # 지목 좌표는 resolve 앞 core 기준이다 — 원천 스냅샷은 이 좌표 그대로 싣고(번역 판이 자기 언어의
    # resolve 대응으로 다시 옮긴다), 이 판의 행·곁표는 게시본 좌표로 옮겨 싣는다.
    card_targets = _published_card_targets(
        main_targets, overlay_targets, compaction=compaction, harness_run=harness_run, overlay=overlay
    )

    # 격리 산정 = 메인 ∪ 오버레이 ∪ 조립(F — 오버레이 실패도 마커·신호에 포함). 조립 축은 게시본
    # 아이템(view + filler_overlay 합산) 400KB다 — 두 레인이 각각 통과해도 합이 초과하면
    # DynamoDB 아이템 상한 위반이다(리뷰 confirmed).
    any_oversize = (
        main.oversize
        or (overlay is not None and overlay.oversize)
        or payload_bytes(payload) > MAX_PAYLOAD_BYTES
    )
    any_errors = tuple(main.errors) + (tuple(overlay.errors) if overlay is not None else ())

    # 10. 위험 신호 6종 집계(fold 시점 delta 집합 + gate②·격리·하네스).
    #     회차 요약 조각 수가 권고 밖이면 같은 사람-검수 채널로 올린다(계약·어휘 불변): 조각 1개·0개는
    #     지금 어느 층도 막지 않아 무증상 통과하는데, 개수를 코드가 강제하면 없는 조각을 지어내거나
    #     실재하는 사실을 버려야 한다 — 판정이 아니라 검수 대상으로 넘기는 것이 맞는 자리다.
    fragment_advisory = summary_fragment_advisory(block, main.view)
    isolation = bool(any_errors) or any_oversize
    signals = aggregate_signals(
        rendered,
        policy_rows=policy_rows,
        glossary_rows=glossary,
        # 오버레이 신호는 게시되는 오버레이에서만 — 드롭된 레인(`ok` 거짓)의 가림은 게시본에 없다.
        masking_fallback=main.masking_fallback
        or (overlay is not None and overlay.ok and overlay.masking_fallback),
        isolation=isolation,
        harness_needs_human=harness_run.needs_human or fragment_advisory,
    )
    # 10b. 검역 인용·환각 자문 + 원천 스냅샷 — 한 번 계산해 검수 사유(행)와 스냅샷이 같은 값을 본다.
    #      스냅샷은 원어 판 전용이다: 수리 반영분(`main`은 채택 수리본으로 갈아 끼워진 뒤다)의
    #      resolve 이전 core + 델타 유래 신호·검역 인용·카드 지목·엔티티 집합·환각 자문·관계 색.
    bleeding, hallucinated, snapshot = _quarantine_and_snapshot(
        key,
        signals=signals,
        deltas=rendered,
        bleed_reader=bleed_reader,
        main=main,
        overlay=overlay,
        card_targets=card_targets,
    )

    # 11~12. 기록 — 마커·게이트·마스킹 스탬프 산정 → 뷰 행 쓰기 → 검수 사유 적재.
    record, reasons, contract_errors = _record_view(
        key,
        payload=payload,
        card_targets=_lane_shown_targets(card_targets, main, overlay),
        signals=signals,
        main=main,
        overlay=overlay,
        harness_run=harness_run,
        # 신호와 사유가 **같은 산식·같은 모수**를 본다(실린 delta의 표식).
        delta_marker=delta_harness_marker(rendered),
        fragment_advisory=fragment_advisory,
        bleeding=bleeding,
        bleeding_reader_wired=bleed_reader is not None,
        hallucinated=hallucinated,
        source_snapshot=snapshot,
        any_oversize=any_oversize,
        any_errors=any_errors,
        localize_ok=localize_ok,
        localize_failures=main.failure_reasons,
        view_input_hash=view_input_hash,
        prose_hash=prose_hash,
        grounded_entities=grounded_entities,
        # 행에 적는 값은 **해시에 쓴 값 그대로**다. 여기서 이번 판 본문까지 관측해 더 넣으면 다음
        # 판별이 조립보다 큰 집합으로 해시를 내 안 변한 뷰가 곧장 스테일이 된다(실측으로 잡힌 회귀).
        # 대가는 「이번 판에 잔재가 생겨도 그것만으로 재물질화가 나지는 않는다」이고, 그 잔재는 이
        # 뷰가 다음에 조립될 때 관측돼 그때부터 해시에 실린다 — gate②의 교체 자체는 조립이 규칙
        # 전량을 적용하므로 그 라운드에 이미 일어난다.
        term_surfaces=term_surfaces,
        # 게시본에 카드가 실제로 남았을 때만 지문을 남긴다 — 재수리가 원문으로 되돌렸으면 이 판은
        # 카드를 싣지 않으므로 카드 행의 변화가 이 판을 낡게 만들지 않는다(관측 3종과 같은 규율).
        compaction_body_digest=(
            compaction.body_digest if compaction.applied and not harness_run.raw_restored else ""
        ),
        prefix_pass1_digest=view_pass1,
        repo=repo,
        reason_sink=reason_sink,
        build_recipe=build_recipe,
        repair_memo=repair_memo,
        card_source_rows=sources_rows(
            _lane_shown_targets((*prefix.main_targets, *prefix.overlay_targets), main, overlay)
        ),
    )
    return AssembleOutcome(
        record=record,
        localize_ok=localize_ok,
        harness=harness_run.result,
        projection_errors=any_errors,
        contract_errors=contract_errors,
        review_reasons=reasons,
        harness_skipped=harness_run.skipped,
        # 수리가 카드를 되돌렸으면 게시본엔 압축이 없다 — 관측이 게시본을 따라간다(조용한 성공 금지).
        summary_discarded=harness_run.raw_restored,
        summary_missing=compaction.missing,
        compaction_applied=compaction.applied and not harness_run.raw_restored,
        compaction_discard_reason=compaction_discard_reason,
        compaction_leaks=compaction_leaks,
        image_reveal_gaps=resolver.reveal_gaps,
        cast_gate_drops=resolver.cast_drops,
        cast_gate_active=bool(resolver.cast_gate and resolver.cast_gate.active),
        cast_match_ratio=resolver.cast_gate.match_ratio if resolver.cast_gate else 1.0,
    )


def _quarantine_and_snapshot(
    key: ViewKey,
    *,
    signals: RiskSignals,
    deltas: Sequence[DeltaRecord],
    bleed_reader: BleedEvidenceReader | None,
    main: _LaneResult,
    overlay: _LaneResult | None,
    card_targets: Sequence[CardTarget],
) -> tuple[list[BleedingDelta], tuple[dict[str, Any], ...], dict[str, Any]]:
    """검역 인용·환각 자문 1회 계산 + (원어 판이면) 원천 스냅샷 조립 — 사유·스냅샷이 같은 값을 본다.

    환각 자문분은 fold 시점에만 delta↔뷰 대응을 알 수 있어 여기서 한 번 접는다 — 번역 판은
    델타 접촉 0이라 스냅샷 상속만이 이 값의 통로다.
    """
    bleeding = (
        _bleeding_deltas(key.anime_id, deltas, reader=bleed_reader)
        if signals.signal_forward_bleed
        else []
    )
    hallucinated = tuple(
        {"delta_id": d.delta_id, "claims": [str(c) for c in d.hallucination_claims]}
        for d in deltas
        if d.hallucination
    )
    if key.lang != SOURCE_LANG:
        return bleeding, hallucinated, {}
    return bleeding, hallucinated, _source_snapshot(
        main_source=main.source,
        overlay_source=(overlay.source if overlay is not None and overlay.ok else None),
        signals=signals,
        entity_ids=sorted({eid for d in deltas for eid in d.entity_ids}),
        bleeding=bleeding,
        bleeding_reader_wired=bleed_reader is not None,
        card_targets=card_targets,
        hallucinated=hallucinated,
        # 관계 색은 **게시본(projected) 뷰**의 범례에서 뽑는다 — 색 배정이 프로젝션 소유라
        # source core에는 없다. 번역 판이 이 대응을 상속해 언어 간 같은 관계가 같은 색이 된다.
        # 오버레이 레인의 범례도 합친다 — 빼면 같은 payload 안에서 본 레인은 원어 색·오버레이는
        # 자기 해시 색으로 갈린다(같은 태그 두 색). 같은 태그는 같은 해시 색이라 병합이 무충돌이다.
        relation_colors={
            **_relation_colors_of(main.view),
            **(_relation_colors_of(overlay.view) if overlay is not None and overlay.ok else {}),
        },
    )


def _source_snapshot(
    *,
    main_source: Mapping[str, Any],
    overlay_source: Mapping[str, Any] | None,
    signals: RiskSignals,
    entity_ids: Sequence[str],
    bleeding: Sequence[BleedingDelta],
    bleeding_reader_wired: bool,
    card_targets: Sequence[CardTarget],
    hallucinated: Sequence[Mapping[str, Any]],
    relation_colors: Mapping[str, str],
) -> dict[str, Any]:
    """원어 판이 영속하는 번역 원천 — 번역 조립이 델타·fold·선별·압축을 0회 접촉하게 하는 값 전부.

    core만으로 부족한 이유: 델타 유래 신호 4종·검역 인용 앵커·카드 지목 좌표·엔티티 집합·환각
    자문분은 델타를 접어야 나오는 값인데, 번역 조립이 델타를 다시 접으면 그 사이 델타가 바뀐 경우
    원천 core와 다른 시점의 값이 섞인다(언어 간 괴리의 재발 경로). 전부 스냅샷에 실어 한 시점으로
    못 박는다. 관계 색 대응은 델타 유래가 아니라 원어 게시본 유래다 — 색 배정이 태그 문자열
    해시라 언어마다 갈리는 것을, 원어 배정을 정본으로 상속시켜 언어 간 동색을 만든다.
    """
    snapshot: dict[str, Any] = {
        "view": copy.deepcopy(dict(main_source)),
        "delta_signals": {
            "forward_bleed": signals.signal_forward_bleed,
            "enriched_auto": signals.signal_enriched_auto,
            "name_auto": signals.signal_name_auto,
            "harness": signals.signal_harness,
        },
        "entity_ids": list(entity_ids),
        "bleeding": [d.as_dict() for d in bleeding],
        "bleeding_reader_wired": bleeding_reader_wired,
        "card_targets": targets_payload(card_targets),
        "hallucinated": list(hallucinated),
        "relation_colors": dict(relation_colors),
    }
    if overlay_source is not None:
        snapshot["overlay"] = copy.deepcopy(dict(overlay_source))
    return snapshot


def _relation_colors_of(view: Mapping[str, Any]) -> dict[str, str]:
    """게시본 뷰의 관계 종류 범례 → {태그: 색} — 관계도 외 블록은 범례가 없어 빈 대응이 된다."""
    entries = view.get("relationType")
    out: dict[str, str] = {}
    for item in entries if isinstance(entries, list) else ():
        if not isinstance(item, dict):
            continue
        name, color = item.get("name"), item.get("color")
        if isinstance(name, str) and isinstance(color, str):
            out[name] = color
    return out


# ── 번역 뷰 조립(EN-first — 원천 스냅샷 소비) ─────────────────────────────
def _instruction_lane_fields(
    repo: MaterializeRepository, key: ViewKey, translation_cache: TranslationCache | None
) -> dict[str, Any]:
    """번역 레인의 검수자 수리 지침 + 그에 따른 캐시 선택 — (지침, 캐시) 두 필드.

    지침(재생성형 명령의 예약에 실린 값)이 있으면 **공유 캐시를 쓰지 않는다**: 캐시 적중이면 지침이
    닿지 않고, 지침이 밴 번역을 공유 캐시에 쓰면 같은 원문을 쓰는 다른 뷰가 어드민이 지목하지 않은
    지시를 물려받는다. 이 뷰의 조립 한 번에만 사는 빈 캐시로 대신한다(수리 라운드는 그 캐시를 이어
    쓴다). 지침이 없으면 종전 그대로 공유 캐시다.
    """
    instruction = (repo.regen_instruction(key) or "").strip()
    return {
        "instruction": instruction,
        "cache": TranslationCache() if instruction else translation_cache,
    }


def source_key_of(key: ViewKey) -> ViewKey:
    """번역 뷰 좌표 → 같은 (작품×N×블록)의 원어 뷰 좌표."""
    return ViewKey(
        anime_id=key.anime_id,
        boundary_n=key.boundary_n,
        lang=SOURCE_LANG,
        block_type=key.block_type,
    )


def assemble_translated_view(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    localizer: Localizer,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
    judge: ViewJudge | None = None,
    repair_binder: ViewRepairBinder | None = None,
    quality_sink: QualityReviewSink | None = None,
    translation_cache: TranslationCache | None = None,
    reason_sink: ViewReviewReasonSink | None = None,
) -> AssembleOutcome:
    """번역 뷰 물질화 — 원어 판의 원천 스냅샷을 번역 + 언어별 데이터 부착으로만 소비한다.

    델타·fold·선별·압축을 **0회 접촉**한다(내용 판단은 원어 조립이 확정했다). 남는 것은 기존 레인
    꼬리 그대로다: resolve(이 언어 표시명)→gate①(이 언어 마스킹 표면)→localize→gate②→project(이
    언어 컨텍스트), 그리고 번역 품질 하네스(수리는 재번역만 — core 편집 권한 없음). 원천이 없거나
    격리면 이 뷰도 격리로 남는다 — 독립 조립으로 새어 나가는 탈출로를 두지 않는다.
    """
    anime_id, boundary_n, lang, block = key.anime_id, key.boundary_n, key.lang, key.block_type
    source_row = repo.get_view(source_key_of(key))
    snapshot = dict(source_row.source_snapshot) if source_row is not None else {}
    previous = repo.get_view(key)
    if not snapshot:
        return _record_source_unavailable(key, repo=repo, reason_sink=reason_sink)
    snapshot_digest = input_hash(snapshot)

    # 언어별 상류 — 표시명·글로서리·컨텍스트·마스킹 표면은 이 언어의 값이다(부착 데이터).
    names = repo.entity_names(anime_id, lang)
    policy_rows = repo.name_policy(anime_id)
    glossary = view_glossary(repo, config, anime_id, lang, policy_rows=policy_rows)
    ctx = repo.projection_context(key)
    song_rows = repo.song_links(anime_id)
    song_links = SongLinkIndex.build(song_rows) if block == BLOCK_MUSIC_RELEASES else None
    resolver = Resolver(
        boundary_n=boundary_n,
        lang=lang,
        names=names,
        assets=repo.assets(anime_id),
        cast_gate=cast_gate_for(repo, anime_id, config),
    )
    masked = view_masked_surfaces(
        repo, config, anime_id, boundary_n, policy_rows=policy_rows, names=names, glossary=glossary
    )

    main_core = copy.deepcopy(dict(snapshot["view"]))
    gated_main = gate_prefix(main_core, block=block, resolver=resolver, masked_surfaces=masked)
    overlay_core = copy.deepcopy(dict(snapshot["overlay"])) if "overlay" in snapshot else None
    gated_overlay = (
        gate_prefix(overlay_core, block=block, resolver=resolver, masked_surfaces=masked)
        if overlay_core is not None
        else None
    )
    shim = _translated_shim(
        main_core=main_core,
        gated_main=gated_main,
        overlay_core=overlay_core,
        gated_overlay=gated_overlay,
        masked_surfaces=masked,
    )

    grounded_entities, term_surfaces = _grown_grounding(shim, glossary=glossary, previous=previous)
    components = _translated_components(
        key,
        snapshot=snapshot,
        snapshot_digest=snapshot_digest,
        shim=shim,
        glossary=glossary,
        ctx=ctx,
        song_rows=song_rows,
        model_identity=model_identity,
        render_prompts=render_prompts,
        config=config,
        grounded_entities=grounded_entities,
        term_surfaces=term_surfaces,
        retired=_retired_notations(repo, key.anime_id),
    )
    view_input_hash = compute_input_hash(components)
    prose_hash = compute_prose_hash(components)
    view_pass1 = translated_pass1_digest(
        snapshot_digest, key=key, render_prompts=render_prompts, model_identity=model_identity
    )

    base_lane = LanePipeline(
        block=block,
        boundary_n=boundary_n,
        lang=lang,
        resolver=resolver,
        ctx=ctx,
        glossary=glossary,
        withdrawn_notations=repo.withdrawn_notations(key.anime_id),
        retired_notations=_retired_notations(repo, key.anime_id),
        masked_surfaces=masked,
        localizer=localizer,
        song_links=song_links,
        **_instruction_lane_fields(repo, key, translation_cache),
        name_source=name_source_for(repo, key.anime_id, boundary_n),
    )
    # 채택된 수리 번역 되살리기 — 직전 판이 남긴 보존분을 공유 캐시 앞에 얹는다(LLM 0).
    lane_pipeline, preserved, main = _translated_main_lane(
        main_core,
        base_lane,
        gated=gated_main,
        previous=previous,
        fresh=bool(base_lane.instruction) or _regen_reserved(repo, key, previous),
    )
    overlay: _LaneResult | None = (
        run_lane(overlay_core, lane_pipeline, gated=gated_overlay)
        if overlay_core is not None
        else None
    )
    # 관계 색 상속을 심판 **앞에서** 건다. 직전 판정 승계는 이번 조립본을 게시본과 바이트로 맞대는데
    # 게시본에는 원어 배정 색이 실려 있다 — 여기서 덮지 않으면 관계 종류가 있는 관계도 뷰는 내용이
    # 같아도 늘 다른 판으로 보여 재채점된다.
    _inherit_lane_colors(main, overlay, snapshot.get("relation_colors"))
    companion: dict[str, Any] = (
        {"filler_overlay": {"view": overlay.view}} if overlay is not None and overlay.ok else {}
    )

    # 번역 레인은 카드 생산·복원 권한이 없다 — 원천이 이미 카드 대체를 확정한 core라, 빈 압축
    # 상태를 넘겨 복원 도구가 구조적으로 미장착이 된다(`_repair_fallback`이 None을 낸다).
    harness_run = _run_view_layer_harness(
        key,
        main,
        judge=judge,
        repair_binder=repair_binder,
        config=config,
        quality_sink=quality_sink,
        prose_hash=prose_hash,
        previous=previous,
        lane=lane_pipeline,
        companion=companion,
        compaction=_Compaction(),
        rubric=render_prompts.judge,
        judge_model=_model_of(model_identity, "scoring"),
        # 지침이 실린 재번역은 직전 판정을 승계하지 않는다 — 번역이 바뀌었으니 심판이 다시 본다.
        instruction=lane_pipeline.instruction,
        # 지문 없는 옛 판은 원문(원어 판 스냅샷)을 포함한 프로즈 입력이 그 판 이후 그대로일 때만 게시본
        # 대조로 승계한다 — 옛 판에 적힌 프로즈 해시를 옛 산식으로 다시 내어 맞댄다(옛 코드의 승계 조건).
        legacy_fallback=_legacy_prose_unchanged(
            previous, components, key=key, render_prompts=render_prompts, model_identity=model_identity
        ),
        # 수리 채택분에도 원어 색을 먼저 입힌다 — 지문은 게시될 값으로 낸다.
        recolor=lambda lane: _inherit_lane_colors(lane, overlay, snapshot.get("relation_colors")),
    )
    # 수리본이 채택됐으면 그것이 게시될 판이다. 다시 옮기고도 남은 외국 문자 섞임은 뷰를 막지 않고 검수
    # 지적으로 올린다(사람이 값을 고친다).
    main, harness_run = _published_lane(harness_run, lane_pipeline, main, overlay)
    build_recipe, repair_memo = _translated_view_record(
        key,
        lane_pipeline,
        (main, overlay),
        preserved=preserved,
        harness_run=harness_run,
        source_row=source_row,
        recipe=current_recipe(
            render_prompts=render_prompts,
            model_identity=model_identity,
            localizer=localizer,
            config=config,
        ),
        render_prompts=render_prompts,
        model_identity=model_identity,
    )
    localize_ok = main.ok
    localize_failures = main.failure_reasons
    # 관계 색 상속 — 이 언어의 범례 색(태그 해시 배정)을 원어 배정으로 덮는다. 심판 앞에서 한 번
    # 덮었지만 수리 채택분은 레인 재실행 산출이라 해시 배정으로 돌아와 있다 — 채택 뒤·payload 조립
    # 전에 다시 덮어야 게시본과 사유가 같은 값을 본다(같은 대응이라 두 번 덮어도 값이 같다).
    _inherit_lane_colors(main, overlay, snapshot.get("relation_colors"))
    payload: dict[str, Any] = {"view": main.view, **companion}
    # 스냅샷 좌표는 resolve 앞 core 기준이다 — 이 언어의 resolve가 뺀 노드·행만큼 옮겨 싣는다(언어마다
    # 미공개 이름이 달라 빠지는 항목도 다르다).
    card_targets = _lane_shown_targets(targets_of(snapshot.get("card_targets")), main, overlay)
    assembled_oversize = payload_bytes(payload) > MAX_PAYLOAD_BYTES
    any_oversize = main.oversize or (overlay is not None and overlay.oversize) or assembled_oversize
    any_errors = tuple(main.errors) + (tuple(overlay.errors) if overlay is not None else ())
    fragment_advisory = summary_fragment_advisory(block, main.view)
    isolation = bool(any_errors) or any_oversize

    env_sig = snapshot.get("delta_signals") or {}
    entity_ids = frozenset(str(e) for e in snapshot.get("entity_ids", ()))
    source_harness = bool(env_sig.get("harness"))
    signals = RiskSignals(
        # 델타 유래 신호는 원어 확정분을 상속한다(번역이 내용을 바꾸지 않는다). 원어 미검수
        # (`harness`)도 함께 온다 — 원본이 검수를 못 받았으면 그 번역도 검수 대상이다.
        signal_forward_bleed=bool(env_sig.get("forward_bleed")),
        signal_harness=source_harness or harness_run.needs_human or fragment_advisory,
        signal_enriched_auto=bool(env_sig.get("enriched_auto")),
        signal_name_auto=bool(env_sig.get("name_auto"))
        or _translated_name_auto(glossary, entity_ids),
        # 게이트·격리·번역 실패는 이 언어 레인의 자기 값이다(상속 금지 — 번역 실패 뷰가 원어 값으로
        # 승인 대기에 오르면 빈 뷰가 게시된다).
        signal_masking_fallback=main.masking_fallback
        or (overlay is not None and overlay.ok and overlay.masking_fallback),
        signal_isolation=isolation,
    )
    bleeding = _bleeding_from_snapshot(snapshot)
    record, reasons, contract_errors = _record_view(
        key,
        payload=payload,
        card_targets=card_targets,
        signals=signals,
        main=main,
        overlay=overlay,
        harness_run=harness_run,
        # 원어 유래 하네스 신호의 사유 코드 축 — 뷰층 판정이 없을 때 「원천에서 왔다」로 갈린다.
        delta_marker=source_harness,
        fragment_advisory=fragment_advisory,
        bleeding=bleeding,
        bleeding_reader_wired=bool(snapshot.get("bleeding_reader_wired")),
        # 환각 자문은 원어 확정분을 스냅샷으로 상속한다 — 번역 조립은 델타 접촉 0이라 이 통로뿐이다.
        hallucinated=_hallucinated_from_snapshot(snapshot),
        source_snapshot={},
        any_oversize=any_oversize,
        any_errors=any_errors,
        localize_ok=localize_ok,
        localize_failures=localize_failures,
        view_input_hash=view_input_hash,
        prose_hash=prose_hash,
        grounded_entities=grounded_entities,
        term_surfaces=term_surfaces,
        compaction_body_digest="",
        prefix_pass1_digest=view_pass1,
        repo=repo,
        reason_sink=reason_sink,
        build_recipe=build_recipe,
        repair_memo=repair_memo,
    )
    return AssembleOutcome(
        record=record,
        localize_ok=localize_ok,
        harness=harness_run.result,
        projection_errors=any_errors,
        contract_errors=contract_errors,
        review_reasons=reasons,
        harness_skipped=harness_run.skipped,
        image_reveal_gaps=resolver.reveal_gaps,
        cast_gate_drops=resolver.cast_drops,
        cast_gate_active=bool(resolver.cast_gate and resolver.cast_gate.active),
        cast_match_ratio=resolver.cast_gate.match_ratio if resolver.cast_gate else 1.0,
    )


def _record_source_unavailable(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    reason_sink: ViewReviewReasonSink | None,
) -> AssembleOutcome:
    """원천(원어 확정본 스냅샷)이 없거나 격리라 번역할 수 없는 좌표 — 격리 행으로 남긴다.

    독립 조립으로 새어 나가면 「원어는 격리인데 번역은 정상 게시」가 된다 — 이번 재설계가 없애려는
    언어 간 괴리의 대칭형이다. 해시는 좌표 기반 표식이라 원천이 서면 재계산 해시와 반드시 어긋나
    재실행된다(격리 판은 exists에서도 산출물이 아니다).
    """
    record = MaterializedView(
        key=key,
        status=ViewStatus.DRAFT.value,
        input_hash=input_hash({"translated": "source-unavailable", **key.as_dict()}),
        prose_input_hash=input_hash({"translated-prose": "source-unavailable", **key.as_dict()}),
        payload={},
        signal_isolation=True,
        gate1_passed=False,
        gate2_passed=False,
        isolation_marker=IsolationMarker.SOURCE_UNAVAILABLE.value,
        prose_hash_epoch=prose_hash_epoch(key.lang),
    )
    stacked = repo.write_view(record) is STACKED
    row = isolation_reason(key, marker=IsolationMarker.SOURCE_UNAVAILABLE.value)
    reasons = [row] if row is not None else []
    if reason_sink is not None and not stacked:
        reason_sink.record_reasons(key, reasons)
    return AssembleOutcome(
        record=record,
        localize_ok=False,
        review_reasons=tuple(reasons),
        contract_errors=(),
    )


def _translated_shim(
    *,
    main_core: dict[str, Any],
    gated_main: GatedCore,
    overlay_core: dict[str, Any] | None,
    gated_overlay: GatedCore | None,
    masked_surfaces: Any,
) -> ViewPrefix:
    """번역 뷰의 성분 계산이 재사용하는 프리픽스 껍데기 — fold·선별 산출이 없는 좌표의 값.

    성분 헬퍼들(`_prefix_payload_component`·`_prefix_masking_component`·`_projection_inputs_component`·
    `_unresolved_surfaces`·`_grown_grounding`)이 전부 `ViewPrefix`를 받으므로 같은 모양으로 싸서
    넘긴다 — 헬퍼를 두 벌로 가르면 원어와 번역의 산식이 조용히 갈린다.
    """
    return ViewPrefix(
        folded=None,
        selection=whole_selection([]),
        main_core=main_core,
        main_targets=(),
        main=gated_main,
        overlay_core=overlay_core,
        overlay_targets=(),
        overlay=gated_overlay,
        masked_surfaces=masked_surfaces,
        compaction_ref=None,
    )


def _translated_name_auto(glossary, entity_ids: frozenset[str]) -> bool:
    """번역 뷰 고유 name_auto 성분 — LLM 생성 KO 표기(원어 뷰에는 표기가 비어 구조적으로 꺼진다).

    `signals._name_auto`의 글로서리 절반과 같은 술어다 — 델타 절반(자동 활성 이름)은 원어 확정분이
    스냅샷으로 상속되고, 표기 절반만 이 언어의 글로서리에서 다시 판정한다.
    """
    return any(
        bool(row.display_ko)
        and row.provenance == GLOSSARY_LLM_GENERATED
        and row.entity_id in entity_ids
        for row in glossary
    )


def _inherit_lane_colors(
    main: _LaneResult, overlay: _LaneResult | None, source_colors: Mapping[str, Any] | None
) -> None:
    """본 레인과 오버레이 레인에 같은 원어 색 대응을 건다.

    오버레이까지 덮는 이유: 본 레인만 덮으면 같은 payload 안에서 같은 태그가 두 색이 된다
    (companion이 든 view dict를 제자리 수정하므로 게시본에 그대로 반영된다).
    """
    _inherit_relation_colors(main.view, source_colors, main.rendered)
    if overlay is not None and overlay.ok:
        _inherit_relation_colors(overlay.view, source_colors, overlay.rendered)


def _inherit_relation_colors(
    view: dict[str, Any],
    source_colors: Mapping[str, Any] | None,
    rendered: Sequence[tuple[str, str]],
) -> None:
    """번역 뷰 범례 색을 원어 배정으로 덮는다 — 언어 간 같은 관계 종류가 같은 색이 되는 유일한 자리.

    색 배정(`_relation_type_color`)은 태그 **문자열** 해시라, 같은 관계라도 언어마다 문자열이 달라
    색이 갈린다. 원어 배정을 정본으로 삼고, 원어 태그 → 이 언어 태그 대응은 번역 대응표(`rendered` —
    원문↔게시본 문자열)에서 얻는다. 대응이 안 잡히는 태그(번역기가 문장 단위로만 옮긴 경우)는 이
    언어의 해시 배정을 그대로 둔다 — 색이 틀어질 뿐 렌더는 깨지지 않는 값이라 지어내지 않는다.
    """
    if not source_colors:
        return
    entries = view.get("relationType")
    if not isinstance(entries, list):
        return
    translated = {src: out for src, out in rendered}
    # 닫힌 관계 어휘(8종)는 번역기를 거치지 않아 번역 대응표에 안 잡힌다 — 결정적 라벨 표
    # (원어 라벨 → 번역 라벨)가 곧 대응이다. 번역 대응표에 같은 키가 있으면 그쪽이 이긴다.
    closed_pairs = {
        RELATION_TYPE_LABELS["en"][wire]: RELATION_TYPE_LABELS["ko"][wire]
        for wire in RELATION_TYPE_LABELS["en"]
    }
    translated = {**closed_pairs, **translated}
    inherited: dict[str, str] = {}
    for src_tag, color in source_colors.items():
        if not isinstance(src_tag, str) or not isinstance(color, str):
            continue
        # 번역 대응이 있으면 그 문자열로, 없으면 원문 그대로(미번역 태그 — 고유명 등) 대응한다.
        inherited[translated.get(src_tag, src_tag)] = color
    for item in entries:
        if isinstance(item, dict) and item.get("name") in inherited:
            item["color"] = inherited[item["name"]]


def _hallucinated_from_snapshot(snapshot: Mapping[str, Any]) -> tuple[dict[str, Any], ...]:
    """스냅샷의 환각 자문분 복원 — 구형(식별자 문자열만) 스냅샷은 빈 인용으로 접는다(호환)."""
    out: list[dict[str, Any]] = []
    for item in snapshot.get("hallucinated", ()):
        if isinstance(item, dict):
            out.append(
                {
                    "delta_id": str(item.get("delta_id", "")),
                    "claims": [str(c) for c in item.get("claims", ())],
                }
            )
        else:
            out.append({"delta_id": str(item), "claims": []})
    return tuple(out)


def _bleeding_from_snapshot(snapshot: Mapping[str, Any]) -> list[BleedingDelta]:
    """스냅샷의 검역 인용을 사유 재료로 복원 — 번역 조립이 델타를 다시 접지 않는다."""
    out: list[BleedingDelta] = []
    for item in snapshot.get("bleeding", ()):
        if not isinstance(item, dict):
            continue
        out.append(
            BleedingDelta(
                delta_id=str(item.get("delta_id", "")),
                episode_ordinal=int(item.get("episode_ordinal", 0)),
                evidence=tuple(
                    (int(e["future_ordinal"]), int(e["line"]), str(e.get("delta_claim") or ""))
                    for e in item.get("evidence", ())
                    if isinstance(e, dict)
                ),
                evidence_valid=bool(item.get("evidence_valid", True)),
                # 축소 채점 여부도 복원한다 — 안 읽으면 번역(KO) 뷰 사유 전량이 「전 증거를 보고
                # 판정」으로 위장된다(반증 확인 — 직렬화는 싣는데 복원이 버리던 비대칭).
                evidence_reduced=bool(item.get("evidence_reduced", False)),
            )
        )
    return out


def _translated_card_targets_component(
    snapshot: Mapping[str, Any], shim: ViewPrefix
) -> tuple[tuple[str, ...], ...]:
    """스냅샷 상속 카드 지목 좌표를 이 언어 게시본 좌표로 옮긴 값 — 원어 성분과 같은 행 모양."""
    return _card_targets_rows(
        shown_targets(
            targets_of(snapshot.get("card_targets")),
            shim.main.moves,
            shim.overlay.moves if shim.overlay is not None else {},
        )
    )


def _translated_signals_component(
    snapshot: Mapping[str, Any], shim: ViewPrefix, *, glossary, key: ViewKey
) -> tuple[tuple[str, ...], ...]:
    """번역 뷰의 신호 성분 — 원어 상속분(스냅샷) + 이 언어 고유분(표기·정본 미확보)."""
    env_sig = snapshot.get("delta_signals") or {}
    entity_ids = frozenset(str(e) for e in snapshot.get("entity_ids", ()))
    return (
        ("forward_bleed", str(bool(env_sig.get("forward_bleed")))),
        ("harness", str(bool(env_sig.get("harness")))),
        ("enriched_auto", str(bool(env_sig.get("enriched_auto")))),
        (
            "name_auto",
            str(bool(env_sig.get("name_auto")) or _translated_name_auto(glossary, entity_ids)),
        ),
        (
            "bleeding",
            *sorted(
                str(item.get("delta_id", ""))
                for item in snapshot.get("bleeding", ())
                if isinstance(item, dict)
            ),
        ),
        ("canon_unresolved", *_unresolved_surfaces(shim, glossary=glossary, key=key)),
    )


def _translated_components(
    key: ViewKey,
    *,
    snapshot: Mapping[str, Any],
    snapshot_digest: str,
    shim: ViewPrefix,
    glossary,
    ctx,
    song_rows,
    model_identity,
    render_prompts: RenderPrompts,
    config: MaterializeConfig,
    grounded_entities: Sequence[str],
    term_surfaces: Sequence[str],
    retired: Sequence[RetiredNotation] = (),
) -> InputHashComponents:
    """번역 뷰의 입력 해시 성분 — 원천 지문 + 이 언어가 실제로 부착·소비하는 것만.

    `compaction_ref`는 부재 표식 상수다 — 카드 실재는 원천 스냅샷 지문 안에 이미 접혀 있고, 번역
    뷰는 압축 콜을 태우지 않는다(소비하지 않는 값은 담지 않는다).
    """
    return InputHashComponents(
        prefix_payload=_prefix_payload_component(shim),
        prefix_masking=_prefix_masking_component(
            shim,
            glossary=glossary,
            grounded_entities=grounded_entities,
            term_surfaces=term_surfaces,
            render_rules=True,
            retired=retired,
        ),
        prefix_card_targets=_translated_card_targets_component(snapshot, shim),
        prefix_signals=_translated_signals_component(snapshot, shim, glossary=glossary, key=key),
        compaction_ref=(_ABSENT,),
        contract_version=schema_content_hash(key.block_type),
        projection_inputs=_projection_inputs_component(
            key, ctx=ctx, prefix=shim, song_rows=song_rows
        ),
        source_view_ref=(snapshot_digest,),
        output_generations=_output_generations_component(
            key, render_prompts=render_prompts, model_identity=model_identity
        ),
    )


def translated_pass1_digest(
    snapshot_digest: str,
    *,
    key: ViewKey,
    render_prompts: RenderPrompts,
    model_identity,
) -> str:
    """번역 뷰 1패스 지문 — 원천 지문 + 산출 세대 + 계약 버전(fold·선별 접촉 0).

    지배적인 경우(「원천이 바뀌었다」)가 원어 행 읽기 하나로 갈린다 — 번역 판별 비용의 대부분이
    이 자리에서 사라진다.
    """
    return input_hash(
        {
            "source": snapshot_digest,
            "output_generations": list(
                _output_generations_component(
                    key, render_prompts=render_prompts, model_identity=model_identity
                )
            ),
            "contract_version": schema_content_hash(key.block_type),
        }
    )


def _v120_translated_pass1_digest(
    snapshot_digest: str, *, key: ViewKey, render_prompts: RenderPrompts, model_identity
) -> str:
    """v1.2.0 정의의 번역 뷰 1패스 지문 — 그 시절 산식 그대로(제조법 자리는 v1.2.0 운영 값)."""
    legacy = _v120_identity(key, render_prompts=render_prompts, model_identity=model_identity)
    return input_hash(
        {
            "source": snapshot_digest,
            "localize_identity": list(legacy.localize_identity),
            "judge_identity": list(legacy.judge_identity),
            "contract_version": schema_content_hash(key.block_type),
        }
    )


def translated_pass1(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    render_prompts: RenderPrompts,
    model_identity,
) -> tuple[str, ...] | None:
    """번역 뷰 판별 1패스 — 원어 행 읽기만으로 받아들이는 지문(지금 정의[, v1.2.0 정의])을 낸다.

    원천 스냅샷이 없으면 None(재생성 확정).
    """
    source_row = repo.get_view(source_key_of(key))
    if source_row is None or not source_row.source_snapshot:
        return None
    snapshot_digest = input_hash(dict(source_row.source_snapshot))
    current = translated_pass1_digest(
        snapshot_digest, key=key, render_prompts=render_prompts, model_identity=model_identity
    )
    if not _legacy_applicable(key, render_prompts=render_prompts, model_identity=model_identity):
        return (current,)
    return (
        current,
        _v120_translated_pass1_digest(
            snapshot_digest, key=key, render_prompts=render_prompts, model_identity=model_identity
        ),
    )


def translated_prefix_hash(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity,
    render_prompts: RenderPrompts,
) -> str | None:
    """번역 뷰 판별 ②의 무LLM 재계산 입력 해시(지금 정의) — 원천 스냅샷이 없으면 None.

    저장 해시와 비교하는 자리는 이 값 하나가 아니라 `translated_prefix_hashes`(옛 정의 값 포함)를 쓴다.
    """
    hashes = translated_prefix_hashes(
        key, repo=repo, config=config, model_identity=model_identity, render_prompts=render_prompts
    )
    return hashes[0] if hashes else None


# 한글(음절·자모·호환 자모)·가나·한자 — `published_mask_lifted`가 비교하는 표기의 판별식.
_KO_SCRIPT_RE = re.compile("[\u1100-\u11ff\u3040-\u30ff\u3130-\u318f\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af]")


def published_mask_lifted(key: ViewKey, view: Any, *, repo: Any, config: MaterializeConfig) -> bool:
    """게시본이 가린 한글 표기 가운데 지금은 이 회차의 가림 집합에 없는 것이 있는가 — 다시 게이트할 번역 뷰.

    번역 뷰의 입력 해시는 가림을 **원문(영어 core)에 근거한 표면**으로만 담는다. 한국어에만 있는 표기
    (글로서리 표기·명단 한글 행)는 원문에 나오지 않아서, 그 표기가 가림 집합에서 빠져도(묵은 명단 행 정리·
    글로서리 재교정) 해시가 그대로고 이미 [???]로 게시된 뷰가 다시 만들어지지 않는다. 실측: 프리렌 「비어벨」
    명단 행을 지우고 진격거 「예거」 표기를 고쳐도 가려진 뷰 16장·438장은 재번역 명령 없이는 그대로였다.

    비교 대상은 **한글·한자·가나가 든 표기**뿐이다. 「라틴이 아님」으로 가르면 안 된다 — 철자 변형으로 가린
    구간은 본문 문자열 그대로 기록되는데(「Ryū Tadera」·「Ryu–Tadera」), 장음 부호·긴 줄표가 든 그 라틴
    표기는 NFKC-ASCII가 아니라서 「라틴 아님」으로 분류되고, 정책 표면이 아니라 집합에 영영 없으니 막 조립한
    판도 매 잡 다시 만들어진다. 라틴 표기는 원문 근거 성분이 이미 해시에 싣는다. 게시본이 기록한 한글 가림
    표면은 조립 때의 이 집합(번역 누출 잔존 포함 — 같은 묶음의 표기다)에서만 나오므로, 상태가 그대로면 이
    판정은 거짓이다(매 잡 재조립 고리가 없다).
    """
    stored = [s for s in getattr(view, "masked_surfaces", ()) or () if s and _KO_SCRIPT_RE.search(s)]
    if not stored:
        return False
    policy_rows = repo.name_policy(key.anime_id)
    names = repo.entity_names(key.anime_id, key.lang)
    glossary = view_glossary(repo, config, key.anime_id, key.lang, policy_rows=policy_rows)
    current = view_masked_surfaces(
        repo, config, key.anime_id, key.boundary_n, policy_rows=policy_rows, names=names, glossary=glossary
    )
    known = set(current.all_surfaces())
    return any(surface not in known for surface in stored)


def reveal_name_spellings(
    policy_rows: Sequence[NamePolicyRow], glossary_rows: Sequence[GlossaryRow], name_keys: Collection[str]
) -> frozenset[str]:
    """공개 회차 기록 행 이름들의 표기 — 줄 표면(비면 대표 표면) ∪ 레지스트리 줄이면 글로서리 한국어 표기.

    어드민 저장이 다시 만들 뷰를 고를 때 쓴 표기 집합과 같은 정의다 — 둘이 갈리면 저장이 고른 뷰와 잡이 다시
    게이트하는 뷰가 어긋난다.
    """
    spellings: set[str] = set()
    registry: set[str] = set()
    for row in policy_rows:
        if row.name_key not in name_keys:
            continue
        spellings.update(row.surfaces or (row.surface,))
        if row.source is NameSource.REGISTRY:
            registry.add(row.name_key)
    spellings.update(g.display_ko for g in glossary_rows if g.entity_id in registry and g.display_ko)
    return frozenset(s for s in spellings if s and s.strip())


_LATIN_LETTER_RE = re.compile("[A-Za-z]")


def reveal_surface_hit(view: Any, spellings: Collection[str], *, masked: bool) -> bool:
    """그 판에 그 이름 표기가 실제로 있는가 — 어드민 저장의 글자 일치와 같은 판정.

    가려지는 쪽(`masked`)은 판 본문에 표기가 대소문자 무시로 나오는가(라틴 표기는 가림 판정기와 같은 낱말
    경계까지), 풀리는 쪽은 판 가림 기록이 표기와 겹치는가.
    """
    if not masked:
        return bool(set(getattr(view, "masked_surfaces", ()) or ()) & set(spellings))
    text = json.dumps(dict(getattr(view, "payload", None) or {}), ensure_ascii=False)
    folded = text.casefold()
    for spelling in spellings:
        if spelling.casefold() not in folded:
            continue
        if not _LATIN_LETTER_RE.search(spelling):
            return True
        if re.search(rf"(?<![A-Za-z]){re.escape(spelling)}(?![A-Za-z])", text, re.IGNORECASE):
            return True
    return False


def published_mask_added(
    key: ViewKey,
    view: Any,
    rows: Sequence[NameRevealPendingRow],
    *,
    repo: Any,
    config: MaterializeConfig,
) -> bool:
    """공개를 늦춘 이름의 한국어 표기가 게시본에 가려지지 않은 채 남았는가 — 다시 게이트할 번역 뷰.

    번역 뷰의 입력 해시는 가림을 원문(영어 core)에 근거한 표면으로만 담는다. 한국어에만 있는 표기(명단 한글
    행·글로서리 표기)는 원문에 나오지 않아서, 어드민이 그 이름의 공개를 늦춰도 해시가 그대로고 게시본에 그
    표기가 드러난 채 남는다(`published_mask_lifted`의 반대 방향).

    그 뷰의 늦춤 기록 행 이름들만 본다. 그 이름 표기 가운데 지금 이 회차의 가림 집합에 들고 게시본 가림 기록에
    없는 한글·한자·가나 표기로 게시본에 번역 뒤 가림을 다시 걸어, 바뀌는 리프가 있으면 참이다. 표기 치환·다른
    이름은 보지 않는다 — 이 검사가 무관한 재번역을 부르지 않게.
    """
    names = {row.name_key for row in rows if row.direction == REVEAL_MASK}
    if not names or view is None:
        return False
    policy_rows = repo.name_policy(key.anime_id)
    glossary = view_glossary(repo, config, key.anime_id, key.lang, policy_rows=policy_rows)
    spellings = reveal_name_spellings(policy_rows, glossary, names)
    stored = set(getattr(view, "masked_surfaces", ()) or ())
    candidates = {s for s in spellings if s not in stored and _KO_SCRIPT_RE.search(s)}
    if not candidates:
        return False
    current = view_masked_surfaces(
        repo,
        config,
        key.anime_id,
        key.boundary_n,
        policy_rows=policy_rows,
        names=repo.entity_names(key.anime_id, key.lang),
        glossary=glossary,
    )
    added = candidates.intersection(current.all_surfaces())
    if not added:
        return False
    narrowed = MaskedSurfaces(
        prose=tuple(s for s in current.prose if s in added),
        structural=tuple(s for s in current.structural if s in added),
        # 방패는 가림을 빼는 쪽이라 그대로 둔다 — 공개된 이름 속 표기까지 가린 것으로 세지 않게.
        shields=current.shields,
    )
    payload = dict(getattr(view, "payload", None) or {})
    gated = apply_gate2(payload, masked_surfaces=narrowed, skip_paths=machine_paths(key.block_type))
    return gated.payload != payload


class BaselinePolicyRepo:
    """정책 읽기만 기준값으로 바꿔 돌려주는 저장소 대리 — 기록 행 이름들의 공개 회차를 그 뷰가 마지막으로
    만들어질 때의 값으로 되돌린 지문을 잰다(승인 승계 판정 재료). 나머지 읽기는 원래 저장소 그대로다.

    지문 메모·출연 게이트 메모가 저장소 객체를 키로 쓰므로, 같은 (이름 → 기준값) 묶음에는 잡 안에서 대리 객체
    하나를 다시 쓴다(`baseline_repo`).
    """

    def __init__(self, inner: Any, baselines: Mapping[str, int | None]) -> None:
        self._inner = inner
        self._baselines = dict(baselines)

    def name_policy(self, anime_id: int) -> list[NamePolicyRow]:
        return [
            dc_replace(row, reveal_start=self._baselines[row.name_key])
            if row.name_key in self._baselines
            else row
            for row in self._inner.name_policy(anime_id)
        ]

    def __getattr__(self, name: str) -> Any:
        return getattr(self._inner, name)


def baseline_repo(
    cache: dict[frozenset[tuple[str, int | None]], BaselinePolicyRepo],
    repo: Any,
    rows: Sequence[NameRevealPendingRow],
) -> BaselinePolicyRepo:
    """그 행들의 (이름 → 기준값) 묶음에 맞는 대리 저장소 — 같은 묶음이면 `cache`의 같은 객체."""
    baselines = {row.name_key: row.baseline_reveal_start for row in rows}
    marker = frozenset(baselines.items())
    proxy = cache.get(marker)
    if proxy is None:
        proxy = cache[marker] = BaselinePolicyRepo(repo, baselines)
    return proxy


def translated_prefix_hashes(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity,
    render_prompts: RenderPrompts,
) -> tuple[str, ...] | None:
    """번역 뷰 판별 ②가 받아들이는 입력 해시 — 조립과 같은 함수·같은 값(원천 스냅샷 + 언어 상류).

    (지금 정의 값[, v1.2.0 정의 값]). 원천 스냅샷이 없으면 None — 그 좌표는 비교 없이 재실행 대상이다
    (조립이 격리 행을 남긴다).
    """
    components = translated_components(
        key, repo=repo, config=config, model_identity=model_identity, render_prompts=render_prompts
    )
    if components is None:
        return None
    current = compute_input_hash(components)
    if not _legacy_applicable(key, render_prompts=render_prompts, model_identity=model_identity):
        return (current,)
    legacy = legacy_input_hash(
        components,
        _v120_identity(key, render_prompts=render_prompts, model_identity=model_identity),
    )
    return (current, legacy)


def translated_components(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity,
    render_prompts: RenderPrompts,
) -> InputHashComponents | None:
    """번역 뷰의 입력 해시 성분 — 상류 읽기만으로(판별·진단). 원천 스냅샷이 없으면 None."""
    source_row = repo.get_view(source_key_of(key))
    snapshot = dict(source_row.source_snapshot) if source_row is not None else {}
    if not snapshot:
        return None
    anime_id, boundary_n, lang, block = key.anime_id, key.boundary_n, key.lang, key.block_type
    names = repo.entity_names(anime_id, lang)
    policy_rows = repo.name_policy(anime_id)
    glossary = view_glossary(repo, config, anime_id, lang, policy_rows=policy_rows)
    resolver = Resolver(
        boundary_n=boundary_n,
        lang=lang,
        names=names,
        assets=repo.assets(anime_id),
        cast_gate=cast_gate_for(repo, anime_id, config),
    )
    masked = view_masked_surfaces(
        repo, config, anime_id, boundary_n, policy_rows=policy_rows, names=names, glossary=glossary
    )
    main_core = copy.deepcopy(dict(snapshot["view"]))
    gated_main = gate_prefix(main_core, block=block, resolver=resolver, masked_surfaces=masked)
    overlay_core = copy.deepcopy(dict(snapshot["overlay"])) if "overlay" in snapshot else None
    gated_overlay = (
        gate_prefix(overlay_core, block=block, resolver=resolver, masked_surfaces=masked)
        if overlay_core is not None
        else None
    )
    shim = _translated_shim(
        main_core=main_core,
        gated_main=gated_main,
        overlay_core=overlay_core,
        gated_overlay=gated_overlay,
        masked_surfaces=masked,
    )
    # 판별도 조립과 같은 행을 근거로 좁힌다(원어 판별과 같은 규율 — `prefix_components` 참조).
    previous = repo.get_view(key)
    grounded_entities = grounded_glossary_entities(
        shim,
        glossary=glossary,
        previous_text=payload_text(previous.payload) if previous is not None else "",
        stored=previous.prefix_grounded_entities if previous is not None else (),
        previous_retired_only=True,
    )
    term_surfaces = previous.prefix_grounded_surfaces if previous is not None else ()
    return _translated_components(
        key,
        snapshot=snapshot,
        snapshot_digest=input_hash(snapshot),
        shim=shim,
        glossary=glossary,
        ctx=repo.projection_context(key),
        song_rows=repo.song_links(anime_id),
        model_identity=model_identity,
        render_prompts=render_prompts,
        config=config,
        grounded_entities=grounded_entities,
        term_surfaces=term_surfaces,
        retired=_retired_notations(repo, anime_id),
    )


def _record_view(
    key: ViewKey,
    *,
    payload: dict[str, Any],
    card_targets: Sequence[CardTarget],
    signals: RiskSignals,
    main: _LaneResult,
    overlay: _LaneResult | None,
    harness_run: _HarnessRun,
    delta_marker: bool,
    fragment_advisory: bool,
    bleeding: Sequence[BleedingDelta],
    bleeding_reader_wired: bool,
    # 환각 판정이 선 delta 식별자+검산 인용(자문 축 — fold 시점에만 알 수 있어 호출자가 접어 넘긴다).
    hallucinated: Sequence[Mapping[str, Any]] = (),
    source_snapshot: Mapping[str, Any],
    any_oversize: bool,
    any_errors: tuple[str, ...],
    localize_ok: bool,
    localize_failures: tuple[str, ...] = (),
    view_input_hash: str,
    prose_hash: str,
    grounded_entities: Sequence[str],
    term_surfaces: Sequence[str],
    compaction_body_digest: str,
    prefix_pass1_digest: str,
    repo: MaterializeRepository,
    reason_sink: ViewReviewReasonSink | None,
    build_recipe: Mapping[str, Any] | None = None,
    repair_memo: Mapping[str, Any] | None = None,
    card_source_rows: Sequence[Mapping[str, Any]] | None = None,
) -> tuple[MaterializedView, tuple[ViewReviewReason, ...], tuple[str, ...]]:
    """조립 산출 → 뷰 행 + 검수 사유 적재. 반환 = (기록된 행, 사유, 계약 위반 목록).

    `card_source_rows`는 원어 조립만 넘긴다(카드 출처 곁표 — 번역 뷰는 원어 판의 카드를 상속하므로
    낼 출처가 없고, 빈 목록을 넘기면 원어가 실은 출처를 지운다).

    조립과 기록을 가른 이유는 **기록 직전 검증** 때문이다: 계약 검증 대상은 조립 중간 산출이 아니라
    실제로 기록될 값이어야 하고(재수리 채택·압축 되돌림·오버레이 부착이 그 사이에 있다), 그 판정이
    payload 보류·gate①·격리 마커·사유를 한꺼번에 좌우한다.
    """
    # 격리/폴백 마커 + gate 통과.
    isolation_marker, gate2_passed = _resolve_markers(
        oversize=any_oversize,
        errors=any_errors,
        localize_ok=localize_ok,
        lang=key.lang,
    )

    # **기록 직전 FE 계약 재검증** — 실측: 1화 전투 기록이 `{"battle": []}`(필수 `note` 결손)인 채
    # gate①=통과로 기록됐다. 프로젝션 검증만 믿으면 그 뒤에 게시본이 바뀌는 경로가 검증 밖에 남는다.
    contract_errors = tuple(validate_view(key.block_type, payload.get("view", {})))
    if contract_errors and isolation_marker is None:
        # 프로젝션이 놓친 결손 — 마커 없이 게시 경로로 흘려보내지 않는다(격리 유지).
        isolation_marker, gate2_passed = IsolationMarker.SCHEMA_REJECT.value, False
        # 마커만 세우고 신호를 두면 그 행이 검수 큐에서 빠진다(격리인데 clean으로 보인다).
        signals = dc_replace(signals, signal_isolation=True)

    # 마스킹 관측 스탬프 — 신호가 아니라 **실측**이다. 건수는 게시본에 남은 토큰 수(검수 화면이 보는
    # 수와 동일), 표면 목록은 **게시본에 실린 레인**의 gate①·② 마스킹 표면 합집합(가려진 이유).
    # 번역 실패로 payload를 비운 행은 건수 0이 되는데, 그게 사실이다(게시본에 텍스트가 없다) — 그래서
    # 표면 목록도 함께 빈다. 두 스탬프가 갈리면 「가려진 것 0건인데 가린 이유가 N건」이라는 자기모순
    # 행이 되고, 폴백 미게시로 비운 그 행이 비우려던 미래 이름 원문을 컬럼으로 보존한다. 드롭된
    # 오버레이 레인도 같다 — 그 레인 토큰은 게시본에 없다.
    # 계약 결손 payload도 같은 규율로 비운다: 필수 필드가 빠진 껍데기를 그대로 실어 두면 게시 경로가
    # 그 껍데기를 '있는 것'으로 취급하고(빈 배열 = 사건 없음으로 읽힌다), 사람이 그 뷰를 되살릴
    # 재료도 남지 않는다. 미게시로 남기고 사유를 따로 적는다.
    withheld = isolation_marker == IsolationMarker.TRANSLATION_FAIL.value or bool(contract_errors)
    record_payload: dict[str, Any] = {} if withheld else payload
    published_lanes: tuple[tuple[str, ...], ...] = (
        ()
        if not record_payload
        else (main.masked_surfaces,)
        + ((overlay.masked_surfaces,) if overlay is not None and overlay.ok else ())
    )
    record = MaterializedView(
        key=key,
        status=ViewStatus.DRAFT.value,  # materialize는 draft만(validated 이후는 publish 소관).
        input_hash=view_input_hash,
        prose_input_hash=prose_hash,  # 해시 2층 병행 영속(하네스·semantic 멱등 축).
        payload=record_payload,
        # 미게시로 비운 행은 지목 대상도 없다 — 없는 카드를 가리키는 대응을 남기면 어드민 화면이
        # 빈 뷰에 교정 버튼을 띄운다(마스킹 스탬프를 함께 비우는 것과 같은 규율).
        card_targets=() if not record_payload else tuple(card_targets),
        signal_forward_bleed=signals.signal_forward_bleed,
        signal_harness=signals.signal_harness,
        signal_enriched_auto=signals.signal_enriched_auto,
        signal_name_auto=signals.signal_name_auto,
        signal_masking_fallback=signals.signal_masking_fallback,
        signal_isolation=signals.signal_isolation,
        # gate①은 결정적 처리(마스킹) 완료를 뜻하지만, **계약을 어긴 산출에는 통과를 주지 않는다** —
        # 필수 필드가 빠진 payload가 gate① 통과로 기록되면 검역 해제 조건(`gate1 AND gate2`)이
        # 그 행을 정상 산출로 셈한다.
        gate1_passed=not contract_errors,
        gate2_passed=gate2_passed,
        isolation_marker=isolation_marker,
        mask_token_count=count_mask_tokens(record_payload),
        masked_surfaces=tuple(dict.fromkeys(s for lane in published_lanes for s in lane)),
        # 표기 치환 좁히기의 누적 근거 — 다음 라운드가 이 값을 씨앗으로 받아 더 넓히기만 한다.
        # payload를 비운 행에서도 지운다: 근거는 그 판의 본문에 매여 있고, 빈 본문에는 닿은 용어가
        # 없다(카드 대응·마스킹 스탬프를 함께 비우는 것과 같은 규율).
        prefix_grounded_entities=() if not record_payload else tuple(grounded_entities),
        prefix_grounded_surfaces=() if not record_payload else tuple(term_surfaces),
        # 이 판의 프로즈 해시를 낸 정의 세대 — 다음 라운드가 해시 비교의 성립 여부를 여기서 안다.
        prose_hash_epoch=prose_hash_epoch(key.lang),
        # 이 판이 실은 카드 본문의 지문 — 다음 잡의 후보 산출이 카드 행 소실·본문 교체를 여기서 본다.
        # payload를 비운 행에서도 지운다(게시본에 카드가 없다 — 마스킹 스탬프와 같은 규율).
        compaction_body_digest="" if not record_payload else compaction_body_digest,
        # 판별 ②의 1패스 비교 기준. payload를 비운 행에서도 남긴다 — 이 값은 게시본이 아니라
        # **무엇으로 만들려 했는가**라, 다음 잡이 「그 입력이 그대로인가」를 물을 때 필요하다.
        prefix_pass1_digest=prefix_pass1_digest,
        # 재수리 라운드 스탬프(0061) — 채택된 수리본일 때만 > 0(승계 차단 축 + 관측).
        harness_repair_rounds=(
            0 if harness_run.repaired is None or harness_run.result is None
            else harness_run.result.rounds
        ),
        # 하네스 스탬프의 출처(승계 자격 축) — 승계 행도 물려받은 사유를 다시 찍는다(사슬 유지).
        harness_stop_reason=harness_run.stop_reason_stamp,
        # 원천 스냅샷(원어 판 전용 — 번역 원천). **격리 판은 스냅샷을 비운다** — 게이트·계약을 어긴
        # 내용을 번역 원천으로 남기면 번역 판이 그 내용을 정상 게시하는 탈출로가 된다(언어 간
        # 괴리의 대칭형). 스냅샷 부재는 번역 조립에서 source_unavailable 격리로 떨어진다.
        source_snapshot=dict(source_snapshot) if isolation_marker is None else {},
        # 제조 기록 — payload를 비운 판에도 남긴다(무엇으로 만들려 했는가는 게시 여부와 무관하다).
        build_recipe=dict(build_recipe or {}),
        # 심판 입력 지문은 비운 판·격리 판에도 남긴다 — 판정을 물려받아도 게시되는 것은 없고, 지우면 격리
        # 재시도마다 같은 판을 다시 채점한다. 수리 보존분은 지운다 — 게시 경로를 못 지난 판의 수리를
        # 되살리면 격리가 스스로 풀리지 않는다.
        judge_input_digest=harness_run.judge_digest,
        repair_memo=dict(repair_memo or {}) if record_payload and isolation_marker is None else {},
    )
    # 사람 수정본 위에 판으로만 쌓였으면(대표는 교정본) 카드 출처·검수 사유를 싣지 않는다 — 둘 다 대표 판에
    # 묶이는 기록이라, 쌓인 판의 내용으로 교정본의 행을 덮게 된다.
    stacked = repo.write_view(record) is STACKED
    # 다시 계산한 지문으로 그 뷰를 썼다(새 판·제자리 갱신·격리 포함) — 다시 만들어질 뷰 기록을 지운다.
    # 쓴 **뒤**다: 승계가 쓰기 안에서 그 기록의 원인을 읽는다.
    resolve_rebuild_pending(repo, key)
    if card_source_rows is not None and not stacked:
        # 판을 쓴 **뒤**다 — 조립이 도중에 죽으면 곁표는 직전 판의 카드 출처를 그대로 들고 있다.
        _put_card_sources(repo, key, card_source_rows)

    # 검수 사유 적재 — 켜진 신호·마커가 「무엇 때문에」를 말하게 한다(비차단·기록만).
    # 뷰 행과 같은 수명으로 **교체**한다: 재물질화로 신호가 꺼지면 사유도 함께 사라져야 한다.
    reasons = _review_reasons(
        key,
        signals=signals,
        harness=harness_run,
        delta_marker=delta_marker,
        fragment_advisory=fragment_advisory,
        bleeding=bleeding,
        bleeding_reader_wired=bleeding_reader_wired,
        hallucinated=hallucinated,
        isolation_marker=isolation_marker,
        contract_errors=contract_errors,
        overlay_failed=overlay is not None and not overlay.ok,
        errors=any_errors,
        localize_failures=localize_failures,
        canon=main.canon,
    )
    if reason_sink is not None and not stacked:
        reason_sink.record_reasons(key, reasons)
    return record, tuple(reasons), contract_errors


@dataclass(frozen=True)
class _HarnessRun:
    """뷰층 하네스 실행 산출 — 판정 + **무엇을 했는가**.

    `result.rounds`(실제로 돈 재수리 라운드)와 뷰 행의 `harness_repair_rounds`(채택된 수리본의
    라운드)는 다른 값이다. 실검수의 「하네스 신호 17행 전부 라운드 0」은 후자만 남아 있어서 생긴
    공백이었다 — 수리는 돌았고 채택이 안 됐다는 사실을 어디서도 말하지 않았다. 이 묶음이 그
    사실(시도 라운드·채택 여부·정지 사유)을 사유 기록으로 넘기는 통로다.
    """

    result: HarnessResult | None = None
    needs_human: bool = False
    skipped: bool = False
    repaired: _LaneResult | None = None
    raw_restored: bool = False
    judge_ran: bool = False
    # 수리 도구가 못 받은 지적 — 「도구 없음」을 「진전 없음」과 갈라 적는 축.
    unrouted: tuple[str, ...] = ()
    # 게시될 판에 번역기가 다시 옮기고도 남긴 외국 문자 섞임이 있다 — 자동으로 못 고친 사람 몫(검수 지적).
    script_leak: bool = False
    # 검수자 지침의 전부 또는 일부가 게시본에 안 들어갔다(칸 반려·레인 반려·고칠 칸 없음) — 사람 몫이다.
    # 심판이 원본을 합격시키면 이 사실이 어디에도 안 남고 지침만 소비돼, 어드민은 지침이 반영됐다고 읽는다.
    instruction_dropped: bool = False
    # 수리본이 만들어졌는데 반려된 사유 — 처방이 수리가 아니라 걸린 게이트 쪽에 있다.
    rejected: tuple[str, ...] = ()
    # 승계 스킵이 물려받은 직전 판의 정지 사유 — 스킵 행이 다시 찍을 스탬프이자 사유 상세의 재료.
    inherited_stop_reason: str = ""
    # 게시될 판의 **심판 입력 지문** — 다음 조립이 「심판이 같은 것을 다시 보는가」를 이 값으로 묻는다.
    judge_digest: str = ""
    # 게시 판정의 출처(「심판 모델|루브릭 버전」)와 그 판정이 돈 재수리 상한 — 제조 기록 재료.
    rubric: str = ""
    k_view: int | None = None
    # 채택된 번역 수리가 새로 옮긴 문자열 — {원문: {"text", "origin"}}(번역 레인만). 뷰 행의 보존분으로
    # 남아 다음 조립이 수리 전 번역으로 돌아가지 않게 한다.
    repair_translations: Mapping[str, Mapping[str, str]] = field(default_factory=dict)
    # **게시될 판에서 안 고쳐진 라운드 0 지적**. 검수자가 알아야 하는 것은 라운드별 경위가 아니라
    # 게시본에 무엇이 남았는가 하나다 — 수리가 다 고쳤으면 비고, 남았으면 그것만 실린다.
    unresolved: tuple[ViewFinding, ...] = ()

    @property
    def stop_reason_stamp(self) -> str:
        """이 실행이 뷰 행에 남길 정지 사유 — 판정·승계·무실행을 한 값으로 접는다(빈 값 = 판정 없음).

        승계 행도 물려받은 사유를 다시 찍는다 — 사슬 두 번째 재물질화가 「직전이 실제 판정이었는가」를
        스탬프 하나로 판정할 수 있어야 한다(사유 기록 테이블을 되짚지 않는다).
        """
        if self.skipped:
            return self.inherited_stop_reason
        return "" if self.result is None else self.result.stop_reason

    def trace(self, *, signal_on: bool, delta_marker: bool, fragment_advisory: bool) -> HarnessTrace:
        # 사유에 싣는 지적은 **게시본에서 안 고쳐진 것**이다. 종전엔 마지막 라운드 판정을 실었는데,
        # 그러면 수리가 채택돼 합격한 뷰는 지적이 빈 배열로 남아 무엇이 고쳐졌는지도 남았는지도
        # 기록에 없었다(실측: 수리 채택 13뷰 전부 빈 배열). 반대로 수리본이 버려진 뷰는 라운드 0
        # 지적 전부가 그대로 미해소로 나오므로 종전 표시와 같다.
        findings = tuple(
            (f.criterion, f.section, f.target, f.reason, f.repair_hint) for f in self.unresolved
        )
        return HarnessTrace(
            signal_on=signal_on,
            rounds_attempted=0 if self.result is None else self.result.rounds,
            repair_adopted=self.repaired is not None,
            # 승계 스킵이면 물려받은 사유가 실린다 — `inherited` 사유 행이 「무엇을 물려받았는가」를
            # 말하게 된다(종전엔 빈 값이라 승계 행의 출처를 기록에서 되짚을 수 없었다).
            view_stop_reason=self.stop_reason_stamp,
            judge_ran=self.judge_ran,
            inherited=self.skipped,
            delta_marker=delta_marker,
            fragment_advisory=fragment_advisory,
            findings=findings,
            unrouted=tuple(self.unrouted),
            rejected=tuple(self.rejected),
            script_leak=self.script_leak,
            instruction_dropped=self.instruction_dropped,
        )


def _review_reasons(
    key: ViewKey,
    *,
    signals: RiskSignals,
    harness: _HarnessRun,
    delta_marker: bool,
    fragment_advisory: bool,
    bleeding: Sequence[BleedingDelta],
    bleeding_reader_wired: bool,
    hallucinated: Sequence[Mapping[str, Any]] = (),
    isolation_marker: str | None,
    contract_errors: Sequence[str],
    overlay_failed: bool,
    errors: Sequence[str],
    localize_failures: Sequence[str] = (),
    canon: CanonSignals,
) -> list[ViewReviewReason]:
    """이 뷰가 남길 검수 사유 전량(결정적) — 신호·마커가 켜진 만큼만 선다.

    사유는 **신호를 설명할 뿐 신호를 바꾸지 않는다**: 여기서 판정을 재계산하면 화면의 배지와 사유가
    서로 다른 산식을 말하게 된다(어느 쪽이 진실인지 알 수 없는 상태 — 지금 고치려는 병이다).
    """
    reasons: list[ViewReviewReason] = []
    trace = harness.trace(
        signal_on=signals.signal_harness,
        delta_marker=delta_marker,
        fragment_advisory=fragment_advisory,
    )
    harness_row = harness_reason(key, trace)
    if harness_row is not None:
        reasons.append(harness_row)
    if signals.signal_forward_bleed:
        # 인용은 호출자가 한 번 계산해 넘긴다 — 원어 조립은 fold 결과에서, 번역 조립은 소스
        # 스냅샷에서 온다(번역 조립이 델타를 다시 접지 않는다는 규율의 일부).
        bleed_row = forward_bleed_reason(
            key, deltas=list(bleeding), reader_wired=bleeding_reader_wired
        )
        if bleed_row is not None:
            reasons.append(bleed_row)
    isolation_row = isolation_reason(
        key,
        marker=isolation_marker,
        contract_errors=contract_errors,
        overlay_failed=overlay_failed,
        errors=errors,
        localize_failures=localize_failures,
    )
    if isolation_row is not None:
        reasons.append(isolation_row)
    # 정본 사유는 **신호 없이도** 선다: 표기 흔들림·문체는 위험 신호 6종에 대응하는 칸이 없어
    # (게시를 막지 않으므로 그래야 맞다) 사유 행이 그 관측의 유일한 표면이다.
    canon_row = canon_reason(key, canon)
    if canon_row is not None:
        reasons.append(canon_row)
    # 채점 자문(환각)도 같은 규율 — 자문은 게시를 막지 않으므로 사유 행이 유일한 표면이다.
    advisory_row = advisory_reason(key, hallucinated=tuple(hallucinated))
    if advisory_row is not None:
        reasons.append(advisory_row)
    return reasons


def _bleeding_deltas(
    anime_id: int, folded_deltas: Sequence[DeltaRecord], *, reader: BleedEvidenceReader | None
) -> list[BleedingDelta]:
    """검역 플래그가 붙은 fold delta + (판독 가능하면) 그 인용 앵커.

    판독기가 없으면 delta 식별·회차까지만 남는다 — 그 상태를 근거 있음으로 위장하지 않는다
    (사유 코드가 `evidence_unavailable`로 갈린다).
    """
    out: list[BleedingDelta] = []
    for delta in folded_deltas:
        if not delta.forward_bleed:
            continue
        # 회차는 fold가 아는 값이다(채점 기록에는 없다) — 판독분에도 이쪽 값을 싣는다.
        found = None if reader is None else reader(anime_id, delta.delta_id)
        out.append(
            BleedingDelta(delta_id=delta.delta_id, episode_ordinal=delta.max_episode_touched)
            if found is None
            else dc_replace(found, episode_ordinal=delta.max_episode_touched)
        )
    return out


def _run_view_layer_harness(
    key: ViewKey,
    main: _LaneResult,
    *,
    judge: ViewJudge | None,
    repair_binder: ViewRepairBinder | None,
    config: MaterializeConfig,
    quality_sink: QualityReviewSink | None,
    prose_hash: str,
    previous: MaterializedView | None,
    lane: LanePipeline,
    companion: Mapping[str, Any],
    compaction: _Compaction,
    rubric: str = "",
    judge_model: str = "",
    instruction: str = "",
    legacy_fallback: bool = True,
    recolor: Callable[[_LaneResult], None] | None = None,
) -> _HarnessRun:
    """뷰층 하네스 실행 여부 판정 + 실행.

    `instruction` = 검수자 수리 지침(재생성형 명령의 예약에 실린 값). 있으면 직전 판정을 승계하지
    않고(내용이 바뀌는 재생성이다), 원어 레인에서는 심판에 앞서 수리 도구가 그 지침으로 프로즈 절을
    고쳐 쓴 판을 라운드 0의 입력으로 삼는다 — 사람 지적을 심판 지적과 같은 포맷으로 생성기에 넣는
    반려 피드백 계약(ai-pipeline §6.7)의 그 자리다. 번역 레인은 지침이 번역 프롬프트에 이미 실려
    있어 여기서는 승계 차단만 한다. 심판이 없는 배선이면 지침 반영분을 사람 검수로 돌린다.

    반환 = `_HarnessRun`(판정 결과·needs_human·스킵 여부·채택된 수리 레인·압축 되돌림 여부·게시될 판의
    심판 입력 지문).

    **재채점 판단 = 심판 입력 지문**(`judge_input_digest` — `rubric`·`judge_model`이 그 성분이다): 직전
    게시 판정이 본 입력과 이번 판의 입력이 같으면 재채점하지 않고 직전 판정 스탬프를 승계한다. 번역
    정체성·압축 카드 버전·계약 버전처럼 심판이 보지 않는 값만 바뀐 재물질화가 상위 추론 티어를 다시
    부르지 않는다. 채택된 수리는 조립이 되살려 이 자리에 오므로(`repair_memo`) 수리된 뷰도 같은 규칙을
    탄다 — 수리 전 판으로 돌아가 같은 지적·같은 수리를 되풀이하던 자리가 닫힌다.

    ⚠️ 승계가 핵심이다 — 스킵만 하고 직전 `signal_harness`를 버리면 needs-human 신호가 재물질화
    한 번에 사라져 그 뷰가 검수 큐에서 조용히 빠진다(자동 승인 방향 = 안전 반대 방향).

    **재수리 채택 규칙**: 수리 레인은 심판이 `pass` 또는 `unrepairable`(잔여 지적 전부가 수리
    도구 밖 — 사람 몫)로 종결했을 때 게시본이 된다. 상한 소진(`k_reached`)·정체(`no_progress`)로
    끝난 수리본은 **버리고 원본을 유지**한다 — 심판이 여전히 지적하는 산출로 게시본을 갈아치우면
    needs-human 뷰의 내용까지 흔들린다(파괴 금지). unrepairable을 채택 목록에 두는 이유는 반대
    방향이다: 못 고치는 지적 하나 때문에 그 라운드에 성공한 다른 수리를 버리면 게시본이 되레
    나빠진다(지적 자체는 needs-human 신호·검수 사유로 남는다).
    """
    if judge is None and not instruction:
        return _HarnessRun()
    if key.block_type == BLOCK_MUSIC_RELEASES:
        # 삽입곡 뷰는 카탈로그 값(곡명·종류)과 코드가 만든 링크뿐이다 — LLM이 쓴 문장이 없어 편집 품질을
        # 볼 것이 없고, 곡명·링크는 번역·수리 도구 밖이라 지적이 나와도 고칠 수 없다. 부르면 콜만 들고,
        # 심판이 확정 표기 목록(사건명 「땅울림」 등)을 근거로 원제 곡명을 지적해 needs-human 신호가
        # 거짓으로 선다.
        return _HarnessRun()
    if not instruction and not view_has_judge_input(main.view):
        # 판정할 프로즈가 없는 뷰(게이트가 행을 전부 비운 표) — 심판을 부르지 않고 신호도 세우지
        # 않는다. 부르면 채점기가 빈 입력을 무판정으로 돌려 needs-human이 서고, 그 판은 승계도 안
        # 돼(무판정은 물려줄 판단이 없다) 재물질화마다 같은 배지가 다시 선다.
        return _HarnessRun()

    def _context(view: Mapping[str, Any]) -> dict[str, Any]:
        # 지적을 걸 수 있는 자리를 심판에게 알려 준다(계약에서 유도한 섹션 어휘) — 이 목록이 없으면
        # 심판이 문제가 된 본문 조각을 대상으로 넣고 수리는 그걸로 자리를 못 찾는다.
        return {
            "sections": view_sections(key.block_type),
            "lang": key.lang,
            # 확정 표기 — 번역기에 주입되는 맵에서 **이 뷰가 부르는 행만** 고른다. 심판은 「확정
            # 표기와 다른 표기」를 지적하라는 역할을 받는데 목록을 못 받으면 그 판정을 퓨샷·자기
            # 사전지식으로 하게 되고, 반대로 무관한 행까지 받으면 원문에 없는 표기를 요구한다.
            "glossary": _judge_glossary(lane, main, view),
            # 번역 원천(원어 본문) — **번역 레인에만** 싣는다. 심판은 번역본만 보므로 「원문의 낱말이
            # 다른 뜻으로 바뀐」 자리를 원리적으로 알 수 없었다(실측: 원문 `his coach`가 「고치」로
            # 옮겨졌는데 한국어만 보면 실재하는 낱말이라 걸릴 데가 없다 — 같은 문장을 여섯 번 다시
            # 돌려도 다섯 번 재발하는 계통 오류다). 원어 뷰에 붙이면 자기 자신과 대조시키는 일이라
            # 뜻이 없고 입력만 두 배가 된다.
            "source": main.source if lane.translates else None,
        }

    def _digest(
        view: Mapping[str, Any],
        *,
        of_rubric: str = rubric,
        of_model: str = judge_model,
        of_generation: int | None = None,
    ) -> str:
        return judge_input_digest(
            judge_view_body(view),
            context=_context(view),
            rubric=of_rubric,
            model=of_model,
            generation=GENERATIONS[AXIS_RUBRIC] if of_generation is None else of_generation,
        )

    def _legacy_digest(view: Mapping[str, Any]) -> str:
        # 옛 판의 판정은 v1.2.0 운영 루브릭·모델·1세대로 내린 것이다.
        return _digest(view, of_rubric=V120.judge, of_model=V120.scoring_model, of_generation=1)

    digest = _digest(main.view) if judge is not None else ""
    if (
        judge is not None
        and not instruction
        and previous is not None
        and _inherits_previous_judgment(
            previous,
            digest=digest,
            config=config,
            previous_digest=_legacy_digest if legacy_fallback else None,
        )
    ):
        return _HarnessRun(
            needs_human=previous.signal_harness,
            skipped=True,
            judge_ran=False,
            inherited_stop_reason=previous.harness_stop_reason,
            judge_digest=digest,
            rubric=recorded_rubric(previous.build_recipe),
            k_view=recorded_k_view(previous.build_recipe),
        )
    tool = None
    if repair_binder is not None:
        # 뷰별 컨텍스트 바인딩(`HarnessBinder` 관례) — 재수리는 core를 고치고 레인을
        # 재실행하므로 게이트·마스킹 표면·번역기가 조립 시점과 같은 값이어야 한다. 압축 상태도
        # 함께 넘긴다 — 충실성 지적의 수리 수단이 **카드 → raw 복원**이라 되돌릴 원문이 필요하다.
        tool = repair_binder.bind(
            key, main, lane, companion=companion, compaction=_repair_fallback(compaction)
        )
    # 검수자 수리 지침의 선반영 — 심판이 보기 전에 도구가 지침대로 고쳐 쓴 판을 만든다. 채택은
    # 심판 판정과 무관하다(사람이 요청한 재생성분이라 심판이 거부해도 원본으로 되돌리지 않는다 —
    # 지적은 검수 사유로 남는다). 반려 판정(레인 실패·마스킹 되살아남·본문 소실·표기 되돌림)은
    # 도구 안에서 그대로 걸린다.
    seeded_view = copy.deepcopy(main.view)
    seeded = False
    instruction_dropped = False
    if instruction and tool is not None and hasattr(tool, "apply_instruction"):
        seeded_view = tool.apply_instruction(seeded_view, instruction)
        seeded = tool.accepted_lane is not None
        instruction_dropped = _instruction_dropped(tool)
    if judge is None:
        return _HarnessRun(
            needs_human=True,
            repaired=tool.accepted_lane if seeded else None,
            judge_ran=False,
            instruction_dropped=instruction_dropped,
            unrouted=tuple(getattr(tool, "unrouted", ()) or ()),
            rejected=tuple(getattr(tool, "rejected", ()) or ()),
        )
    result = run_view_harness(
        seeded_view,
        judge=judge,
        repair=tool or _identity_repair,
        k_view=config.k_view,
        context={
            **_context(seeded_view),
            # 수리 라운드마다 그 판으로 다시 고른다(`harness_loop._round_context`).
            "glossary_for": lambda view: _judge_glossary(lane, main, view),
        },
    )
    repaired: _LaneResult | None = None
    # 채택은 pass **와 수리 불가 종결**에서 허용한다 — unrepairable은 「잔여 지적 전부가 도구
    # 없는 지적」이라는 판정이라, 그 라운드에 성공한 다른 수리를 버리면 못 고치는 지적 하나가
    # 게시본을 되레 나쁘게 만든다(수리 불가 지적 자체는 needs-human 신호·검수 사유로 남는다).
    #
    # **정체·상한으로 끝나도 지적이 줄었으면 채택한다**(`improved`). 종전에는 그 판을 통째로 버리고
    # 원본을 게시했는데, 그러면 심판 자신의 기준으로 더 나은 판을 버리고 더 나쁜 판을 내보내면서
    # 둘 다 검수로 보내는 셈이었다(실측: live7 인물 관계도 1화가 2건→1건으로 나아졌는데 폐기됐다).
    # 파괴 방향은 라운드 안 반려가 이미 막는다 — 레인 실패·크기 초과·스키마 위반·가려둔 표면
    # 되살아남·본문 소실은 그 라운드에서 걸러지므로, 여기까지 온 산출은 그 축들을 통과한 것이다.
    # needs-human 신호는 그대로 유지되어 검수 큐에는 남는다(자동 승인 방향 아님).
    #
    # 건수 축(`improved`)만으로는 성긴 자리가 남았다. 논리 키가 판정기준 × 섹션이라 한 섹션 안에서
    # 지적이 무엇으로 바뀌든 같은 칸으로 접히고, 라운드 0 지적이 1건이던 뷰는 심판이 그 섹션에서
    # 0건을 내야만 건수가 준다. 실측(live8) 정체 4건 중 3건이 **원 지적을 실제로 고쳤는데** 심판이
    # 같은 섹션의 다른 문장을 새로 집어 1건 → 1건이 됐고, 고쳐진 판이 통째로 폐기됐다. 그래서
    # 「라운드 0 지적이 하나라도 해소됐는가」를 축으로 더한다(건수 축은 지우지 않는다 — 같은 섹션에
    # 같은 지적이 둘이고 하나가 남는 모양에서는 해소 축이 0을 내 채택이 되레 좁아진다).
    #
    # 다만 넓힌 만큼 판별자를 함께 건다: 새 지적의 대상 문자열이 라운드 0 판에 없었으면 수리가 심은
    # 회귀라 채택하지 않는다(실측: 시즌요약 3화가 행위 주체를 바꿔 놓았다). pass·수리 불가 종결은
    # 종전 그대로 둔다 — 그 갈래의 개악은 라운드 안 반려의 표기 축이 막는다.
    baseline = result.review_log[0].findings if result.review_log else ()
    final_findings = result.final_judgment.findings if result.final_judgment else ()
    # 해소 축은 종전 근접도 기준으로 잰다(`near_identical`). 검수 신호의 미해소 판정은 한 음절 수정을
    # 「고쳐짐」으로 읽게 바뀌었지만, 이 축에 같은 기준을 걸면 정체로 끝난 판의 채택이 넓어져 게시본이
    # 바뀐다 — 신호를 바로잡는 일과 게시본을 바꾸는 일은 따로 판단한다.
    resolved_any = bool(baseline) and len(
        unresolved_findings(baseline, result.view, final=final_findings, near_identical=True)
    ) < len(baseline)
    # 회귀 판별자는 **core를 편집하는 레인에만** 건다. 번역 수리는 지적된 문자열을 통째로 다시
    # 옮기므로 그 안의 새 지적은 정의상 라운드 0 판에 없는 문자열이고, 그러면 이 판정이 무조건
    # 참이 되어 바로 위 해소 축을 그 자리에서 무력화한다(실측 재현: 라운드 0 지적을 1/1 해소했는데
    # 채택 거부). 재번역이 뜻을 망쳤는지는 문자열 존재로 가릴 수 없다 — 그 갈래는 채택하고
    # **게시본에 남은 지적을 사유로 낸다**(아래 standing).
    regressions = () if lane.translates else repair_regressions(final_findings, main.view)
    adoptable = result.stop_reason in (STOP_PASS, STOP_UNREPAIRABLE) or (
        (result.improved or resolved_any) and not regressions
    )
    if tool is not None and (seeded or (adoptable and result.rounds > 0)):
        repaired = tool.accepted_lane
    if quality_sink is not None:
        # ⚠️ 기록되는 지적은 **게시본을 설명해야** 한다. 수리본이 채택되면 마지막 라운드 판정이
        # 게시본 판정이지만, 채택되지 않으면 게시본은 원본이므로 **라운드 0 판정**을 남긴다 —
        # 마지막 라운드 지적은 버려진 수리본을 설명하는 것이라 검수자가 게시본 결함을 과소 본다.
        effective = result
        if repaired is None and result.review_log:
            effective = dc_replace(result, final_judgment=result.review_log[0])
        quality_sink.record_view_review(key, effective, content_id=prose_hash)
    # 라운드 0 지적 중 게시될 판에서 안 고쳐진 것. 수리본이 채택되지 않았으면 게시본이 곧 원본이라
    # **대조할 것이 없다** — 라운드 0이 바로 그 판을 보고 지적했으니 전부 안 고쳐진 것이다. 문자열
    # 대조를 그 경우까지 돌리면 심판이 본문을 글자 그대로 인용하지 않은 지적이 「사라졌다」로 읽혀
    # 검수자가 볼 기회를 잃는다.
    if repaired is None:
        unresolved = baseline
    else:
        # 라운드 0이 본 판을 함께 넘긴다 — 띄어쓰기·문장부호 자체를 지적받아 수리가 그 꼴을 고친 자리를
        # 공백을 무시한 비교가 「안 고쳐짐」으로 읽지 않도록, 지적받은 꼴이 게시본에 그대로인지를 본다.
        unresolved = unresolved_findings(
            baseline, repaired.view, final=final_findings, original=seeded_view
        )
        # 라운드 0에 없던 지적도 **게시본에 남아 있으면** 함께 낸다. 대장이 라운드 0만 대조하므로
        # 수리 뒤 처음 뜬 지적은 게시본에 그대로여도 사유가 「남은 지적 없음」이었다(실측 live9
        # 인물관계도 3화). 채택을 넓힌 만큼 이 자리가 그 대가를 받는다.
        unresolved += standing_findings(final_findings, repaired.view, already=unresolved)
    # 검수 신호는 **안 고쳐진 것이 남았을 때만** 켠다. 수리가 다 고쳤으면 원본과 다른 물건이어도
    # 검수자가 볼 것이 없고, 하나라도 남았으면 그 지적이 사유에 실려 무엇이 남았는지 보인다.
    # 종전엔 합격 종결이 무조건 신호를 껐다 — 수리를 돌아 합격한 뷰 13장 중 12장이 「볼 것 없음」
    # 으로 나갔고 그 안에 되돌아간 표기가 섞여 있었다.
    # 되돌림은 **채택된 수리본**에서만 게시본에 반영된다 — 반려된 수리본의 복원은 게시본과 무관하다.
    raw_restored = repaired is not None and bool(getattr(tool, "restored_raw", False))
    return _HarnessRun(
        result=result,
        needs_human=result.needs_human or bool(unresolved) or instruction_dropped,
        instruction_dropped=instruction_dropped,
        unresolved=unresolved,
        repaired=repaired,
        raw_restored=raw_restored,
        judge_ran=True,
        # 지문은 **게시될 판**의 것이다 — 기록되는 판정이 그 판을 설명하므로(위 `effective`), 다음 조립이
        # 같은 판을 다시 만들었을 때 같은 값이 나와야 승계가 선다.
        judge_digest=_digest(_recolored(repaired, recolor).view if repaired is not None else main.view),
        rubric=recipe_origin(judge_model, rubric),
        k_view=config.k_view,
        repair_translations=(
            _adopted_translations(
                tool,
                lane,
                repaired,
                origin=_translation_recipe(lane.localizer, repair=True),
            )
            if lane.translates
            else {}
        ),
        # 도구가 못 받은 지적 — 쌓기만 하고 읽는 곳이 없던 값이다. 검수 사유로 올려야
        # 「수리가 약하다」와 「수리 대상이 아니다」가 갈린다.
        unrouted=tuple(getattr(tool, "unrouted", ()) or ()),
        # 반려도 같은 이유로 올린다 — 수리 채택률이 낮은 이유가 「약해서」인지 「되돌려져서」인지
        # 기록에 없으면 다음 사람이 엉뚱한 데를 고친다.
        rejected=tuple(getattr(tool, "rejected", ()) or ()),
    )


def _instruction_dropped(tool: Any) -> bool:
    """검수자 지침의 전부 또는 일부가 게시본에 못 들어갔는가 — 칸 반려·레인 반려·고칠 칸 없음."""
    from pipeline.materialize.view_repair import REVIEWER_INSTRUCTION, instruction_leaf_rejected

    unrouted = tuple(getattr(tool, "unrouted", ()) or ())
    rejected = tuple(getattr(tool, "rejected", ()) or ())
    return (
        instruction_leaf_rejected(unrouted)
        or f"{REVIEWER_INSTRUCTION}::no_prose_leaf" in unrouted
        or any(mark.startswith(f"{REVIEWER_INSTRUCTION}:") for mark in rejected)
    )


def _judge_glossary(lane: LanePipeline, main: _LaneResult, view: Mapping[str, Any]) -> dict[str, str]:
    """심판에게 줄 확정 표기 — 번역 뷰는 원문·번역본이 부르는 행만(`judge_glossary_terms`).

    이름 행(`name_form_surfaces`)은 번역 입력 선별과 같은 이름 꼴 기준으로 고른다 — 원문이 보통 낱말로만
    쓴 「power」 뷰에 「Power => 파워」를 주면 심판이 소문자 서술구에 인물 표기를 요구한다.

    번역본은 심판이 실제로 보는 본문(`judge_view_body`)으로 대조한다 — 프로젝션이 심는 작품 표시명·회차명은
    TMDB 수집값이라 심판에게 주지 않으므로, 그 값에만 나오는 표기를 심판 맥락에 싣지 않는다.
    """
    rows = injectable_glossary(lane.glossary, lane.masked_surfaces)
    terms = glossary_injection_terms(rows)
    if not lane.translates or not terms:
        return terms
    source = main.source
    source_text = source if isinstance(source, str) else payload_text(source or {})
    return judge_glossary_terms(
        source_text, payload_text(judge_view_body(view)), terms, name_form_surfaces(rows)
    )


def _inherits_previous_judgment(
    previous: MaterializedView,
    *,
    digest: str,
    config: MaterializeConfig,
    previous_digest,
) -> bool:
    """직전 게시 판정을 그대로 물려받아도 되는가 — 판단 축은 **심판 입력 지문**이다.

    ⚠️ **실제 판정만 승계한다**: 직전 스탬프가 judge_unavailable이면 심판이 그 뷰를 보지 못했다는 뜻이라
    물려줄 판단이 없다 — 승계하면 인프라 장애 신호가 재물질화를 관통해 영구히 따라다닌다(실측: 쿼터 사고
    구간의 무판정이 이튿날 성공 잡 산출 전량에 판정 기록 0건인 채 물려졌다). 빈 값(구판·심판 미주입분)도
    같다 — 모르는 것을 판정으로 읽지 않고 재채점으로 돌린다.

    재수리 상한 소진(`k_reached`)으로 멈춘 판은 **상한을 올린 뒤에는** 물려받지 않는다 — 올린 상한이
    그 판의 뒤 라운드를 열어 줄 수 있다. 상한을 내렸으면 그대로 물려받는다(낮은 상한이 이미 게시된 판을
    틀리게 만들 수는 없다).

    지문이 없는 옛 판(정의 교체 이전)은 **게시본을 지금 입력으로 다시 잰다**(`previous_digest` — 루브릭·
    모델·세대 자리는 v1.2.0 운영 값): 이번 판의 지문과 같으면 심판이 같은 것을 다시 보는 셈이다. 옛 판의
    판정은 v1.2.0 운영 루브릭·모델로 내린 것이라 그 자리를 지금 값으로 채우면 루브릭 교체 뒤에도 옛
    판정이 승계된다. 번역 판은 원문(원어 판)이 그 판 이후 그대로일 때만 이 대조를 쓴다(`previous_digest`가
    None이면 대조하지 않는다) — 원문이 바뀌었으면 옛 판정이 본 원문이 지금 원문이 아니다.
    """
    if previous.harness_stop_reason not in JUDGED_VIEW_STOP_REASONS:
        return False
    if k_view_raised(previous, config):
        return False
    if previous.judge_input_digest:
        return previous.judge_input_digest == digest
    if previous_digest is None:
        return False
    published = previous.payload.get("view") if previous.payload else None
    if not isinstance(published, Mapping) or not view_has_judge_input(published):
        return False
    return previous_digest(published) == digest


def _legacy_prose_unchanged(
    previous: MaterializedView | None,
    components: InputHashComponents,
    *,
    key: ViewKey,
    render_prompts: RenderPrompts,
    model_identity,
) -> bool:
    """옛 판(지문 없음)의 프로즈 입력이 지금과 같은가 — 그 판에 적힌 프로즈 해시를 옛 산식으로 맞댄다."""
    if previous is None or previous.judge_input_digest or not previous.prose_input_hash:
        return False
    if not _legacy_applicable(key, render_prompts=render_prompts, model_identity=model_identity):
        return False
    return previous.prose_input_hash == legacy_prose_hash(
        components, _v120_identity(key, render_prompts=render_prompts, model_identity=model_identity)
    )


def k_view_raised(view: MaterializedView | None, config: MaterializeConfig) -> bool:
    """재수리 상한을 올린 뒤, 그 전 상한에 막혀 멈춘 판인가 — 상한 소진 판만 다시 만든다.

    상한은 입력 해시에 들지 않는다. 담으면 상한을 내리는 것만으로 전 뷰가 다시 채점되고(낮은 상한이 이미
    게시된 판을 틀리게 만들 수는 없는데도), 올릴 때는 정작 영향받는 판(상한 소진)만 다시 만들면 된다.
    옛 판은 v1.2.0 운영 상한으로 돈 것으로 읽는다.
    """
    return (
        view is not None
        and view.harness_stop_reason == STOP_K_REACHED
        and config.k_view > recorded_k_view(view.build_recipe)
    )


def generation_behind(
    view: MaterializedView | None, *, render_prompts: RenderPrompts, model_identity
) -> bool:
    """이 판이 지금보다 **낮은 산출 세대**로 만들어졌는가 — 세대를 올린 축을 쓰는 판만 참이다.

    세대를 올리면 입력 해시가 바뀌므로 판별이 닿는 판은 저절로 다시 만들어진다. 이 술어는 판별이 닿지
    않는 판(요청 구간 밖이고 다른 트리거도 없는 원어 판)을 계획에 올리는 데 쓴다 — 올린 세대가 그 축을
    쓰는 뷰 전량에 닿아야 「산출을 바꾸려는 변경」이 반쪽으로 끝나지 않는다. 기록이 없는 옛 판은 1세대다.
    """
    if view is None:
        return False
    recorded = (view.build_recipe or {}).get("generations") or {}
    if view.build_recipe:
        # 기록된 판 — 그 판이 실제로 태운 축만 본다(임계 미만 뷰·판정 없는 판은 그 축이 없다).
        return any(
            int(generation) != GENERATIONS[axis]
            for axis, generation in recorded.items()
            if axis in GENERATIONS
        )
    # 기록 없는 옛 판은 1세대이고, 어느 축을 태웠는지는 블록으로 가른다(넓은 쪽 — 재조립은 LLM이 없다).
    return any(
        GENERATIONS[axis] != 1
        for axis in _view_axes(view.key, render_prompts=render_prompts, model_identity=model_identity)
    )


def _recolored(lane: _LaneResult, recolor: Callable[[_LaneResult], None] | None) -> _LaneResult:
    """게시 전에 레인에 얹는 후처리(번역 관계도의 원어 색 상속)를 지문 앞에 건다(두 번 걸어도 같다)."""
    if recolor is not None:
        recolor(lane)
    return lane


def prose_body(payload: Mapping[str, Any]) -> dict[str, Any]:
    """게시본에서 **프로즈만** 남긴 값 — 데이터 전용 값(축 스탬프·프로젝션 문자열)을 뺀 본문·필러 오버레이.

    의미 누수 자문의 승계 대조가 쓴다: 자문 기록의 키(프로즈 해시)는 정의가 바뀌면 통째로 갈리는데,
    그때 게시본 전체를 맞대면 곡 링크·회차명 같은 데이터만 바뀐 판도 새 자문을 부른다(데이터 전용 변경은
    자문을 다시 부르지 않는다는 보장).
    """
    out: dict[str, Any] = {}
    view = payload.get("view") if payload else None
    if isinstance(view, Mapping):
        out["view"] = {k: v for k, v in judge_view_body(view).items() if has_prose_leaf(v)}
    overlay = (payload.get("filler_overlay") or {}).get("view") if payload else None
    if isinstance(overlay, Mapping):
        out["filler_overlay"] = {k: v for k, v in judge_view_body(overlay).items() if has_prose_leaf(v)}
    return out


def _repair_fallback(compaction: _Compaction) -> tuple[str, tuple[Any, ...]] | None:
    """재수리에 넘길 압축 폴백 재료 — (항목 배열 키, raw 항목). 압축 미적용이면 None.

    카드가 실리지 않은 뷰에 복원 도구를 달아 두면 정상 raw 배열을 '복원'이라며 갈아 끼울 수 있다 —
    도달 가능한 파괴 경로다. 그래서 실제로 대체가 일어난 뷰에만 준다.
    """
    if not compaction.applied:
        return None
    return compaction.array_key, compaction.raw_items


@dataclass(frozen=True)
class ViewPrefix:
    """뷰 하나의 **무LLM 프리픽스 산출** — fold·선별·2레인 core·resolve·gate①까지.

    조립(`assemble_view`)과 재물질화 판별(`prefix_input_hash`)이 **같은 함수로 같은 값**을 만든다.
    두 자리가 각자 계산하면 판별이 조립과 다른 것을 비교하게 되고, 그 순간 「stale 구조적 차단」이
    거짓이 된다(성분 구성이 한 함수여야 하는 것과 같은 이유).

    ⚠️ `main`·`overlay`는 **압축 카드 대체 이전** 값이다. 압축은 LLM 콜이라 프리픽스가 돌 수 없고,
    카드 내용은 무LLM으로 계산되는 재사용 키(`compaction_ref`)가 대신 식별한다. 조립은 `main_core`에
    카드를 얹은 뒤 레인을 다시 태우므로, 여기 `main`은 **해시용 산출**이지 게시 경로가 아니다.
    """

    folded: Any
    selection: ItemSelection
    main_core: dict[str, Any]
    main_targets: tuple[CardTarget, ...]
    main: GatedCore
    overlay_core: dict[str, Any] | None = None
    overlay_targets: tuple[CardTarget, ...] = ()
    overlay: GatedCore | None = None
    compaction_ref: tuple[str, str, str] | None = None
    # 지금 카드를 만들면 찍을 버전(`card_version`). 참조 둘째 값과 다를 수 있다 — 참조는 **저장 행의
    # 버전**을 담으므로 옛 산식으로 찍힌 카드를 싣는 동안에는 옛 값이다. 해시 성분이 아니다.
    compaction_version: str = ""
    # 지금 버전으로 카드가 폐기된 횟수(폐기 기록 행에서 온다) — 재시도 상한 판정의 재료. 해시 성분이 아니다.
    compaction_discards: int = 0
    # v1.2.0 산식이 냈을 압축 참조 — 옛 정의의 해시(`legacy_input_hash`)를 낼 때만 쓴다.
    legacy_compaction_ref: tuple[str, str, str] | None = None
    # 실을 카드가 v1.2.0 운영 산식으로 찍힌 행인가 — 제조 기록의 카드 출처(해시 성분 아님).
    compaction_card_v120: bool = False
    # gate①·②가 함께 보는 마스킹 표면 표(정책 다표면 + union 과차단 백스톱). gate②는 이 표를 레인
    # core로 좁혀 쓰므로, 프리픽스 산출을 성분으로 읽으려면 좁히기 전 표가 함께 와야 한다.
    masked_surfaces: Any = None


def build_prefix(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
    folded: Any = None,
    selection: ItemSelection | None = None,
    resolver: Resolver | None = None,
    masked_surfaces: Any = None,
    ctx: Any = None,
    summaries: Sequence[Any] | None = None,
) -> ViewPrefix:
    """무LLM 프리픽스 실행 — 상류 읽기 + fold + 선별 + 2레인 core + resolve + gate①.

    조립은 이미 만들어 둔 값(fold·선별·레인 재료)을 넘겨 재계산을 피하고, 판별은 아무것도 안 넘겨
    스스로 다 만든다. 어느 쪽이든 **산출은 같다** — 그것이 이 함수가 하나인 이유다.
    """
    anime_id, boundary_n, block = key.anime_id, key.boundary_n, key.block_type
    limits = ViewLimits.from_config(config)
    arcs = repo.filler_arcs(anime_id)
    if folded is None or selection is None:
        deltas = repo.active_deltas(anime_id, block)
        folded = fold(
            deltas,
            boundary_n=boundary_n,
            block=block,
            strengthen_cap=config.strengthen_merge_cap,
            battle_open_window=config.battle_open_window_episodes,
            filler_arcs=arcs,
        )
        selection = _select_ordered(
            folded,
            policy=BLOCK_POLICIES[block],
            block=block,
            boundary_n=boundary_n,
            config=config,
            usage=_usage_marks(repo, anime_id, block),
            presence=_ability_presence(repo, anime_id, block, config),
            known=_ability_known_users(repo, anime_id, block, config),
        )
    if summaries is None:
        summaries = repo.summaries(anime_id)
    policy_rows = repo.name_policy(anime_id)
    if resolver is None or masked_surfaces is None or ctx is None:
        names = repo.entity_names(anime_id, key.lang)
        glossary = view_glossary(repo, config, anime_id, key.lang, policy_rows=policy_rows)
        resolver = Resolver(
            boundary_n=boundary_n,
            lang=key.lang,
            names=names,
            assets=repo.assets(anime_id),
            cast_gate=cast_gate_for(repo, anime_id, config),
        )
        masked_surfaces = view_masked_surfaces(
            repo, config, anime_id, boundary_n, policy_rows=policy_rows, names=names, glossary=glossary
        )
        ctx = repo.projection_context(key)

    gate_args = {"block": block, "resolver": resolver, "masked_surfaces": masked_surfaces}
    core_args = {
        "block": block,
        "boundary_n": boundary_n,
        "ctx": ctx,
        "summaries": summaries,
        "anime_id": anime_id,
        "limits": limits,
        "recent_window": config.relevance_recent_window,
    }
    # 시작 회차 집합은 **레인마다 다르다**. 캐논 카드가 필러 회차를 시작으로 가리키면 독자에게는
    # 보여준 적 없는 회차부터 시작한 것으로 나타나고, 반대로 오버레이(필러 배지) 카드에 캐논 모수를
    # 주면 그 카드의 시작 회차가 비거나 캐논 회차를 가리킨다 — 자격이 다르므로 집합도 둘이다.
    main_core, main_targets = _lane_core(
        selection, **core_args, first_ordinals=folded.canon_first, runs=folded.canon_runs
    )
    overlay_core: dict[str, Any] | None = None
    overlay_targets: tuple[CardTarget, ...] = ()
    overlay_gated: GatedCore | None = None
    if folded.overlay:
        overlay_core, overlay_targets = _lane_core(
            whole_selection(folded.overlay),
            **core_args,
            first_ordinals=folded.overlay_first,
            runs=folded.overlay_runs,
            path_prefix=OVERLAY_PATH_PREFIX,
        )
        overlay_gated = gate_prefix(overlay_core, **gate_args)
    array_key = PROSE_ITEM_KEYS.get(block)
    compaction_ref, compaction_version, compaction_discards, legacy_compaction_ref = _compaction_plan(
        key,
        selection,
        main_core.get(array_key) if array_key is not None else None,
        limits=limits,
        policy_rows=policy_rows,
        summaries=summaries,
    )
    return ViewPrefix(
        folded=folded,
        selection=selection,
        main_core=main_core,
        main_targets=main_targets,
        main=gate_prefix(main_core, **gate_args),
        overlay_core=overlay_core,
        overlay_targets=overlay_targets,
        overlay=overlay_gated,
        masked_surfaces=masked_surfaces,
        compaction_ref=compaction_ref,
        compaction_version=compaction_version,
        compaction_discards=compaction_discards,
        legacy_compaction_ref=legacy_compaction_ref,
        # 받아들인 행의 버전이 지금 버전과 다르면 옛 운영 산식으로 받아들인 행이다(그 두 갈래뿐이다).
        compaction_card_v120=compaction_ref is not None
        and card_present(compaction_ref)
        and compaction_ref[1] != compaction_version,
    )


@dataclass(frozen=True)
class PrefixPass1:
    """판별 ② 1패스 산출 — 값싼 축의 지문 + 패스2가 이어 쓸 중간 산출.

    중간 산출을 함께 들고 있는 것이 이 타입의 존재 이유다: 지문이 같아 패스2로 넘어갈 때 fold와
    선별을 다시 돌면 두 패스로 나눈 이득이 그대로 사라진다.
    """

    digest: str
    folded: Any
    selection: ItemSelection
    summaries: Sequence[Any]
    # 옛 정의(v1.2.0)의 같은 지문 — 정의 교체 이전에 찍힌 행을 알아본다. 빈 값 = 옛 정의를 받지 않는 뷰
    # (그 뷰가 쓰는 축의 세대가 이미 올라갔다).
    legacy_digest: str = ""

    @property
    def accepted(self) -> tuple[str, ...]:
        """저장 지문이 이 중 하나면 「아직 모른다」(패스2로) — 아니면 재생성으로 갈린다."""
        return (self.digest, self.legacy_digest) if self.legacy_digest else (self.digest,)


def prefix_pass1(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
) -> PrefixPass1:
    """판별 ②의 **1패스** — 선별 서명·압축 카드 행·산출 세대·계약 버전만으로 낸 지문.

    core를 만들지 않는다: 이름·글로서리·자산 읽기도, resolve도, gate①도 타지 않는다. 증분의 지배적인
    경우(「이 뷰에 새 delta가 들어왔다」)는 선별 서명 하나로 답이 정해지므로, 그 경우를 여기서 끝내는
    것이 판별 비용의 대부분이다. delta 식별자가 본문 해시를 물고 있어 **교정도 같은 축**에서 잡힌다.

    ⚠️ 지문이 같다는 것은 「아직 모른다」이지 「안 바뀌었다」가 아니다. 마스킹·표기 치환·신호는 선별과
    무관하게 움직이고(정책 강화·표기 교정) 이 패스가 그 축을 안 본다 — 결론은 **한쪽 방향으로만**
    낸다(다르면 재생성, 같으면 패스2). 반대로 쓰면 정책 교정이 뷰에 영영 도달하지 못한다.
    """
    anime_id, boundary_n, block = key.anime_id, key.boundary_n, key.block_type
    deltas = repo.active_deltas(anime_id, block)
    folded = fold(
        deltas,
        boundary_n=boundary_n,
        block=block,
        strengthen_cap=config.strengthen_merge_cap,
        battle_open_window=config.battle_open_window_episodes,
        filler_arcs=repo.filler_arcs(anime_id),
    )
    selection = _select_ordered(
        folded,
        policy=BLOCK_POLICIES[block],
        block=block,
        boundary_n=boundary_n,
        config=config,
        usage=_usage_marks(repo, anime_id, block),
        presence=_ability_presence(repo, anime_id, block, config),
        known=_ability_known_users(repo, anime_id, block, config),
    )
    # 요약 행은 여기서 한 번 읽어 두 자리가 나눠 쓴다 — 카드 참조가 실재 본문 지문까지 담게 되면서
    # 1패스도 이 목록을 본다(패스2가 다시 읽으면 후보마다 작품 전량 조회가 두 번씩 돈다).
    summaries = repo.summaries(anime_id)
    limits = ViewLimits.from_config(config)
    marker = _pass1_compaction_marker(key, selection, limits=limits, summaries=summaries)
    legacy_digest = ""
    if _legacy_applicable(
        key, render_prompts=render_prompts, model_identity=model_identity, compacts=marker is not None
    ):
        legacy_digest = v120_pass1_digest(
            key,
            selection=selection,
            compaction_ref=_v120_pass1_compaction_marker(
                key,
                selection,
                limits=limits,
                policy_rows=repo.name_policy(anime_id),
                summaries=summaries,
            ),
            render_prompts=render_prompts,
            model_identity=model_identity,
        )
    return PrefixPass1(
        digest=pass1_digest(
            key,
            selection=selection,
            compaction_ref=marker,
            render_prompts=render_prompts,
            model_identity=model_identity,
        ),
        folded=folded,
        selection=selection,
        summaries=summaries,
        legacy_digest=legacy_digest,
    )


def pass1_digest(
    key: ViewKey,
    *,
    selection: ItemSelection,
    compaction_ref: tuple[str, ...] | None,
    render_prompts: RenderPrompts,
    model_identity: tuple[tuple[str, str], ...],
) -> str:
    """1패스 지문의 **단일 정의** — 조립(기록)과 판별(비교)이 같은 함수를 쓴다.

    둘이 갈라지면 매 잡 전 후보가 「패스1 불일치」로 떨어져 분할이 비용만 남긴다(그리고 그 사실이
    산출에는 안 보인다 — 결과는 여전히 맞다).
    """
    return input_hash(
        {
            "selection": list(selection.signature),
            "compaction_ref": list(compaction_ref) if compaction_ref else [_ABSENT],
            "output_generations": list(
                _output_generations_component(
                    key,
                    render_prompts=render_prompts,
                    model_identity=model_identity,
                    compacts=compaction_ref is not None,
                )
            ),
            "contract_version": schema_content_hash(key.block_type),
        }
    )


def v120_pass1_digest(
    key: ViewKey,
    *,
    selection: ItemSelection,
    compaction_ref: tuple[str, ...] | None,
    render_prompts: RenderPrompts,
    model_identity: tuple[tuple[str, str], ...],
) -> str:
    """v1.2.0 정의의 1패스 지문 — 그 시절 산식 그대로(제조법 자리는 v1.2.0 운영 값)."""
    legacy = _v120_identity(key, render_prompts=render_prompts, model_identity=model_identity)
    return input_hash(
        {
            "selection": list(selection.signature),
            "compaction_ref": list(compaction_ref) if compaction_ref else [_ABSENT],
            "localize_identity": list(legacy.localize_identity),
            "judge_identity": list(legacy.judge_identity),
            "contract_version": schema_content_hash(key.block_type),
        }
    )


def prefix_components(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
    pass1: PrefixPass1 | None = None,
    prefix: ViewPrefix | None = None,
) -> InputHashComponents:
    """상류 읽기만으로 성분 전량 구성 — 조립을 돌리지 않는 자리(판별·진단)의 단일 입구.

    조립은 이미 읽어 둔 값을 넘겨 재계산을 피하므로 자기 호출을 따로 갖는다. 그 밖의 자리가 각자
    인자를 맞춰 부르면 성분 하나가 늘 때마다 조용히 갈라진다 — 그래서 여기 하나로 모은다.

    `pass1`을 받으면 그 패스가 이미 만든 fold·선별·요약을 이어 쓴다(2패스 판별의 두 번째 패스).
    `prefix`를 받으면 프리픽스 실행 자체를 건너뛴다 — 호출자가 같은 프리픽스로 다른 판정(카드
    결손)까지 내려야 할 때 두 번 만들지 않기 위한 입구다(산출은 같다 — 같은 함수가 만든다).
    """
    anime_id, lang = key.anime_id, key.lang
    if prefix is None:
        prefix = build_prefix(
            key,
            repo=repo,
            config=config,
            model_identity=model_identity,
            render_prompts=render_prompts,
            folded=pass1.folded if pass1 is not None else None,
            selection=pass1.selection if pass1 is not None else None,
            summaries=pass1.summaries if pass1 is not None else None,
        )
    # 판별도 조립과 **같은 행**을 근거로 좁힌다. 조립이 읽는 직전 게시본은 아직 자기 자신을
    # 덮어쓰기 전이고 판별은 그 쓰기보다 앞이라, 두 자리가 보는 값이 같다.
    previous = repo.get_view(key)
    glossary = view_glossary(repo, config, anime_id, lang)
    grounded_entities = grounded_glossary_entities(
        prefix,
        glossary=glossary,
        previous_text=payload_text(previous.payload) if previous is not None else "",
        stored=previous.prefix_grounded_entities if previous is not None else (),
        previous_retired_only=True,
    )
    # 표면 축은 **행에 적힌 값 그대로**다(조립이 해시에 넣은 값). 여기서 게시본을 다시 재면 조립이
    # 못 본 표면이 섞여 해시가 어긋나고, 안 변한 뷰가 전부 스테일로 잡힌다.
    term_surfaces = previous.prefix_grounded_surfaces if previous is not None else ()
    return _build_components(
        folded_deltas=rendered_deltas(
            prefix, block=key.block_type, cast_gate=cast_gate_for(repo, anime_id, config)
        ),
        glossary=glossary,
        ctx=repo.projection_context(key),
        policy_rows=repo.name_policy(anime_id),
        song_rows=repo.song_links(anime_id),
        key=key,
        model_identity=model_identity,
        render_prompts=render_prompts,
        config=config,
        prefix=prefix,
        grounded_entities=grounded_entities,
        term_surfaces=term_surfaces,
    )


def prefix_input_hash(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
    pass1: PrefixPass1 | None = None,
    prefix: ViewPrefix | None = None,
) -> str:
    """재물질화 2단계 판별 ②의 **무LLM 프리픽스** 재계산 입력 해시(지금 정의).

    localize·심판·프로젝션을 돌리지 않고 상류 읽기 + `build_prefix`(fold·선별·2레인 core·resolve·
    gate①)만으로 입력 해시를 낸다. 프리픽스와 성분 구성 **둘 다 조립과 같은 함수**를 써서 비교 대상
    해시와 구조적으로 정합한다 — 어느 한쪽이 갈라지면 판별 자체가 거짓이 된다.

    저장 해시와 비교하는 자리는 이 값 하나가 아니라 `prefix_hashes`(옛 정의 값 포함)를 쓴다.
    """
    return prefix_hashes(
        key,
        repo=repo,
        config=config,
        model_identity=model_identity,
        render_prompts=render_prompts,
        pass1=pass1,
        prefix=prefix,
    )[0]


def prefix_hashes(
    key: ViewKey,
    *,
    repo: MaterializeRepository,
    config: MaterializeConfig,
    model_identity: tuple[tuple[str, str], ...],
    render_prompts: RenderPrompts,
    pass1: PrefixPass1 | None = None,
    prefix: ViewPrefix | None = None,
) -> tuple[str, ...]:
    """저장 해시가 이 중 하나면 「그 입력 그대로」 — (지금 정의 값[, v1.2.0 정의 값]).

    정의 교체 이전에 찍힌 행은 옛 산식으로 알아본다. 그래서 교체 자체는 어떤 뷰도 다시 만들지 않는다 —
    옛 행은 내용이 실제로 바뀔 때 다시 만들어지고, 그때부터 지금 정의로 찍힌다. 옛 산식의 제조법 자리는
    v1.2.0 운영 값으로 채우므로(`_v120_identity`), 이후 제조법이 바뀌어도 옛 행이 흔들리지 않는다.
    """
    if prefix is None:
        prefix = build_prefix(
            key,
            repo=repo,
            config=config,
            model_identity=model_identity,
            render_prompts=render_prompts,
            folded=pass1.folded if pass1 is not None else None,
            selection=pass1.selection if pass1 is not None else None,
            summaries=pass1.summaries if pass1 is not None else None,
        )
    components = prefix_components(
        key,
        repo=repo,
        config=config,
        model_identity=model_identity,
        render_prompts=render_prompts,
        prefix=prefix,
    )
    current = compute_input_hash(components)
    if not _legacy_applicable(
        key,
        render_prompts=render_prompts,
        model_identity=model_identity,
        compacts=prefix.compaction_ref is not None,
    ):
        return (current,)
    legacy = legacy_input_hash(
        components,
        _v120_identity(
            key,
            render_prompts=render_prompts,
            model_identity=model_identity,
            compaction_ref=prefix.legacy_compaction_ref,
        ),
    )
    return (current, legacy)


def card_expected_but_absent(key: ViewKey, prefix: ViewPrefix, *, config: MaterializeConfig) -> bool:
    """이 프리픽스가 **카드를 실어야 하는데 못 싣고 있는가** — 재시도 판정의 축.

    카드 생산의 전제(원어 뷰·압축 대상 블록·항목 수 임계·그룹 축 성립)를 생산 단계(`_ensure_
    compaction_card`)와 같은 술어로 되짚는다. 전제가 다 서는데 그 버전의 카드가 없다는 것은 앞 런의
    생산이 폐기(형태·길이)되었거나 전송에 실패했다는 뜻이다.

    생산 실패는 입력 해시를 바꾸지 않는다 — 카드 부재 표식이 해시 성분이고 그 값은 런마다 같다.
    그래서 종전에는 한 번 폐기된 카드가 다음 런에서 「같은 해시의 산출물」로 스킵돼 영영 재시도되지
    않았다(실측: 진격의 거인 33유닛이 8-31 런의 폐기 상태 그대로 굳었다). 압축 비대상(항목 수 미달·
    그룹 없음)은 카드가 없는 것이 정상이라 여기 걸리지 않는다 — 걸리면 매 런 재조립이 된다.

    같은 버전으로 폐기가 `CARD_DISCARD_RETRY_LIMIT`번 쌓인 뷰는 여기 걸리지 않는다 — 입력 탓으로 매번
    폐기되는 카드를 잡마다 다시 만들지 않는다. 입력이 바뀌면 새 버전이라 다시 걸린다.
    """
    ref = prefix.compaction_ref
    if key.lang != SOURCE_LANG or ref is None or card_present(ref):
        return False
    if prefix.compaction_discards >= CARD_DISCARD_RETRY_LIMIT:
        return False
    array_key = PROSE_ITEM_KEYS.get(key.block_type)
    items = prefix.main_core.get(array_key) if array_key is not None else None
    limits = ViewLimits.from_config(config)
    if not isinstance(items, list) or len(items) < limits.compaction_min_items:
        return False
    return bool(
        _compaction_item_groups(key.block_type, items, selection=prefix.selection, limits=limits)
    )



@dataclass(frozen=True)
class _LaneResult:
    """한 레인 조립 산출 — 뷰 + 격리 판정 재료 + 마스킹 관측 재료.

    `masked_surfaces` = gate①·② 마스킹 표면 합집합(뷰 행 관측 스탬프의 「마스킹된 표면 목록」 성분).
    건수는 여기서 세지 않는다 — 게시본(두 레인 합산 payload)에 남은 토큰을 최종 단계에서 센다.

    `core` = **게이트 앞 core**(resolve 적용 후·gate① 이전). 뷰층 재수리가 여기서 다시 출발해
    `run_lane`을 통째로 재실행하므로, 수리본도 gate①→localize→gate②→project를 **구조적으로**
    다시 탄다(게이트 우회 경로 없음).
    """

    view: dict[str, Any]
    ok: bool
    masking_fallback: bool
    errors: tuple[str, ...]
    oversize: bool
    # 번역 실패 사유(예외 종류·머리말) — 실패가 draft 유지로 흡수되는 자리라 왜인지가 남아야 한다.
    failure_reasons: tuple[str, ...] = ()
    masked_surfaces: tuple[str, ...] = ()
    core: dict[str, Any] = field(default_factory=dict)
    # (원문, **게시본 문자열**) 대응 — 수리가 심판의 인용을 원문으로 되돌리는 축. 심판이 보는 것은
    # 레인 끝의 값이라, 중간 단계 값으로 맞대면 그 단계 뒤에 일어난 변화가 든 문장이 전부 어긋난다:
    # 번역 캐시는 정본 치환 전이고 번역 산출은 gate②(마스킹·표기 일관성) 전이다. 그래서 이 값은
    # 두 단계를 다 지난 뒤의 문자열이다.
    rendered: tuple[tuple[str, str], ...] = ()
    # localize 보호 표면(resolve가 심은 **권위 표시명**). 재수리 재실행은 이 값을 승계해야 한다 —
    # resolve는 이미 resolve된 core에서 표시명을 다시 **반환하지 않으므로**(entityId가 제거돼 있다),
    # 승계 없이 재실행하면 보호 집합이 비어 공식 인물명·능력 사용자명이 번역기로 들어간다.
    protected: tuple[str, ...] = ()
    # 현지화 정본 규율의 관측(ko 레인만) — 게시 판정에는 들어가지 않고 사유 행으로만 나간다.
    # 레인 결과에 실어 나르지 않으면 산출된 자리에서 사라진다(종전 상태).
    canon: CanonSignals = field(default_factory=CanonSignals)
    # resolve 이전 core(수리 반영분 포함) — EN-first 번역 원천. `GatedCore.source`를 그대로 나른다.
    source: dict[str, Any] = field(default_factory=dict)
    # `source` → 게시본 항목 자리 이동(`GatedCore.moves`를 그대로 나른다). 수리 재실행도 `source`에서
    # 다시 출발하므로 채택된 레인의 값이 곧 게시본의 대응이다.
    moves: Mapping[str, str | None] = field(default_factory=dict)


@dataclass
class RetranslationMemo:
    """뷰 빌드 한 번 동안의 「이미 재번역한 원문」 메모 — 수리 라운드·오버레이 레인을 가로지른다.

    레인은 한 뷰 빌드 안에서 여러 번 다시 돈다(메인·오버레이·하네스 수리 라운드). 메모가 없으면 재번역
    뒤에도 누출이 남은 문자열이 매 실행마다 재번역 콜을 다시 낸다. `clean`은 재번역으로 누출이 사라진
    번역(공유 캐시에 못 쓴 것 포함 — 이 빌드 안에서는 이것을 쓴다), `residual`은 재번역 뒤에도 남은
    원문 → 한국어 표면(다시 부르지 않고 바로 가린다).
    """

    clean: dict[str, str] = field(default_factory=dict)
    # 재번역이 갈아 끼운 누출 번역(원문 → 그 번역) — 캐시에 이 값이 그대로 있을 때만 메모 번역을 대신 낸다.
    replaced: dict[str, str] = field(default_factory=dict)
    residual: dict[str, tuple[str, ...]] = field(default_factory=dict)
    # 이 빌드에서 이미 재번역을 시도한 원문 — 다시 누출이 나와도 콜 없이 잔존으로 돌린다.
    attempted: set[str] = field(default_factory=set)
    # 재번역이 낸 번역(원문 → 그 번역, 누출이 남았든 아니든) — 원문 낱말 해제는 지금 번역이 이 값일 때만 건다.
    retried: dict[str, str] = field(default_factory=dict)
    calls: int = 0


@dataclass(frozen=True)
class LanePipeline:
    """레인 파이프라인(resolve→gate①→localize→gate②→project) 재실행 재료 묶음.

    조립 1회와 **재수리 재실행이 같은 함수**(`run_lane`)를 타게 하려고 인자를 한 값으로 묶는다 —
    재수리가 자기 경로를 따로 조립하면 게이트 순서·마스킹 표면이 갈릴 수 있다(우회 경로 신설).
    """

    block: str
    boundary_n: int
    lang: str
    resolver: Resolver
    ctx: Any
    glossary: Any
    masked_surfaces: Any
    localizer: Localizer
    # 어드민이 무른 등재의 (원어 표면, 한국어 표기) — 캐시에 굳은 등재 시절 번역을 가려낸다(주입
    # 맵에는 안 온다). 기본값은 빈 집합 = 무른 등재가 없는 상태.
    withdrawn_notations: frozenset[tuple[str, str]] = frozenset()
    # 인물 행이 예전에 달았던 기계 표기 — 캐시에 굳은 옛 표기 번역을 가려낸다(`RetiredNotation`).
    retired_notations: tuple[RetiredNotation, ...] = ()
    cache: TranslationCache | None = None
    # 수리 라운드가 싣는 직전 심판 지적 — **(지적된 문자열, 고칠 방향)** 쌍이다. 지적은 그 문자열을
    # 옮길 때만 실린다(전 문자열에 실으면 멀쩡한 콜의 프롬프트까지 길어져 타임아웃이 난다).
    # 첫 조립은 비어 있다 — 지적이 아직 없다.
    repair_notes: tuple[tuple[str, str], ...] = ()
    song_links: SongLinkIndex | None = None
    # 검수자 수리 지침(재생성형 명령이 예약에 실어 온 값) — 번역기가 이 뷰의 문자열 전부에 받는
    # 방향 지시. 심판 지적(`repair_notes`)과 슬롯을 가른다: 지적은 문자열 하나에 걸린 지목이고
    # 지침은 뷰 전체에 걸린 방향이라, 수리 라운드가 지적을 갈아 끼워도 이 값은 그대로 따라간다.
    instruction: str = ""
    # N 이하 원천 한 벌 — 번역이 원천 서술을 미공개 고유명으로 옮겼는지 보는 재료(`translation_name_leaks`).
    # None이면 그 검사가 꺼진다(픽스처·원천 미배선).
    name_source: SourceUpto | None = field(default=None, compare=False, repr=False)
    # 뷰 빌드 한 번 동안의 재번역 메모 — `dc_replace`로 갈라진 수리 라운드 레인도 같은 객체를 공유한다.
    retranslation_memo: RetranslationMemo = field(
        default_factory=RetranslationMemo, compare=False, repr=False
    )

    @property
    def translates(self) -> bool:
        """이 레인에 번역기가 도는가 — 원어 레인은 localize 자체를 건너뛴다.

        판별을 속성으로 낸 이유는 **읽는 곳이 여럿**이기 때문이다: 레인 실행이 localize를 걸지 말지
        정하는 자리와, 수리가 번역 축 지적을 재번역으로 보낼지 정하는 자리다. 조건이 두 벌이면
        원어 뷰의 번역 지적이 돌릴 번역기도 없이 재번역으로 라우팅돼 산출이 글자 그대로 돌아오고,
        그 라운드가 통째로 정체가 된다(실측: 영문 추론 보드 2판). 입력 해시도 같은 판별식을 쓴다.
        """
        return translates_lang(self.lang)


@dataclass(frozen=True)
class GatedCore:
    """번역 직전까지의 결정적 산출 — resolve된 core · gate① 적용 payload · 보호 표면.

    **이 값이 이 뷰의 LLM 입력 전부다.** 같은 `GatedCore`면 번역·심판이 보는 문자열이 같고, 뒤따르는
    gate②·프로젝션도 같은 입력을 받는다 — 그래서 재물질화 판별의 정확한 축이 여기다(입력 해시 성분이
    상류 원천 행을 추측으로 좁히던 자리를 이 산출이 대신한다).

    `core` = resolve 적용 후·gate① **이전** 값이다. gate②가 「원문에 근거가 있는 이름」을 이 좌표에서
    묻기 때문에(gate① 뒤를 보면 이미 가려진 이름이 근거를 잃는다) 두 값을 함께 들고 다닌다.
    """

    core: dict[str, Any]
    gate1: Gate1Result
    protected: tuple[str, ...]
    # **resolve 이전** core(들어온 값의 사본). EN-first의 번역 원천이 이 값이다 — `core`는 resolve가
    # 엔티티 참조를 표시명으로 치환한 뒤라 다른 언어의 표시명을 다시 세울 수 없다(비가역). 수리도
    # 이 값을 편집 기반으로 삼아, 수리 반영분이 번역 원천에 그대로 실린다.
    source: dict[str, Any] = field(default_factory=dict)
    # resolve가 적은 항목 자리 이동 {`source` 경로: `core` 경로 | None(드롭)} — 카드 지목 좌표는
    # `source` 좌표로 수거되므로 게시본 좌표로 옮길 때 이 대응을 탄다(`card_target.remap_targets`).
    moves: Mapping[str, str | None] = field(default_factory=dict)

    @property
    def payload(self) -> Mapping[str, Any]:
        """번역기·심판이 받는 값 — gate① 적용 후 payload."""
        return self.gate1.payload


def gate_prefix(
    core: dict[str, Any],
    *,
    block: str,
    resolver: Resolver,
    masked_surfaces: Any,
    inherited_protected: Sequence[str] = (),
) -> GatedCore:
    """core → resolve → gate① (LLM 0·부수효과 0·결정적).

    조립과 **재물질화 판별이 같은 함수를 쓴다** — 두 자리가 각자 resolve·마스킹을 돌면 판별이
    조립과 다른 값을 비교하게 되고, 그 순간 판별 자체가 거짓이 된다.
    """
    source = copy.deepcopy(core)
    core = copy.deepcopy(core)

    # resolve(gate 이전) — entityId → reveal ≤ N 표시명·이미지(character-graph 인물·ability-table
    # 사용자). resolve된 이름은 localize 보호 대상(권위 표기 — 번역 변형 금지)이나, gate는
    # 통과시켜 union 과차단분을 마스킹한다. 재실행 시에도 멱등이다(같은 entityId → 같은 표시명).
    resolved_surfaces: set[str] = set(inherited_protected)
    moves: dict[str, str | None] = {}
    if block == BLOCK_CHARACTER_GRAPH:
        resolved_surfaces |= resolve_characters(core, resolver, moves=moves)
    elif block == BLOCK_ABILITY_TABLE:
        resolved_surfaces |= resolve_ability_users(core, resolver, moves=moves)

    # gate①(번역 전) — 미래 이름 접힘-인식 마스킹(resolve된 이름 포함 — union 권위). 계약이 값 모양을
    # 묶은 기계 필드(이미지 객체 키·색·열거)는 이름이 아니라 훑지 않는다 — 키 안의 엔티티 슬러그가
    # 이름으로 잡혀 이미지 경로가 깨졌다. 이미지 노출 여부는 resolve가 자산 공개 회차로 이미 정한다. 키의
    # 슬러그는 출연 목록 전체 이름이라 성이 아직 공개 전인 회차(팔코 60화의 「falco-grice」)에도 실리지만,
    # 화면에 보이지 않는 주소라 가리지 않는다.
    g1 = apply_gate1(
        core, masked_surfaces=masked_surfaces, skip_paths=machine_paths(block)
    )
    if block == BLOCK_CHARACTER_GRAPH:
        cleared, changed = clear_masked_name_fields(g1.payload)
        if changed:
            g1 = Gate1Result(
                payload=cleared, passed=g1.passed, masked_surfaces=g1.masked_surfaces
            )
    return GatedCore(
        core=core,
        gate1=g1,
        protected=tuple(sorted(resolved_surfaces)),
        source=source,
        moves=moves,
    )


def machine_paths(block: str) -> frozenset[str]:
    """게이트가 훑지 않는 기계 필드 — 계약이 열거·상수·정규식으로 값 모양을 묶은 경로와, 카탈로그
    원문 그대로 나가야 하는 블록의 번역 제외 경로.

    번역 제외 경로 전체(`non_translatable_paths`)를 모든 블록에 쓰지 않는다: 거기엔 인물 표시명
    (`characters.name`)·관계 대상 이름처럼 가려야 하는 이름 필드가 들어 있다.

    삽입곡은 다르다. 곡명·가수·종류·링크는 전부 카탈로그 값이라 글로서리 표기 통일도, 이름 가림도
    걸면 안 된다. 번역기만 피하고 게이트를 타면 사건명 용어 행(「Rumbling → 땅울림」)이 곡명
    「The Rumbling」을 「The 땅울림」으로 바꾸고, 그 제목으로 검색 링크가 만들어져 원곡을 못 찾는다
    (진격거 한국어 76~94화 실측). 가릴 이유도 없다 — 뷰는 그 회차가 방영 범위에 든 곡만 싣고, 곡명은
    그 회차 크레딧에 이미 나온 공개 정보다.
    """
    declared = schema_declared_code_owned_paths(block)
    if block == BLOCK_MUSIC_RELEASES:
        return declared | non_translatable_paths(block)
    return declared


class _MemoCache(TranslationCache):
    """공유 캐시 앞에 이 빌드의 재번역 메모를 얹은 보기 — 쓰기는 아래 캐시로(LLM 0).

    메모 번역은 **아래 캐시가 갈아 끼운 누출 번역을 그대로 들고 있을 때만** 낸다. 수리 라운드가 심판
    지적으로 그 원문을 캐시에서 비웠거나(재번역 지목) 다른 번역을 넣었으면 그쪽이 이긴다 — 메모가 수리
    라운드의 재번역을 가로막지 않게.
    """

    def __init__(self, base: TranslationCache, memo: RetranslationMemo) -> None:
        super().__init__(entries={})
        self._base = base
        self._memo = memo

    def get(self, source: str) -> str | None:
        current = self._base.get(source)
        if source in self._memo.clean and current == self._memo.replaced.get(source):
            return self._memo.clean[source]
        return current

    def put(self, source: str, translated: str) -> None:
        self._base.put(source, translated)


class _StagingCache(TranslationCache):
    """지목한 원문만 캐시를 건너뛰고 **그 새 번역은 따로 받아 두는** 보기 — 나머지는 공유 캐시 그대로.

    재번역 결과를 곧장 공유 캐시에 쓰지 않는다. 누출이 남은 번역을 쓰면 같은 원문을 쓰는 모든 뷰가 그
    누출을 물려받는다. 원천 이름의 라틴 변형이 든 원문의 서술형 번역을 쓰면 공개 뒤 경계도 이름 없는
    번역을 물려받는다. 그래서 호출자가 판정한 뒤 옳은 것만 옮긴다.
    """

    def __init__(self, base: TranslationCache, bypass: frozenset[str]) -> None:
        super().__init__(entries={})
        self._base = base
        self._bypass = bypass
        self.staged: dict[str, str] = {}

    def get(self, source: str) -> str | None:
        return None if source in self._bypass else self._base.get(source)

    def put(self, source: str, translated: str) -> None:
        if source in self._bypass:
            self.staged[source] = translated
        else:
            self._base.put(source, translated)


def _retranslate_unsourced_names(
    loc: Any,
    payload: Mapping[str, Any],
    lane: LanePipeline,
    *,
    core_text: str,
    protected: frozenset[str],
) -> tuple[Any, tuple[str, ...]]:
    """번역이 원천 서술을 미공개 고유명으로 옮겼으면 **그 문자열만** 지적을 실어 재번역한다.

    가리지 않고 다시 옮기는 이유: 원천이 이름을 부르지 않은 자리를 [???]로 덮으면 원어 뷰(서술)와
    번역 뷰(가림)가 갈린다. 재번역 뒤에도 남는 표면만 돌려준다 — 호출자가 그때 가리고 신호를 세운다.

    콜 상한: 원문 문자열마다 **뷰 빌드당 1회**(`RetranslationMemo`). 이미 재번역했는데 남은 원문은 다시
    부르지 않고 잔존으로 돌려준다. 캐시 규율은 이렇다. 첫 번역은 번역기가 이미 공유 캐시에 써 두었고
    여기서 지우지 않는다 — 그 번역은 이름이 공개된 뒤 경계에서는 맞는 번역이다. 그래서 공개 전 경계의
    뷰를 다시 만들 때마다 누출을 다시 찾아 재번역 1콜을 쓴다. 재번역 결과는 누출이 사라졌고 원문에 그
    이름의 라틴 변형이 없을 때만 공유 캐시에 쓰고(`mentions_group_variant`), 변형이 있으면 이 빌드의
    메모로만 쓴다. 재번역 뒤에도 남은 번역은 어디에도 쓰지 않는다. 원천 미배선이면 아무것도 안 한다.
    """
    source = lane.name_source
    if source is None or not loc.ok:
        return loc, ()
    leaks = translation_name_leaks(loc.rendered, lane.masked_surfaces, core_text, source)
    if not leaks:
        return loc, ()
    memo = lane.retranslation_memo
    todo = {text: surfaces for text, surfaces in leaks.items() if text not in memo.attempted}
    if not todo:
        # 이 빌드에서 이미 재번역한 문자열뿐 — 잔존 판정이다.
        settled = _settled_leaks(loc.rendered, lane, core_text, source)
        return loc, tuple(dict.fromkeys(s for v in settled.values() for s in v))
    notes = tuple(
        (text, UNSOURCED_KO_NOTE.format(surfaces="」·「".join(surfaces)))
        for text, surfaces in todo.items()
    )
    base = lane.cache if lane.cache is not None else TranslationCache()
    staging = _StagingCache(_MemoCache(base, memo), frozenset(todo))
    first = dict(loc.rendered)
    memo.attempted.update(todo)
    memo.calls += 1
    retry = lane.localizer.localize_payload(
        payload,
        block=lane.block,
        glossary_rows=injectable_glossary(lane.glossary, lane.masked_surfaces),
        cache=staging,
        protected=protected,
        repair_notes=(*lane.repair_notes, *notes),
        withdrawn_notations=lane.withdrawn_notations,
        instruction=lane.instruction,
        retired_notations=lane.retired_notations,
    )
    if not retry.ok:
        # 재번역 실패는 첫 번역 유지 + 전량 잔존(가림)으로 — 누출 쪽으로 흡수하지 않는다.
        for text, surfaces in todo.items():
            memo.residual[text] = surfaces
        return loc, tuple(dict.fromkeys(s for v in leaks.values() for s in v))
    for text, translated in retry.rendered:
        if text in todo:
            memo.retried[text] = translated
    left = _settled_leaks(retry.rendered, lane, core_text, source)
    rendered = dict(retry.rendered)
    masked = lane.masked_surfaces
    for text, surfaces in todo.items():
        if text in left:
            memo.residual[text] = left[text]
            continue
        translated = staging.staged.get(text, rendered.get(text))
        if translated is None:
            continue
        memo.clean[text] = translated
        previous = base.get(text)
        memo.replaced[text] = previous if previous is not None else first.get(text, "")
        # 다시 옮기고도 외국 문자가 남은 번역은 이 빌드 메모로만 쓴다 — 공유 캐시에 쓰면 같은 원문을 쓰는
        # 모든 뷰가 물려받는다(이 뷰의 섞임은 조립이 검수 지적으로 올린다).
        leaks = foreign_script_runs(translated, text, allowed=lane_script_allowed(lane))
        grouped = isinstance(masked, MaskedSurfaces) and mentions_group_variant(text, masked, surfaces)
        if not grouped and not leaks:
            base.put(text, translated)
    return retry, tuple(dict.fromkeys(s for v in left.values() for s in v))


def _settled_leaks(
    rendered: Sequence[tuple[str, str]], lane: LanePipeline, core_text: str, source
) -> dict[str, tuple[str, ...]]:
    """재번역 뒤 잔존 판정 — 그 문자열의 **지금 번역이 이 빌드의 재번역 결과일 때만** 원문 낱말 해제를 건다.

    해제(원문이 쓴 일반어의 번역 — 「miraculously」→「기적적으로」)는 재번역을 거친 번역에만 맞다. 첫 판정이나
    재번역을 거치지 않은 번역에 걸면 공개 뒤 경계에서 공유 캐시로 넘어온 공식 표기(「convergence」→「백란」)가
    그대로 게시된다 — 재번역은 그 행을 주입에서 뺀 채 다시 옮기므로 자연스러운 번역(「수렴」)으로 고친다.
    같은 빌드에서 레인이 다시 돌 때(오버레이·수리 라운드) 재번역이 실패했거나 누출이 남은 문자열은 공유
    캐시의 첫 번역으로 돌아오므로, 그 번역은 해제 없이 판정한다.
    """
    retried = lane.retranslation_memo.retried
    fresh = [(text, translated) for text, translated in rendered if retried.get(text) == translated]
    other = [(text, translated) for text, translated in rendered if retried.get(text) != translated]
    out = translation_name_leaks(other, lane.masked_surfaces, core_text, source) if other else {}
    if fresh:
        out.update(translation_name_leaks(fresh, lane.masked_surfaces, core_text, source, release=True))
    return out


class _RepairOverlayCache(TranslationCache):
    """공유 캐시 앞에 **이 뷰의 채택된 수리 번역**을 얹은 보기 — 읽기는 수리 번역 먼저, 쓰기는 공유 캐시로.

    수리 번역은 공유 캐시에 쓰지 않는다(심판 지적 하나로 다른 뷰의 같은 문장까지 바꾸지 않게 — 수리
    캐시가 인메모리인 이유). 그래서 종전에는 이 뷰가 다시 조립될 때마다 수리 전 번역이 돌아와 같은 지적·
    같은 수리가 되풀이됐다. 여기서 되살린다.

    되살린 번역도 캐시 적중과 같은 신선도 판정을 지난다(`localize._stale_against_glossary`) — 표기가 그
    뒤에 등재·교정됐으면 수리 번역이라도 다시 옮기고, 그 순간 보존분에서 빠진다(`put`).

    `entries`는 만들 때의 합친 사본이다. 수리 라운드가 이 값을 복사해 라운드 캐시를 만드므로
    (`view_repair._with_targets_uncached`), 여기 수리 번역이 없으면 다음 수리가 되살린 번역을 잃는다.

    원문에 없는 외국 문자가 섞인 수리 번역은 되살리지 않는다(`foreign_script_runs`) — 보존분은 매 재조립에
    다시 실리므로, 섞인 채 남으면 그 뷰는 영영 수리 전으로 못 돌아간다. 빠진 원문은 공유 캐시 번역을 쓴다.
    합친 사본을 만들기 **전에** 거른다: 라운드 캐시가 `entries`를 복사해 가서 `get`만 막으면 새어 나간다.
    허용 문자(`allowed`)는 번역기와 같은 등재 표기다 — 기준이 다르면 번역기가 받아들인 수리를 여기서 버려
    재조립마다 같은 채점·같은 수리가 되풀이된다.
    """

    def __init__(
        self, base: TranslationCache, overlay: Mapping[str, str], *, allowed: str = ""
    ) -> None:
        overlay = {
            source: text
            for source, text in overlay.items()
            if not foreign_script_runs(text, source, allowed=allowed)
        }
        super().__init__(entries={**base.entries, **overlay}, recipe=base.recipe)
        self._base = base
        self.overlay = overlay

    def get(self, source: str) -> str | None:
        if source in self.overlay:
            return self.overlay[source]
        return self._base.get(source)

    def put(self, source: str, translated: str) -> None:
        self.overlay.pop(source, None)
        self.entries[source] = translated
        self._base.put(source, translated)

    def origin_of(self, source: str) -> str:
        return self._base.origin_of(source)


# 수리 보존분 키 — 번역 판(원문 → {번역, 출처})과 원어 판(수리 전 원천 지문 · 카드 되돌림 여부).
MEMO_TRANSLATIONS = "translations"
MEMO_PRE_REPAIR = "pre_repair"
MEMO_RAW_RESTORED = "raw_restored"


def _preserved_translations(previous: MaterializedView | None) -> dict[str, dict[str, str]]:
    """직전 판이 남긴 수리 번역 보존분 — {원문: {"text": 번역, "origin": 출처}}(모양이 틀린 항목은 버린다).

    되살리지 않는 경우: 직전 판이 격리였다(그 판의 번역이 게시 경로를 못 지났다) · 직전 판의 번역 세대가
    지금과 다르다(세대를 올린 것은 번역을 다시 하라는 뜻이다 — 수리 번역도 예외가 아니다).
    """
    if previous is None or previous.is_isolated:
        return {}
    recorded = (previous.build_recipe or {}).get("generations") or {}
    if int(recorded.get(AXIS_TRANSLATION, 1)) != GENERATIONS[AXIS_TRANSLATION]:
        return {}
    memo = previous.repair_memo
    entries = memo.get(MEMO_TRANSLATIONS) if isinstance(memo, Mapping) else None
    out: dict[str, dict[str, str]] = {}
    for source, entry in (entries or {}).items() if isinstance(entries, Mapping) else ():
        if isinstance(entry, Mapping) and isinstance(entry.get("text"), str):
            out[str(source)] = {"text": entry["text"], "origin": str(entry.get("origin") or "")}
    return out


def _overlaid(lane: LanePipeline, overlay: Mapping[str, Mapping[str, str]]) -> LanePipeline:
    """레인 캐시에 수리 번역 보존분을 얹는다(없으면 그대로)."""
    if not overlay or lane.cache is None:
        return lane
    return dc_replace(
        lane,
        cache=_RepairOverlayCache(
            lane.cache,
            {src: entry["text"] for src, entry in overlay.items()},
            allowed=lane_script_allowed(lane),
        ),
    )


def lane_script_allowed(lane: LanePipeline) -> str:
    """이 레인에서 원문 밖이어도 번역본에 나와도 되는 글자 — 번역기에 주입한 것과 같은 등재 표기 + 지침."""
    notations = glossary_injection_terms(injectable_glossary(lane.glossary, lane.masked_surfaces))
    return script_allowed(notations, lane.instruction)


def lane_script_leaks(lane: LanePipeline, result: _LaneResult) -> tuple[tuple[str, str, str], ...]:
    """레인 산출의 (원문, 번역본, 섞인 외국 문자 덩어리) — 번역기 판정과 같은 기준, 원어 레인은 빈 값.

    번역기가 다시 옮기고도 남긴 섞임(그대로 둔 산출)을 조립이 찾는 자리다: 수리 판정은 새로 생긴 섞임으로
    그 수리를 반려하고, 게시될 판에 남은 섞임은 검수 지적으로 올린다.
    """
    if not lane.translates:
        return ()
    allowed = lane_script_allowed(lane)
    return tuple(
        (source, rendered, run)
        for source, rendered in result.rendered
        for run in foreign_script_runs(rendered, source, allowed=allowed)
    )


# 섞인 덩어리 앞뒤로 검수 지적 대상에 싣는 글자 수 — 검수자가 게시본에서 그 자리를 찾을 만큼만.
_SCRIPT_CONTEXT_CHARS = 16
# 검수 사유 `unrouted`에 다는 표지 — 번역기가 다시 옮기고도 못 뺀 외국 문자 섞임.
SCRIPT_LEAK_MARK = "foreign_script"


def script_leak_findings(
    lane: LanePipeline, result: _LaneResult, *, section_prefix: str = ""
) -> tuple[ViewFinding, ...]:
    """게시될 판에 남은 외국 문자 섞임을 검수 지적으로 — 어드민 검수 화면의 심판 지적 목록에 같이 뜬다.

    번역기는 섞이면 한 번 다시 옮기고, 그래도 남으면 뷰를 막지 않고 그대로 둔다(낱말 하나로 격리·가림은
    과하다). 대신 사람이 고치게 여기서 결정적으로 알린다 — 심판은 대개 잡지만 놓치기도 했다(운영: 게시
    후보 4장 중 2장을 놓쳤다).
    """
    findings: dict[tuple[str, str], ViewFinding] = {}
    for _source, rendered, run in lane_script_leaks(lane, result):
        # 덩어리는 NFKC로 접힌 값이라(반각 가나 등) 접은 본문에서 자리를 찾는다 — 원문 그대로에서 찾으면
        # 못 찾고 엉뚱한 첫머리를 대상으로 싣는다.
        folded = unicodedata.normalize("NFKC", rendered)
        at = max(folded.find(run), 0)
        target = folded[max(0, at - _SCRIPT_CONTEXT_CHARS) : at + len(run) + _SCRIPT_CONTEXT_CHARS]
        section = section_prefix + _section_holding(result.view, rendered)
        findings.setdefault(
            (section, run),
            ViewFinding(
                criterion=ViewCriterion.TRANSLATION_QUALITY.value,
                target=target.strip(),
                reason=f"원문에 없는 외국 문자 「{run}」가 번역에 섞였다(자동 검사)",
                repair_hint="""[비공개] 외국 문자 섞임 수리 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                section=section,
            ),
        )
    return tuple(findings.values())


def _published_lane(
    run: _HarnessRun, lane: LanePipeline, main: _LaneResult, overlay: _LaneResult | None
) -> tuple[_LaneResult, _HarnessRun]:
    """게시될 판(채택된 수리본, 없으면 조립본)과, 그 판에 남은 외국 문자 섞임을 미해소 지적에 더해 사람
    몫으로 켠 하네스 결과. 필러 배지 레인도 같은 번역기라 같이 본다(게시본에 함께 실린다)."""
    published = run.repaired if run.repaired is not None else main
    findings = script_leak_findings(lane, published)
    if overlay is not None and overlay.ok:
        findings += script_leak_findings(lane, overlay, section_prefix="filler_overlay.")
    if not findings:
        return published, run
    # 도구 없는 지적과 같은 표지를 단다 — 사유 코드가 「수리 불가(사람 몫)」로 서고 `unrouted`가 목록이 된다.
    marks = tuple(f"{f.criterion}:{f.section}:{SCRIPT_LEAK_MARK}" for f in findings)
    return published, dc_replace(
        run,
        needs_human=True,
        script_leak=True,
        unresolved=(*run.unresolved, *findings),
        unrouted=(*run.unrouted, *(m for m in dict.fromkeys(marks) if m not in run.unrouted)),
    )


def _section_holding(view: Mapping[str, Any], text: str) -> str:
    """그 문자열이 든 뷰 섹션 키 — 못 찾으면 빈 값(지적은 대상 문자열로 남는다)."""
    for section, value in view.items():
        if text in _strings_of(value):
            return str(section)
    return ""


def _strings_of(value: Any) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, Mapping):
        return [s for sub in value.values() for s in _strings_of(sub)]
    if isinstance(value, list | tuple):
        return [s for sub in value for s in _strings_of(sub)]
    return []


def _kept_translations(
    lane: LanePipeline,
    published: _LaneResult,
    overlay: Mapping[str, Mapping[str, str]],
    repaired: Mapping[str, Mapping[str, str]],
) -> dict[str, dict[str, str]]:
    """이번 판이 남길 수리 번역 보존분 — 게시본에 실제로 쓰인 것만.

    직전 보존분은 신선도 판정에서 살아남아 그대로 쓰인 것만 남고(다시 옮겨졌으면 빠진다), 이번에 채택된
    수리 번역이 그 위에 얹힌다. 게시본이 안 쓰는 원문은 버린다 — 원천이 바뀌어 사라진 문장이다.
    """
    used = {source for source, _ in published.rendered}
    served = lane.cache.overlay if isinstance(lane.cache, _RepairOverlayCache) else {}
    kept = {
        src: dict(entry)
        for src, entry in overlay.items()
        if src in used and served.get(src) == entry.get("text")
    }
    kept.update({src: dict(entry) for src, entry in repaired.items() if src in used})
    return kept


def _judge_source_lane(
    key: ViewKey,
    main: _LaneResult,
    lane: LanePipeline,
    *,
    previous: MaterializedView | None,
    judge: ViewJudge | None,
    repair_binder: ViewRepairBinder | None,
    config: MaterializeConfig,
    quality_sink: QualityReviewSink | None,
    prose_hash: str,
    companion: Mapping[str, Any],
    compaction: _Compaction,
    instruction: str,
    reserved: bool,
    recipe: CurrentRecipe,
    render_prompts: RenderPrompts,
    model_identity,
    card_made_now: bool,
    card_from_v120: bool,
    compacts: bool,
) -> tuple[_LaneResult, _HarnessRun, dict[str, Any], dict[str, Any]]:
    """원어 판 — 채택된 수리 되살리기 → 뷰층 하네스 → 게시될 레인. 반환 = (레인, 하네스, 제조 기록, 보존분).

    직전 판이 **이 수리 전 원천**에서 수리를 채택했으면 그 수리본 원천(스냅샷 core)으로 레인을 다시
    태운다(LLM 0). 되살리지 않으면 수리 전 판이 심판에게 다시 가서 같은 지적·같은 수리가 되풀이되고,
    그동안 게시본이 수리 전으로 흔들린다. 심판은 되살린 판을 본다 — 입력이 같으면 판정도 물려받는다.
    """
    pre_repair = input_hash(dict(main.source)) if main.source else ""
    main, restored, restored_raw = _restore_adopted_repair(
        main, lane, previous=previous, pre_repair=pre_repair, fresh=bool(instruction) or reserved
    )
    harness_run = _run_view_layer_harness(
        key,
        main,
        judge=judge,
        repair_binder=repair_binder,
        config=config,
        quality_sink=quality_sink,
        prose_hash=prose_hash,
        previous=previous,
        lane=lane,
        companion=companion,
        compaction=compaction,
        rubric=render_prompts.judge,
        judge_model=_model_of(model_identity, "scoring"),
        instruction=instruction,
    )
    if harness_run.repaired is not None:
        # 심판이 **통과시킨 수리본만** 게시본이 된다(수리 실패 = 원본 유지 — 파괴 금지).
        main = harness_run.repaired
    if restored_raw and not harness_run.raw_restored:
        # 되살린 수리본이 카드를 원문으로 되돌린 판이다 — 카드 지목·지문·관측이 게시본을 따라가게 한다.
        harness_run = dc_replace(harness_run, raw_restored=True)
    build_recipe, repair_memo = _source_view_record(
        key,
        harness_run=harness_run,
        previous=previous,
        pre_repair=pre_repair if restored or harness_run.repaired is not None else "",
        card=(compaction.applied and not harness_run.raw_restored, card_made_now, card_from_v120),
        compacts=compacts,
        recipe=recipe,
        render_prompts=render_prompts,
        model_identity=model_identity,
    )
    return main, harness_run, build_recipe, repair_memo


def _restore_adopted_repair(
    main: _LaneResult,
    lane: LanePipeline,
    *,
    previous: MaterializedView | None,
    pre_repair: str,
    fresh: bool,
) -> tuple[_LaneResult, bool, bool]:
    """원어 판 — 직전 판의 채택된 수리를 되살린 레인 산출 · 되살렸는가 · 그 수리가 카드를 되돌렸는가.

    되살린 판이 이번 게이트를 못 넘으면(그 사이 정책 강화 등) 수리 전 판으로 돌아가 심판이 다시 본다.
    `fresh`(수리 지침이 실린 재생성 · 재생성 예약)면 되살리지 않는다 — 사람이 다시 만들라고 한 판이다.
    """
    core = None if fresh else _restored_source_core(previous, pre_repair=pre_repair)
    if core is None:
        return main, False, False
    restored = run_lane(core, lane, inherited_protected=main.protected)
    if not restored.ok or restored.errors or restored.oversize:
        return main, False, False
    return restored, True, bool((previous.repair_memo or {}).get(MEMO_RAW_RESTORED))


def _source_view_record(
    key: ViewKey,
    *,
    harness_run: _HarnessRun,
    previous: MaterializedView | None,
    pre_repair: str,
    card: tuple[bool, bool, bool],
    compacts: bool,
    recipe: CurrentRecipe,
    render_prompts: RenderPrompts,
    model_identity,
) -> tuple[dict[str, Any], dict[str, Any]]:
    """원어 판의 (제조 기록, 수리 보존분).

    `card` = (게시본이 카드를 실었나, 이번 조립이 그 카드를 만들었나, 그 카드가 v1.2.0 운영 제조법으로
    찍힌 행인가). 이번에 만든 카드는 지금 제조법, 옛 운영 산식의 행은 v1.2.0 운영 제조법이고, 그 밖의
    재사용 카드는 직전 판의 기록을 물려받는다(카드는 이 뷰의 조립만 만들고 그때마다 판이 새로 적힌다 —
    물려받을 기록이 없으면 출처 모름으로 둔다). `pre_repair`가 있으면 게시본이 수리 전 판과 다르다는
    뜻이라(되살렸거나 새로 채택했다) 그 출발점의 지문을 보존분에 남긴다.
    """
    published, made_now, from_v120 = card
    compaction = ""
    if published:
        if made_now:
            compaction = recipe.compaction
        elif from_v120:
            compaction = V120.compaction_origin
        elif previous is not None and previous.build_recipe:
            compaction = recorded_compaction(previous.build_recipe)
    record = build_record(
        compaction=compaction,
        rubric=harness_run.rubric,
        k_view=harness_run.k_view,
        generations=_view_generations(
            key,
            render_prompts=render_prompts,
            model_identity=model_identity,
            compacts=compacts,
            judged=bool(harness_run.rubric),
        ),
    )
    memo: dict[str, Any] = (
        {MEMO_PRE_REPAIR: pre_repair, MEMO_RAW_RESTORED: harness_run.raw_restored} if pre_repair else {}
    )
    return record, memo


def _translated_main_lane(
    main_core: dict[str, Any],
    base_lane: LanePipeline,
    *,
    gated: GatedCore,
    previous: MaterializedView | None,
    fresh: bool,
) -> tuple[LanePipeline, dict[str, dict[str, str]], _LaneResult]:
    """번역 판 메인 레인 — 채택된 수리 번역을 얹어 태운다. 반환 = (레인, 보존분, 산출).

    `fresh` = 되살리지 않고 새로 옮길 판(수리 지침이 실린 재번역 · 재생성 예약) — 사람이 다시 옮기라고
    한 판에 옛 수리 번역을 얹으면 명령이 닿지 않는다.

    보존분이 없는 옛 수리 판(정의 교체 이전)은 게시본에서 수리 번역을 되찾지 않는다 — 원문이 그 사이
    바뀌었는지 판마다 알 수 없어서, 되찾으면 새 원문에 옛 번역이 붙는다. 그런 판은 다시 조립될 때 한 번
    다시 채점된다(종전과 같다).
    """
    preserved = {} if fresh else _preserved_translations(previous)
    lane = _overlaid(base_lane, preserved)
    return lane, preserved, run_lane(main_core, lane, gated=gated)


def _translated_view_record(
    key: ViewKey,
    lane: LanePipeline,
    lanes: tuple[_LaneResult, _LaneResult | None],
    *,
    preserved: Mapping[str, Mapping[str, str]],
    harness_run: _HarnessRun,
    source_row: MaterializedView,
    recipe: CurrentRecipe,
    render_prompts: RenderPrompts,
    model_identity,
) -> tuple[dict[str, Any], dict[str, Any]]:
    """번역 판의 (제조 기록, 수리 보존분) — 게시본 문자열의 번역 출처 · 카드 출처(원어 판에서) · 판정 출처."""
    translations = _kept_translations(lane, lanes[0], preserved, harness_run.repair_translations)
    record = build_record(
        translation=_translation_origins(
            lane, lanes, translations, current=recipe.translation, fresh=bool(lane.instruction)
        ),
        # 카드 문장은 원어 판에서 온다 — 원어 판이 카드를 실었으면 그 카드의 출처를 물려받는다.
        compaction=(
            recorded_compaction(source_row.build_recipe) if source_row.compaction_body_digest else ""
        ),
        rubric=harness_run.rubric,
        k_view=harness_run.k_view,
        generations=_view_generations(
            key,
            render_prompts=render_prompts,
            model_identity=model_identity,
            judged=bool(harness_run.rubric),
        ),
    )
    return record, ({MEMO_TRANSLATIONS: translations} if translations else {})


def _translation_origins(
    lane: LanePipeline,
    lanes: Sequence[_LaneResult | None],
    translations: Mapping[str, Mapping[str, str]],
    *,
    current: str,
    fresh: bool,
) -> list[str]:
    """게시본 문자열의 번역 출처 — 보존된 수리 번역은 그 출처, 나머지는 캐시 행이 기억하는 출처.

    출처를 모르는 캐시 행(빈 값)은 1세대 네임스페이스의 옛 행이라 v1.2.0 운영 번역이다. 수리 지침이 실린
    재번역은 캐시를 쓰지 않으므로 전부 지금 제조법으로 옮긴 것이다.
    """
    cache = lane.cache
    origins: list[str] = []
    for result in lanes:
        if result is None:
            continue
        for source, _ in result.rendered:
            if source in translations:
                origins.append(str(translations[source].get("origin") or current))
            elif fresh or cache is None:
                origins.append(current)
            else:
                origins.append(cache.origin_of(source) or _legacy_translation_origin(current))
    return origins


def _legacy_translation_origin(current: str) -> str:
    """출처가 비어 있는 캐시 행의 출처 — 1세대면 v1.2.0 운영 번역, 세대를 올린 뒤라면 지금 제조법."""
    return V120.translation_origin if GENERATIONS[AXIS_TRANSLATION] == 1 else current


def _adopted_translations(
    tool: Any, lane: LanePipeline, repaired: _LaneResult | None, *, origin: str
) -> dict[str, dict[str, str]]:
    """채택된 번역 수리가 새로 옮긴 문자열 — 채택 순간에 떠 둔 번역에서 레인 캐시와 다른 값만.

    라운드 캐시를 나중에 읽지 않는 이유: 다음 라운드가 같은 캐시를 이어 쓰므로 반려된 라운드의 번역이
    섞인다(그 번역은 게시 경로를 못 지났다).
    """
    accepted = getattr(tool, "accepted_translations", None) or {}
    if repaired is None or lane.cache is None:
        return {}
    out: dict[str, dict[str, str]] = {}
    for source, _ in repaired.rendered:
        text = accepted.get(source)
        if text is not None and text != lane.cache.get(source):
            out[source] = {"text": text, "origin": origin}
    return out


def _regen_reserved(
    repo: MaterializeRepository, key: ViewKey, previous: MaterializedView | None
) -> bool:
    """이 판이 재생성 예약으로 다시 만들어지는가 — 행은 있는데 저장 해시가 미상이다(예약의 표식).

    예약은 사람이 「다시 뽑아라」라고 한 판이다(블록 재생성·재번역 명령). 채택된 수리를 되살리면 그 명령이
    닿지 않으므로, 예약된 판은 수리 전 판에서 다시 출발한다.
    """
    return previous is not None and repo.stored_input_hash(key) is None


def _restored_source_core(
    previous: MaterializedView | None, *, pre_repair: str
) -> dict[str, Any] | None:
    """원어 판 — 직전 판이 **이 수리 전 원천**에서 수리를 채택했으면 그 수리본 원천(스냅샷 core)을 돌려준다.

    수리 전 원천이 같다는 것은 이번 판이 직전 수리의 출발점과 같다는 뜻이라, 그 수리를 다시 태운 결과가
    곧 직전 수리본이다. 스냅샷 core는 수리 반영분이 실린 resolve 이전 core라(번역 원천이 그것이다) 레인을
    다시 태우면 수리본이 LLM 없이 나온다 — 프로젝션은 이번 값으로 다시 얹힌다.
    """
    if previous is None or previous.is_isolated:
        return None
    memo = previous.repair_memo if isinstance(previous.repair_memo, Mapping) else {}
    if not memo.get(MEMO_PRE_REPAIR) or memo.get(MEMO_PRE_REPAIR) != pre_repair:
        return None
    core = (previous.source_snapshot or {}).get("view")
    return copy.deepcopy(dict(core)) if isinstance(core, Mapping) and core else None


def _lane_cache(lane: LanePipeline) -> TranslationCache:
    """레인 번역 캐시 — 이 빌드에서 원천 밖 이름을 재번역한 원문이 있으면 그 번역을 먼저 쓴다."""
    base = lane.cache if lane.cache is not None else TranslationCache()
    return _MemoCache(base, lane.retranslation_memo) if lane.retranslation_memo.clean else base


def run_lane(
    core: dict[str, Any],
    lane: LanePipeline,
    *,
    inherited_protected: Sequence[str] = (),
    gated: GatedCore | None = None,
) -> _LaneResult:
    """게이트 앞 core → 레인 산출(resolve→gate①→localize→gate②→project, 순서).

    앞 두 단계(resolve·gate①)는 `gate_prefix`가 낸다. `gated`를 받으면 그 산출을 그대로 이어받고
    (조립 경로 — 판별이 이미 계산한 값을 다시 만들지 않는다), 없으면 여기서 부른다.

    ⚠️ **재수리도 이 함수를 다시 부른다** — 수리된 core가 게이트를 건너뛸 경로가 없다. 그래서
    `gated`는 **선택 인자**다: 수리본은 core가 달라졌으므로 승계하지 않고 다시 계산해야 한다.
    `cache`를 새 캐시로 바꿔 부르면 실패한 번역을 재사용하지 않고 다시 번역한다(재수리 ①).
    """
    if gated is None:
        gated = gate_prefix(
            core,
            block=lane.block,
            resolver=lane.resolver,
            masked_surfaces=lane.masked_surfaces,
            inherited_protected=inherited_protected,
        )
    core = gated.core
    resolved_surfaces = set(gated.protected)
    g1 = gated.gate1
    # 아래에서 `gated` 이름이 payload로 재사용된다 — 먼저 잡아 둔다.
    source, moves = gated.source, gated.moves

    # 5. localize(ko만) — 코드 소유 필드는 계약 유도 경로로 제외하고, 내부 참조(entityId)·권위
    #    표시명은 값 집합으로 한 번 더 보호한다. 문자열 캐시·글로서리 주입.
    localize_ok = True
    gated = g1.payload
    canon = CanonSignals()
    rendered: tuple[tuple[str, str], ...] = ()
    localize_failures: tuple[str, ...] = ()
    unsourced_residual: tuple[str, ...] = ()
    if lane.translates:
        protected: set[str] = set(resolved_surfaces)
        _collect_entity_refs(g1.payload, protected)
        loc = lane.localizer.localize_payload(
            g1.payload,
            block=lane.block,
            # 가리는 이름의 등재 행은 주입하지 않는다 — 원문의 마스킹 토큰 옆에 그 이름의 한국어
            # 표기를 일러 주는 꼴이라 번역기가 토큰을 되살린다(`injectable_glossary`).
            glossary_rows=injectable_glossary(lane.glossary, lane.masked_surfaces),
            cache=_lane_cache(lane),
            protected=frozenset(protected),
            # 수리 라운드가 실어 온 직전 지적 — 재번역이 무엇을 고쳐야 하는지 알고 돈다.
            repair_notes=lane.repair_notes,
            withdrawn_notations=lane.withdrawn_notations,
            instruction=lane.instruction,
            retired_notations=lane.retired_notations,
        )
        # 번역이 원천 서술을 미공개 고유명으로 옮긴 문자열만 재번역(뷰 빌드당 1회) — 남은 것만 아래서 가린다.
        loc, unsourced_residual = _retranslate_unsourced_names(
            loc, g1.payload, lane, core_text=payload_text(core), protected=frozenset(protected)
        )
        localize_ok = loc.ok
        localize_failures = loc.failure_reasons
        gated = loc.payload
        rendered = loc.rendered
        canon = CanonSignals(
            misses=loc.canon_misses,
            ambiguous=loc.canon_ambiguous,
            style_endings=loc.style_violations,
            conflicts=loc.canon_conflicts,
        )

    # 6. gate②(번역 후) — 재검사·마스킹 폴백·표기 일관성. gate① 적용분을 넘겨 폴백 판별식이
    #    「gate①이 적용했던 표면의 잔존」을 보게 한다(치환 발생 자체는 폴백이 아니다).
    #
    #    표면 목록은 **이 뷰의 원문에 근거가 있는 이름**으로 좁힌다. 번역 전 게이트는 원문을 직접
    #    훑어 원문에 없는 이름을 가릴 일이 없지만, 여기는 목록과 산출을 맞대므로 원문에 흔적조차
    #    없는 인물의 이름까지 금칙어가 된다 — 로스터가 작품 전체 인물을 담아 보통명사와 겹치는
    #    이름이 섞이고, 그때 산출의 멀쩡한 낱말이 지워진다(실측: 'Captive'→「포로」가 같은 이름의
    #    로스터 인물 탓에 지워진 건이 9회 실행 중 3회). 근거는 **gate① 이전 core**로 본다 —
    #    gate①이 이미 가린 뒤를 보면 원문에 있던 이름이 사라져 근거를 잃는다.
    skip = machine_paths(lane.block)
    core_text = payload_text(core)
    g2_surfaces = grounded_surfaces(lane.masked_surfaces, core_text)
    if unsourced_residual:
        # 재번역 뒤에도 남은 미공개 고유명 — 그때만 가린다(검수 신호는 아래 폴백 표시로 선다). 프로즈 치환에
        # 더해 찾은 축(낱말 축)으로도 가린다 — 서술격·접미가 붙은 자리는 치환 축이 못 본다. 같은 묶음의
        # 다른 표기도 함께다 — 표기 일관성 교체가 남은 표기를 등재 표기로 바꿔도 가려진다.
        unsourced_residual = leak_group_surfaces(lane.masked_surfaces, unsourced_residual)
        g2_surfaces = dc_replace(
            g2_surfaces,
            prose=tuple(sorted({*g2_surfaces.prose, *unsourced_residual}, key=lambda x: (-len(x), x))),
            residual=unsourced_residual,
        )
    g2 = apply_gate2(
        gated,
        masked_surfaces=g2_surfaces,
        glossary_rows=lane.glossary,
        gate1_masked_surfaces=g1.masked_surfaces,
        # 폐용 표기 교체는 그 인물의 등재 원어가 원문에 있는 뷰에서만 — 옛 표기가 흔한 낱말과 겹칠 때
        # 원문에 없는 인물의 이름이 멀쩡한 낱말 자리에 들어서는 경로를 닫는다.
        source_text=core_text,
        # 원문이 짧게 부른 인물의 긴 옛 표기(성 포함)는 짧은 표기로 — 번역기가 성을 덧붙인 자리의 안전망.
        retired=lane.retired_notations if lane.translates else (),
        skip_paths=skip,
    )
    if not g2.masking_fallback and set(unsourced_residual).intersection(g2.masked_surfaces):
        # 번역 누출 잔존을 **실제로 가렸으면** 가림 폴백과 같은 검수 신호로 올린다(가렸다 = 사람이 봐야 한다).
        # 잔존 목록만으로 켜면 게시본에 가린 자리가 없어도(표기 일관성 교체가 그 자리를 바꾼 경우 등) 신호가
        # 서서, [???] 0개인 뷰가 회차 일괄 승인에서 빠진다.
        g2 = dc_replace(g2, masking_fallback=True)
    if lane.block == BLOCK_CHARACTER_GRAPH:
        cleared, changed = clear_masked_name_fields(g2.payload)
        if changed:
            g2 = Gate2Result(
                payload=cleared,
                passed=g2.passed,
                masking_fallback=g2.masking_fallback,
                masked_surfaces=g2.masked_surfaces,
                consistency_fixed=g2.consistency_fixed,
            )
    # 원문↔산출 대응을 **게이트 뒤 좌표로** 민다. 심판은 gate②를 지난 값을 인용하므로, 번역 산출
    # 그대로 둔 대응표는 마스킹된 이름·교체된 용어가 든 문장에서 전부 어긋난다 — 그러면 수리가
    # 인용을 원문으로 되돌리지 못해 섹션을 통째로 재번역하고 지적도 아무 콜에 안 실린다.
    rendered = tuple(
        (
            source,
            gate2_text(
                text,
                masked_surfaces=g2_surfaces,
                glossary_rows=lane.glossary,
                source_text=core_text,
                retired=lane.retired_notations if lane.translates else (),
            ),
        )
        for source, text in rendered
    )

    # 7. project — FE view 계약 검증(resolve는 이미 완료 — resolver 미전달로 재resolve 방지).
    #    삽입곡 링크 URL은 **여기서** 채운다: 번역·마스킹 대상이 아니라 게이트·번역기를 지나선 안 된다.
    proj = project(
        lane.block,
        dict(g2.payload),
        boundary_n=lane.boundary_n,
        ctx=lane.ctx,
        resolver=None,
        song_links=lane.song_links,
    )
    ok = localize_ok and proj.ok
    return _LaneResult(
        view=proj.view,
        ok=ok,
        masking_fallback=g2.masking_fallback,
        errors=proj.errors,
        oversize=proj.oversize,
        failure_reasons=localize_failures,
        masked_surfaces=tuple(dict.fromkeys(g1.masked_surfaces + g2.masked_surfaces)),
        core=core,
        protected=tuple(sorted(resolved_surfaces)),
        canon=canon,
        rendered=rendered,
        source=source,
        moves=moves,
    )


def _lane_core(
    selection: ItemSelection,
    *,
    block: str,
    boundary_n: int,
    ctx,
    first_ordinals: Mapping[str, int],
    summaries: Sequence[SummaryRow],
    anime_id: int,
    limits: ViewLimits,
    recent_window: int,
    runs: Mapping[str, Sequence[DeltaRecord]] | None = None,
    path_prefix: str = "",
) -> tuple[dict[str, Any], tuple[CardTarget, ...]]:
    """레인 선택분 → 블록 view core(항등 병합 + 항목 축 스탬프 + 노출 상한) + 카드 지목 목록.

    항목 축 스탬프는 **병합 전**에 찍는다: 병합이 리스트를 이어 붙이고 나면 항목이 어느 회차 delta
    에서 왔는지가 사라진다(스탬프의 재료 소실). 같은 이유로 **구조화 상한도 병합 전 짝(pairs)을
    들고** 적용한다 — 06 첫 등장 회차 정렬·02 최근 창 인물 판정이 출처 delta를 봐야 한다.

    카드 지목도 같은 이유로 여기서 난다 — 출처를 아는 마지막 자리다. 시즌 카드만 코드가 묶으므로
    대응도 따로 낸다. `runs`(fold 키 → 그 카드를 이룬 delta 열)가 오면 카드마다 회차별 출처도 싣는다.
    """
    if block == BLOCK_SEASON_SUMMARY:
        core = build_season_cards(
            anime_id=anime_id,
            summaries=summaries,
            ctx=ctx,
            boundary_n=boundary_n,
        )
        return core, _season_card_targets(core, selection.records, prefix=path_prefix)
    array_key = ITEM_ARRAY_KEYS.get(block)
    pairs: list[tuple[DeltaRecord, Mapping[str, Any]]] = []
    ledger: list[dict[str, Any]] = []  # 출처 본문 — 항목에는 번호만 달려 병합을 지난다.
    for record in selection.records:
        stamped = stamp_delta_axes(
            block,
            _sourced_payload(record, (runs or {}).get(record.fold_key), block=block, ledger=ledger),
            DeltaAxes(
                season=ctx.season_of(record.max_episode_touched, record.season),
                episode_ordinal=record.max_episode_touched,
                in_season_episode=ctx.in_season_of(record.max_episode_touched),
                first_ordinal=first_ordinals.get(record.fold_key, record.max_episode_touched),
            ),
        )
        if array_key is not None and selection.kept is not None:
            # 항목 단위 선택분만 싣는다(상한 초과분은 이 delta에서도 잘린다).
            stamped = {**stamped, array_key: selection.items_of(record, stamped, array_key)}
        # 출처 표시는 **상한 적용 전**에 단다 — 잘린 항목은 표시째 사라져야 대응이 화면과 맞는다.
        stamped = mark_payload(
            stamped,
            fold_key=_card_key(record),
            episode_ordinal=record.episode_ordinal or record.max_episode_touched,
        )
        pairs.append((record, stamped))

    core = merge_cores([payload for _, payload in pairs])
    apply_lane_limits(
        block,
        core,
        pairs=pairs,
        limits=limits,
        boundary_n=boundary_n,
        recent_window=recent_window,
        first_ordinals=first_ordinals,
    )
    # 수거와 제거가 한 호출이다 — 표시가 남으면 번역기·게이트·게시본까지 흘러간다.
    targets = harvest(core, block, prefix=path_prefix, ledger=ledger, field_rule=field_rule)
    return core, targets


# 오버레이 레인 카드의 뷰 경로 접두 — 게시 payload에서 그 레인이 앉는 자리.
OVERLAY_PATH_PREFIX = "filler_overlay.view."


def shown_targets(
    targets: Sequence[CardTarget],
    main_moves: Mapping[str, str | None],
    overlay_moves: Mapping[str, str | None],
) -> tuple[CardTarget, ...]:
    """resolve 앞 좌표의 카드 지목 → 게시본 좌표 — 레인마다 자기 resolve의 자리 이동을 탄다.

    resolve가 노드·관계선·능력표 행을 빼면 뒤 항목이 당겨진다. 옮기지 않으면 격리된 노드 하나 뒤의
    카드가 전부 이웃 노드를 가리킨다(실측: 노드 10개 관계도에 카드 11장, 격리 노드 뒤로 한 칸씩 밀림).
    떨어진 항목의 카드는 버린다 — 게시본에 없는 카드다.
    """
    main_part = [t for t in targets if not t.view_path.startswith(OVERLAY_PATH_PREFIX)]
    overlay_part = [t for t in targets if t.view_path.startswith(OVERLAY_PATH_PREFIX)]
    return remap_targets(main_part, main_moves) + remap_targets(
        overlay_part, overlay_moves, prefix=OVERLAY_PATH_PREFIX
    )


def _lane_shown_targets(
    targets: Sequence[CardTarget], main: _LaneResult, overlay: _LaneResult | None
) -> tuple[CardTarget, ...]:
    """조립된 레인 산출의 자리 이동으로 옮긴 카드 지목(`shown_targets`)."""
    return shown_targets(targets, main.moves, overlay.moves if overlay is not None else {})


def _published_card_targets(
    main_targets: tuple[CardTarget, ...],
    overlay_targets: tuple[CardTarget, ...],
    *,
    compaction: _Compaction,
    harness_run: _HarnessRun,
    overlay: _LaneResult | None,
) -> tuple[CardTarget, ...]:
    """게시본이 **실제로 보여 주는** 카드만 지목 대상으로 남긴다.

    ① 압축 카드가 raw 항목 배열을 대체했으면 그 배열은 뺀다: 카드 한 장이 회차 그룹(사실 여럿)을
       요약한 문장이라, 대상 사실을 고쳐도 다시 압축하기 전까지 화면 글자가 그대로다. 지목 대상으로
       내면 「고쳤는데 안 바뀐다」가 된다. 수리가 raw로 되돌렸으면 게시본이 원문 항목이라 되살린다.
    ② 오버레이가 드롭됐으면 그 레인 카드는 화면에 없다 — 없는 카드를 가리키지 않는다.
    """
    targets = main_targets
    if compaction.applied and not harness_run.raw_restored and compaction.array_key:
        prefix = f"{compaction.array_key}."
        targets = tuple(t for t in targets if not t.view_path.startswith(prefix))
    if overlay is not None and overlay.ok:
        targets = targets + overlay_targets
    return targets


def _sourced_payload(
    record: DeltaRecord,
    run: Sequence[DeltaRecord] | None,
    *,
    block: str,
    ledger: list[dict[str, Any]],
) -> Mapping[str, Any]:
    """접힌 레코드의 payload를 **회차별 출처 목록을 단** 판으로 — 같은 fold 병합을 다시 태운다.

    출처를 단 병합이 실제 병합과 모양이 다르면(병합 규칙이 출처 키를 모르는 갈래가 새로 생긴 경우)
    출처를 싣지 않고 종전 payload를 그대로 쓴다 — 어긋난 출처로 엉뚱한 회차 사실을 고치게 하느니
    출처가 없는 편이 낫다(어드민은 출처 없는 카드의 원천 교정을 닫는다).
    """
    if not run:
        return record.payload
    sourced = merge_run_payloads(
        [
            source_payload(
                d.payload,
                fold_key=_card_key(d),
                episode_ordinal=d.episode_ordinal or d.max_episode_touched,
                ledger=ledger,
            )
            for d in run
        ],
        block=block,
    )
    if CLOSED_AT_SLOT in record.payload:
        sourced[CLOSED_AT_SLOT] = record.payload[CLOSED_AT_SLOT]  # 종료 판정은 fold가 병합 뒤에 얹는다.
    if without_sources(sourced) != dict(record.payload):
        return record.payload
    return sourced


def _put_card_sources(
    repo: MaterializeRepository, key: ViewKey, rows: Sequence[Mapping[str, Any]]
) -> None:
    """두 레인 카드의 회차별 출처를 곁표에 싣는다 — 저장소가 이 표면을 모르면 생략(픽스처).

    뷰 판과 따로 사는 읽기 보조라 판을 새로 쓰지 않고, 같은 입력의 뷰가 스킵될 때도 싣는다 — 출처를
    처음 싣는 배포 뒤 이미 산출된 뷰에도 다음 잡에서 출처가 붙는 경로가 이것이다.
    """
    best_effort_card_sources(repo, "put_card_sources", key, rows)


_LOG = logging.getLogger(__name__)


def resolve_rebuild_pending(repo: Any, key: ViewKey) -> None:
    """그 뷰의 다시 만들어질 뷰 기록을 지운다 — 번역 뷰는 같은 자리 원어 행이 남아 있으면 그대로 둔다.

    최선 노력이다(실패는 로그만): 못 지운 행은 다음 잡의 지문 비교가 「같음」으로 다시 지운다. 기록 표면이
    없는 저장소(픽스처)는 아무 일도 없다.
    """
    surface = (
        "resolve_rebuild_pending" if key.lang == LANG_EN else "resolve_rebuild_pending_translation"
    )
    resolver = getattr(repo, surface, None)
    if resolver is None:
        return
    try:
        resolver(key)
    except Exception:
        _LOG.warning(
            "다시 만들어질 뷰 기록 지우기 실패(%s) — 다음 잡의 비교가 다시 지운다", surface, exc_info=True
        )


def reveal_rows_by_view(
    rows: Sequence[NameRevealPendingRow],
) -> dict[ViewKey, tuple[NameRevealPendingRow, ...]]:
    """공개 회차 기록 행을 뷰별로 — 한 뷰에 이름 여럿이 기록될 수 있다."""
    grouped: dict[ViewKey, list[NameRevealPendingRow]] = {}
    for row in rows:
        grouped.setdefault(row.key, []).append(row)
    return {key: tuple(found) for key, found in grouped.items()}


def resolve_name_reveal_pending(repo: Any, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> None:
    """그 뷰의 공개 회차 기록 행 가운데 이번 잡이 읽은 행만 정리한다 — 읽은 뒤 다시 저장된 행은 남는다.

    정리는 저장소가 정한다: 대표 판이 사람 수정본이고 글자 일치 행이면 붙들고(사람 확인 대기 — 잡은 그 판의
    이름을 고치지 못한다), 나머지는 지운다. 최선 노력이다(실패는 로그만): 못 다룬 행은 다음 잡이 다시
    정리한다. 기록 표면이 없는 저장소(픽스처)는 아무 일도 없다.
    """
    if not rows:
        return
    resolver = getattr(repo, "resolve_name_reveal_pending", None)
    if resolver is None:
        return
    try:
        resolver(key, rows)
    except Exception:
        _LOG.warning("공개 회차 기록 정리 실패 — 다음 잡이 다시 정리한다", exc_info=True)


def best_effort_card_sources(repo: Any, surface: str, *args: Any) -> None:
    """카드 출처 곁표 쓰기 — **실패해도 뷰 산출을 막지 않는다**(로그만 남긴다).

    출처는 읽기 보조다. 쓰기가 예외를 내면 스킵 판정(`exists`)에서는 러너가 뷰를 부재로 읽어 LLM을
    다시 태우고, 판을 쓴 뒤에는 그 단위가 실패·격리로 적힌다 — 보조 표 하나가 산출 전체를 흔든다.
    실패한 뷰의 카드는 출처가 비어 어드민이 원천 교정을 닫으므로(틀린 출처가 붙지 않는다) 다음 잡이
    다시 싣는다. 저장 연결은 자동 커밋이라 실패한 문장이 뒤 쓰기를 막지 않는다.
    """
    writer = getattr(repo, surface, None)
    if writer is None:
        return
    try:
        writer(*args)
    except Exception:
        _LOG.warning("카드 출처 곁표 쓰기 실패(%s) — 다음 잡에서 다시 싣는다", surface, exc_info=True)


def _card_key(record: DeltaRecord) -> str:
    """카드 표지의 키 — 체인에 실제로 적힌 키(대표 id가 아니다) + 재개전 접미(`#2`)는 그대로.

    어드민 교정·삭제가 그 체인의 그 사실을 찾는 키다. 재개전 접미를 떨어뜨리면 두 번째 교전 카드의 삭제가
    첫 번째 교전까지 지운다(접미 키 삭제를 명시 거부하는 소화 규칙이 비껴간다).
    """
    if not record.raw_fold_key:
        return record.fold_key
    return record.raw_fold_key + record.fold_key[len(base_fold_key(record.fold_key)) :]


def _season_card_targets(
    core: Mapping[str, Any], records: Sequence[DeltaRecord], *, prefix: str
) -> tuple[CardTarget, ...]:
    """03 시즌 카드 지목 — 카드 한 장이 시즌 하나이고, **제목을 쓴 delta**가 교정 대상이다.

    시즌 카드는 코드가 묶으므로 병합 표시 경로를 타지 않는다. 카드에서 추출 어휘는 제목 하나뿐이고
    (구간은 회차 축, 본문은 롤링 요약이라 둘 다 코드 소유), 같은 시즌에 delta가 여럿이면 조립이
    정렬 마지막 것의 제목을 쓴다 — 그 규칙을 그대로 따라가야 어드민이 고친 제목이 실제로 바뀐다.
    """
    latest: dict[int, DeltaRecord] = {}
    for record in sorted(records, key=lambda d: (d.max_episode_touched, d.fold_key, d.delta_id)):
        value = record.payload.get("summaryTitle")
        if isinstance(value, str) and value:
            latest[record.season] = record
    out: list[CardTarget] = []
    for index, card in enumerate(core.get("season") or ()):
        record = latest.get(card.get("seasonNum"))
        if record is None:  # 제목을 쓴 delta가 없는 시즌 — 고칠 대상 자체가 없다.
            continue
        out.append(
            CardTarget(
                view_path=f"{prefix}season.{index}" if prefix else f"season.{index}",
                fold_key=record.fold_key,
                # 시즌 delta는 어휘를 payload 루트로 올린다(항목 배열이 아니다) — 경로가 비어 있다.
                fact_path="",
                episode_ordinal=record.episode_ordinal or record.max_episode_touched,
                editable_fields=("summaryTitle",),
            )
        )
    return tuple(out)


def _identity_repair(view: dict, judgment) -> dict:
    """기본 재수리 = 항등(실 자기 도구 미주입 시 — 정체 → no_progress/k_reached로 needs-human)."""
    return view


def _resolve_markers(
    *, oversize: bool, errors: tuple[str, ...], localize_ok: bool, lang: str
) -> tuple[str | None, bool]:
    """격리/폴백 마커 + gate2_passed 결정. 우선순위: oversize → schema → translation.

    `oversize`·`errors`는 메인 ∪ 오버레이 ∪ 조립 합산(오버레이 실패도 격리 마커에 반영 — F).
    """
    if oversize:
        return IsolationMarker.OVERSIZE_400KB.value, False
    if errors:
        return IsolationMarker.SCHEMA_REJECT.value, False
    if translates_lang(lang) and not localize_ok:
        # 번역 실패 — draft 유지 + 재시도(폴백 미게시). gate② 재검사 불가 → gate2_passed False.
        # 판별식은 `translates_lang` 하나다 — ko 하드코딩이면 다른 번역 언어의 실패가 payload를
        # 비우지 않은 채 통과한다.
        return IsolationMarker.TRANSLATION_FAIL.value, False
    return None, True


# ── 프리픽스 산출 성분(병행 계산 — 아직 해시 밖) ──────────────────────
# 옛 성분은 상류 원천 행을 담고 「이 뷰가 그중 무엇을 쓰는가」를 조립 **전에** 답해야 했다. 소비가
# 아직 일어나지 않은 시점이라 그 답은 대리 코퍼스 위의 추측이고, 추측은 양방향으로 틀렸다. 아래 넷은
# 같은 물음을 무LLM 프리픽스가 **실제로 만든 산출**로 답한다.
_OVERLAY_ABSENT = "absent"


def _payload_digest(payload: Mapping[str, Any]) -> str:
    return input_hash(dict(payload))


def _prefix_payload_component(prefix: ViewPrefix) -> tuple[str, ...]:
    """① 두 레인 gate① 산출 payload의 다이제스트 — 압축 카드 대체 **전** 값.

    오버레이 부재를 빈 값이 아니라 명시 표식으로 담는다. 빈 값으로 두면 필러 배지가 붙었다 떨어지는
    전이가 「오버레이가 원래 없었다」와 같은 바이트가 되어 통째로 샌다.
    """
    overlay = (
        _payload_digest(prefix.overlay.payload) if prefix.overlay is not None else _OVERLAY_ABSENT
    )
    return (f"main:{_payload_digest(prefix.main.payload)}", f"overlay:{overlay}")


def _prefix_lanes(prefix: ViewPrefix) -> tuple[tuple[str, GatedCore], ...]:
    """성분에 담을 레인 — 이름표를 붙여 두 레인의 값이 서로 자리를 바꿔도 해시가 움직이게 한다."""
    lanes = [("main", prefix.main)]
    if prefix.overlay is not None:
        lanes.append(("overlay", prefix.overlay))
    return tuple(lanes)


def grounded_glossary_entities(
    prefix: ViewPrefix,
    *,
    glossary,
    previous_text: str = "",
    stored: Sequence[str] = (),
    previous_retired_only: bool = False,
) -> tuple[str, ...]:
    """이 뷰에 닿은 것으로 관측된 등재 용어 엔티티 — **누적**(줄지 않는다).

    좁히기 축이 엔티티인 이유: gate②의 표기 교체 대상이 옛 한국어 표기인 행은 영어 원문에 그 문자열이
    아예 없다. 같은 엔티티의 등재 원어 표기가 원문에 있으면 그 용어는 이 뷰에 실린 것이고, 그 인물의
    옛 표기가 번역 산출에 나올 수 있다. 행 단위로만 좁히면 폐용 표기 행이 통째로 빠져 수기 교정이
    뷰에 도달하지 못한다(과소 = 위험).

    근거 코퍼스는 **두 레인의 gate① 이전 core ∪ 직전 게시본 payload**다. 뒤쪽이 필요한 이유는
    한국어 확정 표기가 게시본에만 있는 경우가 있어서고(실측: ko 뷰 16장 전부에서 규칙이 1~4개 늘었다),
    뒤쪽을 **누적으로** 받는 이유는 그것이 번역 모델 산출이기 때문이다. 매번 다시 재면 재번역 흔들림이
    근거를 줄이고 → 해시가 어긋나고 → 재물질화가 나고 → 다시 흔들리는 되먹임이 선다. 집합이 자라기만
    하면 흔들림은 해시를 움직일 수 없다.

    담는 것이 규칙이 아니라 엔티티라는 점이 중요하다: 확정 표기 교정은 규칙 값을 바꿔 재물질화를
    부르고, 등재 철회는 그 행이 사라져 규칙도 함께 사라진다 — 누적이 그 둘을 막지 않는다.

    `previous_retired_only`는 **판별** 자리의 값이다. 판별은 조립보다 한 잡 늦게 돌아 조립이 방금 쓴
    새 게시본을 본다 — 거기서 확정 표기까지 다시 재면 조립이 못 본 엔티티(「패닉」 속 「닉」)가 늘고,
    그 엔티티의 폐용 표기 규칙이 해시에 붙어 원천이 그대로인 뷰가 잡마다 다시 번역됐다(진격거 한국어
    17장). 판별이 게시본에서 볼 것은 **폐용 표기**뿐이다 — 그것이 남아 있을 때만 교정을 태우러 다시
    만들 이유가 있고, 확정 표기가 이미 실린 본문은 다시 만들어도 바뀔 것이 없다. 원문(core)은 두
    자리 모두 전 행을 잰다(조립이 적은 집합에 이미 들어 있어 해시가 같다).
    """
    grounded = set(stored)
    cores = "\n".join(payload_text(gated.core) for _, gated in _prefix_lanes(prefix))
    corpus = cores
    if previous_text and not previous_retired_only:
        corpus = "\n".join([cores, previous_text])
    candidates: dict[str, list[str]] = {}
    retired: dict[str, list[str]] = {}
    for row in glossary:
        if row.entity_id in grounded:
            continue
        for surface in (row.surface_en, row.display_ko):
            if surface:
                candidates.setdefault(surface, []).append(row.entity_id)
        if previous_retired_only and row.is_superseded and row.surface_en:
            retired.setdefault(row.surface_en, []).append(row.entity_id)
    if previous_retired_only and previous_text and retired:
        for surface in present_surfaces(
            previous_text, possible_surfaces(previous_text, sorted(retired)), strict=False
        ):
            grounded.update(retired[surface])
    # **2단 판정**이다. 값싼 필요조건 선별기를 먼저 돌리고, 통과분에만 매처를 돌린다 — 코드베이스가
    # 마스킹 좁히기에서 이미 쓰는 그 짝이다. 선별기만으로 끝내면 짧은 한국어 표기가 거의 항상 통과한다:
    # CJK 경로의 필요조건은 「코어 문자가 텍스트 어딘가에 다 있다」라 두 글자 표기는 어느 한국어 본문
    # 에서든 걸린다(실측: 4화 인물의 확정 표기가 경계 1·2 ko 뷰 8장에 전부 근거 있음으로 잡혔다 —
    # 그 이름은 본문 어디에도 없었다). 그러면 뒤 회차 등재가 과거 경계 뷰를 계속 흔든다.
    prefiltered = possible_surfaces(corpus, sorted(candidates))
    for surface in present_surfaces(corpus, prefiltered, strict=False):
        grounded.update(candidates[surface])
    return tuple(sorted(grounded))


def _grown_grounding(
    prefix: ViewPrefix, *, glossary, previous
) -> tuple[tuple[str, ...], tuple[str, ...]]:
    """조립이 쓰는 좁히기 근거 2축 — (닿은 엔티티, 게시본에 남은 표면). **여기서만 자란다.**

    조립은 자기가 해시에 넣은 값을 그대로 뷰 행에 적고, 판별은 그 행을 **다시 재지 않고 읽는다**.
    판별은 조립보다 나중에 돌아 이미 새로 쓰인 게시본을 보기 때문이다 — 다시 재면 조립이 못 본
    표면이 섞여 두 자리가 다른 값을 근거로 삼고, 안 변한 뷰가 전부 스테일로 잡힌다(실측으로 잡힌
    회귀다). 새 게시본에서 관측되는 표면은 그 뷰가 다음에 조립될 때 이 자리에서 합쳐진다.
    """
    previous_text = payload_text(previous.payload) if previous is not None else ""
    return (
        grounded_glossary_entities(
            prefix,
            glossary=glossary,
            previous_text=previous_text,
            stored=previous.prefix_grounded_entities if previous is not None else (),
        ),
        grounded_term_surfaces(
            glossary,
            previous_text=previous_text,
            stored=previous.prefix_grounded_surfaces if previous is not None else (),
        ),
    )


def grounded_term_surfaces(
    glossary, *, previous_text: str = "", stored: Sequence[str] = ()
) -> tuple[str, ...]:
    """이 뷰의 **게시본에 남은 것으로 관측된** 등재 원어 표면 — 누적(줄지 않는다).

    엔티티 축(`grounded_glossary_entities`)이 「이 용어가 이 뷰에 닿는가」를 답한다면, 이 축은 한
    단계 더 좁은 질문에 답한다: **gate②가 교체할 것이 실제로 있는가.** 교체는 번역 산출에 남은
    영어 표면에 걸리므로, 영어 원문에 그 표면이 있다는 사실만으로는 규칙이 산출을 바꿀 수 없다 —
    번역기가 이미 옮겨 놓았으면 교체 대상이 없다.

    근거 코퍼스가 **게시본뿐**인 이유가 그것이다(원문은 보지 않는다). 원문을 함께 보면 좁히기가
    종전으로 되돌아간다.

    **누적인 이유는 두 가지다.** ① 게시본은 번역 모델 산출이라 재물질화마다 흔들리고, 그때그때
    다시 재면 흔들림이 근거를 줄여 되먹임이 선다(0137과 같은 이유). ② 판별은 조립보다 나중에
    도는데, 조립은 「덮어쓰기 전 게시본」을 보고 판별은 「새로 쓰인 게시본」을 본다 — 누적이 아니면
    두 자리가 아예 다른 값을 근거로 삼아 판별이 거짓이 된다.

    표면 문자열을 담는다(규칙이 아니라). 확정 표기가 교정되면 규칙 값이 따라 바뀌어 재물질화를
    부르고, 등재가 철회되면 그 행이 사라져 규칙도 함께 사라진다 — 표면만 누적하면 둘 다 성립한다.
    """
    grounded = set(stored)
    if not previous_text:
        return tuple(sorted(grounded))
    candidates = sorted(
        {
            row.surface_en
            for row in glossary
            if row.surface_en and row.display_ko and row.surface_en not in grounded
        }
    )
    if candidates:
        # 마스킹 좁히기와 같은 2단 판정(값싼 선별기 → 매처).
        grounded.update(
            present_surfaces(
                previous_text, possible_surfaces(previous_text, candidates), strict=False
            )
        )
    return tuple(sorted(grounded))


def _prefix_masking_component(
    prefix: ViewPrefix,
    *,
    glossary,
    grounded_entities: Sequence[str],
    term_surfaces: Sequence[str] = (),
    render_rules: bool = False,
    retired: Sequence[RetiredNotation] = (),
) -> tuple[tuple[str, ...], ...]:
    """② 마스킹·보호·표기 치환 — payload 다이제스트가 접어 버리는 「무엇을 가렸나」.

    다이제스트만으로는 표시명 A와 B가 둘 다 이 경계에서 가려질 때 산출이 똑같이 `[???]`라 두 경우를
    가르지 못한다. 그래서 적용 표면·보호 집합을 함께 담는다.

    표기 치환 규칙은 프리픽스 payload에 자국이 없어 따로 담는다(gate②가 번역 산출 문자열에 거는
    교체다). 어느 엔티티가 이 뷰에 닿는지는 `grounded_glossary_entities`가 누적으로 답한다.
    """
    rows: list[tuple[str, ...]] = []
    lane_texts: list[tuple[str, str]] = []
    for lane, gated in _prefix_lanes(prefix):
        core_text = payload_text(gated.core)
        lane_texts.append((lane, core_text))
        # gate②가 실제로 보는 표면 — 좁히기를 여기서 그대로 돌린다(같은 함수·같은 core). 추측이
        # 아니라 소비 그대로라, 정책 행이 이 뷰의 본문에 닿지 않으면 해시가 움직이지 않는다.
        g2 = grounded_surfaces(prefix.masked_surfaces, core_text)
        rows.append(("gate1", lane, *sorted(gated.gate1.masked_surfaces)))
        rows.append(("gate2-prose", lane, *sorted(g2.prose)))
        rows.append(("gate2-structural", lane, *sorted(g2.structural)))
        # 공개된 짧은 이름 대체 — 이 뷰의 원문이 그 전체 이름을 부를 때만 성분에 싣는다(없으면 행도
        # 없어 해시가 예전 그대로다). 대체 규칙은 번역 뒤 게이트에도 걸려 앞 payload 지문만으로는 안 잡힌다.
        if g2.fallbacks:
            guards = dict(g2.fallback_guards)
            rows.append(
                (
                    "fallback",
                    lane,
                    *sorted(
                        f"{s}=>{r}" + (f"|{','.join(guards[s])}" if s in guards else "")
                        for s, r in g2.fallbacks
                    ),
                )
            )
        rows.append(("protected", lane, *gated.protected))
    core_texts = [text for _, text in lane_texts]
    rows.extend(
        _term_substitutions(
            glossary, grounded_entities, term_surfaces=term_surfaces, lane_texts=lane_texts
        )
    )
    rows.extend(
        _injection_rules(glossary, core_texts, masked_surfaces=getattr(prefix, "masked_surfaces", ()))
    )
    rows.extend(_retired_rules(retired, core_texts))
    if render_rules:
        rows.append(("rules", RENDER_RULES_VERSION))
        rows.extend(_shield_rows(getattr(prefix, "masked_surfaces", None), lane_texts))
    return tuple(rows)


def _plain_latin(surface: str) -> str:
    """결합 부호·굽은 작은따옴표를 접은 표기 — 장음 부호(「Ryū」)·「Granny’s」 방패도 라틴 표기로 본다."""
    decomposed = unicodedata.normalize("NFKD", surface.replace("’", "'").replace("‘", "'"))
    return "".join(c for c in decomposed if not unicodedata.combining(c))


def _shield_rows(
    masked_surfaces: Any, lane_texts: Sequence[tuple[str, str]]
) -> list[tuple[str, ...]]:
    """번역 뷰의 방패 성분 — 원문이 부르는 라틴 방패 표기만, 레인별로.

    방패(공개된 이름·용어 안의 토막을 가림에서 지키는 표기)는 번역 뒤 가림과 누출 검사의 산출을 바꾸는데,
    가림 표면 집합과 상관없이 움직인다(용어 행이 새로 생기거나 첫 등장 회차가 내려올 때). 성분에 없으면 이미
    게시된 「[???]린」 뷰가 다시 만들어지지 않는다. 기계 한국어 표기는 잡마다 다시 뽑힐 수 있어 라틴 원어로만
    싣고, 원문이 그 표기를 부르지 않는 뷰는 행이 없어 해시가 움직이지 않는다. 원어 뷰에는 싣지 않는다 — 라틴
    낱말 경계 매처는 원어 본문에서 토막을 가리지 않는다.
    """
    shields = (
        *(getattr(masked_surfaces, "shields", ()) or ()),
        *(getattr(masked_surfaces, "shield_sources", ()) or ()),
    )
    latin = list(dict.fromkeys(s for s in shields if is_latin_surface(_plain_latin(s))))
    if not latin:
        return []
    rows: list[tuple[str, ...]] = []
    for lane, text in lane_texts:
        present = present_surfaces(text, latin, strict=False)
        if present:
            rows.append(("shields", lane, *sorted(set(present))))
    return rows


def _retired_rules(
    retired: Sequence[RetiredNotation], core_texts: Sequence[str]
) -> list[tuple[str, ...]]:
    """이 뷰의 원문이 짧은 이름만 부르는 은퇴 표기 규칙 — 번역 캐시의 옛 표기를 다시 옮기게 하는 성분.

    규칙이 생기는 순간(인물 표기가 줄거나 바뀐 잡) 그 이름을 부른 번역 뷰만 한 번 다시 계획된다.
    원문이 그 이름을 안 부르거나 성까지 부르는 뷰는 규칙이 산출을 바꿀 수 없어 담지 않는다(번역기의
    정당한 옛 표기를 건드리지 않는 판정과 같은 기준 — `localize._retired_in`).
    """
    rows: list[tuple[str, ...]] = []
    for rule in retired:
        # 판정은 번역 쪽과 같은 단위·같은 매처다(원문 조각마다, 정당 표면은 철자 변형까지 — `calls_name`).
        # 조각을 합쳐 보면 한 조각의 「Levi Ackermann」이 다른 조각의 짧은 이름 자리까지 정당하게 만든다.
        if any(
            present_surfaces(text, [rule.surface_en], strict=False)
            and not calls_name(text, rule.legit_en)
            for text in core_texts
        ):
            rows.append(("retired", rule.surface_en, rule.retired_ko))
    return sorted(set(rows))


def _injection_rules(
    glossary, core_texts: Sequence[str], *, masked_surfaces: Any = ()
) -> list[tuple[str, ...]]:
    """번역 콜에 강제 주입되는 (원어 표면 → 확정 표기) 중 **사람이 정했고** 이 뷰의 원문에 있는 것.

    바로 위 표기 치환과 소비자가 다르다. 그쪽은 번역 산출에 남은 영어 표면을 결정적으로 갈아
    끼우는 안전망이라 근거가 **산출**이고, 이쪽은 번역기에게 「이 낱말은 이렇게 옮겨라」고 미리
    일러 주는 값이라 근거가 **원문**이다. 원문에 그 표면이 있으면 등재가 바뀔 때 산출이 실제로
    달라지고, 없으면 무엇을 등재하든 이 뷰는 한 글자도 안 변한다.

    ⚠️ **모수를 사람 권위 행으로 제한한다** — 이 좁히기가 없으면 이 성분은 재생성 폭발기다.
    글로서리는 어드민만 바꾸는 것이 아니라 매 잡의 글로서리 단계가 스윕으로 행을 새로 만든다.
    스윕 문턱이 「두 회차 이상 출현」이라, 한 회차에만 몰려 나온 낱말이 다음 회차에 한 번 더
    나오는 순간 행이 되는데 그 시점에 그 낱말은 **이미 과거 본문에 있다**. 실측(원피스 증분 런
    9개): 잡마다 기계 행이 3~9개 생기고 과거 경계 한국어 뷰 20장 중 6~14장이 재물질화됐는데,
    그 재생성으로 바뀐 번역은 0건이었다(확정 표기가 이미 게시본에 실려 있었다). 남는 것은 판
    신설과 승인 상태 강등, 그리고 심판 콜뿐이다.

    더 나쁜 축은 표기 자체가 잡마다 다시 표집된다는 것이다 — 저장 표기를 씨앗으로 안 쓰고 사고
    강도도 없다. 실측: 같은 코퍼스 8런에서 표면 20%가 런마다 다른 표기였고, 「Ryomen Sukuna」는
    다섯 런에 걸쳐 세 표기 사이를 진동했다(그 한 행의 반경이 한국어 뷰 30장 중 22장). 기계 표기를
    모수에 두면 **모델 표집 잡음이 재생성 트리거로 승격된다.**

    사람이 넣은 표기는 그 두 성질이 없다 — 잡이 다시 표집하지 않고, 바뀌는 것은 어드민이 실제로
    등재·교정·철회했을 때뿐이다. 그것이 이 성분이 원래 잡으려던 사건이다. 기계 행의 표기가
    갈리는 것도 다음 뷰부터는 그대로 반영된다(주입 맵 자체는 전량이다) — 해시에 안 담는다는 것은
    「그 변화로 과거 뷰를 다시 만들지 않는다」는 뜻이지 규칙이 안 걸린다는 뜻이 아니다.

    매칭은 **레포 표준 매처**를 쓴다. 부분 문자열로 보면 양쪽으로 샌다(실측: 두 글자 표면 「Mi」가
    「Mixed」 안쪽에 걸리고, 「Cursed Corpse」는 원문이 소문자·복수형이라 안 걸린다).

    표기 미확보 행은 주입 맵에서 빠지므로 여기서도 빠진다(원어 레인은 브리지가 표기를 통째로
    비워 이 성분이 항상 빈다 — 그 뷰엔 주입이 없는 것이 정확한 값이다).

    기계 행 가운데 **승격 애칭 인물의 본명 표기 행**(`is_promoted_real_name`)만 예외로 받는다. 위 두
    폭발 성질이 그 행에는 없다 — 스윕이 낱말을 세어 만드는 행이 아니라 출연 목록 본명과 맞는 명단 이름
    행에서 결정적으로 서고, 표기는 그 행의 한국어 표시명을 그대로 옮겨 잡마다 다시 표집되지 않는다.
    빼 두면 그 행이 생겨도 이미 「류 데라」로 옮겨진 츠가이 3화 이후 한국어 뷰가 다음 잡에서 다시
    만들어지지 않는다. 그 행은 이 경계에서 주입이 허용될 때만 담는다 — 번역 콜이 같은 필터
    (`injectable_glossary`)로 공개 전 이름의 행을 빼므로, 공개 전 회차의 뷰는 원문에 그 이름이 있어도
    산출이 그대로이고 해시도 움직이지 않는다.
    """
    promoted = injectable_glossary(
        [row for row in glossary if getattr(row, "is_promoted_real_name", False)], masked_surfaces
    )
    rows = [
        row
        for row in glossary
        if row.display_ko and row.surface_en and getattr(row, "human_authored", False)
    ]
    rows.extend(row for row in promoted if row.display_ko and row.surface_en)
    if not rows:
        return []
    present = set(
        present_surfaces(" ".join(core_texts), [row.surface_en for row in rows], strict=False)
    )
    rules = {(row.surface_en, row.display_ko) for row in rows if row.surface_en in present}
    return [("inject", surface_en, display_ko) for surface_en, display_ko in sorted(rules)]


def _term_substitutions(
    glossary,
    grounded_entities: Sequence[str],
    *,
    term_surfaces: Sequence[str],
    lane_texts: Sequence[tuple[str, str]] = (),
) -> list[tuple[str, ...]]:
    """닿는 엔티티의 **(교체 대상 표면 → 확정 표기)** 쌍 — gate② 표기 일관성의 입력 그대로.

    좁히기 축이 **행마다 다르다**. 엔티티 축만 쓰면 같은 인물의 별칭 행이 새로 등재되는 순간 그
    별칭이 본문에 없는 뷰까지 규칙 집합이 움직인다(run17 실측: 과거 경계 재생성 13장 중 6장이 이
    경로였다). 그렇다고 전부 행 축으로 바꿀 수도 없다 — 폐용 표기 행의 표면은 옛 KO 표기라 영어
    원문에 문자열조차 없어, 행 축으로는 근거를 영영 못 찾고 수기 교정이 뷰에 도달하지 못한다.

    그래서 둘로 가른다:
      - **폐용 표기 행**(`is_superseded`) → 엔티티 축 유지. 표기 교정의 전파 경로가 이 행이다.
      - **나머지 등재 행** → 자기 `surface_en`이 **게시본에 남은 것으로 관측된** 표면일 때만
        (`grounded_term_surfaces` — 누적).

    뒤쪽 축이 원문(core)이 아닌 이유가 이 함수의 핵심이다. gate②의 교체는 core가 아니라 **번역
    산출에 남은 영어 표면**에 걸린다. core를 근거로 삼으면 「번역기가 이미 옮겨서 교체할 것이 없는」
    규칙까지 들어오고, 그런 규칙이 하나 늘 때마다 산출이 한 글자도 안 변할 뷰가 통째로 재물질화된다.

    실측이 그 크기를 재 줬다(원피스 1~4화 증분): 과거 경계 뷰 12장이 재생성됐고 **전부** 이
    경로였는데, 그 12장 어디에도 교체 대상 표면이 없었다 — 치환은 한 번도 발화하지 않았고, 재생성된
    뷰가 달라진 것은 재번역의 비결정성 때문이었다. 글로서리 26행 × 게시 KO 뷰 40장 전수 대조에서도
    잔재는 0건이다. 번역기가 실패했을 때만 의미가 있는 안전망을 상시 발화 가정으로 달고 있었다.

    **해시에서 빠지는 것이 규칙이 안 걸린다는 뜻은 아니다.** 해시는 「다시 만들까」를 정하고 조립은
    그 시점의 규칙 전량을 적용한다 — 좁히기가 놓친 규칙도 그 뷰가 다른 이유로 재물질화되는 순간
    그대로 걸린다. 반드시 전파돼야 하는 표기 교정은 위의 폐용 행이 엔티티 축으로 따로 진다.

    표기 미확보 행(EN 뷰는 브리지가 표기를 비운다)은 규칙이 성립하지 않아 빠진다 — 영어 뷰의 이
    성분이 항상 비는 것이 정확한 값이다(그 뷰엔 표기 치환이 없다).

    폐용 표기 행은 gate②와 같은 규칙 객체(`gates.superseded_rule`)를 거친다. 옛 표기가 다른 행의 현행
    표기 자체인 규칙은 gate②가 레인마다 그 레인의 원문으로 가르므로, 여기서도 레인 원문(`lane_texts` —
    레인 이름과 원문의 쌍)마다 같은 판정을 내려 걸리는 레인 이름을 `if:` 표지로 덧붙이고, 어느 레인에서도
    안 걸리면 규칙을 싣지 않는다(안 걸리는 규칙이 해시를 흔들지 않게). 표지는 걸리는 레인이 전부여도
    붙는다 — 필러 오버레이가 있는 뷰에서 한 레인만 조건을 채우면 다른 레인의 산출은 이 수정으로 바뀌는데,
    표지 없이 예전처럼 두 칸짜리 값을 실으면 해시가 예전과 바이트까지 같아 그 레인의 잘못 바뀐 게시본이
    다시 조립되지 않는다. 그 대가로 원문 조건 규칙이 걸린 뷰는 배포 뒤 한 번 다시 조립된다(산출이 같으면
    번역 캐시 적중·판정 승계). 현행 표기를 보호하며 걸리는 규칙은 그 보호 표기를 덧붙인다 — 보호도 원문
    조건도 없는 규칙의 값은 예전 그대로다. 현행 표기는 뷰에 닿은 엔티티만이 아니라 글로서리 전체에서
    모은다(gate②가 받는 행이 전체다).
    """
    entities = set(grounded_entities)
    surfaces = set(term_surfaces)
    current = current_notations(glossary)
    rows = [
        row
        for row in glossary
        if row.display_ko and row.surface_en and row.entity_id in entities
    ]
    rules: set[tuple[str, ...]] = set()
    for row in rows:
        if not row.is_superseded:
            continue
        rule = superseded_rule(row, glossary, current)
        marks = [f"keep:{g}" for g in rule.keep]
        if rule.rivals:
            lanes = [lane for lane, text in lane_texts if rule.applies_to(text)]
            if not lanes:
                continue
            marks += [f"if:{lane}" for lane in lanes]
        rules.add((row.surface_en, row.display_ko, *marks))
    rules |= {
        (row.surface_en, row.display_ko)
        for row in rows
        if not row.is_superseded and row.surface_en in surfaces
    }
    return [("term", *rule) for rule in sorted(rules)]


def _prefix_card_targets_component(prefix: ViewPrefix) -> tuple[tuple[str, ...], ...]:
    """③ 두 레인 카드 지목 좌표(게시본 좌표) — payload 밖 컬럼이지만 레인 core 조립이 결정적으로 낸다.

    추출 어휘 스키마 개정·체인 좌표 교정이 payload를 안 바꾸고 이 값만 바꾸는 경로가 있다. 행에 실리는
    값과 같은 게시본 좌표로 낸다 — resolve 앞 좌표로 내면 드롭 대응이 바뀌어도 해시가 가만히 있다.
    """
    return _card_targets_rows(_prefix_shown_targets(prefix))


def _prefix_shown_targets(prefix: ViewPrefix) -> tuple[CardTarget, ...]:
    """프리픽스 두 레인 카드 지목을 게시본 좌표로 — 해시 성분과 스킵 경로 곁표가 같은 값을 본다."""
    return shown_targets(
        (*prefix.main_targets, *prefix.overlay_targets),
        prefix.main.moves,
        prefix.overlay.moves if prefix.overlay is not None else {},
    )


def _card_targets_rows(targets: Sequence[CardTarget]) -> tuple[tuple[str, ...], ...]:
    return tuple(
        (
            target.view_path,
            target.fold_key,
            target.fact_path,
            str(target.episode_ordinal),
            "|".join(target.editable_fields),
        )
        for target in targets
    )


def _prefix_signals_component(
    folded_deltas, *, policy_rows, glossary, prefix: ViewPrefix, key: ViewKey
) -> tuple[tuple[str, ...], ...]:
    """④ 신호 **판정 자체** + 검수 사유 재료 — 소비처와 같은 함수를 부른다.

    물질화의 산출은 payload만이 아니라 뷰 행이다. `auto_activated` 토글·글로서리 provenance 변경은
    payload를 한 바이트도 안 바꾸면서 검수 큐 라우팅을 가르고, 자막 신뢰도 재채점은 delta 본문·버전을
    그대로 둔 채 `forward_bleed`를 뒤집는다 — 원천 행을 담는 성분으로는 둘 다 안 잡히던 자리다.

    **정본 미확보 표면**도 같은 부류다. 확정 한국어 표기 없이 원어만 등재된 행은 그 원어가 이 뷰의
    원문에 있으면 검수 사유(정본 미확보)를 세우는데, 본문 바이트는 한 곳도 안 바뀐다. 다른 성분은
    전부 확정 표기를 요구해(표기 치환 규칙·마스킹 표면·이름 자동 활성) 이 축을 못 본다 — 옛 글로서리
    성분이 원어까지 담아 잡던 자리라, 안 담으면 교체가 만드는 회귀다. 소비처와 같은 색인 함수를 같은
    술어로 돌린다(원어가 원문에 등장하는가). 근거는 gate① 산출 payload 전량이라 소비처보다 넓다 —
    번역 대상 밖 필드까지 세므로 과포함이고, 방향이 안전한 쪽이다.

    LLM 이후 축(마스킹 폴백·격리·뷰층 하네스)은 담지 않는다. 프리픽스가 알 수 없는 값이고, 기본값
    False로 눌러 담으면 성분이 「그 신호는 항상 꺼져 있다」고 거짓말한다.
    """
    signals = aggregate_signals(folded_deltas, policy_rows=policy_rows, glossary_rows=glossary)
    return (
        ("forward_bleed", str(signals.signal_forward_bleed)),
        ("harness", str(delta_harness_marker(folded_deltas))),
        ("enriched_auto", str(signals.signal_enriched_auto)),
        ("name_auto", str(signals.signal_name_auto)),
        ("bleeding", *sorted(d.delta_id for d in folded_deltas if d.forward_bleed)),
        # 환각 자문도 같은 부류다 — 재채점이 delta 본문·버전을 그대로 둔 채 플래그만 뒤집는
        # 축이라, 성분에 없으면 해소·신규 판정이 재물질화를 못 부르고 advisory 사유 행의 교체
        # 수명이 집행되지 않는다.
        ("hallucination", *sorted(d.delta_id for d in folded_deltas if d.hallucination)),
        ("canon_unresolved", *_unresolved_surfaces(prefix, glossary=glossary, key=key)),
    )


def _unresolved_surfaces(prefix: ViewPrefix, *, glossary, key: ViewKey) -> tuple[str, ...]:
    """이 뷰의 원문에 등장하는 **정본 미확보 등재 원어** — 검수 사유 「정본 미확보」의 재료.

    원어 뷰는 빈 값이다. 정본 미확보 판정은 번역 경로 안에서만 나고, 브리지가 원어 뷰의 확정 표기를
    통째로 비우므로 여기서 세면 전 행이 미확보로 잡힌다(정반대 값).
    """
    if not translates_lang(key.lang):
        return ()
    unresolved = build_canon_index(glossary).unresolved
    if not unresolved:
        return ()
    source = "\n".join(payload_text(gated.payload) for _, gated in _prefix_lanes(prefix))
    # 판정 술어는 사유 쪽(term_canon_misses)과 **같은 함수 하나**다 — 갈리면 성분과 사유가 다른
    # 우주를 봐서, 사유가 안 서는 뷰가 표기 등재·해제만으로 재물질화된다(어절 경계 오탐의 재현).
    return tuple(sorted(surface for surface in unresolved if surface_in_source(surface, source)))


# ── 절단선 뒤 입력 성분(병행 계산 — 아직 해시 밖) ──────────────────────
# 프리픽스가 흡수하지 못하는 축만 남았다. 넷은 절단선 뒤 LLM 콜의 정체성이고(압축·번역·심판), 하나는
# gate② 뒤에 심기는 값이다(프로젝션). 이 다섯이 `LanePipeline`·`project()`·심판 컨텍스트의 인자와
# 1:1이라, 그 시그니처가 늘면 성분도 늘어야 한다 — 목록이 짧다는 것이 곧 이 설계의 위험 지점이다.
_ABSENT = "absent"


def _model_of(model_identity, role: str) -> str:
    """역할 배정 모델 하나 — 배정이 없으면 빈 문자열(그 콜이 이 배선에 없다)."""
    return next((m for r, m in model_identity if r == role), "")


def _compaction_ref_component(prefix: ViewPrefix) -> tuple[str, ...]:
    """⑤ 이 뷰가 실을 압축 카드의 (행 키, 본문 지문) — LLM 없이 결정적.

    카드를 싣는지는 재사용 판정(`_compaction_plan`)이 정하고, 그 판정은 항목 선택·그룹 텍스트·압축
    세대의 함수다. 셋 중 하나가 바뀌면 저장 카드가 판정에서 빠져 본문 지문이 부재 표식으로 바뀌므로,
    버전을 따로 담지 않아도 전이가 보인다. 버전을 담지 않는 것이 요점이다 — 버전에는 한때 제조법이
    들어 있었고, 옛 제조법으로 만든 카드를 싣는 뷰가 제조법 교체만으로 흔들리면 안 된다.

    압축 대상 밖 블록·임계 미만 뷰는 부재를 **명시 표식**으로 담는다(빈 값으로 두면 카드가 붙었다
    떨어지는 전이가 안 보인다 — 오버레이와 같은 이유).
    """
    ref = prefix.compaction_ref
    return (ref[0], ref[2]) if ref is not None else (_ABSENT,)


def _view_axes(
    key: ViewKey, *, render_prompts: RenderPrompts, model_identity, compacts: bool | None = None
) -> tuple[str, ...]:
    """이 뷰가 실제로 태우는 제조 축 — 번역(번역 뷰) · 압축(카드를 싣는 원어 뷰) · 루브릭(심판 배선).

    원어 뷰는 번역 콜이 아예 없고, 번역 뷰는 압축 콜이 아예 없다(카드 문장은 원천 스냅샷으로 온다).
    `compacts` = 그 뷰가 압축 계획을 갖는가(선별 항목이 압축 임계 이상). 모르면(None) 블록으로 가른다 —
    임계 미만 뷰는 카드도 압축 콜도 없어 압축 세대가 그 산출을 바꿀 수 없다.
    루브릭 축은 **채점 역할 배정**에 건다 — 심판 모델이 곧 그 역할의 배정값이라 배정이 없으면 심판이
    설 수 없다. 루브릭 문자열에만 걸면 「심판은 도는데 축은 빈」 상태가 타입으로 막히지 않는다.
    """
    axes: list[str] = []
    if render_prompts.localize and translates_lang(key.lang):
        axes.append(AXIS_TRANSLATION)
    if (
        key.block_type in COMPACTABLE_PROSE_BLOCKS
        and not translates_lang(key.lang)
        and compacts is not False
    ):
        axes.append(AXIS_COMPACTION)
    if _model_of(model_identity, "scoring") or render_prompts.judge:
        axes.append(AXIS_RUBRIC)
    return tuple(axes)


def _output_generations_component(
    key: ViewKey, *, render_prompts: RenderPrompts, model_identity, compacts: bool | None = None
) -> tuple[str, ...]:
    """Ⅳ 이 뷰가 태우는 축의 **산출 세대** — 올리면 그 축을 쓰는 뷰만 다시 만들어진다.

    제조법(프롬프트·모델)이 아니라 세대를 담는 것이 이 성분의 전부다: 비용 전용 변경은 세대를 그대로
    두어 기존 뷰를 건드리지 않고, 산출을 바꾸려는 변경만 세대를 올린다(`materialize.recipe`).
    재수리 상한(`k_view`)은 여기에도 없다 — 상한을 올릴 때만 상한 소진 뷰가 재생성 후보가 된다
    (`k_view_raised`).
    """
    return tuple(
        f"{axis}={GENERATIONS[axis]}"
        for axis in _view_axes(
            key, render_prompts=render_prompts, model_identity=model_identity, compacts=compacts
        )
    )


def _view_generations(
    key: ViewKey,
    *,
    render_prompts: RenderPrompts,
    model_identity,
    compacts: bool | None = None,
    judged: bool = True,
) -> dict[str, int]:
    """제조 기록에 남기는 축별 세대 — 이 판이 실제로 태운 축만.

    `judged` = 게시 판정이 있는가(심판이 봤거나 승계했다). 판정할 프로즈가 없는 판은 루브릭 세대를 올려도
    산출이 바뀌지 않으므로 기록하지 않는다 — 기록이 곧 세대 상향 재실행의 반경이다(`generation_behind`).
    """
    return {
        axis: GENERATIONS[axis]
        for axis in _view_axes(
            key, render_prompts=render_prompts, model_identity=model_identity, compacts=compacts
        )
        if judged or axis != AXIS_RUBRIC
    }


def _legacy_applicable(
    key: ViewKey, *, render_prompts: RenderPrompts, model_identity, compacts: bool | None = None
) -> bool:
    """옛 정의(v1.2.0)의 저장 해시를 받아들일 수 있는가 — 이 뷰가 쓰는 축이 전부 1세대일 때만.

    옛 행은 전부 1세대 산출이다. 어느 축이든 세대를 올렸으면 그 축을 쓰는 옛 행은 다시 만들어져야 하므로
    옛 정의로 알아봐 주면 안 된다.
    """
    return all(
        GENERATIONS[axis] == 1
        for axis in _view_axes(
            key, render_prompts=render_prompts, model_identity=model_identity, compacts=compacts
        )
    )


def _v120_identity(
    key: ViewKey,
    *,
    render_prompts: RenderPrompts,
    model_identity,
    compaction_ref: tuple[str, ...] | None = None,
) -> LegacyIdentity:
    """옛 정의의 제조법 성분 3종 — 그 시절 산식 그대로, 제조법 자리는 v1.2.0 운영 값.

    옛 산식은 번역 정체성을 번역 뷰에만, 심판 정체성을 채점 배선에만 실었다(재수리 상한 포함). 자리의
    유무는 지금 배선으로 가르고 값은 v1.2.0 운영 제조법으로 채운다 — 지금 제조법으로 채우면 제조법이
    한 번 바뀐 뒤로 옛 행이 전부 어긋난다.
    """
    localize: tuple[str, ...] = ()
    if render_prompts.localize and translates_lang(key.lang):
        localize = (V120.localize, V120.generation_model)
    judge: tuple[str, ...] = ()
    if _model_of(model_identity, "scoring") or render_prompts.judge:
        judge = (V120.judge, V120.scoring_model, f"k_view={V120.k_view}")
    return LegacyIdentity(
        compaction_ref=compaction_ref if compaction_ref is not None else (_ABSENT,),
        localize_identity=localize,
        judge_identity=judge,
    )


def _projection_inputs_component(
    key: ViewKey, *, ctx, prefix: ViewPrefix, song_rows
) -> tuple[tuple[str, ...], ...]:
    """⑨ project가 gate② **뒤에** 심는 값 중 **이 블록이 실제로 심는 것만**.

    프리픽스 payload에 자국이 없는 축이다 — 축 필드·회차 제목·곡 링크는 전부 게이트와 번역을 지난 뒤
    코드가 얹는다. 블록을 가려 담는 것이 핵심이다: 옛 성분은 축 3필드를 블록 무관하게 담고 전면 반경을
    달아, 작품 표시명 교정 하나가 전 블록 전 뷰를 재물질화시켰다.

    곡 링크는 URL 3튜플이 아니라 **렌더될 URL 문자열**이다. fallback 검색 URL의 재료가 카탈로그 곡
    제목·가수인데 옛 성분은 승인 URL만 담아, 제목·가수 교정이 어느 성분도 안 움직이는 공백이었다.
    곡명·가수는 계약상 비번역 경로라 gate① 산출에서 읽어도 게시본과 같은 문자열이다.
    """
    rows: list[tuple[str, ...]] = []
    if key.block_type in AXIS_STAMP_BLOCKS:
        rows.append(("axis", str(ctx.season_id), str(ctx.episode_id)))
    if key.block_type == BLOCK_CHARACTER_GRAPH:
        rows.append(("anime_title", ctx.anime_title))
    if key.block_type == BLOCK_EPISODE_SUMMARY:
        rows.append(("episode_title", str(ctx.episode_id), ctx.episode_title))
    if key.block_type == BLOCK_MUSIC_RELEASES:
        index = SongLinkIndex.build(song_rows)
        for item in prefix.main.payload.get("music", []) or ():
            if not isinstance(item, dict):
                continue
            # 소비처(`apply_song_links`)와 **같은 정규화 함수**를 쓴다 — 여기서만 다르게 읽으면
            # 성분이 가리키는 URL과 실제 렌더될 URL이 갈린다.
            title = field_text(item.get("title"))
            artist = field_text(item.get("artist")) or None
            rows.append(("song", title, *resolve_song_urls(title, index, payload_artist=artist)))
    return tuple(rows)


def _build_components(
    *,
    folded_deltas,
    glossary,
    ctx,
    policy_rows,
    song_rows,
    key: ViewKey,
    model_identity,
    render_prompts: RenderPrompts,
    config: MaterializeConfig,
    prefix: ViewPrefix,
    grounded_entities: Sequence[str] = (),
    term_surfaces: Sequence[str] = (),
) -> InputHashComponents:
    """입력 해시 성분 전량 구성(완전성 — 하나라도 빠지면 stale 거짓).

    성분은 **이 뷰가 실제로 만든 산출**(프리픽스 4종)·**절단선 뒤 단계가 읽는 내용 입력**(3종)·**산출
    세대**다(제조법은 성분이 아니다 — 제조 기록). 상류 원천 행을 담고 「이 뷰가 그중 무엇을 쓰는가」를
    조립 전에 추측으로 좁히던 구조를 버렸다 — 소비 대상 문자열이 아직 없는 시점에 답해야 했으므로 그
    답은 대리 코퍼스 위의 추측이었고, 과포함(산출 불변인데 해시가 움직임)과 과소(산출이 달라지는데
    해시가 부동) 양쪽으로 틀렸다.

    좁히기가 남아 있는 자리는 하나뿐이고 그것도 추측이 아니다: 표기 치환 규칙은 이 뷰에 닿는 엔티티의
    것만 담는데, 그 판정 근거를 **관측으로 누적**한다(`grounded_glossary_entities`).
    """
    return InputHashComponents(
        prefix_payload=_prefix_payload_component(prefix),
        prefix_masking=_prefix_masking_component(
            prefix,
            glossary=glossary,
            grounded_entities=grounded_entities,
            term_surfaces=term_surfaces,
        ),
        prefix_card_targets=_prefix_card_targets_component(prefix),
        prefix_signals=_prefix_signals_component(
            folded_deltas, policy_rows=policy_rows, glossary=glossary, prefix=prefix, key=key
        ),
        compaction_ref=_compaction_ref_component(prefix),
        contract_version=schema_content_hash(key.block_type),
        projection_inputs=_projection_inputs_component(
            key, ctx=ctx, prefix=prefix, song_rows=song_rows
        ),
        output_generations=_output_generations_component(
            key,
            render_prompts=render_prompts,
            model_identity=model_identity,
            compacts=prefix.compaction_ref is not None,
        ),
    )


def _stable(rows) -> list:
    """None 혼입 튜플의 결정적 정렬(str-key) — 해시 리스트 순서 안정성(None<int 비교 회피)."""
    return sorted(rows, key=lambda t: tuple(str(v) for v in t))


# ── Node 인터페이스 래퍼 ──────────────────────────────────
class MaterializeNode:
    """물질화 DAG 노드 — (작품×N×언어×블록) 단위 멱등. 재개·오케스트레이션은 러너 몫(내용 주소 식별자 규율).

    격리-진행형(ISOLATE_PROCEED): 격리 뷰는 검수 큐로, 나머지는 진행. 상태 전이는 draft 산출까지.
    """

    node_id = NODE_ID

    def __init__(
        self,
        repo: MaterializeRepository,
        config: MaterializeConfig,
        localizer: Localizer,
        *,
        blocks: Sequence[str],
        model_identity: tuple[tuple[str, str], ...],
        render_prompts: RenderPrompts,
        langs: Sequence[str] = LANGS,
        judge: ViewJudge | None = None,
        repair_binder: ViewRepairBinder | None = None,
        quality_sink: QualityReviewSink | None = None,
        translation_cache: TranslationCacheStore | None = None,
        reason_sink: ViewReviewReasonSink | None = None,
        bleed_reader: BleedEvidenceReader | None = None,
        summary_llm=None,
        ability_compressor=None,
    ) -> None:
        self._repo = repo
        self._config = config
        self._localizer = localizer
        # 압축 카드 생산 경계(원어 조립의 조건부 단계) — 미주입 = 카드 미생산(원문 폴백).
        self._summary_llm = summary_llm
        # 능력 설명 압축기(임계 초과 행 한정) — 미주입 = 원문 유지.
        self._ability_compressor = ability_compressor
        self._blocks = tuple(blocks)
        self._langs = tuple(langs)
        self._model_identity = model_identity
        self._render_prompts = render_prompts
        self._judge = judge
        self._repair_binder = repair_binder
        self._quality_sink = quality_sink
        # 미주입 = 조립마다 새 캐시(재번역 전량). 실 번역 LLM 배선에서는 반드시 주입한다.
        self._translation_cache = translation_cache
        # 검수 사유 적재(비차단) — 미주입 = 신호만 남고 사유는 남지 않는다(종전 상태).
        self._reason_sink = reason_sink
        self._bleed_reader = bleed_reader

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> list[Unit]:
        """(작품×N×언어×블록) 단위 목록(결정적). 재개 시에도 전량 — 스킵은 러너 2단 검증.

        ⚠️ **신규 회차 0 잡**(명령 소화 전용 증분 — 케이스 18)은 요청 구간이 공집합이라
        여기서 낼 단위가 없다(경계 미확정 = 빈 목록). 그 잡의 부분 재물질화 단위는 입력 해시 기반
        재물질화 판별이 산출한다(2단계) — 여기서 경계값을 추정하지 않는다.

        ⚠️ **열린 끝점**(`start`/`end` None = "생략 = 전체")도 여기서는 빈 목록이다 —
        이 노드는 회차 축을 읽지 않으므로 경계를 추정할 근거가 없다(공집합과 같은 이유). 열린 구간을
        실 데이터 경계로 해소해 넘기는 것은 회차 축을 아는 컴포지션 루트 래퍼의 몫이다
        (`pipeline.assembly.RematerializingMaterializeNode._with_resolved_range`) — 해소 없이 이
        노드를 직접 쓰면 뷰 0행인 채 잡이 succeeded로 끝난다.
        """
        self.invalidate_gate_cache()  # 노드 실행 경계 — 게이트 입력을 새로 읽는다.
        return [view_unit(key) for key in self.planned_keys(job)]

    def planned_keys(self, job: JobSpec) -> list[ViewKey]:
        """이 잡이 계획한 뷰 4튜플(결정적) — `plan`과 verdict 격리율 분모의 **단일 산식**.

        분모를 여기서 뽑아 쓰지 않으면 계획과 보고가 갈라진다("격리율 분모 = 이번 잡이 계획한
        뷰 단위 수"). 부분 재물질화 단위까지 계획하는 래퍼는 이 메서드를 자기 계획으로 덮는다.
        """
        keys: list[ViewKey] = []
        episode_range = job.episode_range
        if episode_range.is_empty or episode_range.start is None or episode_range.end is None:
            return keys
        for n in range(episode_range.start, episode_range.end + 1):
            for lang in self._langs:
                for block in self._blocks:
                    keys.append(
                        ViewKey(anime_id=job.anime_id, boundary_n=n, lang=lang, block_type=block)
                    )
        return keys

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        """단위 물질화 — draft 뷰 산출·기록. 격리분은 isolated=True(게시 대상 제외·검수 큐)."""
        key = _key_from_coords(unit.coords)
        outcome = assemble_view(
            key,
            repo=self._repo,
            config=self._config,
            localizer=self._localizer,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
            judge=self._judge,
            repair_binder=self._repair_binder,
            quality_sink=self._quality_sink,
            translation_cache=self._cache_for(key),
            reason_sink=self._reason_sink,
            bleed_reader=self._bleed_reader,
            summary_llm=self._summary_llm,
            ability_compressor=self._ability_compressor,
        )
        return RunResult(
            output_hash=outcome.record.input_hash,
            isolated=outcome.record.is_isolated,
            # 원문 금지(원문 비저장) — 상태·불리언·건수만. 요약 폐기는 격리가 아니다(원문 폴백으로 게시된다).
            detail={
                "status": outcome.record.status,
                "summary_discarded": outcome.summary_discarded,
                "summary_missing": outcome.summary_missing,
                # 카드 생산이 산출을 폐기한 사유 — 조용한 원문 폴백 금지의 관측. 불리언만 남기던 시절엔
                # 폐기 33건의 갈래(길이·전송·형태)를 관측 로그를 다시 뒤져야 알 수 있었다(실측). 사유
                # 문자열은 어휘(카드 형태·길이·전송 예외 종류)뿐이라 원문 비저장 규율 안이다.
                "compaction_discarded": bool(outcome.compaction_discard_reason),
                "compaction_discard_reason": outcome.compaction_discard_reason,
                # 카드가 품은 마스킹 대상 이름 수(폐기 아님 — 게시 게이트가 가린다).
                "compaction_leaks": outcome.compaction_leaks,
                # reveal 유도 실패 자산 수 — 0이 아니면 이미지 비용이 나가는데 안 나가는 자산이 있다.
                "image_reveal_gaps": len(outcome.image_reveal_gaps),
                # 출연 표출 게이트 — 드롭 수·발동 여부(비활성 = 목록 부재 또는 대조율 임계 미만).
                "cast_gate_drops": len(outcome.cast_gate_drops),
                "cast_gate_active": outcome.cast_gate_active,
            },
        )

    def _cache_for(self, key: ViewKey) -> TranslationCache | None:
        """이 뷰가 쓸 번역 캐시 — 무효화 축은 네임스페이스가 진다(`translation_namespace`)."""
        if self._translation_cache is None:
            return None
        return self._translation_cache.cache_for(
            translation_namespace(lang=key.lang),
            recipe=recipe_origin(self._localizer.model, self._localizer.prompt_version),
        )

    def exists(self, unit: Unit) -> bool:
        """산출물 존재(2단 검증 ②) — **입력 해시 content-addressed**(재실행 단위·멱등).

        ⚠️ "뷰 행이 있는가"가 아니라 "**같은 입력 해시로** 산출된 뷰가 있는가"다("동일 해시 재실행
        스킵"). 행 존재만 보면 상류 교정으로 입력 해시가 바뀐 뷰를 러너 2단 검증이 스킵해, 재물질화
        후보로 판별된 뷰가 영영 재생성되지 않는다(스테일 영구화 · 이름/정책 교정이 뷰에 도달
        못 하는 게이팅 회귀 경로 — 적대 검토 confirmed). 비교값은 판별 ②단계와 동일한 무LLM 프리픽스
        해시라 추가 비용은 뷰당 밀리초다.
        """
        key = _key_from_coords(unit.coords)
        stored = self._repo.stored_input_hash(key)
        if stored is None:
            return False
        # **격리된 판은 산출물이 아니다.** 격리는 「이번엔 못 만들었다」이고 그 행은 payload를 비운
        # draft라, 그것을 산출물로 세면 러너 2단 검증이 그 단위를 스킵한다 — 재시도가 필요한 바로 그
        # 뷰가 재시도에서 빠지고, 스킵은 옛 격리 플래그를 승계하므로 **격리율이 그대로 재현된다**.
        # 실측(진격의 거인 3차 발주): 어제 번역 실패로 격리된 한국어 뷰 147개가 전량 스킵되면서
        # 격리율 0.294가 그대로 다시 서 아무 일도 하지 않고 차단됐다. 격리가 많았던 잡이 재발주로
        # 회복할 수 없는 구조였다.
        view = self._repo.get_view(key)
        if view is not None and view.is_isolated:
            return False
        prefix = build_prefix(
            key,
            repo=self._repo,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
        )
        # **카드를 못 실은 판도 산출물이 아니다.** 생산 폐기·전송 실패는 원문 폴백으로 게시되므로
        # 격리가 아니지만, 해시가 그대로라 여기서 스킵되면 그 폴백이 영구화된다(`card_expected_
        # but_absent`). 생산 전제가 서는 뷰만 재시도 대상이다 — 압축 비대상은 종전대로 스킵된다.
        # 압축 LLM이 미주입인 노드는 재시도해도 만들 수 없으므로 이 판정을 열지 않는다(열면 그 뷰가
        # 매 런 재조립된다 — 만들 수 없는 것을 계속 다시 시도하는 셈이다).
        if self._summary_llm is not None and card_expected_but_absent(
            key, prefix, config=self._config
        ):
            return False
        if k_view_raised(view, self._config):
            return False
        current = stored in prefix_hashes(
            key,
            repo=self._repo,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
            prefix=prefix,
        )
        if current:
            # 스킵되는 뷰도 카드 출처는 지금 사실로 싣는다 — 출처는 입력 해시 밖 읽기 보조라, 여기서
            # 안 실으면 출처를 처음 내는 배포 전에 산출된 뷰는 다시 만들어지기 전까지 출처가 없다.
            _put_card_sources(self._repo, key, sources_rows(_prefix_shown_targets(prefix)))
        return current

    def artifact_missing(self, unit: Unit) -> bool:
        """이 뷰의 산출물이 **아예 없는가** — 러너의 드리프트(이중 상태) 판정 축.

        `exists`는 「같은 입력 해시로 산출된 뷰가 있는가」라 상류가 정당하게 바뀌면 거짓이 된다.
        그 거짓을 드리프트로 읽으면 정상 재물질화마다 경보가 뜬다 — 새 회차 하나가 과거 경계 뷰
        40장의 해시를 움직이면 경보도 40건이다. 여기 물음은 그것과 달리 「행이 있기는 한가」이고,
        없을 때만이 기록과 산출물이 어긋난 상태다.
        """
        return self._repo.get_view(_key_from_coords(unit.coords)) is None

    def verdict(self, job: JobSpec) -> Verdict:
        """격리-진행형 종료 조건 — 격리율은 러너가 전환 임계와 비교.

        판정 시점에 출연 게이트 관측을 함께 영속한다 — 래퍼(부분 재물질화)는 이 메서드를 타지
        않으므로(verdict_over 직행) `record_cast_observation`을 별도로 부른다.
        """
        verdict = self.verdict_over(self.planned_keys(job))
        verdict.detail.update(self.record_cast_observation(job))
        return verdict

    def invalidate_gate_cache(self) -> None:
        """노드 실행 경계의 게이트 메모 무효화 — 래퍼 plan(base.plan 우회)도 이걸 부른다."""
        invalidate_cast_gate_cache(self._repo)

    def record_cast_observation(self, job: JobSpec) -> dict[str, Any]:
        """출연 게이트 관측 영속 + 판정 detail 조각 — verdict(맨 노드·래퍼)가 부른다.

        작품 축 1행 upsert(발동·대조율·드롭 목록 — 종전 실효 표면 0) + 발동 전이 여부. 전이
        1회 = 그 작품 전 뷰 재물질화라, 진동 빈도의 실측이 히스테리시스 폭 결정에 선행한다
        (값 🔴 방침 — 지금은 관측만).
        """
        gate = cast_gate_for(self._repo, job.anime_id, self._config)
        previous = self._repo.cast_gate_outcome(job.anime_id)
        # 드롭 모수 = 확신 인물 종류 전체 — 게이트가 떨어뜨린 자가 누구인지(집단·서술 지칭 포함 —
        # 「왜 화면에 없나」의 답은 한 곳에 모인다).
        universe = {
            row.entity_id
            for row in self._repo.entity_names(job.anime_id, LANG_EN)
            if is_confident_person_id(row.entity_id)
        }
        outcome = CastGateOutcome(
            anime_id=job.anime_id,
            active=gate.active,
            match_ratio=gate.match_ratio,
            confident_total=gate.confident_total,
            matched=len(gate.matched),
            dropped=gate.dropped(universe),
            unmatched=gate.unmatched(universe),
            # 이 호출은 물질화를 끝까지 돈 뒤(verdict)다 — 지금의 병합·분류가 뷰에 반영됐다는 표식.
            registry_digest=registry_digest(self._repo, job.anime_id, self._config),
        )
        self._repo.put_cast_gate_outcome(outcome)
        # 인물별 대조 결과·신호(FDH-355) — 같은 게이트·같은 모수로 작품 전체를 다시 적는다. 이 표면을 모르는
        # 저장소(픽스처)는 건너뛴다.
        replace = getattr(self._repo, "replace_cast_gate_entities", None)
        if replace is not None:
            replace(job.anime_id, cast_gate_entities(self._repo, job.anime_id, gate, universe))
        return {
            "cast_gate_active": gate.active,
            "cast_match_ratio": round(gate.match_ratio, 4),
            "cast_gate_drops": len(outcome.dropped),
            # 목록과 못 이은 확신 인물 수 — 표출은 유지되지만 검수 대상(무매칭 = 등재 유지).
            "cast_gate_unmatched": len(outcome.unmatched),
            # 직전 관측 대비 발동이 뒤집혔는가 — 진동 빈도 실측의 원천(직전 없음 = 전이 아님).
            "cast_gate_transitioned": previous is not None and previous.active != gate.active,
        }

    def verdict_over(self, keys: Sequence[ViewKey]) -> Verdict:
        """계획 뷰 집합에 대한 격리율 산출 — 분자 = 격리 마커 뷰, 분모 = 계획 뷰 수.

        ⚠️ 분모를 비운 채 반환하면 `isolation_ratio`가 **항상 0**이라, localize 장애로 뷰 100%가
        격리돼도 잡이 succeeded·exit 0·마커 0으로 끝난다. 분모는 이번 잡이 계획한 뷰 단위 수
        (부분 재물질화 단위 포함)이며 extract·process의 관례와 같다.

        뷰 행이 아예 없는 계획 단위도 격리로 센다 — 산출물 없음은 게시 대상 부재라 통과로 볼 수 없다
        (조용한 0 금지).
        """
        isolated = sum(1 for key in keys if self._is_isolated(key))
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,  # 격리-진행형은 격리율로 판정(러너가 임계 집행).
            isolated_count=isolated,
            isolation_denominator=len(keys),
            detail={"planned_views": len(keys)},
        )

    def _is_isolated(self, key: ViewKey) -> bool:
        view = self._repo.get_view(key)
        return view is None or view.is_isolated


def view_unit(key: ViewKey) -> Unit:
    """뷰 4튜플 → 러너 실행 단위(단일 정의 — 부분 재물질화 배선이 같은 키 산식을 재사용한다)."""
    from orchestration.hashing import unit_key

    return Unit(
        node=NODE_ID,
        key=unit_key(
            NODE_ID, "view", anime=key.anime_id, n=key.boundary_n, lang=key.lang, block=key.block_type
        ),
        coords=key.as_dict(),
    )


def _key_from_coords(coords) -> ViewKey:
    return ViewKey(
        anime_id=coords["anime_id"],
        boundary_n=coords["boundary_n"],
        lang=coords["lang"],
        block_type=coords["block_type"],
    )
