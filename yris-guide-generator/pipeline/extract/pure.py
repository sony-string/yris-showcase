"""추출 순수 호출 진입점 — 생성+그라운딩+수리+민팅 조립(DB 무접근, 러너 소비).

한 (회차×블록)의 delta를 산출한다: ① generate_grounded(call+parse+grounding+K 재호출) → ②
(선택) delta층 수리 루프(채점 교대, K=2) → ③ fold 키 민팅(레지스트리 스냅샷 경유 ·
레인 스코프) → BlockExtraction 반환. **DB 접근·영속·멱등 스킵·디스패치는 노드/러너 몫**이다.

회차 스탬프·레인은 코드가 찍는다(LLM 출력 회차 숫자 미사용). 파싱/그라운딩 실패가 K 재호출
후에도 남으면 그 (회차×블록)을 격리한다(빈 delta '성공' 금지 — 노드가 마커·경보로 승격).
"""

from __future__ import annotations

from dataclasses import dataclass, replace
from typing import TYPE_CHECKING

from observability.trace import set_current_loop_round
from registry.minting import mint_fold_key, mint_topic_key

from pipeline.extract.block_payload import inject_entity_refs, topic_word
from pipeline.extract.call import ExtractionInput, generate_grounded
from pipeline.extract.delta import DeltaFact, cited_digest_for
from pipeline.extract.errors import ExtractionError, SchemaViolation
from pipeline.extract.repair import (
    Decision,
    ScoreVerdict,
    StopReason,
    render_previous_output,
    render_repair_notes,
    run_delta_repair_loop,
)
from pipeline.extract.vocab import EntityKind, uses_topic_key

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from llm.client_extract import StructuredExtractionClient
    from registry.entity import EntityRecord
    from registry.snapshot import RegistrySnapshot

    from pipeline.extract.delta import LineCitation
    from pipeline.extract.grounding import GroundingOutcome
    from pipeline.extract.repair import DeltaLayerScorer, Finding
    from pipeline.extract.vocab import Block, Lane


@dataclass(frozen=True)
class OpenThread:
    """아직 종결되지 않은 지속 사건 1건(전투) — 추출 콜 컨텍스트 재료.

    `fold_key`는 이미 민팅된 키이고 `name`은 그 키의 표시명이다. 프롬프트에는 **이름과 시작 회차만**
    싣는다: 키를 그대로 보여 주면 모델이 키 문자열을 지어내기 시작하고, 키 발급은 코드 몫이다
    (모든 fold 키는 레지스트리 경유). 같은 사건으로 판단해 같은 이름을 쓰면 민팅이 같은 키로 접는다.
    """

    fold_key: str
    name: str
    start_episode: int
    # 마지막 교전 회차와 종료 기록 여부 — 모델이 「이어진 전투인가, 끝난 전투의 뒷정리인가」를 가를
    # 재료다. 종료로 기록된 사건도 창 안이면 싣는다: 회차 끝 시점 판단이 이르게 「끝남」으로 찍힌
    # 전투를 다음 회차가 같은 이름으로 잇는 유일한 자리라, 목록에서 빼면 같은 전투가 새 카드가 된다.
    last_fought_episode: int = 0
    ended: bool = False


def render_open_threads(threads: Sequence[OpenThread]) -> str:
    """최근 사건 목록 렌더 — `- 이름 (N화 시작 · 마지막 교전 M화[ · 종료로 기록됨])`. 원문 유입 없음."""
    lines = []
    for t in threads:
        fought = t.last_fought_episode or t.start_episode
        tail = " · 종료로 기록됨" if t.ended else ""
        lines.append(f"- {t.name} ({t.start_episode}화 시작 · 마지막 교전 {fought}화{tail})")
    return "\n".join(lines)


@dataclass(frozen=True)
class KnownTopic:
    """주제 키 블록에서 이전 회차들이 이미 다룬 주제어 1건 — 추출 콜 컨텍스트 재료.

    `topic`은 그 키를 민팅한 주제어(모델이 쓴 제목)이고 `fold_key`는 거기서 나온 키다. 프롬프트에는
    **주제어와 첫 등장 회차만** 싣는다 — 진행 중인 사건 목록과 같은 규율이다(키를 보여 주면 모델이
    키 문자열을 지어내기 시작하고, 키 발급은 코드 몫이다). 같은 대상으로 판단해 같은 주제어를 쓰면
    민팅이 같은 키로 접는다.

    주제 키에는 노출 시작 회차라는 축이 없어(엔티티 의미론 비적용) 이름 목록 같은 reveal 가드가
    필요하지 않다. 목록에 실리는 것은 전부 **이번 회차보다 앞선 회차**의 산출이라 앞선 정보만 간다.
    """

    fold_key: str
    topic: str
    first_episode: int


