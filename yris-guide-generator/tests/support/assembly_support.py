"""통합 조립 E2E 기판 — 컴포지션 루트(`pipeline.assembly`)를 페이크 경계로 조립한다.

실 LLM 0·실 HTTP 0·실 DB 0(ai/): LLM은 **system 프롬프트로 라우팅**하는 페이크,
소스는 픽스처 트랜스포트(`wiki_fixtures`)·페이크 자막 소스, 저장은 인메모리 어댑터다. 이 기판의
목적은 산출 품질이 아니라 **DAG 노드 전량 조립·크로스 슬라이스 계약 정합·러너 완주**의 검증이다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import Any

from pipeline.assembly import (
    PipelineClients,
    PipelineDeps,
    PipelineSettings,
    PipelineSources,
    PipelineStores,
)
from pipeline.collect.assets import LocalImageStore
from pipeline.collect.settings import CollectSettings
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.localize import InMemoryTranslationCacheStore
from pipeline.process.config import ProcessConfig
from pipeline.process.song_link import SongRef
from pipeline.process.song_store import InMemorySongLinkStore
from pipeline.store_bridge import ProcessTables
from pipeline.subtitle.store_memory import InMemorySubtitleStore
from registry.store import InMemoryRegistryStore

from tests.support.extract_builders import FakeStructuredClient, cite, extraction_json, raw_delta
from tests.support.process_builders import (
    FakeEmbeddingClient,
    FakeGlossaryLlm,
    FakeSongCatalog,
    FakeSummaryLlm,
    FakeYoutubeSource,
    song_link_config,
)
from tests.support.process_builders import FakeRosterSource as _FakeRosterSource
from tests.support.subtitle_support import (
    FakeSubtitleSource,
    derive_response,
    enrich_response,
    score_response,
    subtitle_config,
    subtitle_doc,
)
from tests.support.wiki_fixtures import ANIME_JJK, build_fandom_jjk

# 픽스처 작품 — JJK 스냅샷(인라인 발견·통산 1~6 연속·갭 0).
E2E_ANIME = ANIME_JJK
E2E_BLOCK = Block.EPISODE_SUMMARY
E2E_ENTITY = f"{E2E_ANIME}:character:sukuna"
# 회차 요약 delta의 fold 키 = 블록 스코프 주제 키(요약 계열은 주제어가 고정 상수).
E2E_FOLD_KEY = f"{E2E_ANIME}:{E2E_BLOCK.value}:summary"

# 프롬프트 라우팅 태그(각 스토어 원문의 식별 조각 — 원문 교체 시 여기만 따라간다).
TAG_DERIVE = "자막 대사에서"
TAG_SCORE = "채점"
TAG_ENRICH = "coverage-gap 보강 후보"
TAG_HARNESS_DELTA = "품질 심판 system 템플릿"
TAG_HARNESS_VIEW = "품질 심판 system 템플릿"
TAG_LOCALIZE = "등재 용어 표기에 맞춰 대상 언어로 옮기는"

# 픽스처 번역 콜이 `reasoning`에 싣는 숙고 문장 — 게시 본문(`text`)에 이것이 섞이지 않는다는
# 단정의 재료다. 실검수 유출과 같은 꼴(후보 나열 → 택1 선언)로 적는다.
PROSE_LEAK_REASONING = '후보는 "가"와 "나"였다. "가"로 간다 — 제목에 더 어울린다.'

_JUDGE_PASS = json.dumps({"confidence": 0.95, "findings": []})


def _subtitle_lines(ordinal: int) -> tuple[str, ...]:
    return (
        f"Sukuna speaks in episode {ordinal}.",
        f"Yuji reacts to the curse in episode {ordinal}.",
    )


@dataclass
class RoutingLlm:
    """LLM 경계 페이크 — system 프롬프트 태그로 응답 라우팅(미등록 태그 = 명시 실패).

    **산문 채널(`complete`)이 없다.** 종전에는 localize만 그 채널을 썼는데, 게시되는 문자열을 내는
    콜이 전부 구조화 채널로 옮겨 가면서 산문 소비처가 0이 됐다. 페이크에 메서드를 남겨 두면 어떤
    소비처가 그쪽으로 되돌아가도 스위트가 초록으로 지나가고, 그 회귀가 곧 게시 본문 오염이다
    (실 모델은 형식을 요구받지 않으면 본문에 라벨·머리말을 얹는다 — 실검수 2건).

    구조화 채널이 **하나**인 것은 프로덕션과 같다(`PipelineClients.extraction` 슬롯 1개 = 실물
    Gemini 1개). 추출 응답은 주입된 추출 fake에 위임해, 추출 시나리오 교체가 자막·하네스 라우팅을
    건드리지 않게 한다.

    localize는 입력 `[text] ...`를 그대로 `text` 필드에 담아 돌려준다(항등 번역 — 픽스처 규약,
    `FixtureLlm`과 동형). `reasoning`에는 숙고 문장을 실어 보낸다 — 그것이 게시 본문에 새지 않는
    것이 이 채널의 계약이다.
    """

    calls: list[tuple[str, str, str]] = field(default_factory=list)
    extraction: Any = None  # 추출 fake(미주입 시 기본 픽스처)

    def __post_init__(self) -> None:
        if self.extraction is None:
            self.extraction = extraction_client()

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        self.calls.append((model, system, user))
        if not schema:
            msg = f"structured 호출에 스키마 없음(system={system[:48]!r})"
            raise AssertionError(msg)
        if TAG_LOCALIZE in system:
            return json.dumps(
                {"reasoning": PROSE_LEAK_REASONING, "text": user.split("[text] ", 1)[-1]},
                ensure_ascii=False,
            )
        if TAG_DERIVE in system:
            ordinal = _ordinal_from_user(user)
            return derive_response(
                [
                    ("event", f"스쿠나가 {ordinal}화에서 말한다", [(1, "Sukuna speaks")]),
                    # 이름 노출 사실은 서술과 표면을 나눠 낸다(표면이 곧 정책 키·하향 근거다).
                    ("name_reveal", "스쿠나의 이름이 불린다", [(1, "Sukuna speaks")], "Sukuna"),
                ]
            )
        if TAG_SCORE in system:
            # coverage_gap=True → enrich 후보가 실제로 계획된다(③″ 경로 관통).
            return score_response(confidence=0.9, coverage_gap=True)
        if TAG_ENRICH in system:
            # 참조 1 = 그 회차 파생 사실 목록의 첫 항목(derive 픽스처의 event 사실 — 정렬 키
            # (앵커, 유형, 본문)에서 event가 name_reveal보다 앞선다). claim은 같은 문자 계열이라
            # 보조 대조까지 통과하는 최소 유효 응답이다.
            return enrich_response(
                block_type=E2E_BLOCK.value,
                content="Sukuna speaks and Yuji reacts.",
                refs=[(1, "Sukuna speaks")],
                entity_refs=[E2E_ENTITY],
            )
        if TAG_HARNESS_DELTA in system or TAG_HARNESS_VIEW in system:
            return _JUDGE_PASS
        # 나머지 = 추출(블록 라우팅·응답 큐) — 주입된 추출 fake가 소유한다.
        return self.extraction.complete_structured(
            model=model, system=system, user=user, schema=schema
        )


def _ordinal_from_user(user: str) -> int:
    """derive user 프롬프트(줄 번호 자막)에서 회차를 읽는다 — 페이크 응답의 회차 정합용."""
    for token in user.replace(".", " ").split():
        if token.isdigit():
            return int(token)
    return 1


def extraction_client() -> FakeStructuredClient:
    """모든 (회차×블록) 호출에 같은 delta를 돌려주는 추출 클라이언트(응답 큐 마지막 반복)."""
    # 요약 조각은 2개다 — 조각 수 권고(2~3) 밖이면 검수 신호가 서므로, 조각 수와 무관한 접점을 보는
    # 테스트가 그 신호에 걸려 clean 경로를 잃지 않게 한다(권고 자체는 전용 테스트가 본다).
    payload = {
        "synopsisText": "Sukuna speaks and Yuji reacts in this episode.",
        "summaryBase": [
            {"title": "Sukuna speaks", "description": "The curse addresses Yuji directly."},
            {"title": "Yuji reacts", "description": "The host answers the curse in kind."},
        ],
    }
    response = extraction_json(
        deltas=[
            raw_delta(
                entity_kind="character",
                name="Sukuna",
                payload=payload,
                citations=[cite(2, "Nothing spoilery here")],
                block=E2E_BLOCK,
            )
        ],
        reasoning_citations=[cite(2, "Nothing spoilery here")],
    )
    return FakeStructuredClient(responses=[response])


# 삽입곡 링크 픽스처(FR-19) — E2E는 곡 1건·YouTube 어댑터만 배선한다(Spotify 미배선 = 플랫폼 토글).
E2E_SONG = SongRef(
    anime_id=E2E_ANIME,
    song_key="op1",
    title="Kaikai Kitan",
    artist="Eve",
    delta_id="delta-op1",
    episode=1,
)


def _song_link_source() -> FakeYoutubeSource:
    from adapters.youtube import YoutubeCandidate, YoutubeVideoDetail

    return FakeYoutubeSource(
        responses={
            E2E_SONG.query: [
                YoutubeCandidate(
                    video_id="vid-e2e", title="Kaikai Kitan", channel_title="Eve - Topic"
                )
            ]
        },
        details={
            "vid-e2e": YoutubeVideoDetail(
                video_id="vid-e2e",
                category_id="10",
                licensed_content=True,
                channel_title="Eve - Topic",
            )
        },
    )


def _seed_registry(registry) -> None:
    """직전 상태 레지스트리 — 인물 엔티티 1건 + 그 표시명(reveal = 1회차)."""
    from pipeline.extract.vocab import EntityKind, Lane
    from registry.entity import EntityName, EntityRecord

    registry.upsert_entity(
        EntityRecord(
            entity_id=E2E_ENTITY,
            kind=EntityKind.CHARACTER,
            anime_id=E2E_ANIME,
            origin_lane=Lane.CANON,
            origin_filler_arc_id=None,
            isolated=False,
        )
    )
    registry.upsert_name(
        EntityName(entity_id=E2E_ENTITY, display_name="Sukuna", reveal_episode=1)
    )


def build_e2e_deps(
    *,
    llm: RoutingLlm | None = None,
    extraction: Any = None,
    blocks: tuple[Block, ...] = (E2E_BLOCK,),
    langs: tuple[str, ...] = ("en", "ko"),
    clock: Any = None,
) -> tuple[PipelineDeps, dict[str, Any]]:
    """E2E 조립 의존 + 진단 핸들(저장소·페이크)을 만든다.

    레지스트리에는 인물 엔티티 1건을 **직전 상태로 주입**한다(`E2E_ENTITY`): 이 시나리오의 블록
    선택은 회차 요약뿐인데, 회차 요약은 주제 키 블록이라 엔티티를 민팅하지 않는다(fold 키 규약).
    글로서리·이름 해소·보강 참조는 레지스트리 엔티티를 재료로 쓰므로, 인물 블록이 앞선 실행에서
    이미 돌았다는 전제를 스냅샷으로 준다(추출의 엔티티 등록 자체는 `test_extract_node`가 검증한다).
    """
    song_store = InMemorySongLinkStore()
    stores = PipelineStores(
        collect=InMemoryCollectStore(),
        delta=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        subtitle=InMemorySubtitleStore(),
        process=ProcessTables(),
        image=LocalImageStore(),
        song_link=song_store,
        translation=InMemoryTranslationCacheStore(),  # 잡·뷰 간 번역 재사용 자산.
    )
    _seed_registry(stores.registry)
    routing_llm = llm or RoutingLlm()
    if extraction is not None:
        routing_llm.extraction = extraction
    clients = PipelineClients(
        # 구조화 채널은 **하나**다(프로덕션 = Gemini 1개) — 자막·하네스·추출·번역이 같은 경계를 탄다.
        extraction=routing_llm,
        embedding=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(transliterations={"Sukuna": "스쿠나"}),
        summary_llm=FakeSummaryLlm(),
    )
    youtube = _song_link_source()
    sources = PipelineSources(
        fandom=build_fandom_jjk(),
        # 생성 구간(1~2) + 버퍼(3~4) 전 회차 자막 — derive가 전 스코프를 돈다.
        # 회차 축 전체(위키 픽스처 1~6화)를 덮는다 — 자막이 없는 회차는 어드민 확인 대상이라 잡을
        # 세우므로, 완주 경로 픽스처가 축보다 좁으면 E2E가 그 정지에 걸린다.
        subtitle=FakeSubtitleSource(docs={n: subtitle_doc(_subtitle_lines(n)) for n in range(1, 7)}),
        roster=_FakeRosterSource(),
        youtube=youtube,
        song_catalog=FakeSongCatalog({E2E_ANIME: (E2E_SONG,)}),
    )
    settings = PipelineSettings(
        blocks=blocks,
        subtitle=subtitle_config(derive_retry_k=1, buffer_k=2, recall_signal_ratio=0.02),
        process=ProcessConfig(
            embedding_dimension=4,
            embedding_char_cap=512,
            ko_name_coverage_threshold=0.0,
            person_deterministic_stage_threshold=0.0,
            recap_window_k=2,
            rollup_interval_k=12,
            sweep_min_episodes=2,
            sweep_min_frequency=3,
            season_summary_max_sentences=3,
            season_summary_max_chars=600,
            season_summary_retry_k=2,
            topic_collision_threshold=0.7,
            cast_match_ratio_min=0.5,
        ),
        materialize=MaterializeConfig(
            relevance_k=5,
            relevance_similarity_threshold=0.0,
            relevance_recent_window=1,
            relevance_item_cap=12,
            relevance_episode_item_cap=2,
            relevance_similarity_reserve=4,
            timeline_window_episodes=4,
            strengthen_merge_cap=4,
            compaction_min_items=6,
            ability_description_max_chars=400,
            compaction_max_cards=5,
            compaction_cards_per_episode=2,
            battle_recent_limit=3,
            deduction_column_total=12,
            relation_node_target=14,
            music_release_limit=20,
            k_view=1,
            semantic_clean_sample_rate=0.0,
            semantic_enabled=False,
            cast_match_ratio_min=0.5,
            compaction_semantic_threshold=0.75,
            compaction_semantic_max_group=4,
            compaction_semantic_max_chars=1000,
            compaction_card_max_chars=600,
            compaction_card_target_chars=480,
            ability_row_limit=12,
            battle_open_window_episodes=4,
        ),
        model_identity=(("generation", "fake-gen"), ("scoring", "fake-judge")),
        localize_model="fake-localize",
        harness_model="fake-judge",
        # 픽스처 줄거리는 한 줄짜리라 위키 줄거리 부실 건너뛰기에 전 회차가 걸린다 — 조립·러너 완주를 보는
        # 기판이므로 끈다(건너뛰기 전파는 전용 테스트가 기준을 낮춰 켠다).
        collect=CollectSettings(thin_plot_skip_chars=0),
        langs=langs,
        extraction_retries=1,
        # E2E 픽스처 delta 이름은 줄거리와 무관하게 정해진다(능력명·인물명 등) — 어휘 검사는 전용
        # 테스트(test_extract_call·test_extract_grounding)가 본다.
        extraction_name_grounding=False,
        song_link=song_link_config(),
    )
    deps = PipelineDeps(
        stores=stores,
        clients=clients,
        sources=sources,
        settings=settings,
        **({"clock": clock} if clock is not None else {}),
    )
    return deps, {
        "stores": stores,
        "llm": routing_llm,
        "clients": clients,
        "song_store": song_store,
        "youtube": youtube,
    }
