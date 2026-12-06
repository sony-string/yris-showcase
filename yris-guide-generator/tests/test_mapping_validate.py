"""②′ 진입 전 무LLM 매핑 검증(mapping_validate) + 선행 소화기 2종.

대상: `pipeline.subtitle.mapping`. 잡을 세우는 조건은 하나다 — 생성 구간에 자막도 없고 부재 확정도
없는 회차가 있는 것. 시도·큐 적재는 요청 범위+버퍼로 한정하고, 범위 밖 파일은 건드리지 않는다.
"""

from __future__ import annotations

from adapters.subs import SubsAdapter
from orchestration.job import EpisodeRange
from orchestration.nodes import TerminationCharacter
from pipeline.subtitle.mapping import (
    MappingValidateNode,
    make_absence_confirm_digester,
    make_mapping_correct_digester,
)
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import (
    FakeEpisodeAxis,
    FakeSubsFetcher,
    entry_file,
    new_uuid,
    node_context,
    run_node_units,
    subtitle_config,
)


def _node(store, fetcher, axis, *, cfg=None):
    return MappingValidateNode(
        store=store,
        adapter=SubsAdapter(fetcher),
        axis=axis,
        subtitle_config=cfg or subtitle_config(buffer_k=2),
    )


def _absence_command(anime_id: int, ordinal: int, *, source: str = "subs"):
    from orchestration.store import ReviewCommand

    return ReviewCommand(
        command_id=new_uuid(11),
        anime_id=anime_id,
        command_type="subtitle_absence_confirm",
        target_key={"anime_id": anime_id, "source": source, "episode_ordinal": ordinal},
        correction=None,
    )


def test_mapping_validate_blocks_when_generation_episode_has_no_subtitle() -> None:
    # 확정 불가 파일(13.5 아카이브)뿐이면 1~3화에 자막이 하나도 안 붙는다 → 부재 후보로 잡 정지.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    fetcher = FakeSubsFetcher([entry_file("s1", "Show 13.5 OVA.srt")])
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(1, 3))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is False  # fail-loud 차단
    assert verdict.detail["unmapped_generation_episodes"] == [1, 2, 3]
    absences = store.absence_issues(spec.anime_id, unconfirmed_only=True)
    assert [a.episode_ordinal for a in absences] == [1, 2, 3]


def test_manually_attached_file_url_counts_as_a_subtitle() -> None:
    # 어드민이 회차에 직접 매단 파일 주소(소스 키는 회차 고정 값)도 자막이 있는 회차다 — 막지 않는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3], manual_urls={2: "https://subs.example/2.srt"})
    fetcher = FakeSubsFetcher([entry_file("s1", "Show 13.5 OVA.srt")])
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(1, 3))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.detail["unmapped_generation_episodes"] == [1, 3]


def test_mapping_issue_carries_entry_file_urls_and_parser_candidates() -> None:
    # 미해결 회차를 주장하는 미확정 파일은 교정 재료로 큐에 실린다(어드민 육안 확정 재료).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    fetcher = FakeSubsFetcher([entry_file("s1", "Show S02E01.ass")])  # 시즌내화 — 확정 불가
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(1, 3))

    run_node_units(node, spec, config_snapshot())

    issue = store.mapping_issues(spec.anime_id, unresolved_only=True)[0]
    assert issue.entry == "s1"
    assert issue.file == "Show S02E01.ass"
    assert issue.entry_url.startswith("https://")
    assert issue.file_url.startswith("https://")
    assert issue.parser_candidates == (1,)  # 파서 추정 후보(어드민 선택 보조)
    assert issue.is_resolved is False
    # 그 회차 부재 후보는 후보 파일이 있다는 사실을 함께 싣는다(확정 전에 후보부터 보라는 신호).
    absence = store.absence_issue(spec.anime_id, "subs", 1)
    assert absence.candidate_count == 1


def test_mapping_validate_passes_and_records_auto_mapping_when_files_resolve() -> None:
    # 확정 파일(단일 절대 정수·방영 통산화 존재) → 차단 없음 + episode_axis provenance=auto 기록.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    fetcher = FakeSubsFetcher(
        [entry_file("s1", "Show - 01.ass"), entry_file("s1", "Show - 02.ass")]
    )
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    assert store.mapping_issues(spec.anime_id, unresolved_only=True) == []
    assert store.absence_issues(spec.anime_id) == []
    assert axis.subs_ordinal(spec.anime_id, "s1", "Show - 01.ass") == 1
    assert axis.provenance_of(spec.anime_id, "s1", "Show - 01.ass") == "auto"


