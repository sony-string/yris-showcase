"""자막 줄거리 입력 조립 — 꼬리·엔딩곡 가사·오프닝 앞 복습·단독 화자 표시 줄을 빼고 줄 번호는 그대로 둔다.

대상: `pipeline.subtitle.synopsis.inputs`. 순수 함수(DB 무접근·LLM 0). 자막 줄은 전부 합성이다(실제 작품
자막을 레포에 넣지 않는다). 회차 경계는 파생과 같은 함수가 잡으므로 여기서는 그 결과를 입력이 어떻게 쓰는지만
잰다.
"""

from __future__ import annotations

from pipeline.subtitle.ending import ENDING_FROM_LINES, ENDING_FROM_TIMING
from pipeline.subtitle.ports import SubtitleCue, SubtitleDoc
from pipeline.subtitle.synopsis.inputs import (
    DROP_ENDING_SONG,
    DROP_LABEL,
    DROP_RECAP,
    DROP_TAIL,
    KIND_DESC,
    KIND_MUSIC,
    KIND_TEXT,
    assemble_body,
    recap_norm,
    render_lines,
    subtitle_digest,
)

from tests.support.subtitle_support import dialogue_rows, timed_rows


def _dialogue(count: int, start: int = 1) -> list[str]:
    return [f"台詞の行{n}だよ" for n in range(start, start + count)]


def _ending_episode() -> list[str]:
    """♪ 관례 SDH/CC 트랙 — 30줄 본편, 31~35 엔딩(곡 중 대사 33), 36~37 엔딩 뒤 덤, 38~39 예고."""
    return [
        *_dialogue(30),
        "♪～",
        "♪ 夜の歌を ♪",
        "（タロウ）まだだ",
        "♪ 星の歌を ♪",
        "～♪",
        "ここからおまけだ",
        "まだ続く",
        "次回 予告",
        "お楽しみに",
    ]


def _cues(spec: list[tuple[float, float, int]]) -> tuple[SubtitleCue, ...]:
    return tuple(SubtitleCue(start=start, end=end, group=group) for start, end, group in spec)


def test_tail_after_the_ending_and_the_preview_is_cut_but_numbers_stay() -> None:
    body = assemble_body(3, SubtitleDoc(track="sdh", lines=tuple(_ending_episode())))

    assert body.cut_line == 36
    assert body.ending_source == ENDING_FROM_LINES
    assert body.preview_start == 38
    assert body.dropped_numbers(DROP_TAIL) == (36, 37, 38, 39)
    # 엔딩곡 가사는 빼고 곡 중에 낀 대사는 본편으로 남는다 — 남은 줄은 원래 번호를 그대로 단다.
    assert body.dropped_numbers(DROP_ENDING_SONG) == (31, 32, 34, 35)
    assert [line.n for line in body.lines] == [*range(1, 31), 33]
    assert body.lines[-1].label == "タロウ"
    assert body.line_count == 39


def test_a_preview_marker_without_an_ending_cuts_the_preview_from_the_input() -> None:
    lines = [*_dialogue(40), "次回予告", "来週もまた見てね"]

    body = assemble_body(1, SubtitleDoc(track="plain", lines=tuple(lines)))

    assert body.cut_line == 41
    assert body.ending_source is None
    assert max(body.kept_numbers) == 40


def test_without_any_boundary_every_line_stays() -> None:
    lines = _dialogue(20)

    body = assemble_body(1, SubtitleDoc(track="plain", lines=tuple(lines)))

    assert body.cut_line is None
    assert body.dropped == ()
    assert len(body.lines) == 20


def test_a_standalone_label_line_hands_its_speaker_to_the_same_cue_and_is_not_rendered() -> None:
    lines = ["（タロウ）", "行くぞ", "どこへ", "（ハナコ）待って"]
    cues = _cues([(1, 2, 0), (1, 2, 0), (3, 4, 1), (5, 6, 2)])

    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines), cues=cues))

    assert body.drop_reason(1) == DROP_LABEL
    assert [(line.n, line.label) for line in body.lines] == [(2, "タロウ"), (3, None), (4, "ハナコ")]
    assert body.label_count("タロウ") == 1
    assert body.label_count("ハナコ") == 1


