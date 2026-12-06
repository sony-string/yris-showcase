"""라인 인용 결정적 검증(citations.py) — 그라운딩 게이트의 규칙(하) 단정.

대상: `pipeline.subtitle.citations`. 인용 라인 부재(조작)·내용 불일치(사전지식)를 결정적으로 잡는다
(derive 사전지식 검증의 하부 — 보강의 참조 검증은 `tests/test_fact_refs.py`). 판정은 규칙층 —
LLM 미사용(PRD). 공용 술어(content_matches·same_script)의 단정도 여기 둔다.
"""

from __future__ import annotations

from pipeline.subtitle.citations import (
    content_matches,
    has_dialogue,
    numbered_prompt,
    same_script,
    verify_citations,
)
from pipeline.subtitle.records import Citation

_LINES = ("교장이 회의를 소집했다", "미나가 검을 뽑았다", "폭풍이 몰아쳤다")
_JA_LINE = "海賊王ゴールド・ロジャーの名前が語られる"
# 운영 자막의 모양 — 일본어 대사 줄. 사실 서술은 한국어지만 인용 원문은 이 줄 그대로다.
_JA = ("今日から調査兵団に入る", "ミカサ…行くぞ！", "巨人が壁を壊した")


def test_verify_citations_all_present_and_matching_is_grounded() -> None:
    cites = [Citation(line=2, quote="미나가 검을 뽑았다")]
    check = verify_citations(cites, _LINES)
    assert check.all_present is True
    assert check.all_grounded is True
    assert check.line_anchors == (2,)


def test_verify_citations_line_out_of_range_is_not_present() -> None:
    # — 입력 자막에 없는 라인 번호(조작) = present False → 그라운딩 실패.
    cites = [Citation(line=9, quote="존재하지 않는 근거")]
    check = verify_citations(cites, _LINES)
    assert check.all_present is False
    assert check.all_grounded is False
    assert check.line_anchors == ()


def test_verify_citations_unrelated_quote_is_not_matching() -> None:
    # — 라인은 존재하나 원문이 전혀 다름(모델 사전지식) = matches False → 그라운딩 실패.
    cites = [Citation(line=1, quote="용이 도시를 불태웠다")]
    check = verify_citations(cites, _LINES)
    assert check.all_present is True  # 줄 번호 자체는 존재
    assert check.all_grounded is False  # 내용 불일치


def test_verify_citations_empty_quote_is_not_grounded_fail_safe() -> None:
    # fail-safe — 원문 없이 줄 번호만 인용 = 그라운딩 불충분(실재 라인 인용 환각 차단).
    cites = [Citation(line=3, quote="")]
    check = verify_citations(cites, _LINES)
    assert check.all_present is True  # 줄 번호는 실재
    assert check.all_grounded is False  # 내용 근거 부재 = 그라운딩 실패


def test_verify_citations_empty_set_is_not_grounded() -> None:
    # 인용 0건 = 근거 없는 생성 = 그라운딩 실패(빈 근거 통과 금지).
    check = verify_citations([], _LINES)
    assert check.all_grounded is False


def test_verify_citations_mixed_isolates_only_ungrounded() -> None:
    # 부분 오염 — 일부만 그라운딩. 전체 판정은 all_grounded False, 앵커는 present만.
    cites = [Citation(line=1, quote="교장이 회의를 소집했다"), Citation(line=7, quote="없음")]
    check = verify_citations(cites, _LINES)
    assert check.all_grounded is False
    assert check.all_present is False
    assert check.line_anchors == (1,)  # present인 라인만 앵커


# ── 일본어 자막 + 원문 그대로 옮긴 인용(운영 모양) ─────────────────────────
def test_verify_citations_japanese_line_with_verbatim_quote_is_grounded() -> None:
    # 실측 재발 방지 — 서술은 한국어여도 인용 원문은 줄 그대로라 글자 대조가 성립한다.
    check = verify_citations([Citation(line=1, quote="今日から調査兵団に入る")], _JA)
    assert check.all_grounded is True
    assert check.line_anchors == (1,)


def test_verify_citations_japanese_line_with_partial_verbatim_quote_is_grounded() -> None:
    # 줄의 일부(사실을 뒷받침하는 부분)만 옮겨도 된다.
    check = verify_citations([Citation(line=3, quote="壁を壊した")], _JA)
    assert check.all_grounded is True