def test_buffer_episode_without_subtitle_does_not_block() -> None:
    # 버퍼는 검역 증거 공급용이라 확보 실패가 정상 범위다 — 부재 후보도 차단도 만들지 않는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3, 4])
    # 생성 구간 1~2만 자막 보유, 버퍼 {3,4}는 없음.
    fetcher = FakeSubsFetcher(
        [entry_file("s1", "Show - 01.ass"), entry_file("s1", "Show - 02.ass")]
    )
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    assert store.absence_issues(spec.anime_id) == []


def test_out_of_range_files_are_neither_mapped_nor_queued() -> None:
    """범위 밖 파일은 미시도 — 파일 전량 매핑이 큐를 못 쓰게 만들던 경로의 폐지.

    확정할 수 있는 파일이어도 이 잡이 쓰지 않을 회차면 축에 쌓지 않는다. 쌓으면 1~2화 잡이 작품
    전량의 매핑 행을 남기고, 미확정 파일까지 세면 큐가 수천 건이 된다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=list(range(1, 21)))
    files = [entry_file("s1", f"Show - {n:02d}.ass") for n in range(1, 21)]
    files.append(entry_file("s1", "Show S05E09.ass"))  # 범위 밖을 주장하는 미확정 파일
    node = _node(store, FakeSubsFetcher(files), axis, cfg=subtitle_config(buffer_k=1))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    mapped = [n for n in range(1, 21) if axis.subs_files_for(spec.anime_id, n)]
    assert mapped == [1, 2, 3]  # 생성 구간 1~2 + 버퍼 1화
    assert store.mapping_issues(spec.anime_id, unresolved_only=True) == []


def test_absolute_ordinal_marker_wins_over_season_numbering() -> None:
    """「第N話」를 단 파일 세트가 우선 매핑된다 — 시즌 표기를 함께 달고 있어도 통산은 그 값이다.

    실측(원피스 자막 파일 목록): 시즌 표기 S02E001이 통산 131화다. 시즌 번호로 결합했다면 131화 자막이
    1화에 붙는다 — 미래 회차 내용이 1화 근거로 실리는 방향이라 조용히 지나가면 안 되는 오결합이다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[130, 131, 132])
    fetcher = FakeSubsFetcher(
        [entry_file("s2", "Show.S02E001.第131話 タイトル.ja-jp[sdh].srt")]
    )
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(131, 131))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    assert axis.subs_ordinal(spec.anime_id, "s2", fetcher.entry_files(1)[0].file) == 131


def test_multiple_files_same_ordinal_do_not_block_multitrack() -> None:
    # 같은 회차 다중 트랙(SDH+plain)은 정상 → 차단 없음, 둘 다 매핑(어댑터가 트랙 선택).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    fetcher = FakeSubsFetcher(
        [entry_file("s1", "Show - 05.ass"), entry_file("s1", "Show - 05.sdh.ass")]
    )
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True  # 다중 트랙 무차단(SDH/CC 우선 선택은 어댑터 fetch)
    assert store.mapping_issues(spec.anime_id, unresolved_only=True) == []
    assert axis.subs_ordinal(spec.anime_id, "s1", "Show - 05.ass") == 5
    assert axis.subs_ordinal(spec.anime_id, "s1", "Show - 05.sdh.ass") == 5


def test_source_error_blocks_instead_of_empty_success() -> None:
    # 계약 ⓒ — subs 소스 에러를 빈 매핑 "성공"으로 통과 금지 → 차단 sentinel.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    fetcher = FakeSubsFetcher([], raise_on_entry=True)
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is False  # 빈 데이터 성공 금지
    assert verdict.detail["source_error"] is True


def test_source_error_sentinel_cleared_on_recovery() -> None:
    # 전이적 소스 에러(429/503) 후 소스 복구 시 sentinel 해소(영구 wedge 방지).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    # 1차: 소스 에러 → 차단 sentinel.
    node1 = _node(store, FakeSubsFetcher([], raise_on_entry=True), axis)
    run_node_units(node1, spec, config_snapshot())
    assert node1.verdict(spec).satisfied is False

    # 2차: 소스 복구(확정 매핑) → sentinel 해소 → 재차단 없음.
    ok = FakeSubsFetcher([entry_file("s1", "Show - 01.ass"), entry_file("s1", "Show - 02.ass")])
    node2 = _node(store, ok, axis)
    run_node_units(node2, spec, config_snapshot())
    assert node2.verdict(spec).satisfied is True


