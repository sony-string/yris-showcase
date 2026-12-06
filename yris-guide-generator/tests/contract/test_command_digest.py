"""검수 반영 — 명령 소화(케이스 20~22).

쓰기 계약 ②(enqueue_review_command)로 적재된 review_command를 digest_commands가 유형별
소화기로 디스패치한다. command_scope 미지정=작품 미소화 전부. mapping_correct는 잡 유형 불문 ②′
진입 전 선행 소화(무LLM·멱등). enrich_reject 소화 = 후보 rejected + 신뢰도 축 라벨 수확.

소화기 구현(mapping_correct→episode_axis manual, enrich_reject→후보 rejected)은 정본 —
여기선 로컬 픽스처 소화기(통합 시 치환)로 enqueue→디스패치→큐 해소 계약을 검증한다.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime

from orchestration.increment import digest_commands

from tests.support.builders import mark_digester
from tests.support.publish_fixtures import (
    enrich_reject_digester,
    enrichment_row,
    make_contract_store,
    mapping_correct_digester,
    mapping_issue_row,
    node_context,
)

_AT = datetime(2026, 7, 22, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42


def test_incremental_without_scope_digests_all_unfulfilled_commands() -> None:
    # 케이스 20: incremental 잡, command_scope 없음 → 그 작품 미소화 review_command 전부 소화.
    store, job_store = make_contract_store()
    key = {"anime_id": _ANIME, "boundary_n": 2, "lang": "ko", "block_type": "episode-summary"}
    store.enqueue_review_command("block_regen", target_key=key, actor_name=_ACTOR, at=_AT)
    store.enqueue_review_command("retranslate", target_key=key, actor_name=_ACTOR, at=_AT)
    store.enqueue_review_command(
        "delta_correct", target_key=key, actor_name=_ACTOR,
        correction={"view_path": "", "corrected_fields": {"title": "정정"}}, at=_AT,
    )

    record: list[str] = []
    digesters = {ct: mark_digester(record) for ct in ("block_regen", "retranslate", "delta_correct")}
    fulfilled = digest_commands(
        job_store, node_context(_ANIME), digesters, node_context(_ANIME).observer, _AT, scope=None
    )

    assert len(fulfilled) == 3  # scope 미지정 = 작품 미소화 전부.
    assert sorted(record) == ["block_regen", "delta_correct", "retranslate"]
    assert job_store.unfulfilled_commands(_ANIME) == []  # 전부 소화 마킹.


def test_mapping_correct_prior_digest_resolves_mapping_idempotently() -> None:
    # 케이스 21: 매핑 차단 정지 후 mapping_correct 적재 → ②′ 진입 전 선행 소화(무LLM) → is_resolved=true,
    # 같은 차단 반복 0·멱등 재개.
    store, job_store = make_contract_store()
    issue = mapping_issue_row(anime_id=_ANIME, source="subs", entry="anilist-1", file="ep05.ass")
    store.put_mapping_issue(issue)
    store.enqueue_review_command(
        "mapping_correct",
        target_key={"anime_id": _ANIME, "source": "subs", "entry": "anilist-1", "file": "ep05.ass"},
        actor_name=_ACTOR,
        correction={"ordinal": 5},  # 통산화 교정값.
        at=_AT,
    )
    pending = [r for r in store.subtitle_mapping(_ANIME) if r.mapping_state == "review_required"]
    assert len(pending) == 1  # 미해소 — 차단 대상.

    digesters = {"mapping_correct": mapping_correct_digester(store)}
    ctx = node_context(_ANIME)
    first = digest_commands(job_store, ctx, digesters, ctx.observer, _AT, scope=None,
                            types=("mapping_correct",))

    assert len(first) == 1
    assert store.get_mapping_issue((_ANIME, "subs", "anilist-1", "ep05.ass")).is_resolved is True
    # 교정 완료 — 검수 대상 갈래 이탈, 같은 차단 반복 0.
    assert [r for r in store.subtitle_mapping(_ANIME) if r.mapping_state == "review_required"] == []

    # 멱등 재개 — 잡 재제출 시 재소화해도 미소화 명령 0(무증상 반복 없음).
    second = digest_commands(job_store, ctx, digesters, ctx.observer, _AT, scope=None,
                             types=("mapping_correct",))
    assert second == []


def test_enrich_reject_digest_rejects_candidate_and_harvests_label() -> None:
    # 케이스 22: admin이 v_enrichment_queue 후보 기각(enrich_reject 적재) → 후보 rejected + 신뢰도 축
    # 라벨 수확(큐 재적재 0).
    store, job_store = make_contract_store()
    cand_id = uuid.UUID(int=9100)
    store.put_enrichment(enrichment_row(candidate_id=cand_id, anime_id=_ANIME, status="pending_human"))
    assert [r.candidate_id for r in store.enrichment_queue(_ANIME)] == [cand_id]

    store.enqueue_review_command(
        "enrich_reject", target_key={"candidate_id": str(cand_id)}, actor_name=_ACTOR, at=_AT
    )
    labels: list[uuid.UUID] = []
    digesters = {"enrich_reject": enrich_reject_digester(store, labels)}
    ctx = node_context(_ANIME)
    fulfilled = digest_commands(job_store, ctx, digesters, ctx.observer, _AT, scope=None)

    assert len(fulfilled) == 1
    assert store.get_enrichment(cand_id).status == "rejected"
    assert labels == [cand_id]  # 신뢰도 축 부정 라벨 수확(T 단계적 개방 입력).
    assert store.enrichment_queue(_ANIME) == []  # 큐 재적재 0(rejected 제외).