def test_verify_citations_korean_translation_of_a_japanese_line_is_not_grounded() -> None:
    # 종전 실패 모양 그대로 — 일본어 줄에 한국어 번역을 붙이면 글자가 겹칠 수 없다(번역 경유 대조 금지).
    check = verify_citations([Citation(line=1, quote="오늘부터 조사병단에 들어간다")], _JA)
    assert check.all_present is True
    assert check.all_grounded is False


def test_verify_citations_japanese_name_with_korean_particle_is_not_grounded() -> None:
    # 실측 5% 모양 — 일본어 이름 + 한국어 조사. 원문 그대로가 아니다.
    check = verify_citations([Citation(line=2, quote="ミカサ에게")], _JA)
    assert check.all_grounded is False


def _grounded(quote: str, line: str) -> bool:
    return verify_citations([Citation(line=1, quote=quote)], [line]).all_grounded


def test_verify_citations_absorbs_width_spacing_and_punctuation_only() -> None:
    # 모델이 옮기면서 흔히 갈리는 것(반각·전각, 말줄임표, 느낌표, 공백)은 흡수한다.
    assert _grounded("ﾐｶｻ 行くぞ!", _JA[1]) is True
    assert _grounded("ミカサ...行くぞ", _JA[1]) is True
    # 글자 자체가 다르면(로마자 표기) 떨어진다.
    assert _grounded("Mikasa ikuzo", _JA[1]) is False


def test_verify_citations_strips_subtitle_tags_on_both_sides() -> None:
    # SRT 경로는 위치 지정 잔재·서식 태그를 남긴다 — 모델은 대개 옮기지 않는다.
    assert _grounded("巨人が来る", "{\\an8}<i>巨人が来る</i>") is True


def test_verify_citations_rejects_a_single_character_quote_against_a_longer_line() -> None:
    # 한 글자는 아무 줄에나 있어 그 줄을 읽었다는 증거가 못 된다.
    assert _grounded("巨", _JA[2]) is False
    # 줄 대사 자체가 한 글자면 그 줄 전체를 옮긴 것이다.
    assert _grounded("あ", "あ…") is True


def test_verify_citations_keeps_long_vowel_and_iteration_marks() -> None:
    # 장음·반복 부호는 문자다 — 지우면 「ゴール」과 「ゴル」이 같아진다.
    assert _grounded("ゴール！ 人々", "ゴール 人々") is True
    assert _grounded("ゴル人", "ゴール人々") is False


# ── 화자 표기를 뗀 대사와 대조 ───────────────────────────────────────────
def test_verify_citations_compares_the_quote_with_the_dialogue_after_the_speaker_label() -> None:
    lines = ["（エレン）行くぞ", "風が強い"]
    for quote in ("行くぞ", "（エレン）行くぞ", "(エレン) 行くぞ", "エレン 行くぞ"):
        assert verify_citations([Citation(line=1, quote=quote)], lines).all_grounded is True, quote


def test_verify_citations_a_quote_of_only_the_speaker_label_is_not_grounded() -> None:
    # 표기는 제작자가 붙인 이름이라 대사가 아니다 — 표기만 옮긴 인용은 그 줄을 근거로 쓸 수 없다.
    lines = ["（ゼクス）まだ来ないのか"]
    bracketed = verify_citations([Citation(line=1, quote="（ゼクス）")], lines)
    bare = verify_citations([Citation(line=1, quote="ゼクス")], lines)
    assert (bracketed.all_grounded, bracketed.drop_reason) == (False, "quote_missing")
    # 괄호 없이 이름만 옮겨도 같은 「표기뿐」이다 — 불일치로 세면 번역·의역 건수에 섞인다.
    assert (bare.all_grounded, bare.drop_reason) == (False, "quote_missing")