def render_known_topics(topics: Sequence[KnownTopic]) -> str:
    """이미 다룬 주제어 목록 렌더 — `- 주제어 (N화)`. 원문 유입 없음(제목·회차 번호만)."""
    return "\n".join(f"- {t.topic} ({t.first_episode}화)" for t in topics)


@dataclass(frozen=True)
class KnownEntry:
    """엔티티 키 카드 블록에서 이전 회차들이 이미 적은 항목 1건 — 이름과 요지.

    엔티티 키 블록의 재사용 수단은 이름 재민팅뿐인데, 대장이 이름만 실으면 「같은 대상인가」를
    판별할 재료가 없다 — 실측: 능력표가 1화 능력의 다른 측면을 2화에서 새 이름으로 세워 같은
    내용이 카드 두 장으로 갈렸다. 요지가 보이면 그 판별이 이름 자리에서 성립한다.

    `name`은 그 키를 민팅한 **첫 표기**다(나중 회차가 표현을 바꿔도 처음 쓴 이름이 키의 정체성 —
    주제어 목록과 같은 규율). `summary`는 가장 최근 서술의 요지로, 자막 원문이 아니라 이 파이프라인이
    이미 산출·저장한 값이라 원문 비저장 규율과 무저촉이다.
    """

    name: str
    summary: str
    # 그 항목의 fold 키 — 모델이 이름으로 보고한 「이번 회차 사용」을 코드가 키로 되돌리는 축(프롬프트에는
    # 싣지 않는다).
    fold_key: str = ""


# 요지 렌더 길이 상한 — 판별 재료로는 앞부분이면 충분하고, 전체를 실으면 목록이 프롬프트를 먹는다.
KNOWN_ENTRY_SUMMARY_CHARS = 200


def render_known_entries(entries: Sequence[KnownEntry]) -> str:
    """이미 적은 항목 목록 렌더 — `- 이름: 요지`(요지는 상한까지만)."""
    lines = []
    for entry in entries:
        gist = entry.summary.strip()
        if len(gist) > KNOWN_ENTRY_SUMMARY_CHARS:
            gist = gist[:KNOWN_ENTRY_SUMMARY_CHARS].rstrip() + "…"
        lines.append(f"- {entry.name}: {gist}" if gist else f"- {entry.name}")
    return "\n".join(lines)


@dataclass(frozen=True)
class MintedName:
    """추출이 등록하는 boundary-versioned 표시명(extract 쓰기). reveal = 첫 등장 회차(as-of-N).

    이름은 그 회차에 노출된다(reveal=N). 정합이 자막 근거로 하향할 수 있다(lower-only).
    """

    entity_id: str
    display_name: str
    reveal_episode: int


@dataclass(frozen=True)
class BlockExtraction:
    """한 (회차×블록) 추출 결과(순수 — 영속 전). 노드가 버전 append·엔티티 등록·판정 영속에 소비."""

    block: Block
    episode_ordinal: int
    lane: Lane
    filler_arc_id: str | None
    facts: tuple[DeltaFact, ...]
    new_entities: tuple[EntityRecord, ...]
    new_names: tuple[MintedName, ...]
    reasoning_citations: tuple[LineCitation, ...]
    isolated: bool
    isolation_reason: str | None = None  # 격리 사유(진단 문자열만). None = 정상.
    # 「이번 회차에 이 블록이 담을 사실이 없음」 명시 선언 — 격리가 아니라 정상 0건 종료다.
    # 노드가 이 값으로 '사건 없음'과 '추출 실패'를 갈라 기록한다(격리율 지표 오염 차단).
    absence_declared: bool = False
    ungrounded_count: int = 0  # 근거 없어 격리된 delta 수(관측 — MON-3)
    language_drift_count: int = 0  # 출력 언어 고정 위반으로 격리된 delta 수(관측)
    # 이름·주제어 어휘 밖 고유명으로 격리된 delta 수(수리 콜 1회 뒤에도 남은 것 — 관측)
    unsupported_name_count: int = 0
    cross_lane_count: int = 0  # 교차-레인 충돌로 격리된 엔티티 수(필러 분류 오류 의심)
    # 하네스 자문 판정(scorer 주입 시) — 노드가 quality_review 영속.
    harness_decision: Decision | None = None
    harness_stop_reason: StopReason | None = None
    harness_confidence: float | None = None
    harness_rounds: int = 0
    # 마지막 채점의 지적 목록 — 판정만 싣던 동안 불합격 기록에 「무엇이 지적됐는지」가 없었다.
    harness_findings: tuple[Finding, ...] = ()
    # 이번 회차에 쓰였지만 새 사실이 없어 delta가 없는 기존 항목의 fold 키(능력표 사용 보고) — 노드가
    # 사용 기록으로 영속하고 물질화의 최근 창이 「이번 회차 능력」으로 싣는다.
    used_keys: tuple[str, ...] = ()
    # 무판정 정지의 시도별 실패 종류 — 그 정지에서 지적은 정상적으로 비므로, 판정 기록이 「왜 판정이
    # 없나」를 말하려면 이 값이 노드까지 가야 한다(운영에서 서버 로그 없이 원인을 가르는 재료).
    harness_judge_failures: tuple[str, ...] = ()


