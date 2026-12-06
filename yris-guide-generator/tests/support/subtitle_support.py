"""자막 트랙 테스트 지원 — 접점 포트 페이크·픽스처(실 LLM 0·외부 API 0·실 DB 0).

접점(episode_axis· delta· 채점 함수·LLM)은 전부 페이크 주입 — 통합 시 정본으로
치환한다. 시계·id는 결정적.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from adapters.subs import SubsSourceError, RawEntryFile
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.subtitle.config import SubtitleConfig
from pipeline.subtitle.ports import AxisPosition, DeltaRef, ScoringVerdict

if TYPE_CHECKING:
    from collections.abc import Sequence

    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from pipeline.subtitle.records import HarnessFinding


# ── episode_axis 페이크 ──────────────────────────────────────
class FakeEpisodeAxis:
    """`EpisodeAxisPort` 인메모리 — 방영 통산화·subs 매핑·Fandom 근거."""

    def __init__(
        self,
        aired: Sequence[int],
        *,
        fandom: dict[tuple[int, int], list[str]] | None = None,
        seasons: dict[int, tuple[int, int]] | None = None,
        manual_urls: dict[int, str] | None = None,
    ) -> None:
        self._aired = sorted(aired)
        # 통산 → 어드민이 직접 매단 파일 주소(계약 `map_subtitle_file`).
        self._manual_urls = manual_urls or {}
        self._subs: dict[tuple[int, str, str], tuple[int, str]] = {}
        self._fandom = fandom or {}
        # 통산 → (시즌, 시즌내 번호). 주지 않으면 시즌 좌표가 없는 축이다 — 시즌 로컬 번호를
        # 옮길 재료가 없다는 실제 상태(시즌 보간 실패 회차)를 그대로 재현한다.
        self._seasons = seasons or {}

    def aired_ordinals(self, anime_id: int) -> list[int]:
        return list(self._aired)

    def manual_file_url(self, anime_id: int, episode_ordinal: int) -> str | None:
        return self._manual_urls.get(episode_ordinal)

    def axis_positions(self, anime_id: int) -> list[AxisPosition]:
        return [
            AxisPosition(
                ordinal=ordinal,
                season=self._seasons.get(ordinal, (None, None))[0],
                in_season_no=self._seasons.get(ordinal, (None, None))[1],
            )
            for ordinal in self._aired
        ]

    def max_aired_ordinal(self, anime_id: int) -> int | None:
        return max(self._aired) if self._aired else None

    def record_subs_mapping(
        self, anime_id: int, entry: str, file: str, ordinal: int, provenance: str
    ) -> None:
        self._subs[(anime_id, entry, file)] = (ordinal, provenance)

    def subs_ordinal(self, anime_id: int, entry: str, file: str) -> int | None:
        rec = self._subs.get((anime_id, entry, file))
        return rec[0] if rec else None

    def subs_mapping_is_manual(self, anime_id: int, entry: str, file: str) -> bool:
        rec = self._subs.get((anime_id, entry, file))
        return bool(rec) and rec[1] == "manual"

    def subs_files_for(self, anime_id: int, episode_ordinal: int) -> list[tuple[str, str]]:
        return [
            (entry, file)
            for (a, entry, file), (ordinal, _prov) in self._subs.items()
            if a == anime_id and ordinal == episode_ordinal
        ]

    def fandom_evidence(self, anime_id: int, episode_ordinal: int) -> list[str]:
        return list(self._fandom.get((anime_id, episode_ordinal), []))

    # 테스트 헬퍼(포트 밖) — provenance 단정용.
    def provenance_of(self, anime_id: int, entry: str, file: str) -> str | None:
        rec = self._subs.get((anime_id, entry, file))
        return rec[1] if rec else None


# ── subs HTTP 페이크 ───────────────────────────────────────────────
class FakeSubsFetcher:
    """`SubsFetcher` 페이크 — 픽스처 파일 목록·자막 줄. 에러 경로도 재현(ⓒ)."""

    def __init__(
        self,
        files: Sequence[RawEntryFile],
        *,
        lines: dict[str, list[str]] | None = None,
        raise_on_entry: bool = False,
        raise_on_file: frozenset[str] = frozenset(),
    ) -> None:
        self._files = list(files)
        self._lines = lines or {}
        self._raise_on_entry = raise_on_entry
        self._raise_on_file = raise_on_file

    def entry_files(self, anime_id: int) -> Sequence[RawEntryFile]:
        if self._raise_on_entry:
            raise SubsSourceError("모사 엔트리 소스 에러")
        return list(self._files)

    def subtitle_lines(self, file_url: str) -> Sequence[str]:
        if file_url in self._raise_on_file:
            raise SubsSourceError("모사 파일 소스 에러")
        return list(self._lines.get(file_url, []))


def entry_file(entry: str, file: str, *, season: int | None = None) -> RawEntryFile:
    """RawEntryFile 빌더 — URL은 파일명 유래(결정적·메타데이터만).

    `season`을 주지 않으면 엔트리 시즌 미상이다 — 등록에서 시즌을 못 받은 작품의 실제 상태다.
    """
    return RawEntryFile(
        entry=entry,
        file=file,
        entry_url=f"https://subs.example/entry/{entry}",
        file_url=f"https://subs.example/file/{entry}/{file}",
        season=season,
    )


# ── SubtitleSource 페이크(회차→doc 직접 주입 — derive/enrich 테스트용) ─
class FakeSubtitleSource:
    """`SubtitleSource` 페이크 — 회차별 doc 직접 주입(없는 회차 = 자막 부재).

    매핑 후보를 따로 주지 않으면 **doc이 있는 회차마다 확정 매핑 후보를 만들어 준다**. 실 어댑터에서
    「그 회차 자막을 받을 수 있다」와 「그 회차 매핑이 확정돼 있다」는 같은 사실의 양면이라, 페이크가
    둘을 어긋나게 두면 매핑 검증을 통과한 회차의 자막을 못 받거나 그 반대가 된다.
    """

    def __init__(self, docs=None, mappings=None, *, entry: str = "s1", enabled: bool = True) -> None:
        self._docs = docs or {}  # ordinal -> SubtitleDoc
        self._entry = entry
        self._enabled = enabled
        self._mappings = list(mappings) if mappings is not None else self._mappings_from_docs()

    @property
    def enabled(self) -> bool:
        return self._enabled

    def _mappings_from_docs(self):
        return [
            _fixture_mapping(self._entry, ordinal) for ordinal in sorted(self._docs)
        ]

    def list_mappings(self, anime_id: int):
        return list(self._mappings)

    def fetch_subtitle(self, anime_id: int, episode_ordinal: int):
        return self._docs.get(episode_ordinal)


def _fixture_mapping(entry: str, ordinal: int):
    """doc 보유 회차의 확정 매핑 후보(파일명은 파서가 그 회차로 읽는 형태)."""
    from pipeline.subtitle.ports import MappingCandidate

    file = f"Fixture - {ordinal:02d}.ass"
    return MappingCandidate(
        source="subs",
        entry=entry,
        file=file,
        entry_url=f"https://subs.example/entry/{entry}",
        file_url=f"https://subs.example/file/{entry}/{file}",
        resolved_ordinal=ordinal,
        parser_ordinals=(ordinal,),
        placement_estimates=(ordinal,),
    )


def confirm_absence(store, anime_id: int, *ordinals: int, source: str = "subs") -> None:
    """어드민 부재 확정 시드 — 무자막 진행을 기대하는 테스트의 전제를 명시한다."""
    from pipeline.subtitle.records import AbsenceIssue

    for ordinal in ordinals:
        store.put_absence_issue(
            AbsenceIssue(
                anime_id=anime_id, episode_ordinal=ordinal, source=source, is_confirmed=True
            )
        )


def subtitle_doc(lines, *, track: str = "plain", cues=None):
    """SubtitleDoc 빌더(전이 — 저장 금지 원문). `cues`를 주면 줄과 1:1인 큐를 싣는다."""
    from pipeline.subtitle.ports import SubtitleDoc

    return SubtitleDoc(track=track, lines=tuple(lines), cues=None if cues is None else tuple(cues))


def dialogue_rows(
    start: float, count: int, *, step: float = 4.0, length: float = 3.0, text: str = "本編の台詞"
):
    """합성 대사 큐 행 — start초부터 step초 간격, 줄마다 length초. `timed_rows`에 넘긴다."""
    return [(start + step * k, start + step * k + length, f"{text}{k}") for k in range(count)]


def timed_rows(rows):
    """(시작, 끝, 줄[, 스타일[, 묶음]]) 행 → (줄 목록, 줄과 1:1인 큐). 묶음을 안 주면 행마다 다른 묶음이다.

    자막 원문을 흉내 내지 않는 합성 줄만 쓴다 — 시각·스타일·SRT 큐 묶음만 실제 관례를 따른다.
    """
    from pipeline.subtitle.ports import SubtitleCue

    lines, cues = [], []
    for index, row in enumerate(rows):
        start, end, text = row[0], row[1], row[2]
        style = row[3] if len(row) > 3 else ""
        group = row[4] if len(row) > 4 else index + 1
        lines.append(text)
        cues.append(SubtitleCue(start=start, end=end, style=style, group=group))
    return lines, cues


class FakeNameSurfaces:
    """`NameSurfacePort` 페이크 — 작품별 알려진 이름 표기(결정적 스캔 입력) + 출연 목록.

    출연 목록을 주지 않으면 빈 목록이다 — 종전 페이크(출연 목록 없음)와 같은 동작이라 등장 근거·화자
    표기 근거가 둘 다 비고, 그 축을 보는 테스트만 `cast`를 준다.
    """

    def __init__(self, surfaces=(), *, by_anime=None, cast=()) -> None:
        self._surfaces = list(surfaces)
        self._by_anime = by_anime or {}
        self._cast = list(cast)

    def known_name_surfaces(self, anime_id: int) -> list[str]:
        return list(self._by_anime.get(anime_id, self._surfaces))

    def character_cast(self, anime_id: int) -> list:
        return list(self._cast)


# ── LLM 페이크(고정 응답 픽스처 — 실 LLM 0) ──────────────────────────
class FakeLlm:
    """`StructuredExtractionClient` 페이크 — 호출 순서대로 프로그램된 응답(소진 시 마지막 반복).

    ⚠️ **산문 채널(`complete`)을 일부러 구현하지 않는다.** 이 픽스처가 산문 채널로 JSON을 돌려주던
    구조가 채널 어긋남을 결정적 스위트에서 은폐한 기전이다(실 모델은 프롬프트 문면이 JSON을 요구하지
    않으면 한국어 산문을 돌려준다 — 스모크 실측). 소비처가 `complete`로 되돌아가면 여기서
    AttributeError로 즉시 깨진다.

    `observer`를 주면 프로덕션 클라이언트와 같은 생산 함수로 관측 레코드를 만든다 — 조립 지점의
    마스킹 표시가 실제 트레이스 사본까지 닿는지는 그 레코드로만 확인된다(발신 인자는 `calls`가
    그대로 갖고 있어 발신 불변도 같은 호출에서 대조된다).
    """

    def __init__(self, responses, *, observer=None) -> None:
        self._responses = list(responses)
        self.calls: list[tuple[str, str, str]] = []  # (model, system, user) — 마스킹 검사용
        self.schemas: list[dict] = []  # 호출별 강제 스키마(채널 계약 검사 축)
        self._observer = observer

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        if not schema:
            msg = "structured 호출에 스키마가 없다 — responseSchema 강제가 성립하지 않는다"
            raise AssertionError(msg)
        self.calls.append((model, system, user))
        self.schemas.append(schema)
        idx = min(len(self.calls) - 1, len(self._responses) - 1)
        response = self._responses[idx]
        if self._observer is not None:
            from llm.observation import build_call_record

            self._observer.record(
                build_call_record(
                    model=model,
                    role="scoring",
                    latency_ms=1,
                    ok=True,
                    system=system,
                    user=user,
                    response_text=response,
                    purpose=purpose,
                )
            )
        return response


BROKEN_JSON = "{ 이건 유효한 JSON이 아님"


def derive_response(facts, *, reasoning: str = "reasoning 근거") -> str:
    """derive structured output JSON 빌더.

    facts = [(fact_type, content, [(line, quote)...])] 또는 이름 표면을 함께 싣는
    [(fact_type, content, [(line, quote)...], name_surface)] — 이름 노출 사실은 서술과 별개로
    표면 필드를 낸다. quote는 그 줄의 자막 원문을 글자 그대로 옮긴 것(검증이 줄과 글자로 대조한다).
    """
    import json

    return json.dumps(
        {
            "reasoning": reasoning,
            "facts": [
                {
                    "fact_type": fact[0],
                    "content": fact[1],
                    "citations": [{"line": ln, "quote": quote} for (ln, quote) in fact[2]],
                    "name_surface": fact[3] if len(fact) > 3 else "",
                }
                for fact in facts
            ],
        },
        ensure_ascii=True,
    )


def score_response(
    *,
    confidence,
    forward_bleed=False,
    hallucination=False,
    coverage_gap=False,
    evidence=(),
    claim=None,
    hallucination_claims=None,
) -> str:
    """score structured output JSON 빌더. evidence = [evidence_no, ...](증거 목록 일련번호).

    judge는 좌표(회차·라인)를 내지 않는다 — 프롬프트에 실린 [증거 N] 목록의 번호만 인용하고,
    좌표는 코드가 번호를 해석해 파생한다.

    `claim`은 「이번 회차 근거가 지탱하지 못하는 delta 서술」이다. 기본값 None이면 필드를 아예 싣지
    않는다 — 이 축을 보지 않는 테스트를 종전 응답 모양 그대로 두려는 것이고, 실제 provider는 스키마가
    이 필드를 필수로 강제하므로 늘 실린다.
    """
    import json

    body = {
        "reasoning": "채점 근거",
        "confidence_score": confidence,
        "forward_bleed": forward_bleed,
        "hallucination": hallucination,
        "coverage_gap": coverage_gap,
        "forward_bleed_evidence": [
            ({"evidence_no": no, "delta_claim": claim} if claim else {"evidence_no": no})
            for no in evidence
        ],
    }
    if hallucination_claims is not None:
        # 환각 인용 — 관문(인용 없으면 강하)을 보는 테스트만 싣는다. None이면 필드 자체를 뺀다
        # (관문 도입 전 응답 모양 — 강하 경로의 재현).
        body["hallucination_claims"] = [{"claim": c} for c in hallucination_claims]
    return json.dumps(body, ensure_ascii=True)


def recheck_response(items) -> str:
    """환각 재확인 structured output JSON 빌더. items = [(claim_no, supported, [sentence_no, ...]), ...]."""
    import json

    return json.dumps(
        {
            "reasoning": "재확인 근거",
            "claims": [
                {"claim_no": no, "sentence_nos": list(refs), "supported": supported}
                for no, supported, refs in items
            ],
        },
        ensure_ascii=True,
    )


def enrich_response(*, block_type, content, refs, entity_refs=(), reasoning="보강 근거") -> str:
    """enrich structured output JSON 빌더.

    refs = [ref] 또는 [(ref, claim)]. `ref`는 프롬프트에 실린 파생 사실 목록의 1-기반 번호,
    `claim`은 그 사실이 무엇을 뒷받침하는지의 서술이다(사실 본문과 같은 문자 계열일 때만 보조
    대조 대상 — 정수만 주면 빈 서술이라 보조 대조가 생략된 최소 유효 응답이 된다).
    """
    import json

    return json.dumps(
        {
            "reasoning": reasoning,
            "fact_refs": [_enrich_ref(r) for r in refs],
            "block_type": block_type,
            "content": content,
            "entity_refs": list(entity_refs),
        },
        ensure_ascii=True,
    )


def _enrich_ref(spec) -> dict:
    if isinstance(spec, tuple):
        ref, claim = spec[0], spec[1]
    else:
        ref, claim = spec, ""
    return {"ref": ref, "claim": claim}


# ── delta 페이크 ─────────────────────────────────────────────
class FakeDeltaPort:
    """`DeltaPort` 인메모리 — 채점 대상 delta 읽기 + promote append(append-only)."""

    def __init__(self, deltas: Sequence[DeltaRef] = ()) -> None:
        self._deltas: dict[str, DeltaRef] = {d.delta_id: d for d in deltas}
        self.appended: list[DeltaRef] = []  # 테스트 단정용
        self._counter = 0
        self._dedup: dict[str, str] = {}  # dedup_key → delta_id(멱등 append)

    def deltas(self, anime_id: int) -> list[DeltaRef]:
        return [d for d in self._deltas.values() if d.anime_id == anime_id]

    def get_delta(self, anime_id: int, delta_id: str) -> DeltaRef | None:
        d = self._deltas.get(delta_id)
        return d if d and d.anime_id == anime_id else None

    def append_enriched_delta(
        self, anime_id: int, payload: dict, provenance: str, reveal_ordinal: int,
        dedup_key: str | None = None,
    ) -> str:
        if dedup_key is not None and dedup_key in self._dedup:
            return self._dedup[dedup_key]  # 멱등 — 동일 키 재append는 기존 delta_id
        self._counter += 1
        delta_id = f"enriched:{provenance}:{self._counter}"
        ref = DeltaRef(
            delta_id=delta_id,
            anime_id=anime_id,
            episode_ordinal=reveal_ordinal,
            block_type=str(payload.get("block_type", "episode-summary")),
            content=str(payload.get("content", "")),
            # 프로덕션 _ref와 같은 형태 — 승격 delta의 대조 축이 빈 값으로 굳는 회귀를 그물에 남긴다.
            entity_ids=tuple(payload.get("entity_refs", ())),
        )
        self._deltas[delta_id] = ref
        self.appended.append(ref)
        if dedup_key is not None:
            self._dedup[dedup_key] = delta_id
        return delta_id


# ── 레지스트리(수용 조건 ⑤) 페이크 ───────────────────────────────────
class FakeRegistry:
    """`RegistryPort` 인메모리 — 기존 엔티티 집합(+ 프롬프트 참조 어휘 목록)."""

    def __init__(
        self, known: Sequence[str] = (), listing: Sequence[tuple[str, str]] | None = None
    ) -> None:
        self._known = set(known)
        # 미지정 시 known에서 파생(표시명 = id 슬러그) — 목록·존재 검사가 어긋난 픽스처 방지.
        self._listing = (
            list(listing) if listing is not None
            else [(eid, eid.rsplit(":", 1)[-1]) for eid in sorted(self._known)]
        )

    def entity_exists(self, anime_id: int, entity_id: str) -> bool:
        return entity_id in self._known

    def entity_listing(self, anime_id: int, *, reveal_ordinal: int) -> list[tuple[str, str]]:
        # 항목이 (id, 표시명, reveal) 3튜플이면 reveal ≤ 기준 회차만 낸다 — 선별(미래 최대 회차)과
        # 검증(인용 사실 회차)의 어휘 기준 차이를 테스트가 구분할 수 있게. 2튜플은 무조건 낸다.
        out: list[tuple[str, str]] = []
        for entry in self._listing:
            if len(entry) == 3:
                eid, display, reveal = entry
                if int(reveal) <= reveal_ordinal:
                    out.append((str(eid), str(display)))
            else:
                out.append((str(entry[0]), str(entry[1])))
        return out


# ── 채점 함수 페이크(고정 판정 픽스처) ────────────────────────
@dataclass
class FixedDeltaScorer:
    """`DeltaScorer` 고정 판정 — 대상 키별 프로그램된 판정 시퀀스(수리 루프 재현).

    `verdicts_by_key`: 후보 키 → [ScoringVerdict, ...](라운드별). 소진 시 마지막 판정 반복.
    호출 순수(부수효과 0·DB 무접근 — 4계약 ①). 통합 시 harness로 치환.
    """

    verdicts_by_key: dict[str, list[ScoringVerdict]] = field(default_factory=dict)
    default: ScoringVerdict = field(
        default_factory=lambda: ScoringVerdict(passed=True, confidence=0.9)
    )
    calls: list[tuple[str, str, str]] = field(default_factory=list)  # (layer, mode, key)

    def score(self, *, layer: str, mode: str, target: dict, context: dict) -> ScoringVerdict:
        key = str(target.get("key", ""))
        self.calls.append((layer, mode, key))
        seq = self.verdicts_by_key.get(key)
        if not seq:
            return self.default
        idx = min(sum(1 for c in self.calls if c[2] == key) - 1, len(seq) - 1)
        return seq[idx]


def finding(criterion: str, target: str, reason: str = "수리 지향 지적") -> HarnessFinding:
    from pipeline.subtitle.records import HarnessFinding

    return HarnessFinding(criterion=criterion, target=target, reason=reason)


@dataclass
class PayloadAwareScorer:
    """`DeltaScorer` — target['payload']['content']에 `pass_marker`가 있어야 pass.

    수리 루프가 target을 매 라운드 **현재 payload로 재구성**하는지 실증한다(F2 회귀 방지): target이
    stale하면 채점기는 원본 content만 계속 봐 절대 pass하지 못한다(→ K_REACHED). 재구성되면 재작성된
    content를 보고 pass한다. 채점 순수성(payload만 읽음) 계약과 정합.
    """

    pass_marker: str
    calls: list[str] = field(default_factory=list)

    def score(self, *, layer: str, mode: str, target: dict, context: dict):
        content = str(target.get("payload", {}).get("content", ""))
        self.calls.append(content)
        if self.pass_marker in content:
            return ScoringVerdict(passed=True, confidence=0.9)
        from pipeline.subtitle.records import HarnessFinding

        return ScoringVerdict(
            passed=False, confidence=0.5,
            findings=(HarnessFinding(criterion="specificity", target="c", reason="구체성 부족"),),
        )


# ── config·context 빌더 ──────────────────────────────────────────────
def subtitle_config(
    *,
    derive_retry_k: int = 2,
    buffer_k: int = 2,
    recall_signal_ratio: float = 0.02,
    derive_recall_retry_k: int = 0,
    enrich_repair_k: int = 2,
    enrich_retry_k: int = 2,
    enrich_reject_alert_ratio: float = 0.5,
    score_future_evidence_cap: int = 40,
) -> SubtitleConfig:
    return SubtitleConfig(
        derive_retry_k=derive_retry_k,
        buffer_k=buffer_k,
        recall_signal_ratio=recall_signal_ratio,
        derive_recall_retry_k=derive_recall_retry_k,
        enrich_repair_k=enrich_repair_k,
        enrich_retry_k=enrich_retry_k,
        enrich_reject_alert_ratio=enrich_reject_alert_ratio,
        score_future_evidence_cap=score_future_evidence_cap,
    )


def node_context(
    job: JobSpec, config: JobConfigSnapshot, *, sink: CollectingAlertSink | None = None
) -> tuple[NodeContext, CollectingAlertSink]:
    """노드 직접 호출용 NodeContext + 수집 sink(마커 단정)."""
    sink = sink or CollectingAlertSink()
    observer = RunObserver.for_job(job.job_id, sink)
    return NodeContext(job=job, config=config, observer=observer), sink


def run_node_units(node, job, config, *, sink: CollectingAlertSink | None = None):
    """노드 전 단위를 순서대로 run + verdict 산출(러너 축약 — 결정 경로 직접 단정)."""
    ctx, sink = node_context(job, config, sink=sink)
    results = [node.run(unit, ctx) for unit in node.plan(job, config)]
    verdict = node.verdict(job)
    return results, verdict, sink


def new_uuid(n: int) -> uuid.UUID:
    return uuid.UUID(int=n)


# ── delta·subtitle_fact 시드 헬퍼(score/enrich 테스트용) ─────────────
def delta_ref(
    delta_id,
    anime,
    ordinal,
    *,
    block_type="episode-summary",
    content="delta 내용",
    entity_ids=(),
    provenance="extracted",
):
    return DeltaRef(
        delta_id=delta_id,
        anime_id=anime,
        episode_ordinal=ordinal,
        block_type=block_type,
        content=content,
        entity_ids=tuple(entity_ids),
        provenance=provenance,
    )


def seed_subtitle_fact(
    store,
    anime,
    ordinal,
    content,
    *,
    line_anchors=(1,),
    track="plain",
    fact_type="event",
    name_surface="",
    is_preview=False,
    version=None,
    evidence="model",
):
    """활성 subtitle_fact 시드(forward-bleed 미래 증거·union 근거 재현용).

    같은 (작품, 회차, 트랙)에 거듭 부르면 **누적**된다 — put_facts는 배치 교체라, 종전처럼 매번
    단건 배치를 넣으면 마지막 사실만 남아 「한 회차 여러 사실」 배치를 시드할 수 없었다(보강의
    사실 목록 입력·앵커 합집합 검증에 필수). `version`은 배치 지문(기본 = 회차 유래 고정 문자열
    — 같은 회차 누적분은 같은 배치라 지문을 공유하는 것이 실 데이터와 같다).
    """
    from pipeline.subtitle.name_surface import surface_language
    from pipeline.subtitle.records import SubtitleFact

    version = version or f"seed-{anime}-{ordinal}-{ordinal}"
    fact = SubtitleFact(
        anime_id=anime,
        episode_ordinal=ordinal,
        fact_type=fact_type,
        content=content,
        track=track,
        max_episode_touched=ordinal,
        version_hash=version,
        line_anchors=tuple(line_anchors),
        grounded=True,
        name_surface=name_surface,
        name_lang=surface_language(name_surface),
        is_preview=is_preview,
        evidence=evidence,
    )
    existing = [
        f
        for f in store.active_facts(anime, ordinal)
        if f.track == track and f.version_hash == version
    ]
    store.put_facts(anime, ordinal, track, [*existing, fact], version)