def test_verify_citations_a_bare_label_name_quote_is_quote_missing_only_when_it_is_a_label() -> None:
    # 함께 인용한 다른 줄의 표기 이름만 옮겨도 표기뿐이다. 표기가 아닌 이름은 종전대로 불일치이고, 대사에서
    # 실제로 불린 이름이면 통과한다(사유 가르기는 판정을 바꾸지 않는다).
    lines = ["（タケル）おい どこに行くんだ", "（ハルカ）灯台よ", "ハルカ 戻ってこい"]
    other_label = verify_citations(
        [Citation(line=1, quote="ハルカ"), Citation(line=2, quote="灯台よ")], lines
    )
    assert (other_label.all_grounded, other_label.drop_reason) == (False, "quote_missing")
    stranger = verify_citations([Citation(line=1, quote="ミカサ")], lines)
    assert (stranger.all_grounded, stranger.drop_reason) == (False, "quote_mismatch")
    spoken = verify_citations([Citation(line=2, quote="灯台よ"), Citation(line=3, quote="ハルカ")], lines)
    assert spoken.all_grounded is True


def test_verify_citations_keeps_dialogue_that_starts_with_the_speakers_own_name() -> None:
    # 표기 이름을 앞에서 뗀 판만 보면 「エレンだ」가 「だ」 한 글자로 줄어 떨어진다 — 뗀 판은 하나 더 볼
    # 뿐이다.
    lines = ["（エレン）エレンだ"]
    assert verify_citations([Citation(line=1, quote="エレンだ")], lines).all_grounded is True


def test_verify_citations_reads_the_dialogue_of_a_label_broken_across_two_lines() -> None:
    # 표기 한가운데가 줄바꿈으로 끊긴 꼴 — 뒷줄의 표기 조각은 대사가 아니다.
    lines = ["（クルシュ･", "カルステン）参ります"]
    assert verify_citations([Citation(line=2, quote="参ります")], lines).all_grounded is True
    assert verify_citations([Citation(line=2, quote="カルステン）参ります")], lines).all_grounded is True
    assert verify_citations([Citation(line=2, quote="カルステン")], lines).all_grounded is False


def test_verify_citations_ignores_ruby_readings_on_both_sides() -> None:
    lines = ["呪術(じゅじゅつ)高専に行く"]
    assert verify_citations([Citation(line=1, quote="呪術高専に行く")], lines).all_grounded is True
    assert verify_citations([Citation(line=1, quote="呪術(じゅじゅつ)高専")], lines).all_grounded is True


# ── 여러 줄에 걸친 원문은 인용한 줄끼리만 잇는다 ──────────────────────────
_SPLIT = ["俺は", "調査兵団に入る", "風が強い"]


def test_verify_citations_joins_consecutive_cited_lines_for_a_multi_line_quote() -> None:
    whole = "俺は調査兵団に入る"
    check = verify_citations([Citation(line=1, quote=whole), Citation(line=2, quote=whole)], _SPLIT)
    assert check.all_grounded is True
    assert check.line_anchors == (1, 2)
    # 문장을 줄마다 나눠 옮겨도 된다.
    split = [Citation(line=1, quote="俺は"), Citation(line=2, quote="調査兵団に入る")]
    assert verify_citations(split, _SPLIT).all_grounded is True


def test_verify_citations_never_borrows_an_uncited_neighbour_line() -> None:
    # 인용하지 않은 이웃 줄을 끌어오면 모델이 보여 주지 않은 근거로 통과시키는 셈이다. 떨어뜨리되 사유는 따로
    # 센다 — 걸친 줄을 다 인용하지 않은 지시문 위반과 번역·의역이 기록에서 갈려야 지시문을 고칠 수 있다.
    check = verify_citations([Citation(line=1, quote="俺は調査兵団に入る")], _SPLIT)
    assert (check.all_grounded, check.drop_reason) == (False, "uncited_neighbour")
    far = ["俺は", "a", "b", "c", "調査兵団に入る"]  # 이웃 폭(앞뒤 2줄) 밖이면 불일치다
    beyond = verify_citations([Citation(line=1, quote="俺はabc調査兵団に入る")], far)
    assert beyond.drop_reason == "quote_mismatch"


def test_verify_citations_does_not_join_cited_lines_that_are_not_adjacent() -> None:
    # 떨어진 두 줄을 이으면 줄 경계에서 없는 문장이 만들어진다.
    quote = "俺は風が強い"
    check = verify_citations([Citation(line=1, quote=quote), Citation(line=3, quote=quote)], _SPLIT)
    assert check.all_grounded is False


def test_verify_citations_a_quote_must_touch_its_own_line() -> None:
    # 1번 인용이 2번 줄 원문만 옮겼다 — 둘 다 인용됐어도 1번 줄의 근거가 아니다.
    cites = [Citation(line=1, quote="調査兵団に入る"), Citation(line=2, quote="調査兵団に入る")]
    check = verify_citations(cites, _SPLIT)
    assert [v.matches for v in check.verdicts] == [False, True]
    assert check.all_grounded is False


