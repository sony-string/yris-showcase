"""능력표 행 선별 — 「이번 회차」 우선순위(delta·사용 기록·자막 등장 인물)로 행 예산을 채운다.

종전에는 관련도 delta 상한 8이 이번 회차에 쓰인 능력을 밀어냈다(실측 35화 입체기동장치). 이제
① 이번 회차 delta 행 → ② 이번 회차 사용 기록 중 등장 인물의 행 → ③ 등장 인물의 최근 사용 능력 순이다.
"""

from __future__ import annotations

from pipeline.cast import CastMember
from pipeline.materialize.ability_select import gated_users, select_ability_rows
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_ABILITY_TABLE, LANG_EN, ViewKey
from pipeline.materialize.node import RenderPrompts, assemble_view

from tests.support.materialize import FixtureLlm, InMemoryMaterializeRepo, delta, entity_name
from tests.test_view_limits import _MODEL_ID, _ability, _config, _view

ANIME = 42


def _picked(selection) -> list[tuple[str, tuple[int, ...]]]:
    return [(d.delta_id, selection.kept[d.delta_id]) for d in selection.records]


def test_this_episode_deltas_come_first_and_are_not_filtered_by_presence() -> None:
    selection = select_ability_rows(
        [_ability("a5", n=5, users=("e1", "e9")), _ability("a1", n=1, users=("e1",))],
        boundary_n=5,
        usage=None,
        present=frozenset({"e1"}),
        row_limit=12,
    )
    # a5의 e9는 등장 근거에 없어도 이번 회차 delta의 사용자라 실린다(능력을 썼으니 등장이 자명하다).
    assert _picked(selection) == [("a5", (0, 1)), ("a1", (0,))]


def test_used_this_episode_rows_are_filtered_to_present_users() -> None:
    selection = select_ability_rows(
        [_ability("a1", n=1, users=("e1", "e2")), _ability("a2", n=2, users=("e3",))],
        boundary_n=5,
        usage={"ability:a1": (5,), "ability:a2": (5,)},
        present=frozenset({"e2"}),
        row_limit=12,
    )
    assert _picked(selection) == [("a1", (1,))]  # e1·e3 행은 그 회차에 없는 인물이라 빠진다


def test_without_presence_evidence_rows_are_not_filtered() -> None:
    selection = select_ability_rows(
        [_ability("a1", n=1, users=("e1", "e2")), _ability("a2", n=2, users=("e3",))],
        boundary_n=5,
        usage={"ability:a1": (5,), "ability:a2": (5,)},
        present=None,
        row_limit=12,
    )
    assert _picked(selection) == [("a1", (0, 1)), ("a2", (0,))]


def test_present_users_most_recent_abilities_fill_the_rest_by_last_use() -> None:
    selection = select_ability_rows(
        [
            _ability("a1", n=1, users=("e1",)),
            _ability("a2", n=2, users=("e1",)),
            _ability("a3", n=3, users=("e2",)),
        ],
        boundary_n=5,
        usage={"ability:a1": (4,)},  # a1은 4화에 쓰여 a2(2화)보다 최근이다
        present=frozenset({"e1"}),
        row_limit=12,
    )
    assert _picked(selection) == [("a1", (0,)), ("a2", (0,))]


def test_future_usage_marks_are_outside_the_boundary() -> None:
    selection = select_ability_rows(
        [_ability("a1", n=1, users=("e1",)), _ability("a3", n=3, users=("e1",))],
        boundary_n=5,
        usage={"ability:a1": (7,)},  # 7화 기록은 5화 뷰가 볼 수 없다
        present=None,
        row_limit=12,
    )
    assert _picked(selection) == [("a3", (0,)), ("a1", (0,))]


def test_row_limit_cuts_inside_a_delta_and_the_signature_names_the_rows() -> None:
    selection = select_ability_rows(
        [_ability("a5", n=5, users=("e1", "e2", "e3")), _ability("a1", n=1, users=("e1",))],
        boundary_n=5,
        usage=None,
        present=None,
        row_limit=2,
    )
    assert _picked(selection) == [("a5", (0, 1))]
    assert selection.signature == ("a5#0", "a5#1")
    assert selection.total_items == 2


def test_view_filters_used_abilities_by_subtitle_presence_through_the_cast_gate() -> None:
    """자막 근거(수집 캐릭터 참조)는 출연 대조를 거쳐 레지스트리 인물이 된다 — 근거가 없으면 필터 없음."""
    repo = InMemoryMaterializeRepo(
        deltas=[
            _ability("a1", n=1, users=(f"{ANIME}:character:eren",)),
            _ability("a2", n=2, users=(f"{ANIME}:character:mikasa",)),
        ],
        names=[
            entity_name(f"{ANIME}:character:eren", "Eren Yeager", reveal=1, lang=LANG_EN),
            entity_name(f"{ANIME}:character:mikasa", "Mikasa Ackerman", reveal=1, lang=LANG_EN),
        ],
        cast_rows=[
            CastMember(entity_ref=f"{ANIME}:cast:eren", name_full="Eren Yeager", role="MAIN"),
            CastMember(entity_ref=f"{ANIME}:cast:mikasa", name_full="Mikasa Ackerman", role="MAIN"),
        ],
    )
    repo.usage_rows[(ANIME, BLOCK_ABILITY_TABLE)] = {"ability:a1": (5,), "ability:a2": (5,)}
    repo.presence_rows[ANIME] = {5: ((f"{ANIME}:cast:eren", "speaker"),)}
    view = _view(repo, block=BLOCK_ABILITY_TABLE, boundary_n=5)
    assert [row["ability"] for row in view["rows"]] == ["능력a1"]
    repo.presence_rows[ANIME] = {}
    both = _view(repo, block=BLOCK_ABILITY_TABLE, boundary_n=5)
    assert [row["ability"] for row in both["rows"]] == ["능력a1", "능력a2"]


