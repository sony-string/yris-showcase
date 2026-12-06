"""자막 줄거리 구조 E2E — 자막 사용 작품을 조립 파이프라인 전체(DAG)로 돌린다(대역 LLM·인메모리 저장소).

대상: `pipeline.assembly.build_pipeline` + 러너. 픽스처 위키 줄거리는 전부 짧아 자막 사용을 켜면 전 회차가
자막 원천이다. 보는 것:

  - 수집이 회차 원천을 정하고, 줄거리 단계가 추출 앞에서 회차마다 줄거리를 만든다.
  - 추출은 예고문이 아니라 줄거리 문장을 읽는다. 자막이 없는 자막 원천 회차는 줄거리 단계에서
    `subtitle_missing`, 추출에서 `subtitle_synopsis_missing`으로 격리된다(콜 없이).
  - 검역 근거는 같은 자막의 파생 사실 + 줄거리 문장(위키 원천 회차의 위키 글 자리 — 추출 입력) + 위키
    글(예고문)이고, 채점 문면은 줄거리 읽는 법을 덧붙인 것이다. 보강은 자막 원천 회차의 coverage-gap을
    건너뛴다.
  - 자막 사용이 꺼진 작품은 줄거리 단계를 조립해 둬도 산출이 같다.
  - 위키 원천 회차와 자막 원천 회차가 섞인 작품이 수집부터 뷰(en·ko)까지 간다 — 자막 원천 회차의 뷰는
    줄거리에서 나온 delta로 서고, 위키 원천 회차는 위키 글을 읽는다.
"""

from __future__ import annotations

import hashlib
import json
import re
from dataclasses import replace

from adapters.fandom import FandomAdapter
from llm.prompts_subtitle import SubtitlePromptStore
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import ENRICH, EXTRACT, MATERIALIZE, SUBTITLE_SYNOPSIS, TRANSLATE
from orchestration.job import EpisodeRange, JobStatus
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import build_pipeline
from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE, PLOT_BASIS_WIKI
from pipeline.collect.settings import CollectSettings
from pipeline.extract.vocab import Block
from pipeline.subtitle.mapping import episode_evidence_key
from pipeline.subtitle.records import AbsenceIssue
from pipeline.subtitle.synopsis.config import SynopsisConfig
from pipeline.subtitle.synopsis.store import ISOLATION_SUBTITLE_MISSING, STATUS_ACCEPTED
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

from tests.support.assembly_support import (
    E2E_ANIME,
    TAG_SCORE,
    RoutingLlm,
    build_e2e_deps,
    extraction_client,
)
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job
from tests.support.extract_builders import FakeStructuredClient, cite, extraction_json, raw_delta
from tests.support.subtitle_support import FakeSubtitleSource, subtitle_doc
from tests.support.wiki_fixtures import jjk_transport, no_sleep

_SENTENCES = (
    ("A curse spoke first.", [1]),
    ("Someone answered it.", [2]),
    ("The exchange felt tense.", [1, 2]),
    ("Nobody backed down.", [2]),
    ("The talk ended quickly.", [1]),
)


class _SynopsisRoutingLlm(RoutingLlm):
    """자막 줄거리 세 용도만 가로채고 나머지는 E2E 라우팅 대역에 맡긴다."""

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        if purpose == "subtitle:synopsis":
            self.calls.append((model, system, user))
            return json.dumps({"sentences": [{"text": t, "lines": ln} for t, ln in _SENTENCES]})
        if purpose == "subtitle:synopsis-verify":
            self.calls.append((model, system, user))
            ids = re.findall(r"^### (s\d+)$", user, flags=re.MULTILINE)
            return json.dumps({"verdicts": [{"id": i, "verdict": "supported", "reason": "ok"} for i in ids]})
        return super().complete_structured(
            model=model, system=system, user=user, schema=schema, purpose=purpose
        )