def _isolated(
    block: Block, episode_ordinal: int, lane: Lane, arc: str | None, reason: str
) -> BlockExtraction:
    return BlockExtraction(
        block=block,
        episode_ordinal=episode_ordinal,
        lane=lane,
        filler_arc_id=arc,
        facts=(),
        new_entities=(),
        new_names=(),
        reasoning_citations=(),
        isolated=True,
        isolation_reason=reason,
    )


def extract_block(
    *,
    client: StructuredExtractionClient,
    model: str,
    retries: int,
    block: Block,
    lines: Sequence[str],
    episode_ordinal: int,
    anime_id: int,
    lane: Lane,
    filler_arc_id: str | None,
    snapshot: RegistrySnapshot,
    scorer: DeltaLayerScorer | None = None,
    safety_check: Callable[[GroundingOutcome], bool] | None = None,
    open_threads: Sequence[OpenThread] = (),
    known_topics: Sequence[KnownTopic] = (),
    known_entries: Sequence[KnownEntry] = (),
    k: int = 2,
    name_vocabulary: frozenset[str] | None = None,
) -> BlockExtraction:
    """(회차×블록) 추출 순수 실행. 실패 시 격리 결과 반환(예외를 삼키지 않고 격리로 승격)."""
    scoped = snapshot.lane_scoped(lane, filler_arc_id)  # — 프롬프트 컨텍스트용(재사용 유도).
    # 지목 라벨 → 기존 fold 키. 프롬프트에는 라벨만 실리고 키는 여전히 감춘다(키를 보여 주면
    # 모델이 키 문자열을 지어낸다) — 되돌리는 일은 코드 몫이다. 같은 라벨이 둘이면 먼저 온 쪽이
    # 이긴다: 라벨은 주제어에서 나오고 주제어는 정규화되어 키가 되므로, 라벨이 같으면 키도 같다.
    continuation_keys: dict[str, str] = {}
    for candidate in known_topics:
        continuation_keys.setdefault(candidate.topic.strip(), candidate.fold_key)
    continuation_keys.pop("", None)
    inp = ExtractionInput(
        block=block,
        lines=lines,
        registry_context=scoped.render_context(),
        open_threads=render_open_threads(open_threads),
        known_topics=render_known_topics(known_topics),
        known_entries=render_known_entries(known_entries),
        topic_candidates=tuple(continuation_keys),
        known_names=tuple(e.name for e in known_entries if e.fold_key),
        name_vocabulary=name_vocabulary,
    )
    # 사용 보고 이름 → 키(같은 이름이 둘이면 먼저 온 쪽 — 목록 렌더 순서와 같다).
    used_keys_by_name: dict[str, str] = {}
    for entry in known_entries:
        if entry.fold_key:
            used_keys_by_name.setdefault(entry.name.strip(), entry.fold_key)

    def _generate(
        verdict: ScoreVerdict | None = None, current: GroundingOutcome | None = None
    ) -> GroundingOutcome:
        # 재생성 = 직전 산출 + 직전 심판 지적을 프롬프트에 싣는다(critique-and-revise — 지적 항목만
        # 수정·제거·보강, 나머지 유지. 미탑재면 백지 재추출로 퇴화해 비지적 사실까지 churn한다).
        # 첫 생성(verdict 없음)은 두 섹션 다 미탑재.
        call_inp = inp
        if verdict is not None:
            call_inp = replace(
                inp,
                repair_notes=render_repair_notes(verdict),
                previous_output="" if current is None else render_previous_output(current),
            )
        return generate_grounded(client, model=model, inp=call_inp, retries=retries)

    decision: Decision | None = None
    stop_reason: StopReason | None = None
    confidence: float | None = None
    rounds = 0
    findings: tuple[Finding, ...] = ()
    judge_failures: tuple[str, ...] = ()
    try:
        set_current_loop_round(0)  # 첫 생성 = 라운드 0 — 하네스 루프 관측 좌표(재생성은 루프가 얹는다).
        final = _generate()
        # 사건 없음 선언은 채점할 산출이 없다 — 심판을 태우면 빈 카드를 두고 판정이 돌고, 재생성
        # 압력이 없는 사실을 만들어 내는 방향으로 작동한다.
        if scorer is not None and safety_check is not None and not final.absence_declared:
            # 수리 루프도 재생성(_generate)이 K 재호출 소진 시 예외를 던질 수 있어 try 안에 둔다(조용한 성공
            # 금지).
            result = run_delta_repair_loop(
                round0=final, regenerate=_generate, scorer=scorer, safety_check=safety_check, k=k
            )
            final = result.final
            decision, stop_reason, rounds, confidence = (
                result.decision,
                result.stop_reason,
                result.rounds,
                result.confidence,
            )
            findings = result.findings
            judge_failures = result.judge_failures
    except ExtractionError as exc:
        # 파싱/호출/barren 실패가 K 재호출 후에도 남음(round0·재생성 어디서든) → 격리 승격(조용한 성공 금지 —
        # 예외
        # 삼키지 않고 격리로, 마커는 노드). 순수 경로도 예외 대신 격리 결과를 받는다.
        return _isolated(block, episode_ordinal, lane, filler_arc_id, f"{type(exc).__name__}: {exc}")
    finally:
        set_current_loop_round(None)  # 이후 민팅엔 LLM 콜이 없다 — 좌표 잔존 방지.

    # 민팅은 **전체 스냅샷** 경유(스코프 밖 동명 충돌을 봐야 파손 차단).
    try:
        facts, new_entities, new_names, cross_lane = _mint(
            final, block, episode_ordinal, anime_id, lane, filler_arc_id, snapshot,
            continuation_keys,
        )
    except ExtractionError as exc:
        # 민팅 단계 실패(주제어 결손 등)도 격리로 승격한다 — 노드 예외로 새면 단위가 무증상 실패한다(조용한
        # 성공 금지).
        return _isolated(block, episode_ordinal, lane, filler_arc_id, f"{type(exc).__name__}: {exc}")
    # 인용 문장 지문 — 인용한 줄의 원문이 지금도 그대로인지 맞대는 재료(원문은 저장하지 않는다).
    facts = tuple(replace(f, cited_digest=cited_digest_for(f.citations, lines)) for f in facts)
    return BlockExtraction(
        block=block,
        episode_ordinal=episode_ordinal,
        lane=lane,
        filler_arc_id=filler_arc_id,
        facts=facts,
        new_entities=new_entities,
        new_names=new_names,
        reasoning_citations=final.reasoning_citations,
        isolated=False,
        absence_declared=final.absence_declared,
        ungrounded_count=len(final.ungrounded),
        language_drift_count=len(final.language_drift),
        unsupported_name_count=len(final.unsupported_names),
        cross_lane_count=cross_lane,
        harness_decision=decision,
        harness_stop_reason=stop_reason,
        harness_confidence=confidence,
        harness_rounds=rounds,
        harness_findings=findings,
        harness_judge_failures=judge_failures,
        # 사용 보고는 새 사실을 실은 delta와 겹치지 않는다 — 같은 키에 delta가 있으면 그 delta가 이미
        # 「이번 회차에 나왔다」를 말하므로 기록은 없는 쪽만 남긴다.
        used_keys=tuple(
            key
            for key in dict.fromkeys(
                used_keys_by_name[name] for name in final.used_known if name in used_keys_by_name
            )
            if key not in {fact.fold_key for fact in facts}
        ),
    )


