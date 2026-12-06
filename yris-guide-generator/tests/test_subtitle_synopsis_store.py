"""자막 줄거리 저장소 — 레코드 불변식(원문 비저장·검증 통과 문장만 accepted)과 인메모리 판 의미론.

PG 어댑터는 `tests/contract/test_pg_subtitle_synopsis_store.py`가 같은 레코드로 같은 의미론을 잰다.
"""

from __future__ import annotations

from dataclasses import replace

import pytest
from pipeline.subtitle.synopsis.store import (
    ENDING_SOURCES,
    ISOLATION_SUBTITLE_MISSING,
    SENTENCE_ACCEPTED,
    STATUS_ISOLATED,
    TRACKS,
    NameTableEntry,
    SynopsisStore,
    scrub_long_japanese,
)
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

from tests.support.synopsis_records import (
    ANIME,
    accepted_record,
    accepted_sentence,
    dropped_sentence,
    isolated_record,
)

_RUN = "あ" * 16


@pytest.mark.parametrize(
    "build",
    [
        lambda: replace(dropped_sentence(1), text=f"He said {_RUN}."),
        lambda: replace(accepted_sentence(1), verifier_reason=f"line says {_RUN}"),
    ],
    ids=["dropped-text", "verifier-reason"],
)
def test_records_refuse_a_long_japanese_run_anywhere(build) -> None:
    """버린 문장·사유도 저장된다 — 원문 대사를 옮겨 적은 값이 그 길로 새지 않게 생성 지점에서 거부."""
    with pytest.raises(ValueError, match="원문"):
        build()


@pytest.mark.parametrize(
    "japanese",
    [
        "サウロス・ボレアス・グレイラット",
        "フィリップ・ボレアス・グレイラット",
        "アトーフェラトーフェ・ライバック",
    ],
)
def test_name_table_entry_keeps_a_long_roster_full_name(japanese) -> None:
    """이름표 원어 표기는 출연 목록에서만 온다 — 16자를 넘는 서양식 전체명도 원문으로 거부하지 않는다."""
    assert NameTableEntry("Sauros Boreas Greyrat", japanese, 5, "spoken").japanese == japanese


def test_scrub_long_japanese_cuts_runs_of_sixteen_but_keeps_names() -> None:
    assert scrub_long_japanese(f"x {_RUN} y") == "x […] y"
    assert scrub_long_japanese("カフカ said it") == "カフカ said it"
    assert scrub_long_japanese(None) == ""


@pytest.mark.parametrize(
    "overrides",
    [
        {"verdict": "unsupported"},
        {"verdict": None},
        {"line_anchors": ()},
        {"defects": ("uncited",)},
        {"text": "  "},
    ],
    ids=["unsupported", "unverified", "no-lines", "defect-left", "blank"],
)
def test_an_accepted_sentence_must_be_verified_cited_and_clean(overrides) -> None:
    """검증 안 된 서술은 읽는 쪽에 나가지 않는다 — accepted 문장의 조건을 레코드가 지킨다."""
    with pytest.raises(ValueError):
        replace(accepted_sentence(1), **overrides)


def test_sentence_vocabularies_and_line_numbers_are_checked() -> None:
    with pytest.raises(ValueError):
        replace(dropped_sentence(1), state="pending")
    with pytest.raises(ValueError):
        replace(dropped_sentence(1), verdict="maybe")
    with pytest.raises(ValueError):
        replace(dropped_sentence(1), line_anchors=(0,))
    with pytest.raises(ValueError):
        replace(dropped_sentence(1), seq=0)


@pytest.mark.parametrize(
    "overrides",
    [
        {"status": "isolated"},  # 사유 없는 격리
        {"isolation_reason": ISOLATION_SUBTITLE_MISSING},  # 사유 달린 accepted
        {"track": None},
        {"subtitle_digest": None},
        {"track": "dub"},
        {"ending_source": "guess"},
        {"input_hash": ""},
        {"sentences": (dropped_sentence(1),)},  # accepted 문장 없는 accepted 판
        {"sentences": (accepted_sentence(1), accepted_sentence(1))},  # 순번 중복
        {"recap_lines": (0,)},
        {"is_active": True, "status": STATUS_ISOLATED, "isolation_reason": ISOLATION_SUBTITLE_MISSING},
    ],
    ids=["isolated-no-reason", "accepted-with-reason", "no-track", "no-digest", "bad-track", "bad-ending",
         "no-hash", "no-accepted-sentence", "dup-seq", "bad-recap", "active-isolated"],
)
def test_a_record_that_breaks_the_table_rules_is_refused(overrides) -> None:
    with pytest.raises(ValueError):
        replace(accepted_record(), **overrides)


