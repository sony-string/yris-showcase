"""ko.wikipedia 로스터 파서 — 마크업 3종·표면 위생·스크립트 필터·위임·정체 확인.

전부 결정적 파싱(하 층). 라이브 API 0(위키텍스트 픽스처).
"""

from __future__ import annotations

import re

from pipeline.process.ports import RosterEntry
from pipeline.process.roster import (
    extract_roster,
    find_delegations,
    merge_roster_entries,
    passes_work_identity,
)


def test_extract_roster_reads_definition_list_with_readings_and_aliases() -> None:
    wikitext = """== 등장인물 ==
; 로이드 포저(ロイド・フォージャー) / 황혼
: 첩보원. 미래 사건 스포일러 산문은 이 설명 줄에 있다.
; 아냐 포저(アーニャ・フォージャー)
"""
    entries = extract_roster(wikitext)
    names = [e.display_ko for e in entries]
    assert names == ["로이드 포저", "아냐 포저"]
    assert entries[0].original_readings == ("ロイド・フォージャー",)
    assert entries[0].aliases == ("황혼",)


def test_extract_roster_skips_description_colon_lines() -> None:
    # `:` 설명 줄(스포일러 산문)은 표시명으로 읽지 않는다.
    wikitext = """== 인물 ==
; 요르 포저
: 사실은 암살자 '가시공주'라는 미래 정보가 여기 있다.
"""
    entries = extract_roster(wikitext)
    assert [e.display_ko for e in entries] == ["요르 포저"]


def test_extract_roster_reads_bullet_wikilinks() -> None:
    wikitext = """== 등장인물 ==
* [[에렌 예거]]
* [[미카사 아커만|미카사]]
"""
    entries = extract_roster(wikitext)
    assert [e.display_ko for e in entries] == ["에렌 예거", "미카사"]


def test_a_person_link_after_a_possessive_modifier_keeps_the_person_name() -> None:
    """인물 문서 링크(전체 이름·작품 괄호·표시명 링크) 앞의 「~의」는 이름을 꾸미는 말일 뿐이다 — 구 전체로
    바꾸면 인물 이름이 명단에서 사라져 그 이름을 가릴 행이 없어진다."""
    wikitext = """== 등장인물 ==
;마레의 [[지크 예거]]
;에렌의 [[지크 예거|이복형]]
;마왕군의 [[아우라 (장송의 프리렌)|아우라]]
"""
    entries = extract_roster(wikitext)
    assert [(e.display_ko, e.aliases) for e in entries] == [
        ("지크 예거", ()),
        ("이복형", ("지크 예거",)),
        ("아우라", ()),
    ]


def test_find_delegations_only_in_character_sections() -> None:
    wikitext = """== 등장인물 ==
{{본문|스파이 패밀리의 등장인물}}
== 줄거리 ==
{{본문|스파이 패밀리의 줄거리}}
"""
    assert find_delegations(wikitext) == ["스파이 패밀리의 등장인물"]


def test_extract_roster_scans_group_headings_in_delegated_doc() -> None:
    # 위임 문서는 '등장인물' 헤딩 없이 그룹 헤딩만 — 전체 스캔(부록 제외).
    wikitext = """== 포저 일가 ==
; 로이드 포저
== 같이 보기 ==
* [[관련 작품]]
"""
    entries = extract_roster(wikitext)
    assert [e.display_ko for e in entries] == ["로이드 포저"]  # '같이 보기' 부록 제외


def test_passes_work_identity_excludes_drama_suffix() -> None:
    wikitext = "[[분류:2020년 드라마]]"
    assert passes_work_identity("작품 (드라마)", wikitext) is False


def test_passes_work_identity_allows_manga_suffix() -> None:
    assert passes_work_identity("작품 (만화)", "[[분류:일본의 만화]]") is True


def test_passes_work_identity_rejects_non_work_category() -> None:
    # 분류 존재하는데 작품 계열 하나도 없음 → 기각(동명 드라마 오채택 차단).
    assert passes_work_identity("작품", "[[분류:대한민국의 텔레비전 드라마]]") is False


def test_passes_work_identity_passes_when_no_category() -> None:
    # 분류 부재 = 판단 불가로 통과(추가 API 호출 0).
    assert passes_work_identity("작품", "본문에 분류 틀이 없다") is True


# ── 3형식(굵은 위키링크)·표면 위생·스크립트 필터 ──────────


def test_extract_roster_reads_bold_wikilink_line_with_english_reading() -> None:
    # 3형식: 실 문서에서 주요 인물이 실리는 형식. 2형식(`;`·`*`)만 보던 파서는 이걸 통째로 놓쳤다.
    wikitext = """==선원==
'''[[몽키 D. 루피]]'''(Monkey D. Luffy, 선장)
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "몽키 D. 루피"
    assert entry.original_readings == ("Monkey D. Luffy",)


def test_extract_roster_reads_unbolded_leading_wikilink_line() -> None:
    # 굵게가 링크 표시명 **안**에 있는 변형도 같은 형식이다(`[[대상|빈스모크 '''상디''']]`).
    wikitext = """==선원==