def test_verify_citations_drops_speaker_labels_inside_a_multi_line_quote() -> None:
    lines = ["（エレン）行くぞ", "（ミカサ）うん"]
    quote = "（エレン）行くぞ（ミカサ）うん"
    check = verify_citations([Citation(line=1, quote=quote), Citation(line=2, quote=quote)], lines)
    assert check.all_grounded is True


# ── 구간 경계(차회 예고 시작·엔딩 절단)를 넘어 잇지 않는다 ─────────────────
_PREVIEWED = ["本編の最後の台詞", "次回予告", "新しい敵が現れる"]  # 예고 시작 = 2줄


def test_verify_citations_a_multi_line_quote_across_the_preview_start_fails() -> None:
    # 넘겨 이으면 본편 대사와 다음 화 대사가 한 문장이 되어, 예고 근거가 본편 근거로 읽힌다.
    quote = "本編の最後の台詞次回予告"
    cites = [Citation(line=1, quote=quote), Citation(line=2, quote=quote)]
    crossed = verify_citations(cites, _PREVIEWED, segment_starts=(2,))
    assert (crossed.all_grounded, crossed.drop_reason) == (False, "segment_cross")
    # 경계 너머 줄을 인용하지 않았어도 이웃 사유로 새지 않는다 — 이웃은 같은 구간 안에서만 본다.
    lone = verify_citations([Citation(line=1, quote=quote)], _PREVIEWED, segment_starts=(2,))
    assert lone.drop_reason == "quote_mismatch"
    assert verify_citations(cites, _PREVIEWED).all_grounded is True  # 경계가 없으면 이어진다


def test_verify_citations_body_and_preview_lines_quoted_separately_both_anchor() -> None:
    # 줄마다 따로 옮긴 인용은 경계와 무관하다 — 앵커에 예고 줄이 남아 예고 판정(다음 화 취급)으로 간다.
    cites = [Citation(line=1, quote="最後の台詞"), Citation(line=3, quote="新しい敵が現れる")]
    check = verify_citations(cites, _PREVIEWED, segment_starts=(2, None))
    assert check.all_grounded is True
    assert check.line_anchors == (1, 3)


def test_verify_citations_a_quote_across_the_ending_cut_fails() -> None:
    # 엔딩 뒤 구간(덤·C파트)은 본편이 아니다 — 본편 끝 줄과 그 구간 첫 줄을 이으면 안 된다.
    full = ["本編の台詞", "♪～", "～♪ 本編の締め", "おまけが始まる", "続きの台詞"]  # 엔딩 뒤 시작 = 4줄
    bridge = "本編の締めおまけが始まる"
    cites = [Citation(line=3, quote=bridge), Citation(line=4, quote=bridge)]
    # 줄 목록을 자르지 않고 경계만 넘겨도 넘어 잇지 않는다.
    crossed = verify_citations(cites, full, segment_starts=(4,))
    assert (crossed.all_grounded, crossed.drop_reason) == (False, "segment_cross")
    # 운영 경로 — 잘라낸 줄은 모델이 보지 않아 줄 부재로 떨어진다.
    trimmed = verify_citations(cites, full[:3], segment_starts=(4,))
    assert (trimmed.all_grounded, trimmed.drop_reason) == (False, "line_missing")
    # 같은 구간 안에서는 잇는다(그 구간을 근거로 쓸지는 경계 판정의 몫이다).
    inside = "おまけが始まる続きの台詞"
    tail = [Citation(line=4, quote=inside), Citation(line=5, quote=inside)]
    assert verify_citations(tail, full, segment_starts=(4,)).all_grounded is True