def test_an_isolated_record_carries_only_dropped_sentences() -> None:
    with pytest.raises(ValueError, match="dropped"):
        replace(isolated_record(), sentences=(accepted_sentence(1),))
    # 자막을 못 받은 격리는 트랙·다이제스트가 없어도 된다.
    bare = replace(
        isolated_record(),
        isolation_reason=ISOLATION_SUBTITLE_MISSING,
        track=None,
        subtitle_digest=None,
        sentences=(),
    )
    assert bare.accepted_sentences == ()


def test_vocabularies_follow_the_subtitle_enums() -> None:
    assert TRACKS == ("sdh", "cc", "plain")
    assert ENDING_SOURCES == ("lines", "timing")


def test_accepted_texts_are_in_sequence_order_and_skip_dropped_sentences() -> None:
    record = replace(
        accepted_record(),
        sentences=(accepted_sentence(3), dropped_sentence(2), accepted_sentence(1)),
    )
    assert record.accepted_texts == (accepted_sentence(1).text, accepted_sentence(3).text)
    assert all(s.state == SENTENCE_ACCEPTED for s in record.accepted_sentences)


def test_memory_store_satisfies_the_port() -> None:
    assert isinstance(InMemorySynopsisStore(), SynopsisStore)


def test_put_accepted_numbers_versions_and_moves_the_active_pointer() -> None:
    store = InMemorySynopsisStore()
    first = store.put_accepted(accepted_record())
    assert (first.version, first.is_active, first.attempt_count) == (1, True, 1)
    assert first.created_at is not None

    second = store.put_accepted(accepted_record(input_hash="h-2"))
    assert (second.version, second.is_active) == (2, True)
    assert store.active(ANIME, 3) == second
    assert store.latest(ANIME, 3) == second


def test_put_isolated_never_touches_the_active_version() -> None:
    store = InMemorySynopsisStore()
    active = store.put_accepted(accepted_record())
    isolated = store.put_isolated(isolated_record())
    assert (isolated.version, isolated.is_active) == (2, False)
    assert store.active(ANIME, 3) == active
    assert store.latest(ANIME, 3) == isolated


def test_deactivate_lowers_only_a_version_that_is_still_active() -> None:
    store = InMemorySynopsisStore()
    first = store.put_accepted(accepted_record())
    second = store.put_accepted(accepted_record(input_hash="h-2"))

    assert store.deactivate(ANIME, 3, first.version) is False  # 이미 활성이 아니다 — 건드리지 않는다
    assert store.active(ANIME, 3) == second
    assert store.deactivate(ANIME, 3, second.version) is True
    assert store.active(ANIME, 3) is None
    assert store.actives(ANIME) == {}
    # 판은 남는다(추가 전용) — 가장 최근 판은 내린 그 판이다.
    assert store.latest(ANIME, 3).version == second.version
    assert store.latest(ANIME, 3).is_active is False
    assert store.deactivate(ANIME, 3, second.version) is False


def test_put_methods_refuse_the_other_status() -> None:
    store = InMemorySynopsisStore()
    with pytest.raises(ValueError):
        store.put_accepted(isolated_record())
    with pytest.raises(ValueError):
        store.put_isolated(accepted_record())


def test_actives_reads_every_episode_of_a_work_once() -> None:
    store = InMemorySynopsisStore()
    store.put_accepted(accepted_record(3))
    store.put_isolated(isolated_record(4))
    store.put_accepted(accepted_record(5))
    store.put_accepted(replace(accepted_record(1), anime_id=ANIME + 1))
    assert sorted(store.actives(ANIME)) == [3, 5]
    assert store.active(ANIME, 4) is None
    assert store.latest(ANIME, 9) is None


def test_bump_attempt_counts_repeated_failures_of_one_version() -> None:
    store = InMemorySynopsisStore()
    isolated = store.put_isolated(isolated_record())
    assert store.bump_attempt(ANIME, 3, isolated.version) == 2
    assert store.bump_attempt(ANIME, 3, isolated.version) == 3
    assert store.latest(ANIME, 3).attempt_count == 3
    with pytest.raises(LookupError):
        store.bump_attempt(ANIME, 3, 99)


def test_records_round_trip_their_name_table_and_sentences_unchanged() -> None:
    store = InMemorySynopsisStore()
    record = accepted_record()
    stored = store.put_accepted(record)
    assert stored.name_table == record.name_table
    assert stored.sentences == record.sentences
    assert stored.basis_decided_at == record.basis_decided_at