def test_mapping_correct_digest_records_manual_and_prevents_reblock() -> None:
    # 재제출 — mapping_correct 선행 소화 = episode_axis manual 기록 + 부재 후보 철회 → 재검증 통과.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    fetcher = FakeSubsFetcher([entry_file("s1", "Show 13.5 OVA.srt")])
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    ctx, _sink = node_context(spec, config_snapshot())

    # 1차: 차단(1화에 자막 0건).
    run_node_units(node, spec, config_snapshot())
    assert node.verdict(spec).satisfied is False

    # 어드민 확정: mapping_correct 소화(잡 유형 불문 ②′ 진입 전 선행).
    from orchestration.store import ReviewCommand

    digest = make_mapping_correct_digester(store, axis)
    cmd = ReviewCommand(
        command_id=new_uuid(7),
        anime_id=spec.anime_id,
        command_type="mapping_correct",
        target_key={
            "anime_id": spec.anime_id,
            "source": "subs",
            "entry": "s1",
            "file": "Show 13.5 OVA.srt",
        },
        correction={"ordinal": 1},
    )
    assert digest(cmd, ctx) is True
    assert axis.provenance_of(spec.anime_id, "s1", "Show 13.5 OVA.srt") == "manual"
    assert store.absence_issues(spec.anime_id, unconfirmed_only=True) == []

    # 2차 재검증: 확정 매핑이 있어 재차단 없음(같은 차단 반복 0).
    run_node_units(node, spec, config_snapshot())
    assert node.verdict(spec).satisfied is True


def test_mapping_correct_digest_rejects_malformed_payload() -> None:
    # 계약 위반 페이로드(ordinal 결손) = 소화 실패(비차단 잔존 — 러너가 마커).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    spec = make_spec(episode_range=EpisodeRange(1, 2))
    ctx, _sink = node_context(spec, config_snapshot())
    from orchestration.store import ReviewCommand

    digest = make_mapping_correct_digester(store, axis)
    cmd = ReviewCommand(
        command_id=new_uuid(8),
        anime_id=spec.anime_id,
        command_type="mapping_correct",
        target_key={"anime_id": spec.anime_id, "entry": "s1", "file": "x.ass"},
        correction={},  # ordinal 결손
    )
    assert digest(cmd, ctx) is False


def test_absence_confirm_digest_unblocks_only_the_confirmed_episode() -> None:
    """부재 확정은 그 회차만 연다 — 확인하지 않은 회차까지 함께 열리면 확인 절차가 무의미하다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    node = _node(store, FakeSubsFetcher([]), axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 2))
    ctx, _sink = node_context(spec, config_snapshot())

    run_node_units(node, spec, config_snapshot())
    assert node.verdict(spec).satisfied is False

    digest = make_absence_confirm_digester(store)
    assert digest(_absence_command(spec.anime_id, 1), ctx) is True

    _results, verdict, _sink2 = run_node_units(node, spec, config_snapshot())
    assert verdict.satisfied is False  # 2화가 아직 미확인
    assert verdict.detail["unmapped_generation_episodes"] == [2]

    assert digest(_absence_command(spec.anime_id, 2), ctx) is True
    _results, verdict, _sink3 = run_node_units(node, spec, config_snapshot())
    assert verdict.satisfied is True


def test_absence_confirm_survives_revalidation() -> None:
    # 재검증이 사람 판단을 덮으면 확정한 회차가 매번 다시 정지 대상이 되고 확정 클릭이 무의미해진다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    node = _node(store, FakeSubsFetcher([]), axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    ctx, _sink = node_context(spec, config_snapshot())

    run_node_units(node, spec, config_snapshot())
    assert make_absence_confirm_digester(store)(_absence_command(spec.anime_id, 1), ctx) is True

    for _ in range(3):
        run_node_units(node, spec, config_snapshot())
    assert store.absence_issue(spec.anime_id, "subs", 1).is_confirmed is True
    assert node.verdict(spec).satisfied is True


def test_absence_confirm_digest_rejects_unknown_episode() -> None:
    """큐에 없는 회차의 확정은 실패다 — 조용히 새 확정을 만들면 오타 회차가 영구 면제로 남는다."""
    store = InMemorySubtitleStore()
    spec = make_spec(episode_range=EpisodeRange(1, 2))
    ctx, _sink = node_context(spec, config_snapshot())

    digest = make_absence_confirm_digester(store)
    assert digest(_absence_command(spec.anime_id, 99), ctx) is False


def test_absence_confirm_digest_rejects_malformed_payload() -> None:
    # 회차가 정수가 아닌 페이로드 = 계약 위반(비차단 잔존).
    store = InMemorySubtitleStore()
    spec = make_spec(episode_range=EpisodeRange(1, 2))
    ctx, _sink = node_context(spec, config_snapshot())
    from orchestration.store import ReviewCommand

    digest = make_absence_confirm_digester(store)
    cmd = ReviewCommand(
        command_id=new_uuid(12),
        anime_id=spec.anime_id,
        command_type="subtitle_absence_confirm",
        target_key={"anime_id": spec.anime_id, "source": "subs", "episode_ordinal": "1"},
        correction=None,
    )
    assert digest(cmd, ctx) is False


def test_command_only_job_maps_nothing_and_blocks_nothing() -> None:
    """공집합 잡(명령 소화 전용)은 자막 축에서 할 일이 없다 — 전 회차 파생을 시도하지 않는다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    node = _node(store, FakeSubsFetcher([]), axis)
    spec = make_spec(episode_range=EpisodeRange.empty())

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    assert store.absence_issues(spec.anime_id) == []


