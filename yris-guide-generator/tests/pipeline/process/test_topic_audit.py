"""주제 키 근접 중복 감사 — 「후보를 놓쳐 갈라진 항목」의 결정적 계량.

대상: `pipeline.process.topic_audit`. 세기만 하고 아무것도 바꾸지 않는다 — 이 수가 회차와 함께
오르는지가 「후보 축에 의미 검색을 더할 것인가」를 정하는 재료다. 모델에게 자기보고를 시키지
않는 이유가 여기 있다: 「강화하고 싶은데 후보에 없었다」는 모델이 못 본 것에 대한 추측이지만,
같은 물음을 산출이 나온 뒤 코드가 물으면 결정적으로 답할 수 있다.
"""

from __future__ import annotations

import pytest
from pipeline.process.topic_audit import audit_topic_keys, cosine, is_topic_key

_BLOCK = "world-memo"


def test_topic_keys_are_told_apart_from_entity_reference_keys() -> None:
    """가운데 성분이 블록이면 주제 키, 엔티티 종류면 참조 키 — 민팅 규약을 그대로 읽는다."""
    assert is_topic_key("21:world-memo:devil-fruit", _BLOCK)
    assert not is_topic_key("21:character:luffy", "character-graph")


@pytest.mark.parametrize(
    ("left", "right", "expected"),
    [
        pytest.param([1.0, 0.0], [1.0, 0.0], 1.0, id="identical"),
        pytest.param([1.0, 0.0], [0.0, 1.0], 0.0, id="orthogonal"),
        pytest.param([1.0, 0.0], [1.0], 0.0, id="dimension-mismatch"),
        pytest.param([0.0, 0.0], [1.0, 0.0], 0.0, id="zero-vector"),
    ],
)
def test_cosine_treats_undecidable_pairs_as_far_apart(left, right, expected) -> None:
    """판정 불가(차원 불일치·영벡터)를 '가깝다'로 읽지 않는다 — 계측이 거짓 양성을 만들면 안 된다."""
    assert cosine(left, right) == pytest.approx(expected)


def test_a_split_topic_pair_is_counted_with_the_later_key_named_first() -> None:
    """갈라진 쌍은 늦게 생긴 쪽이 「후보를 놓쳐 새로 판 키」 후보다."""
    collisions = audit_topic_keys(
        entries=(
            (_BLOCK, "21:world-memo:devil-fruit", 1),
            (_BLOCK, "21:world-memo:loss-of-swimming-ability", 4),
        ),
        vectors={
            "21:world-memo:devil-fruit": [1.0, 0.0],
            "21:world-memo:loss-of-swimming-ability": [0.99, 0.14],
        },
        threshold=0.7,
    )
    assert [(c.later_key, c.earlier_key) for c in collisions] == [
        ("21:world-memo:loss-of-swimming-ability", "21:world-memo:devil-fruit")
    ]


def test_distant_topics_are_not_counted() -> None:
    collisions = audit_topic_keys(
        entries=((_BLOCK, "21:world-memo:a", 1), (_BLOCK, "21:world-memo:b", 2)),
        vectors={"21:world-memo:a": [1.0, 0.0], "21:world-memo:b": [0.0, 1.0]},
        threshold=0.7,
    )
    assert collisions == ()


def test_keys_from_different_blocks_are_never_paired() -> None:
    """주제 키는 블록 스코프라 다른 블록의 같은 이름은 애초에 다른 키이고 합쳐질 수도 없다."""
    collisions = audit_topic_keys(
        entries=(
            (_BLOCK, "21:world-memo:relic", 1),
            ("clue-board", "21:clue-board:relic", 2),
        ),
        vectors={"21:world-memo:relic": [1.0, 0.0], "21:clue-board:relic": [1.0, 0.0]},
        threshold=0.7,
    )
    assert collisions == ()


def test_entity_reference_keys_are_outside_this_audit() -> None:
    """엔티티 키는 대장 경유 재사용이 따로 있어 이 계측의 대상이 아니다."""
    collisions = audit_topic_keys(
        entries=(
            ("character-graph", "21:character:luffy", 1),
            ("character-graph", "21:character:luffy-again", 2),
        ),
        vectors={"21:character:luffy": [1.0, 0.0], "21:character:luffy-again": [1.0, 0.0]},
        threshold=0.7,
    )
    assert collisions == ()


def test_ability_entity_keys_join_the_audit_for_the_ability_block() -> None:
    """능력 키는 계측 모수에 편입된다 — 이명 중복(같은 능력이 회차를 건너 새 키로)이 실측된 자리다.

    여전히 계측뿐이다(차단·수정 없음). 늦게 생긴 쪽이 later_key로 선다.
    """
    collisions = audit_topic_keys(
        entries=(
            ("ability-table", "21:ability:sukuna-incarnation", 1),
            ("ability-table", "21:ability:vessel-talent", 2),
        ),
        vectors={
            "21:ability:sukuna-incarnation": [1.0, 0.0],
            "21:ability:vessel-talent": [1.0, 0.0],
        },
        threshold=0.7,
    )
    assert [(c.later_key, c.earlier_key) for c in collisions] == [
        ("21:ability:vessel-talent", "21:ability:sukuna-incarnation")
    ]


def test_keys_without_a_vector_are_skipped_rather_than_guessed() -> None:
    collisions = audit_topic_keys(
        entries=((_BLOCK, "21:world-memo:a", 1), (_BLOCK, "21:world-memo:b", 2)),
        vectors={"21:world-memo:a": [1.0, 0.0]},
        threshold=0.7,
    )
    assert collisions == ()


def test_the_pair_scan_is_capped_so_the_measurement_never_outgrows_the_work() -> None:
    """쌍 수가 키 수의 제곱이라 상한이 없으면 장편에서 계측이 본작업보다 오래 걸린다.

    이 값은 추세를 읽는 표본이라 전수일 이유가 없다 — 넘치면 최근 회차 쪽을 남긴다(갈림은 새로
    생긴 키에서 일어나고, 옛 키끼리의 근접은 이미 지난 라운드에 세어졌다).
    """
    entries = tuple((_BLOCK, f"21:world-memo:t{i:03d}", i) for i in range(10))
    vectors = {key: [1.0, 0.0] for _, key, _ in entries}  # 전부 동일 = 상한이 없으면 45쌍
    capped = audit_topic_keys(entries=entries, vectors=vectors, threshold=0.7, max_keys_per_block=4)
    assert len(capped) == 6  # 4키 → 6쌍
    # 남는 것은 최근 회차 쪽이다(t006~t009).
    kept = {c.later_key for c in capped} | {c.earlier_key for c in capped}
    assert kept == {f"21:world-memo:t{i:03d}" for i in range(6, 10)}


def test_normalising_once_does_not_change_the_verdict() -> None:
    """노름을 미리 재는 최적화가 판정을 바꾸지 않는다(쌍마다 다시 재던 값과 같은 결과)."""
    entries = ((_BLOCK, "21:world-memo:a", 1), (_BLOCK, "21:world-memo:b", 2))
    vectors = {"21:world-memo:a": [3.0, 4.0], "21:world-memo:b": [6.0, 8.0]}  # 같은 방향·다른 크기
    collisions = audit_topic_keys(entries=entries, vectors=vectors, threshold=0.99)
    assert len(collisions) == 1
    assert collisions[0].similarity == pytest.approx(1.0)