def _synopsis_extraction() -> FakeStructuredClient:
    """줄거리 문장을 인용하는 추출 대역 — 근거 인용이 그 회차 입력 줄(줄거리 2번 문장)과 맞는다."""
    response = extraction_json(
        deltas=[
            raw_delta(
                entity_kind="character",
                name="Sukuna",
                payload={
                    "synopsisText": "A curse and someone traded words.",
                    "summaryBase": [
                        {"title": "A curse speaks", "description": "The curse speaks first."},
                        {"title": "An answer", "description": "Someone answers it."},
                    ],
                },
                citations=[cite(2, "Someone answered it")],
                block=Block.EPISODE_SUMMARY,
            )
        ],
        reasoning_citations=[cite(2, "Someone answered it")],
    )
    return FakeStructuredClient(responses=[response])


def _deps(*, use_subtitle: bool, synopsis: bool = True, missing_subtitle: tuple[int, ...] = ()):
    llm = _SynopsisRoutingLlm()
    if use_subtitle:
        llm.extraction = _synopsis_extraction()
    deps, handles = build_e2e_deps(llm=llm)
    collect = CollectSettings(thin_plot_skip_chars=0, use_subtitle=use_subtitle)
    settings = replace(deps.settings, collect=collect)
    stores = deps.stores
    if synopsis:
        settings = replace(
            settings,
            model_identity=(
                *settings.model_identity, ("subtitle_synopsis", "fake-sol"), ("subtitle_verify", "fake-flash")
            ),
            synopsis=SynopsisConfig(
                rewrite_rounds=2, min_sentences=5, drop_signal_ratio=0.3, max_attempts_per_input=2,
                call_retry_k=1, context_rows=2,
            ),
        )
        stores = replace(stores, synopsis=InMemorySynopsisStore())
        handles["stores"] = stores
    sources = deps.sources
    if missing_subtitle:
        docs = {
            n: subtitle_doc((f"Sukuna speaks in episode {n}.", f"Yuji reacts to the curse in episode {n}."))
            for n in range(1, 7)
            if n not in missing_subtitle
        }
        subtitle = FakeSubtitleSource(docs=docs)
        sources = replace(sources, subtitle=subtitle)
        for n in missing_subtitle:  # 어드민이 그 회차 자막 부재를 확정했다(위키-only 파생 허용)
            stores.subtitle.put_absence_issue(
                AbsenceIssue(
                    anime_id=E2E_ANIME, episode_ordinal=n, source="subs", is_confirmed=True,
                    evidence_key=episode_evidence_key(subtitle.list_mappings(E2E_ANIME), n),
                )
            )
    return replace(deps, settings=settings, stores=stores, sources=sources), handles


def _run(deps):
    assembly = build_pipeline(deps)
    store, clock = InMemoryJobStore(), MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    place_running_job(store, spec, clock)
    sink = CollectingAlertSink()
    runner = DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock)
    config = replace(
        config_snapshot(ratios={"default": 1.0}),
        models={**config_snapshot().models, "subtitle_synopsis": "fake-sol", "subtitle_verify": "fake-flash"},
    )
    outcome = runner.run(spec, config, RunObserver.for_job(spec.job_id, sink))
    return outcome, assembly, sink