[[상디 (원피스)|빈스모크 '''상디''']] (Sanji, 요리사)
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "빈스모크 상디"
    assert entry.original_readings == ("Sanji",)


def test_extract_roster_rejects_korean_role_label_as_reading() -> None:
    # 스크립트 필터: 괄호 안 한국어는 원어가 아니라 역할 라벨이다(실측 91건이 원어 자리에 실렸다).
    wikitext = """== 등장인물 ==
;토프먼 워큐리 성 (법무무신)
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "토프먼 워큐리 성"
    assert entry.original_readings == ()


def test_extract_roster_rejects_disambiguation_suffix_as_reading() -> None:
    # 동음이의 접미(「(원피스)」)가 병기로 실려 「사보→원피스」 별칭 오폭을 만들었다.
    wikitext = """== 등장인물 ==
* [[사보 (원피스)]]
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "사보"
    assert entry.original_readings == ()


def test_extract_roster_keeps_latin_kana_and_han_readings() -> None:
    # 라틴·가나·한자는 원어로 채택한다(스크립트 필터의 반대 방향 단정).
    wikitext = """== 등장인물 ==
;옥지기 스핑크스(SPHINX)
;로이드 포저(ロイド・フォージャー)
;임(林)
"""
    entries = extract_roster(wikitext)
    assert [e.original_readings for e in entries] == [("SPHINX",), ("ロイド・フォージャー",), ("林",)]


def test_extract_roster_strips_templates_and_html_tags() -> None:
    wikitext = """== 등장인물 ==
'''[[나미 (원피스)|나미]]''' (Nami, 항해사, {{일명|''''도둑 고양이''''}})<br \\>
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "나미"
    assert entry.original_readings == ("Nami",)
    assert entry.aliases == ()  # 동음이의 접미만 다른 링크 대상은 별칭이 아니다


def test_extract_roster_drops_role_prefix_before_wikilink() -> None:
    # 역할 접두·사망 표기는 링크 표시명을 이름으로 삼아 자연히 떨어진다.
    wikitext = """== 등장인물 ==
;서장 [[마젤란 (원피스)|마젤란]](2년 후 부서장)
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "마젤란"
    assert entry.original_readings == ()


def test_extract_roster_keeps_alias_separator_outside_parentheses_only() -> None:
    # `/` 별칭 분리는 괄호 밖에서만 — 병기 안의 `/`에서 잘리면 표시명이 반쪽 괄호를 문다.
    wikitext = """== 등장인물 ==
;'''[[몽키 D. 드래곤]]'''(이명 '세계 최악의 범죄자' / '반역룡')
; 로이드 포저(Loid Forger) / 황혼
"""
    dragon, loid = extract_roster(wikitext)
    assert dragon.display_ko == "몽키 D. 드래곤"
    assert dragon.aliases == ()
    assert loid.aliases == ("황혼",)


def test_extract_roster_skips_namespace_links() -> None:
    # `[[분류:…]]`·`[[파일:…]]`은 줄머리 링크지만 사람이 아니다.
    wikitext = """== 등장인물 ==
[[분류:일본의 만화]]
[[파일:표지.jpg|섬네일]]
'''[[루피]]'''(Luffy)
"""
    assert [e.display_ko for e in extract_roster(wikitext)] == ["루피"]


def test_extract_roster_keeps_link_target_as_alias_when_display_differs() -> None:
    wikitext = """== 등장인물 ==
* [[미카사 아커만|미카사]]
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "미카사"
    assert entry.aliases == ("미카사 아커만",)


# ── 병합(병기 보유 우선 union) ────────────────────────────────


def test_merge_roster_entries_unions_readings_across_duplicates() -> None:
    # first-wins면 병기 없는 쪽이 이겨 정확 키 원천이 사라진다 — 합집합이 그 강등을 막는다.
    merged = merge_roster_entries(
        [
            RosterEntry(display_ko="롤로노아 조로"),
            RosterEntry(display_ko="롤로노아 조로", original_readings=("Roronoa Zoro",)),
        ]
    )
    assert [e.display_ko for e in merged] == ["롤로노아 조로"]
    assert merged[0].original_readings == ("Roronoa Zoro",)


def test_merge_roster_entries_preserves_first_seen_order() -> None:
    merged = merge_roster_entries(
        [
            RosterEntry(display_ko="나미"),
            RosterEntry(display_ko="우솝"),
            RosterEntry(display_ko="나미", aliases=("도둑 고양이",)),
        ]
    )
    assert [e.display_ko for e in merged] == ["나미", "우솝"]
    assert merged[0].aliases == ("도둑 고양이",)


# ── 실 위키텍스트 골든 픽스처 ─────────────────────────────────


# ── 꼬리·산문 판정 좁히기(정당 인물 보존) ───────────────────────────


def test_extract_roster_keeps_person_lines_with_role_tails() -> None:
    """「이름(원어) - 역할」·「이름(원어) 역할어」는 정상 형식이다 — 꼬리만 버리고 엔트리는 살린다.

    같은 체인이 `:` 꼬리는 절단으로 살리면서 대시·공백 꼬리는 줄 전체를 버리던 비대칭이 있었다.
    """
    wikitext = """== 등장인물 ==