# ── 대사 없는 줄(화자 표기만·소리 묘사뿐)을 가리킨 인용은 판정에서 뺀다 ──────────────
def test_verify_citations_ignores_a_sound_effect_line_when_the_dialogue_citations_verify() -> None:
    # 실측 재발 방지 — 다른 인용이 다 맞은 사실이 소리 묘사 줄 인용 한 건 때문에 떨어졌다.
    lines = ["行くぞ", "（刺す音）", "うっ…"]
    cites = [
        Citation(line=1, quote="行くぞ"),
        Citation(line=2, quote="（刺す音）"),
        Citation(line=3, quote="うっ"),
    ]
    check = verify_citations(cites, lines)
    assert (check.all_grounded, check.drop_reason) == (True, "")
    assert [v.judged for v in check.verdicts] == [True, False, True]
    # 빠진 인용의 줄도 앵커에는 남는다(예고 판정이 그 줄까지 본다) — 대사와 맞은 줄에는 들지 않는다.
    assert check.line_anchors == (1, 2, 3)
    assert check.spoken_anchors == (1, 3)


def test_verify_citations_ignores_a_label_only_line_cited_beside_its_dialogue() -> None:
    # 표기를 따로 한 줄에 두는 트랙 — 표기 줄과 대사 줄을 함께 인용해도 표기 줄은 판정에서 빠진다.
    lines = ["（エレン）", "行くぞ"]
    joined = [Citation(line=1, quote="（エレン）行くぞ"), Citation(line=2, quote="（エレン）行くぞ")]
    check = verify_citations(joined, lines)
    assert (check.all_grounded, check.spoken_anchors) == (True, (2,))
    # 두 줄로 끊긴 표기의 앞 줄도 대사가 없다.
    broken = ["（クルシュ･", "カルステン）参ります"]
    cites = [Citation(line=1, quote="クルシュ･カルステン 参ります"), Citation(line=2, quote="参ります")]
    assert verify_citations(cites, broken).all_grounded is True


def test_verify_citations_a_fact_citing_only_non_dialogue_lines_drops() -> None:
    lines = ["（刺す音）", "（エレン）", "風が強い"]
    check = verify_citations([Citation(line=1, quote="（刺す音）"), Citation(line=2, quote="エレン")], lines)
    assert (check.all_grounded, check.drop_reason) == (False, "non_dialogue_only")
    assert check.spoken_anchors == ()
    # 없는 줄 번호는 대사 없는 줄이 아니다 — 판정에 남아 더 강한 사유로 떨어진다.
    missing = verify_citations([Citation(line=1, quote="刺す音"), Citation(line=9, quote="嵐")], lines)
    assert missing.drop_reason == "line_missing"


def test_verify_citations_a_non_dialogue_line_never_rescues_a_failing_dialogue_citation() -> None:
    lines = ["（刺す音）", "風が強い"]
    cites = [Citation(line=1, quote="刺す音"), Citation(line=2, quote="嵐が来る")]
    check = verify_citations(cites, lines)
    assert (check.all_grounded, check.drop_reason) == (False, "quote_mismatch")


def _cites(*pairs: tuple[int, str]) -> list[Citation]:
    return [Citation(line=line, quote=quote) for line, quote in pairs]


def test_verify_citations_counts_a_non_dialogue_citation_whose_quote_is_not_in_the_cited_lines() -> None:
    # 대사 없는 줄 번호에 입력에 없는 원문을 붙인 인용은 빼 주지 않는다 — 빼 주면 지어낸 원문(사전지식
    # 신호)을 단 사실이 맞는 인용 하나만 더 달고 통과한다.
    lines = ["行くぞ", "（刺す音）", "（エレン）", "母さん！"]
    sound = verify_citations(_cites((1, "行くぞ"), (2, "鎧の巨人はライナーだ")), lines)
    assert (sound.all_grounded, sound.drop_reason) == (False, "quote_mismatch")
    assert [v.judged for v in sound.verdicts] == [True, True]
    label = verify_citations(_cites((4, "母さん"), (3, "お前の母親は死んだ")), lines)
    assert (label.all_grounded, label.drop_reason) == (False, "quote_mismatch")
    # 인용 안 한 이웃 줄의 대사를 대사 없는 줄 번호에 붙이면 인용 안 한 이웃 줄 사유다.
    neighbour = verify_citations(_cites((1, "行くぞ"), (3, "母さん！")), lines)
    assert neighbour.drop_reason == "uncited_neighbour"
    # 연달아 인용한 줄들의 표기·대사를 옮긴 원문은 빠진다(소리 묘사 줄 원문에 다음 줄 표기·대사가 끼어도).
    joined = _cites((2, "（エレン）母さん"), (3, "エレン"), (4, "母さん！"))
    assert verify_citations(joined, lines).all_grounded is True
    # 3번 줄을 건너뛰면 2번과 4번은 연달아 인용한 줄이 아니다 — 2번 원문의 대사는 빌려 오지 못한다.
    skipped = verify_citations(_cites((2, "（エレン）母さん"), (4, "母さん！")), lines)
    assert (skipped.all_grounded, skipped.drop_reason) == (False, "uncited_neighbour")