def test_a_subtitle_work_runs_through_the_dag_on_checked_synopses() -> None:
    deps, handles = _deps(use_subtitle=True, missing_subtitle=(2,))
    llm = handles["llm"]

    outcome, assembly, sink = _run(deps)

    assert outcome.final_status is JobStatus.SUCCEEDED
    stores = handles["stores"]
    assert stores.collect.plot_basis(E2E_ANIME) == {1: PLOT_BASIS_SUBTITLE, 2: PLOT_BASIS_SUBTITLE}
    order = [trace.node for trace in outcome.traces]
    assert order.index(SUBTITLE_SYNOPSIS) < order.index(EXTRACT)

    # 줄거리 단계 — 1화는 검사·검증을 통과한 판, 2화는 자막이 없어 콜 없이 격리.
    first = stores.synopsis.active(E2E_ANIME, 1)
    assert first is not None and first.status == STATUS_ACCEPTED
    assert first.accepted_texts == tuple(text for text, _ in _SENTENCES)
    assert stores.synopsis.active(E2E_ANIME, 2) is None
    assert stores.synopsis.latest(E2E_ANIME, 2).isolation_reason == ISOLATION_SUBTITLE_MISSING

    # 추출 — 1화는 줄거리 문장을 읽고(예고문 아님), 2화는 콜 없이 격리.
    extract_users = [call["user"] for call in llm.extraction.calls]
    assert extract_users and all(_SENTENCES[0][0] in user for user in extract_users)
    assert stores.delta.active_version(E2E_ANIME, 1, Block.EPISODE_SUMMARY) is not None
    assert stores.delta.active_version(E2E_ANIME, 2, Block.EPISODE_SUMMARY) is None
    markers = sink.of_kind(MarkerKind.ISOLATION)
    extract_isolation = [m.detail for m in markers if m.subject.startswith("extract:")]
    assert extract_isolation == ["subtitle_synopsis_missing"]

    # 검역 근거 — 같은 자막의 파생 사실 + 줄거리 문장(추출 입력) + 예고문, 문면은 줄거리 읽는 법을 덧붙인 것.
    score_calls = [(system, user) for _m, system, user in llm.calls if TAG_SCORE in system]
    assert score_calls
    for system, user in score_calls:
        assert "[자막 회차1]" in user and "[Fandom]" in user
        assert all(f"[자막 줄거리 {no}] {text}" in user for no, (text, _) in enumerate(_SENTENCES, start=1))
        assert system == SubtitlePromptStore().score_system(synopsis=True).text

    # 보강 — 자막 원천 회차의 coverage-gap은 건너뛴다(채점 대역은 늘 coverage-gap을 켠다).
    by_node = {trace.node: trace for trace in outcome.traces}
    assert by_node[ENRICH].planned == 0
    assert assembly.nodes[ENRICH].verdict(make_spec(anime_id=E2E_ANIME)).detail["subtitle_basis_skipped"] >= 1


def test_wiring_the_synopsis_stage_leaves_a_wiki_work_unchanged() -> None:
    """자막 사용이 꺼진 작품은 줄거리 단계를 조립해도 delta·뷰 입력·LLM 콜이 같다(단계 단위 0)."""

    def fingerprint(synopsis: bool) -> dict:
        deps, handles = _deps(use_subtitle=False, synopsis=synopsis)
        outcome, assembly, _ = _run(deps)
        stores = handles["stores"]
        view_store = assembly.view_repository.view_store
        while not hasattr(view_store, "views"):
            view_store = view_store.inner
        return {
            "status": outcome.final_status,
            "synopsis_units": {t.node: t.planned for t in outcome.traces}[SUBTITLE_SYNOPSIS],
            "deltas": sorted(
                (n, block.value, stores.delta.active_version(E2E_ANIME, n, block).body_hash)
                for block in Block
                for n in stores.delta.active_episodes(E2E_ANIME, block)
            ),
            "views": sorted((repr(key), view.input_hash) for key, view in view_store.views.items()),
            "calls": sorted(
                hashlib.sha256((s + u).encode()).hexdigest() for _m, s, u in handles["llm"].calls
            ),
        }

    wired, unwired = fingerprint(True), fingerprint(False)

    assert wired["status"] is JobStatus.SUCCEEDED and wired["synopsis_units"] == 0
    assert wired == unwired


# 1화는 위키 줄거리가 기준(영어 1,500자) 이상이라 위키 원천, 2화는 픽스처 그대로 짧아 자막 원천이 된다.
_LONG_WIKI = "Episode 1 plot. Nothing spoilery here, Sukuna speaks.\n" + "\n".join(
    f"Scene {k}: the sorcerers trained in the courtyard while the curse watched them from the far wall."
    for k in range(20)
)