* [[에렌 예거]](Eren Yeager) - 조사병단 소속
* [[리바이]](Levi) 조사병단 병장
* [[미카사 아커만|미카사]](Mikasa) — 주인공의 동료
* [[아르민 아를레르토]](Armin Arlelt)
"""
    entries = extract_roster(wikitext)
    assert [e.display_ko for e in entries] == ["에렌 예거", "리바이", "미카사", "아르민 아를레르토"]
    assert [e.original_readings for e in entries] == [
        ("Eren Yeager",), ("Levi",), ("Mikasa",), ("Armin Arlelt",)
    ]


def test_extract_roster_keeps_english_reading_before_a_space_role_tail() -> None:
    # 꼬리가 붙었다는 이유로 정확 키 원천(영문 병기)까지 함께 잃던 경로.
    wikitext = """==선원==
'''[[징베]]'''(Jinbei) 조타수
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "징베"
    assert entry.original_readings == ("Jinbei",)


def test_extract_roster_skips_prose_line_without_any_wikilink() -> None:
    # 산문 판정은 링크 유무와 무관하다 — 같은 문장이 링크 유무로 채택/기각이 갈렸다.
    wikitext = """== 등장인물 ==
* 사망한 등장인물의 경우는 고를 붙였다
;밀짚모자 일당의 선장이자 본 작품 주인공이다
;신의 기사단
"""
    assert [e.display_ko for e in extract_roster(wikitext)] == ["신의 기사단"]


def test_extract_roster_skips_namespace_only_bullet_and_definition_lines() -> None:
    """`*`·`;` 줄의 네임스페이스·인터위키 링크는 줄머리 가드를 우회했다 — 형식 무관 기각.

    표시명이 `[ ]`로 남아 서로 병합되고, 인터위키 링크의 동음이의 접미(작품 제목)가 그 엔트리의
    병기로 승격했다(전 회차 마스킹 표면이 작품 제목).
    """
    wikitext = """== 등장인물 ==
* [[분류:일본의 만화]]
* [[파일:표지.jpg|섬네일]]
; [[파일:a.png]]
* [[ja:海軍 (ONE PIECE)]]
;루피(Luffy)
"""
    entries = extract_roster(wikitext)
    assert [(e.display_ko, e.original_readings) for e in entries] == [("루피", ("Luffy",))]


def test_extract_roster_matches_nested_and_unbalanced_parentheses() -> None:
    # 중첩 무인지 정규식이 병기를 탈락시키고 `, …)` 꼬리를 표시명에 남겼다(문장 조각이 마스킹 표면).
    wikitext = """== 등장인물 ==
;니코 로빈 (Nico Robin (고고학자), 악마의 아이)
;프랑키(Franky, 조선공
;조로(Zoro))
"""
    entries = extract_roster(wikitext)
    assert [(e.display_ko, e.original_readings) for e in entries] == [
        ("니코 로빈", ("Nico Robin",)), ("프랑키", ("Franky",)), ("조로", ("Zoro",))
    ]


def test_extract_roster_excludes_non_person_sections() -> None:
    # 「역대 해적선」 절의 배가 sentinel 마스킹 표면·퍼지 후보 풀·승급률 분모에 들어갔다.
    wikitext = """== 선원 ==
;[[몽키 D. 루피]](Monkey D. Luffy)
== 역대 해적선 ==
;[[고잉 메리 호]] (1번대 前 해적선, Going-Merry)
;[[사우전드 써니 호]] (2번대 현 해적선, Thousand-Sunny)
"""
    assert [e.display_ko for e in extract_roster(wikitext)] == ["몽키 D. 루피"]


def test_extract_roster_rejects_template_residue_as_reading() -> None:
    # 고정 3패스가 남긴 `{{a| }}` 잔여는 라틴 문자를 갖고 있어 스크립트 필터만으로는 병기로 채택됐다.
    wikitext = """== 등장인물 ==
;루피({{a|{{b|{{c|{{d|Luffy}}}}}}}})
"""
    (entry,) = extract_roster(wikitext)
    assert entry.display_ko == "루피"
    assert entry.original_readings == ()  # 병기 0 → 2순위 퍼지 대상(강등 아님)