def test_without_cues_a_label_only_line_is_left_as_a_sound_description() -> None:
    lines = ["（タロウ）", "行くぞ"]

    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines)))

    assert [(line.n, line.kind, line.label) for line in body.lines] == [
        (1, KIND_DESC, None),
        (2, KIND_TEXT, None),
    ]
    assert body.label_count("タロウ") == 0


def test_a_bracket_broken_over_two_lines_without_speech_stays_a_sound_description() -> None:
    lines = ["（ゾンビたちの", "うめき声）", "逃げろ"]
    cues = _cues([(1, 2, 0), (1, 2, 0), (3, 4, 1)])

    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines), cues=cues))

    assert [(line.n, line.kind) for line in body.lines] == [(1, KIND_DESC), (2, KIND_DESC), (3, KIND_TEXT)]
    assert body.lines[1].text == "うめき声）"


def test_a_label_broken_over_two_lines_speaks_through_the_rest_of_the_cue() -> None:
    lines = ["（クルシュ･", "カルステン）", "お待ちを"]
    cues = _cues([(1, 2, 0), (1, 2, 0), (1, 2, 0)])

    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines), cues=cues))

    assert body.drop_reason(1) == DROP_LABEL
    assert body.drop_reason(2) == DROP_LABEL
    # 표시는 NFKC로 접힌다(반각 가운뎃점 → 전각).
    assert [(line.n, line.label) for line in body.lines] == [(3, "クルシュ・カルステン")]


def test_music_lines_carry_no_speaker() -> None:
    lines = ["（タロウ）行くぞ", "♪～", "続けて"]
    cues = _cues([(1, 2, 0), (1, 2, 0), (1, 2, 0)])

    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines), cues=cues))

    assert [(line.kind, line.label) for line in body.lines] == [
        (KIND_TEXT, "タロウ"),
        (KIND_MUSIC, None),
        (KIND_TEXT, "タロウ"),
    ]


def _timed_episode(cold_open: list[str], after: list[str]) -> SubtitleDoc:
    """콜드 오픈(0~50초) → 오프닝 곡 표지(60초, 뒤 90초 무대사) → 본편(150초~)."""
    lines = [*cold_open, "♪ 始まりの歌 ♪", *after]
    spec = [(5.0 * index, 5.0 * index + 4, index) for index in range(len(cold_open))]
    spec.append((60.0, 64.0, len(cold_open)))
    base = len(cold_open) + 1
    spec += [(150.0 + 5 * index, 154.0 + 5 * index, base + index) for index in range(len(after))]
    return SubtitleDoc(track="sdh", lines=tuple(lines), cues=_cues(spec))


def test_recap_lines_before_the_opening_that_repeat_the_previous_episode_are_dropped() -> None:
    previous = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(_dialogue(12))))
    doc = _timed_episode(["台詞の行3だよ", "台詞の行4だよ", "新しい朝が来た"], _dialogue(10, start=100))

    body = assemble_body(2, doc, [previous])

    assert body.op_found
    assert body.recap_lines == (1, 2)
    assert 3 in body.kept_numbers


def test_a_lone_repeated_line_is_not_a_recap() -> None:
    # 상투어 한 줄이 앞 회차와 같아도 묶음이 아니면 지우지 않는다(콜드 오픈의 새 대사).
    previous = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(_dialogue(12))))
    doc = _timed_episode(["台詞の行3だよ", "新しい朝が来た", "知らない町だ"], _dialogue(10, start=100))

    body = assemble_body(2, doc, [previous])

    assert body.recap_lines == ()


def test_without_an_opening_nothing_is_treated_as_recap() -> None:
    previous = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(_dialogue(12))))

    body = assemble_body(2, SubtitleDoc(track="sdh", lines=tuple(_dialogue(12))), [previous])

    assert not body.op_found
    assert body.recap_lines == ()
    assert body.drop_reason(1) is None
    assert DROP_RECAP not in {why for _, why in body.dropped}