def test_narrow_job_does_not_discard_absence_candidates_of_other_episodes() -> None:
    """좁은 범위의 잡이 이전 잡의 확인 대기분을 지우면 어드민 처리 목록이 잡을 돌릴 때마다 줄어든다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    cfg = subtitle_config(buffer_k=0)

    # 1차: 1~3화 잡이 전부 부재 후보로 올린다.
    wide = _node(store, FakeSubsFetcher([]), axis, cfg=cfg)
    wide_spec = make_spec(episode_range=EpisodeRange(1, 3))
    run_node_units(wide, wide_spec, config_snapshot())
    assert len(store.absence_issues(wide_spec.anime_id, unconfirmed_only=True)) == 3

    # 2차: 1화만 자막이 붙은 좁은 잡 — 1화 후보만 철회되고 2·3화는 남는다.
    narrow = _node(store, FakeSubsFetcher([entry_file("s1", "Show - 01.ass")]), axis, cfg=cfg)
    narrow_spec = make_spec(episode_range=EpisodeRange(1, 1))
    _results, verdict, _sink = run_node_units(narrow, narrow_spec, config_snapshot())

    assert verdict.satisfied is True
    remaining = {i.episode_ordinal for i in store.absence_issues(narrow_spec.anime_id, unconfirmed_only=True)}
    assert remaining == {2, 3}


# ── 매핑 행이 실재 파일을 가리키는가 ─────────────────────────────────
def test_axis_row_pointing_at_a_vanished_file_reopens_the_episode() -> None:
    """소스에서 파일이 사라지거나 이름이 바뀌면 매핑 행은 남고 파일은 없다 — 그 상태를 「해결됨」으로
    읽으면 그 회차는 부재 후보로도 안 올라가고(확정할 행이 없어 부재 확정 명령도 실패한다) 파생에서
    격리만 반복한다. 어드민에게는 확인 요청도, 확인할 대상도 남지 않는다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    cfg = subtitle_config(buffer_k=0)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    # 1차: 정상 파일 → 자동 확정.
    first = _node(store, FakeSubsFetcher([entry_file("s1", "Show - 01.ass")]), axis, cfg=cfg)
    run_node_units(first, spec, config_snapshot())
    assert first.verdict(spec).satisfied is True

    # 2차: 업로더가 파일을 갈아 끼웠다(확정 불가 이름). 축 행은 옛 파일을 가리킨 채 남아 있다.
    second = _node(store, FakeSubsFetcher([entry_file("s1", "Show S01E01.ass")]), axis, cfg=cfg)
    _results, verdict, _sink = run_node_units(second, spec, config_snapshot())

    assert verdict.satisfied is False  # 조용히 통과하지 않는다
    assert verdict.detail["unmapped_generation_episodes"] == [1]
    # 새 파일이 교정 재료로 큐에 실린다(어드민이 맨손으로 소스를 뒤지지 않게).
    assert [i.file for i in store.mapping_issues(spec.anime_id, unresolved_only=True)] == [
        "Show S01E01.ass"
    ]
    # 부재 확정 문도 열려 있다(후보가 전부 오답인 경우의 유일한 출구).
    assert [i.episode_ordinal for i in store.absence_issues(spec.anime_id, unconfirmed_only=True)] == [1]