def test_verify_citations_a_non_dialogue_citation_never_borrows_text_across_a_segment() -> None:
    # 본편 끝 소리 묘사 줄에 예고 첫 줄 대사를 붙인 인용은 구간을 가로질러야 있는 원문이다.
    lines = ["本編だ", "（足音）", "次回も見てね"]
    cites = _cites((1, "本編だ"), (2, "次回も見てね"), (3, "次回も見てね"))
    check = verify_citations(cites, lines, segment_starts=(3,))
    assert (check.all_grounded, check.drop_reason) == (False, "segment_cross")


def test_has_dialogue_strips_noun_shaped_sound_descriptions_but_keeps_sentence_shaped_asides() -> None:
    # 소리 묘사는 안이 표기 꼴(이름·명사로 끝나는 묘사)인 괄호다. 문장 꼴 괄호(혼잣말)는 대사로 남는다.
    for silent in ("", "（うめき声）", "(刺す音)", "［銃声］", "{\\an8}（ため息）", "♪～", "　"):
        assert has_dialogue(silent) is False, silent
    for spoken in ("うっ…", "（何だ これ）", "（刺す音）うっ", "行くぞ（足音）"):
        assert has_dialogue(spoken) is True, spoken


def test_verify_citations_judges_sound_descriptions_left_after_the_speaker_label() -> None:
    lines = ["（エレン）（うめき声）", "（エレン）（何だ これ）", "（刺す音）うっ…"]
    assert verify_citations([Citation(line=1, quote="うめき声")], lines).drop_reason == "non_dialogue_only"
    assert verify_citations([Citation(line=2, quote="何だ これ")], lines).all_grounded is True
    assert verify_citations([Citation(line=3, quote="うっ")], lines).all_grounded is True


def test_verify_citations_reports_the_strongest_reason_when_several_citations_fail() -> None:
    cites = [Citation(line=1, quote="용이 날았다"), Citation(line=99, quote="없는 줄")]
    assert verify_citations(cites, _LINES).drop_reason == "line_missing"
    assert verify_citations([], _LINES).drop_reason == "no_citations"
    assert verify_citations([Citation(line=2, quote="미나가 검을")], _LINES).drop_reason == ""


def test_numbered_prompt_is_one_based() -> None:
    text = numbered_prompt(_LINES)
    assert text.splitlines()[0] == "1: 교장이 회의를 소집했다"
    assert text.splitlines()[2] == "3: 폭풍이 몰아쳤다"


# ── 공용 술어(보강 참조 검증도 이 둘을 쓴다 — fact_refs) ──────────────
def test_content_matches_absorbs_korean_particle_attachment() -> None:
    # 조사 부착(회의→회의를)을 부분 포함으로 흡수한다 — 정확 토큰 일치면 정당 인용이 떨어진다.
    assert content_matches("교장이 회의를 소집", _LINES[0]) is True


def test_content_matches_rejects_an_unrelated_claim() -> None:
    assert content_matches("용이 도시를 불태웠다", _LINES[0]) is False


def test_content_matches_empty_claim_is_not_a_match_fail_safe() -> None:
    assert content_matches("", _LINES[0]) is False


def test_same_script_is_true_within_one_script_and_false_across() -> None:
    # 표기 문자 계열 판별 — 언어 감지가 아니다(감지는 비결정 판단이라 게이트에 들일 수 없다).
    assert same_script("용이 도시를 불태웠다", _LINES[0]) is True  # 한글 ↔ 한글
    assert same_script("An English sentence.", _JA_LINE) is False  # 라틴 ↔ 가나·한자
    assert same_script("", _JA_LINE) is False  # 판별 글자 없음 = 대조 불가


def test_same_script_treats_kana_and_han_as_one_japanese_axis() -> None:
    # 가나와 한자를 갈라 놓으면 같은 줄이 문장마다 다른 계열이 된다.
    assert same_script("ゴールド・ロジャー", "海賊王の名前") is True