def _mint(
    outcome: GroundingOutcome,
    block: Block,
    episode_ordinal: int,
    anime_id: int,
    lane: Lane,
    filler_arc_id: str | None,
    full_snapshot: RegistrySnapshot,
    continuation_keys: Mapping[str, str] | None = None,
) -> tuple[tuple[DeltaFact, ...], tuple[EntityRecord, ...], tuple[MintedName, ...], int]:
    """그라운딩 통과 delta에 fold 키를 결정적으로 민팅(전체 스냅샷 경유). 신규 엔티티·이름 dedup.

    **키 계열은 블록이 정한다**(규약): 인물 필수 3블록은 엔티티 참조 키(LLM의 raw 이름·확신 축
    경유), 나머지 7블록은 payload 주제어에서 나오는 블록 스코프 주제 키다. 주제 키는 엔티티가
    아니므로 `entity`/`entity_name` 행을 만들지 않는다 — 종류·기원 레인·reveal 같은 엔티티 의미론이
    적용되지 않는 키다(스포일러 판정 축을 갖지 않는다는 뜻이기도 하다).

    payload의 **엔티티 이름도 여기서 참조 id가 된다**(게이팅 회귀 금지): 주체는 민팅된 fold 키를 코드가 찍고,
    payload가 가리키는 다른 인물(관계 대상·능력 사용자)은 같은 민팅 규칙으로 키를 받아 이름
    자리를 대체한다. 영속되는 payload에 raw 이름이 남지 않으므로, 표시명 노출은 물질화 resolve의
    reveal ≤ N 게이팅 하나로 통제된다.
    """
    facts: list[DeltaFact] = []
    new_entities: dict[str, EntityRecord] = {}
    new_names: dict[tuple[str, str], MintedName] = {}
    counters = {"cross_lane": 0}

    def _mint_one(name: str, kind: EntityKind, *, confident: bool, target: bool = False) -> str:
        mint_result, record = mint_fold_key(
            name=name,
            kind=kind,
            anime_id=anime_id,
            snapshot=full_snapshot,
            confident=confident,
            lane=lane,
            filler_arc_id=filler_arc_id,
            target=target,
        )
        if mint_result.cross_lane_collision:
            counters["cross_lane"] += 1
        if not mint_result.reused:
            # 신규 엔티티만 등록 — 이미 있는 엔티티의 이름 reveal(첫 등장 회차)은 as-of-N상 앞선다.
            new_entities.setdefault(record.entity_id, record)
            new_names.setdefault(
                (mint_result.fold_key, name),
                MintedName(
                    entity_id=mint_result.fold_key,
                    display_name=name,
                    reveal_episode=episode_ordinal,
                ),
            )
        return mint_result.fold_key

    def _mint_subject(delta) -> str:
        """delta 주체의 fold 키 — 주제 키 블록은 payload 주제어에서, 그 외는 엔티티 민팅에서.

        주제어 실재는 파싱 단계에서 이미 검증됐다(없으면 SchemaViolation → 재호출·격리) — 여기
        도달한 주제 키 블록 delta에는 주제어가 있다.
        """
        if uses_topic_key(block):
            # 지목이 있으면 **제목이 아니라 지목이 키를 정한다**. 이게 이 채널의 존재 이유다 —
            # 강화·소멸이 제목에서 키를 받던 동안, 모델이 같은 대상을 다른 표현으로 부르는 순간
            # 새 키가 생겨 앞선 항목과 영영 갈렸다(fold는 키 단위라 사후 복구가 없다). 지목을
            # 쓰면 제목 표현이 흔들려도 키가 흔들리지 않는다.
            #
            # 지목 라벨의 후보 실재는 파싱에서 이미 닫혔다(열거 + 결정적 재확인) — 여기 도달한
            # 지목은 반드시 대응 키를 갖는다. 그래도 대응이 비면 조용히 새 키를 만들지 않고
            # 격리로 승격한다(키를 발명하면 이 변경이 막으려는 상태로 되돌아간다).
            pointer = delta.continues.strip()
            if pointer:
                existing = (continuation_keys or {}).get(pointer)
                if existing is None:
                    msg = f"{block.value} delta 지목 {pointer!r}에 대응하는 기존 키 없음 — 민팅 불가"
                    raise SchemaViolation(msg)
                return existing
            topic = topic_word(block, delta.payload)
            if topic is None:  # 파싱 검증을 지났으면 도달 불가 — 도달하면 격리(조용한 키 발명 금지).
                msg = f"{block.value} delta 주제어 부재 — 주제 키 민팅 불가"
                raise SchemaViolation(msg)
            return mint_topic_key(
                topic=topic, block=block, anime_id=anime_id, snapshot=full_snapshot
            ).fold_key
        return _mint_one(delta.name, delta.entity_kind, confident=delta.confident)

    for g in outcome.grounded:
        fold_key = _mint_subject(g.delta)
        payload = inject_entity_refs(
            block,
            g.delta.payload,
            subject_id=fold_key,
            # payload가 가리키는 대상은 인물이다(관계 대상·능력 사용자) — 주체 종류와 무관.
            mint_name=lambda name, confident=g.delta.confident: _mint_one(
                name, EntityKind.CHARACTER, confident=confident, target=True
            ),
        )
        facts.append(
            DeltaFact(
                block=block,
                kind=g.delta.kind,
                fold_key=fold_key,
                payload=payload,
                citations=g.citations,
            )
        )
    return (
        tuple(facts),
        tuple(new_entities.values()),
        tuple(new_names.values()),
        counters["cross_lane"],
    )