def test_mapping_correct_rejects_a_file_that_is_not_in_the_source() -> None:
    """실재하지 않는 파일의 확정을 받아 주면 오타 한 번이 영구 팬텀 매핑이 된다.

    그 행이 있는 한 회차는 「해결됨」으로 읽혀 부재 후보에도 안 올라가고, 어드민은 확정이 반영됐다고
    읽는데 파생은 계속 격리된다 — 두 명령 어느 쪽으로도 빠져나올 수 없는 상태다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    adapter = SubsAdapter(FakeSubsFetcher([entry_file("s1", "Show S01E01.ass")]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    ctx, _sink = node_context(spec, config_snapshot())
    from orchestration.store import ReviewCommand

    digest = make_mapping_correct_digester(store, axis, adapter)

    def _cmd(entry: str, file: str, ordinal: int):
        return ReviewCommand(
            command_id=new_uuid(21),
            anime_id=spec.anime_id,
            command_type="mapping_correct",
            target_key={"anime_id": spec.anime_id, "source": "subs", "entry": entry, "file": file},
            correction={"ordinal": ordinal},
        )

    assert digest(_cmd("s1", "오타.ass", 1), ctx) is False  # 소스에 없는 파일
    assert digest(_cmd("s1", "Show S01E01.ass", 999), ctx) is False  # 방영 축에 없는 회차
    assert axis.subs_files_for(spec.anime_id, 1) == []
    assert axis.subs_files_for(spec.anime_id, 999) == []

    assert digest(_cmd("s1", "Show S01E01.ass", 1), ctx) is True  # 실재 파일·실재 회차만 통과
    assert axis.provenance_of(spec.anime_id, "s1", "Show S01E01.ass") == "manual"


# ── 부재 확정은 확정 당시 상황에 매인다 ──────────────────────────────
def test_absence_confirmation_is_withdrawn_when_a_new_candidate_appears() -> None:
    """확정은 「그때 소스를 봤더니 없더라」는 판단이다 — 나중에 그 회차를 주장하는 파일이 올라오면
    전제가 깨진 것이라, 영구 면제로 두면 자막이 실재하는 회차가 영영 위키만으로 생성된다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    cfg = subtitle_config(buffer_k=0)
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    ctx, _sink = node_context(spec, config_snapshot())

    empty = _node(store, FakeSubsFetcher([]), axis, cfg=cfg)
    run_node_units(empty, spec, config_snapshot())
    assert make_absence_confirm_digester(store)(_absence_command(spec.anime_id, 1), ctx) is True
    assert empty.verdict(spec).satisfied is True

    # 같은 상황(파일 여전히 0건)에서는 다시 묻지 않는다.
    run_node_units(empty, spec, config_snapshot())
    assert empty.verdict(spec).satisfied is True

    # 그 회차를 주장하는 파일이 새로 올라왔다 → 확정이 낡았다.
    appeared = _node(store, FakeSubsFetcher([entry_file("s1", "Show S01E01.ass")]), axis, cfg=cfg)
    _results, verdict, _sink2 = run_node_units(appeared, spec, config_snapshot())

    assert verdict.satisfied is False
    assert store.absence_issue(spec.anime_id, "subs", 1).is_confirmed is False
    assert [i.file for i in store.mapping_issues(spec.anime_id, unresolved_only=True)] == [
        "Show S01E01.ass"
    ]