def test_recap_norm_ignores_labels_brackets_and_punctuation() -> None:
    assert recap_norm("（タロウ）行くぞ、（足音）みんな！") == recap_norm("行くぞ みんな")


def test_render_lines_names_speakers_and_strips_ass_residue() -> None:
    lines = ["（タロウ）行くぞ", "{\\an8}（足音）", "♪～"]
    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines)))

    rendered = render_lines(body, {"タロウ": "Taro"})

    assert [(row.n, row.speaker, row.text) for row in rendered] == [
        (1, "Taro", "行くぞ"),
        (2, "", "（足音）"),
        (3, "", "♪～"),
    ]


def test_evidence_lines_blank_the_tail_and_ending_song_but_keep_numbering() -> None:
    body = assemble_body(3, SubtitleDoc(track="sdh", lines=tuple(_ending_episode())))

    evidence = body.evidence_lines()

    assert len(evidence) == 39
    assert evidence[32] == "（タロウ）まだだ"  # 곡 중 대사는 근거로 남는다
    assert evidence[31] == ""  # 가사
    assert all(text == "" for text in evidence[35:])  # 꼬리


def test_body_label_order_puts_kept_speakers_first() -> None:
    lines = ["（ハナコ）", "おはよう", "（タロウ）行くぞ"]
    cues = _cues([(1, 2, 0), (1, 2, 0), (3, 4, 1)])

    body = assemble_body(1, SubtitleDoc(track="sdh", lines=tuple(lines), cues=cues))

    assert body.label_order() == ("ハナコ", "タロウ")
    assert body.dialogue() == ["おはよう", "行くぞ"]


def test_digest_is_a_hash_of_the_parsed_lines_not_the_text() -> None:
    lines = ("一行目", "二行目")
    body = assemble_body(1, SubtitleDoc(track="sdh", lines=lines))

    assert body.digest == subtitle_digest(lines)
    assert len(body.digest) == 64
    assert "一行目" not in body.digest
    assert "一行目" not in repr(body)


def test_a_post_ending_block_beyond_the_boundary_cap_is_cut_from_the_input() -> None:
    # 본편 300줄 뒤 90초 공백(엔딩곡), 그 뒤 C파트 40줄 — 경계 함수는 상한(30초·15줄)으로 기준점을 세우지
    # 않지만 줄거리 입력에서는 엔딩 뒤를 통째로 뺀다(다음 장 티저가 그 회차 사실로 굳지 않게).
    rows = dialogue_rows(0.0, 300)
    finish = rows[-1][1] + 90.0
    rows += [(finish + 2.5 * k, finish + 2.5 * k + 1.0, f"後日談の台詞{k}") for k in range(40)]
    lines, cues = timed_rows(rows)

    body = assemble_body(5, SubtitleDoc(track="cc", lines=tuple(lines), cues=tuple(cues)))

    assert body.long_tail is True
    assert body.cut_line == 301
    assert body.ending_source == ENDING_FROM_TIMING
    assert body.dropped_numbers(DROP_TAIL) == tuple(range(301, 341))
    assert max(body.kept_numbers) == 300
    # 이름 근거도 같은 줄로 센다 — 잘린 꼬리는 빈 줄이다.
    assert all(text == "" for text in body.evidence_lines()[300:])


def test_a_long_silence_in_the_middle_of_the_story_is_not_cut_as_an_ending() -> None:
    # 75초 무대사 장면 뒤로 본편이 이어진다 — 엔딩곡 길이에 못 미쳐 거짓 기준점으로 자르지 않는다.
    rows = dialogue_rows(0.0, 300)
    finish = rows[-1][1] + 75.0
    rows += [(finish + 2.5 * k, finish + 2.5 * k + 1.0, f"本編の続き{k}") for k in range(40)]
    lines, cues = timed_rows(rows)

    body = assemble_body(5, SubtitleDoc(track="cc", lines=tuple(lines), cues=tuple(cues)))

    assert body.long_tail is False
    assert body.cut_line is None
    assert len(body.lines) == 340