class _RoutedExtraction:
    """줄거리 문장을 읽는 콜은 줄거리 대역, 위키 글을 읽는 콜은 E2E 기본 대역에 맡긴다(회차 원천별 응답)."""

    def __init__(self) -> None:
        self.wiki = extraction_client()
        self.synopsis = _synopsis_extraction()
        self.users: list[str] = []

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        self.users.append(user)
        target = self.synopsis if _SENTENCES[0][0] in user else self.wiki
        return target.complete_structured(model=model, system=system, user=user, schema=schema)


def test_a_mixed_work_goes_from_collect_to_views_on_wiki_and_synopsis_episodes() -> None:
    deps, handles = _deps(use_subtitle=True)
    transport = jjk_transport()
    transport.plots[1] = (_LONG_WIKI, "jjk-r1")
    deps = replace(deps, sources=replace(deps.sources, fandom=FandomAdapter(transport, backoff=no_sleep())))
    extraction = _RoutedExtraction()
    handles["llm"].extraction = extraction

    outcome, assembly, _sink = _run(deps)

    assert outcome.final_status is JobStatus.SUCCEEDED
    stores = handles["stores"]
    assert stores.collect.plot_basis(E2E_ANIME) == {1: PLOT_BASIS_WIKI, 2: PLOT_BASIS_SUBTITLE}
    planned = {trace.node: trace.planned for trace in outcome.traces}
    assert planned[SUBTITLE_SYNOPSIS] == 1  # 자막 원천 회차만
    assert stores.synopsis.active(E2E_ANIME, 1) is None
    assert stores.synopsis.active(E2E_ANIME, 2).status == STATUS_ACCEPTED

    # 추출 — 1화는 위키 글 그대로(줄 전부), 2화는 줄거리 문장이고 예고문은 읽지 않는다.
    (wiki_user,) = [u for u in extraction.users if "Scene 3" in u]
    wiki_lines = stores.collect.get_source_chunk(E2E_ANIME, 1).sanitized_text.split("\n")
    assert all(line in wiki_user for line in wiki_lines)
    (synopsis_user,) = [u for u in extraction.users if _SENTENCES[0][0] in u]
    assert "Episode 2 plot" not in synopsis_user and "Scene 3" not in synopsis_user

    # 뷰 — 두 회차 모두 en·ko로 선다. 2화 뷰는 줄거리에서 나온 delta의 서술, 1화 뷰는 위키 delta의 서술이다.
    assert planned[MATERIALIZE] >= 1 and planned[TRANSLATE] >= 1
    view_store = assembly.view_repository.view_store
    while not hasattr(view_store, "views"):
        view_store = view_store.inner
    summaries = {
        (key[1], key[2]): view.payload["view"]
        for key, view in view_store.views.items()
        if key[0] == E2E_ANIME and key[3] == Block.EPISODE_SUMMARY.value
    }
    assert set(summaries) == {(1, "en"), (2, "en"), (1, "ko"), (2, "ko")}
    delta_two = stores.delta.active_version(E2E_ANIME, 2, Block.EPISODE_SUMMARY).facts[0].payload
    assert summaries[(2, "en")]["synopsisText"] == delta_two["synopsisText"]
    assert delta_two["synopsisText"] == "A curse and someone traded words."
    assert summaries[(1, "en")]["synopsisText"] == "Sukuna speaks and Yuji reacts in this episode."

    # 보강 — 위키 원천 회차의 coverage-gap만 단위가 되고 자막 원천 회차는 건너뛴 수로 남는다.
    assert planned[ENRICH] == 1
    assert assembly.nodes[ENRICH].verdict(make_spec(anime_id=E2E_ANIME)).detail["subtitle_basis_skipped"] == 1