# ── 소스 토글 ────────────────────────────────────────────────────────
def test_disabled_source_asks_no_confirmation_and_blocks_nothing() -> None:
    """소스를 끈 것은 「자막 없이 간다」는 운영 결정이지 사람이 확인할 상태가 아니다.

    부재 후보로 처리하면 토글 한 번이 회차 수만큼의 확인 요구가 되고, 그렇게 받은 확정은 소스를 다시
    켠 뒤에도 남아 자막이 있는 회차를 무자막으로 만든다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    node = MappingValidateNode(
        store=store,
        adapter=SubsAdapter(FakeSubsFetcher([]), enabled=False),
        axis=axis,
        subtitle_config=subtitle_config(buffer_k=0),
    )
    spec = make_spec(episode_range=EpisodeRange(1, 3))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    assert store.absence_issues(spec.anime_id) == []
    assert store.mapping_issues(spec.anime_id, unresolved_only=True) == []


def test_disabled_source_clears_a_standing_source_error_block() -> None:
    # 끈 소스의 장애에는 물을 것이 없다 — sentinel이 남으면 장애를 우회하려 끈 잡이 그대로 선다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    broken = _node(store, FakeSubsFetcher([], raise_on_entry=True), axis, cfg=subtitle_config(buffer_k=0))
    run_node_units(broken, spec, config_snapshot())
    assert broken.verdict(spec).satisfied is False

    off = MappingValidateNode(
        store=store,
        adapter=SubsAdapter(FakeSubsFetcher([]), enabled=False),
        axis=axis,
        subtitle_config=subtitle_config(buffer_k=0),
    )
    _results, verdict, _sink = run_node_units(off, spec, config_snapshot())
    assert verdict.satisfied is True


# ── 시즌 로컬 번호의 통산 환산(축 대비 확정) ──────────────────────────
_SEASON_TWO_AXIS = {
    **{n: (1, n) for n in range(1, 26)},
    **{n: (2, n - 25) for n in range(26, 38)},
}


def test_season_local_file_is_confirmed_through_the_axis() -> None:
    """S02E05 파일은 파서가 확정하지 못한다 — 축이 그 좌표를 통산 30화로 옮겨 자동 확정한다.

    이 환산이 없으면 절대 통산 표기를 싣지 않는 시즌제 작품은 전 회차가 수기 확정 대상이 된다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_SEASON_TWO_AXIS), seasons=_SEASON_TWO_AXIS)
    fetcher = FakeSubsFetcher([entry_file("s2", "Show S02E05.ass", season=2)])
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(30, 30))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True  # 차단 없음
    assert axis.subs_ordinal(spec.anime_id, "s2", "Show S02E05.ass") == 30
    assert axis.provenance_of(spec.anime_id, "s2", "Show S02E05.ass") == "auto"
    assert store.absence_issues(spec.anime_id) == []


def test_season_entry_number_that_the_parser_read_as_running_is_corrected() -> None:
    """2기 폴더의 05번을 통산 5화로 붙이면 미래 내용이 초반 회차 근거가 된다 — 축이 교정한다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_SEASON_TWO_AXIS), seasons=_SEASON_TWO_AXIS)
    fetcher = FakeSubsFetcher([entry_file("s2", "Show - 05.ass", season=2)])
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(30, 30))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is True
    assert axis.subs_ordinal(spec.anime_id, "s2", "Show - 05.ass") == 30
    assert axis.subs_files_for(spec.anime_id, 5) == []  # 통산 5화에는 붙지 않는다


def test_a_bare_number_from_a_split_season_folder_is_queued_instead_of_bound() -> None:
    """3기 Part 2 폴더의 01번은 시즌 13화(통산 50)다 — 시즌 1화(통산 38)에 붙이지 않고 큐로 올린다.

    파트 길이는 축에 없어 옮길 수 없고, 오결합은 Part 2 내용이 3기 첫 회차 근거가 되는 방향이다.
    """
    store = InMemorySubtitleStore()
    axis_rows = {**_SEASON_TWO_AXIS, **{n: (3, n - 37) for n in range(38, 60)}}
    axis = FakeEpisodeAxis(aired=sorted(axis_rows), seasons=axis_rows)
    fetcher = FakeSubsFetcher(
        [
            entry_file("s3-part1", "Show - 01.ass", season=3),
            entry_file("s3-part2", "Show - 01.ass", season=3),
        ]
    )
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(38, 38))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is False
    assert verdict.detail["unmapped_generation_episodes"] == [38]
    assert axis.subs_ordinal(spec.anime_id, "s3-part1", "Show - 01.ass") is None
    assert axis.subs_ordinal(spec.anime_id, "s3-part2", "Show - 01.ass") is None
    # 파일 자체의 회차 주장은 1번뿐이라(파트 로컬 번호 — 3기 범위 밖) 후보로는 오르지 않는다.
    # 어드민이 보는 것은 회차 행이다 — 38화 「배정 자막 0건·후보 파일 없음」.
    assert store.mapping_issues(spec.anime_id) == []
    assert [(i.episode_ordinal, i.candidate_count) for i in store.absence_issues(spec.anime_id)] == [
        (38, 0)
    ]


def test_ambiguous_season_conversion_keeps_the_episode_open() -> None:
    """같은 시즌 좌표가 두 회차에 붙어 있으면 확정하지 않고 어드민에게 올린다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[26, 27], seasons={26: (2, 1), 27: (2, 1)})
    fetcher = FakeSubsFetcher([entry_file("s2", "Show S02E01.ass", season=2)])
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(26, 27))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is False
    assert verdict.detail["unmapped_generation_episodes"] == [26, 27]
    assert axis.subs_ordinal(spec.anime_id, "s2", "Show S02E01.ass") is None


