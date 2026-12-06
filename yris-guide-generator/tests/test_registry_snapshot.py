"""(레인 스코프분) — 레지스트리 스냅샷 레인 스코프(확정).

대상: `registry.snapshot`. 캐논 회차 추출 = 캐논 기원만 / 필러 회차 추출 = 캐논 + 현재 필러 구간
기원. 기원 레인은 EntityRecord.origin_lane에서 파생(추가 데이터 불필요).
"""

from __future__ import annotations

from dataclasses import replace

from pipeline.extract.vocab import Lane

from tests.support.extract_builders import entity_record, snapshot


def _mixed_snapshot():
    return snapshot(
        entity_record("42:character:reg", origin_lane="canon"),
        entity_record("42:character:sable", origin_lane="filler", origin_filler_arc_id="silver-mine"),
        entity_record("42:character:bill", origin_lane="filler", origin_filler_arc_id="other-arc"),
    )


def test_lane_scoped_canon_episode_keeps_only_canon_origin() -> None:
    scoped = _mixed_snapshot().lane_scoped(Lane.CANON)
    assert set(scoped.entities) == {"42:character:reg"}


def test_lane_scoped_filler_episode_keeps_canon_plus_current_arc() -> None:
    # 필러 회차(silver-mine 구간) = 캐논 전체 + 그 구간 기원 필러(다른 구간 필러는 제외).
    scoped = _mixed_snapshot().lane_scoped(Lane.FILLER, filler_arc_id="silver-mine")
    assert set(scoped.entities) == {"42:character:reg", "42:character:sable"}


def test_lane_scoped_filler_excludes_other_arc_filler_entities() -> None:
    scoped = _mixed_snapshot().lane_scoped(Lane.FILLER, filler_arc_id="silver-mine")
    assert "42:character:bill" not in scoped.entities


def test_render_context_names_the_targets_instead_of_their_keys() -> None:
    """프롬프트에는 **이름만** 싣고 식별자는 싣지 않는다 — 원문 유입 없음(원문 비저장 무저촉).

    키를 보여 주면 모델이 그것을 이름 자리에 적는다(실측: 이름 `character:luffy`가 들어와 같은
    인물이 회차마다 갈렸다). 모델이 대상을 지목하는 채널은 이름 하나뿐이므로 그 이름을 준다.
    """
    snapshot = replace(
        _mixed_snapshot(), display_names={"42:character:reg": "Monkey D. Luffy"}
    )

    ctx = snapshot.lane_scoped(Lane.CANON).render_context()

    assert "Monkey D. Luffy" in ctx
    assert "42:character:reg" not in ctx  # 키가 보이면 모델이 그걸 이름으로 적는다
    assert "character" in ctx


def test_render_context_skips_targets_whose_name_is_not_known_yet() -> None:
    """이름을 못 얻은 대상은 뺀다 — 지목할 것이 없는 줄이고, 키로 대신할 수 없다."""
    ctx = _mixed_snapshot().lane_scoped(Lane.CANON).render_context()

    assert ctx == ""


def test_lane_scoping_keeps_the_names(): 
    """레인 스코프를 지나도 이름이 남아야 한다 — 잃으면 프롬프트가 다시 빈 목록이 된다."""
    snapshot = replace(_mixed_snapshot(), display_names={"42:character:reg": "루피"})

    assert snapshot.lane_scoped(Lane.CANON).display_names == snapshot.display_names