def test_extract_roster_splits_readings_on_slash_inside_parentheses() -> None:
    # 괄호 **밖** `/`는 이미 별칭 분리자다 — 같은 문자를 위치에 따라 반대로 다루지 않는다.
    wikitext = """== 등장인물 ==
;골 D. 로저(Gol D. Roger/Gold Roger)
;로이드 포저(Loid Forger／Twilight)
"""
    entries = extract_roster(wikitext)
    assert [e.original_readings for e in entries] == [
        ("Gol D. Roger", "Gold Roger"), ("Loid Forger", "Twilight")
    ]


def test_character_subsections_are_absorbed_into_the_roster_scope() -> None:
    """인물 절이 학교·세력별 하위 절로 나뉜 문서(실측: 주술회전 ko.wikipedia) — 하위 절 본문의
    인물 줄이 로스터로 잡힌다. 종전에는 하위 절 제목에 「인물」이 없어 전량 버려져 0건이었다."""
    wikitext = (
        "서두\n"
        "== 등장인물 ==\n"
        "\n"
        "=== 도쿄 도립 주술 고등전문학교 ===\n"
        "* [[이타도리 유지]]\n"
        "본 작품의 주인공이다.\n"
        "* [[후시구로 메구미]]\n"
        "\n"
        "=== 주령 ===\n"
        "* [[료멘 스쿠나|양면 스쿠나]]\n"
        "\n"
        "== 미디어 믹스 ==\n"
        "* [[극장판]]\n"
    )
    entries = extract_roster(wikitext)
    names = [e.display_ko for e in entries]
    assert "이타도리 유지" in names
    assert "후시구로 메구미" in names
    assert "양면 스쿠나" in names
    # 인물 절 범위 밖(같은 레벨의 다음 절)은 흡수하지 않는다.
    assert "극장판" not in names


def test_delegations_inside_character_subsections_are_found() -> None:
    """하위 절에 놓인 `{{본문|X}}` 위임도 인물 절 범위다 — 절 범위 흡수와 같은 규칙."""
    wikitext = (
        "== 등장인물 ==\n"
        "=== 주역 ===\n"
        "{{본문|주술회전의 등장인물}}\n"
        "== 각주 ==\n"
        "{{본문|무관 문서}}\n"
    )
    assert find_delegations(wikitext) == ["주술회전의 등장인물"]


def test_extract_roster_unwraps_lang_and_ruby_templates_into_readings() -> None:
    """llang·ruby 틀을 통째로 지우면 원어 병기가 소실된다 — 언랩해 추출한다(실측: 갑주의 거인).

    ja 병기는 ruby 본문만 남겨 원어 표기가 되고, 프로젝트 밖 언어(de)는 종전대로 지운다(라틴
    스크립트 필터를 통과해 잡음 병기로 승격하는 것 방지). 이웃한 틀 둘은 분리자로 갈라 실존하지
    않는 혼합 표면(`Armored Titan 鎧の巨人`)이 병기로 승격하지 않는다.
    """
    wikitext = (
        "== 등장인물 ==\n"
        "; [[갑주의 거인]]({{llang|en|Armored Titan}} "
        "{{llang|ja|{{ruby|鎧|よろい}}の{{ruby|巨人|きょじん}}}} "
        "{{llang|de|Gepanzerter Titan}})(Armored Titan(아머드 타이탄))\n"
    )

    (entry,) = extract_roster(wikitext)

    assert entry.display_ko == "갑주의 거인"
    assert entry.original_readings == ("Armored Titan", "鎧の巨人")


def test_extract_roster_skips_voice_actor_and_live_action_credit_lines() -> None:
    """배역 줄(`** 성우 - [[이름]]`·`** 배우 - [[이름]]`)은 인물이 아니다 — 형식은 불릿과 같고 「성우 - 」가
    역할 접두처럼 떨어져 성우·배우가 인물로 들어왔다(실측: 진격의 거인 로스터 97엔트리 중 45)."""
    wikitext = """== 등장인물 ==
* [[엘런 예거]]
**성우 - [[카지 유우키]] / [[브라이스 패픈브룩]]
**배우 - [[미우라 하루마]]
* [[미카사 아커만]]
** 日 성우 : [[이시카와 유이]]
** 韓 성우: [[김하영 (성우)|김하영]]
; 아르민 알레르토(Armin Arlert)
: 성우 - [[이노우에 마리나]] 는 설명 줄이라 원래 안 읽는다.
"""
    names = [e.display_ko for e in extract_roster(wikitext)]
    assert names == ["엘런 예거", "미카사 아커만", "아르민 알레르토"]