def test_season_conversion_stays_inside_the_requested_scope() -> None:
    """환산에 성공해도 범위 밖 회차는 축에 쌓지 않는다(범위 한정 규율 불변)."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_SEASON_TWO_AXIS), seasons=_SEASON_TWO_AXIS)
    fetcher = FakeSubsFetcher(
        [
            entry_file("s2", "Show S02E05.ass", season=2),  # 통산 30화 — 범위 안
            entry_file("s2", "Show S02E11.ass", season=2),  # 통산 36화 — 범위 밖
        ]
    )
    node = _node(store, fetcher, axis, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(30, 30))

    run_node_units(node, spec, config_snapshot())

    assert axis.subs_ordinal(spec.anime_id, "s2", "Show S02E05.ass") == 30
    assert axis.subs_ordinal(spec.anime_id, "s2", "Show S02E11.ass") is None


def test_an_auto_mapping_follows_the_axis_when_the_axis_is_corrected() -> None:
    """축이 고쳐지면 auto 확정도 따라간다 — 안 따라가면 고친 축이 영영 자막을 못 받는다.

    실측(진격의 거인 운영 발주): 옛 축이 (시즌1, 1화)를 통산 3에 놓아서 S01E01 파일이 통산 3에 auto로
    확정됐다. 축을 고쳐 통산 1이 1기 1화가 된 뒤에도 이 확정이 그대로 남았고, 노드가 「이미 확정」이라며
    재계산을 건너뛰어 통산 1은 자막 없는 회차로 계속 잡을 세웠다.
    """
    store = InMemorySubtitleStore()
    file = entry_file("s1", "Show - 01 - [BD].ass", season=1)
    fetcher = FakeSubsFetcher([file])
    spec = make_spec(episode_range=EpisodeRange(1, 3))

    # ① 옛 축 — (시즌1, 1화)가 통산 3이라 그 파일이 통산 3에 auto 확정된다.
    broken = FakeEpisodeAxis(aired=[1, 2, 3], seasons={3: (1, 1)})
    run_node_units(_node(store, fetcher, broken), spec, config_snapshot())
    assert broken.subs_ordinal(spec.anime_id, file.entry, file.file) == 3

    # ② 고친 축 — (시즌1, 1화)는 통산 1이다. 확정 행은 옛 좌표를 그대로 들고 있다.
    fixed = FakeEpisodeAxis(aired=[1, 2, 3], seasons={1: (1, 1)})
    fixed.record_subs_mapping(spec.anime_id, file.entry, file.file, 3, "auto")
    _results, verdict, _sink = run_node_units(_node(store, fetcher, fixed), spec, config_snapshot())

    assert fixed.subs_ordinal(spec.anime_id, file.entry, file.file) == 1
    assert 1 not in verdict.detail["unmapped_generation_episodes"]


def test_a_manual_mapping_survives_an_axis_correction() -> None:
    """사람이 정한 확정은 축이 움직여도 그대로다(수기 우선 — 파서 재판정이 사람을 덮지 않는다)."""
    store = InMemorySubtitleStore()
    file = entry_file("s1", "Show S01E01.ass")
    fetcher = FakeSubsFetcher([file])
    axis = FakeEpisodeAxis(aired=[1, 2, 3], seasons={1: (1, 1)})
    spec = make_spec(episode_range=EpisodeRange(1, 3))
    axis.record_subs_mapping(spec.anime_id, file.entry, file.file, 2, "manual")

    run_node_units(_node(store, fetcher, axis), spec, config_snapshot())

    assert axis.subs_ordinal(spec.anime_id, file.entry, file.file) == 2