def test_users_outside_the_cast_gate_are_dropped_from_every_bucket() -> None:
    """사용자 게이트 — 목록 인물이 아닌 사용자의 행은 ①②③ 어디서도 후보가 아니다."""
    candidates = [
        _ability("a5", n=5, users=("e1", "org")),  # ① 이번 회차 delta
        _ability("a1", n=1, users=("org",)),  # ② 이번 회차 사용 기록 — 사용자가 조직뿐
        _ability("a2", n=2, users=("e1", "org")),  # ③ 최근 능력
    ]
    selection = select_ability_rows(
        candidates,
        boundary_n=5,
        usage={"ability:a1": (5,)},
        present=None,
        row_limit=12,
        known=frozenset({"e1"}),
    )
    assert _picked(selection) == [("a5", (0,)), ("a2", (0,))]
    assert gated_users(candidates, boundary_n=5, known=frozenset({"e1"})) == ("org",)
    # 게이트 비활성(None)이면 종전 그대로다.
    off = select_ability_rows(
        candidates, boundary_n=5, usage={"ability:a1": (5,)}, present=None, row_limit=12
    )
    assert _picked(off) == [("a5", (0, 1)), ("a1", (0,)), ("a2", (0, 1))]
    assert gated_users(candidates, boundary_n=5, known=None) == ()


def test_rows_without_a_user_reference_pass_the_gate() -> None:
    """참조 없이 표시명만 실린 옛 행은 게이트 대상이 아니다(프로젝션도 그대로 통과시키는 행)."""
    legacy = delta(
        "a5",
        block=BLOCK_ABILITY_TABLE,
        n=5,
        fold_key="ability:a5",
        payload={"rows": [{"user": "Old Name", "ability": "능력a5", "description": ""}]},
    )
    selection = select_ability_rows(
        [legacy], boundary_n=5, usage=None, present=None, row_limit=12, known=frozenset()
    )
    assert _picked(selection) == [("a5", (0,))]


def test_view_drops_unmatched_users_but_keeps_real_and_alias_users() -> None:
    """출연 목록의 본명·정체 별칭(가면) 사용자만 능력표 행이 된다 — 조직·당국은 사실로만 남는다."""
    c = f"{ANIME}:character"
    repo = InMemoryMaterializeRepo(
        deltas=[
            _ability("a1", n=1, users=(f"{c}:eren",)),
            _ability("a2", n=2, users=(f"{c}:beast-titan",)),
            _ability("a3", n=3, users=(f"{c}:authorities",)),
        ],
        names=[
            entity_name(f"{c}:eren", "Eren Yeager", reveal=1, lang=LANG_EN),
            entity_name(f"{c}:mikasa", "Mikasa Ackerman", reveal=1, lang=LANG_EN),
            entity_name(f"{c}:beast-titan", "Beast Titan", reveal=1, lang=LANG_EN),
            entity_name(f"{c}:authorities", "authorities", reveal=1, lang=LANG_EN),
        ],
        cast_rows=[
            CastMember(entity_ref=f"{ANIME}:cast:eren", name_full="Eren Yeager", role="MAIN"),
            CastMember(entity_ref=f"{ANIME}:cast:mikasa", name_full="Mikasa Ackerman", role="MAIN"),
            CastMember(
                entity_ref=f"{ANIME}:cast:zeke", name_full="Zeke", role="MAIN", alt_names=("Beast Titan",)
            ),
        ],
    )
    outcome = assemble_view(
        ViewKey(ANIME, 5, "en", BLOCK_ABILITY_TABLE),
        repo=repo,
        config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
    )
    view = outcome.record.payload["view"]
    assert [row["ability"] for row in view["rows"]] == ["능력a2", "능력a1"]
    # 드롭은 조용하지 않다 — 출연 게이트 관측 채널에 사용자가 오른다.
    assert outcome.cast_gate_drops == (f"{c}:authorities",)
    # 출연 목록이 없으면 게이트 비활성 — 종전대로 전부 실린다.
    repo.cast_rows = []
    off = _view(repo, block=BLOCK_ABILITY_TABLE, boundary_n=5)
    assert [row["ability"] for row in off["rows"]] == ["능력a3", "능력a2", "능력a1"]
