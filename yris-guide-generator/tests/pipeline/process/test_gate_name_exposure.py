"""이름 노출 정책 union — 중앙 단일 소스 읽기 표면·프로즈 누출 검사.

`gates.policy.NameExposurePolicy` Protocol 구현 검증 + 요약/recap 생성 게이트가 쓰는 누출 검사.
"""

from __future__ import annotations

from gates.name_exposure import NameExposurePolicyTable
from gates.policy import NameExposurePolicy
from pipeline.process.models import NamePolicyRow, NameSource


def _rows() -> list[NamePolicyRow]:
    return [
        NamePolicyRow(42, "a:eren", "Eren", reveal_start=1, source=NameSource.REGISTRY),
        NamePolicyRow(42, "a:historia", "Historia", reveal_start=52, source=NameSource.REGISTRY),
        NamePolicyRow(42, "Ymir", "Ymir", reveal_start=None, source=NameSource.ROSTER, auto_activated=True),
    ]


def test_table_satisfies_name_exposure_policy_protocol() -> None:
    table = NameExposurePolicyTable.from_rows(_rows())
    assert isinstance(table, NameExposurePolicy)  # runtime_checkable Protocol 구현


def test_reveal_episode_returns_start_or_none() -> None:
    table = NameExposurePolicyTable.from_rows(_rows())
    assert table.reveal_episode(42, "a:eren") == 1
    assert table.reveal_episode(42, "Ymir") is None  # sentinel
    assert table.reveal_episode(42, "a:unknown") is None  # 미등재 = 보수적 미노출


def test_is_masked_at_respects_boundary_and_sentinel() -> None:
    table = NameExposurePolicyTable.from_rows(_rows())
    assert table.is_masked_at(42, "a:historia", 30) is True  # reveal 52 > N=30
    assert table.is_masked_at(42, "a:historia", 52) is False  # 경계값 노출 허용
    assert table.is_masked_at(42, "Ymir", 999) is True  # sentinel = 전 회차 마스킹
    assert table.is_masked_at(42, "a:unknown", 5) is True  # 미등재 = 마스킹


def test_prose_leaks_detects_masked_future_name() -> None:
    table = NameExposurePolicyTable.from_rows(_rows())
    leaked = table.prose_leaks("Eren realizes Historia is the queen.", 42, boundary_n=30)
    assert leaked == ["Historia"]  # Eren(reveal 1) 안전, Historia(reveal 52) 누출


def test_prose_leaks_empty_when_safe() -> None:
    table = NameExposurePolicyTable.from_rows(_rows())
    assert table.prose_leaks("Eren trains hard.", 42, boundary_n=30) == []


def test_prose_leaks_catches_romaji_of_ko_roster_name() -> None:
    # 게이팅 회귀(#1): 로스터 이름(KO display + 로마자 병기)의 **로마자 형태**가 EN-base 프로즈에서 잡힌다.
    # KO display만 표면이면(구버전) 영어 recap과 교집합 0 → recap→RAG 누출. 다표면이 이를 막는다.
    rows = [
        NamePolicyRow(
            42, "히스토리아", "히스토리아", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("히스토리아", "Historia"),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    leaked = table.prose_leaks("The soldier Historia takes the throne.", 42, boundary_n=5)
    assert leaked == ["Historia"]  # 로마자 형태 포착(sentinel = 전 회차 마스킹)


def test_prose_leaks_latin_surface_word_boundary_no_false_positive() -> None:
    # #5: 짧은 로마자 sentinel('Ken')이 'broken'·'token' 부분문자열로 오탐하지 않는다(단어 경계 매칭).
    rows = [
        NamePolicyRow(
            42, "켄", "켄", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("켄", "Ken"),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("The seal was broken and he took a token.", 42, boundary_n=1) == []
    assert table.prose_leaks("Ken arrived at dawn.", 42, boundary_n=1) == ["Ken"]  # 진짜 등장은 잡음


def test_prose_leaks_catches_possessive_and_plural_but_not_prefix() -> None:
    # #5: 후행 소유격/복수는 잡되('Historia's'·'Historias') 접두 포함어는 오탐 안 함('historian').
    rows = [
        NamePolicyRow(
            42, "히스토리아", "히스토리아", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("히스토리아", "Historia"),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("Historia's crown fell.", 42, boundary_n=5) == ["Historia"]
    assert table.prose_leaks("Two Historias appeared.", 42, boundary_n=5) == ["Historia"]
    assert table.prose_leaks("A historian wrote the record.", 42, boundary_n=5) == []


def test_prose_leaks_catches_latin_surface_with_korean_josa() -> None:
    # 결함2(게이팅 회귀 금지) 회귀 — 라틴 로스터 표면 + 한글 조사 접합('Historia가')을 prose_leaks가 잡는다.
    # 파이썬 `\b`는 라틴↔한글 전이에 서지 않아(한글도 `\w`) 누출을 놓쳤다 → 명시적 라틴 경계로 교체.
    rows = [
        NamePolicyRow(
            42, "히스토리아", "히스토리아", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("히스토리아", "Historia"),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("병사 Historia가 왕좌에 올랐다.", 42, boundary_n=5) == ["Historia"]
    # 내부 부분매칭은 여전히 차단('historian'은 누출 아님).
    assert table.prose_leaks("A historian wrote the record.", 42, boundary_n=5) == []


def test_prose_leaks_latin_boundary_not_broken_by_non_ascii_letter_or_underscore() -> None:
    # 결함2 후속(over-block 회귀) — 경계 클래스가 밑줄·비ASCII 라틴 글자(ß 등)를 경계로 오인해 라틴
    # 단어의 접두/접미 로스터 이름을 과검출하던 것 수정(_LATIN 확장). 안전 방향이나 요약 오폐기 유발.
    rows = [
        NamePolicyRow(
            42, "레이", "레이", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("레이", "Rei"),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("The soldiers reißen the banner.", 42, boundary_n=5) == []  # 과검출 아님
    assert table.prose_leaks("Rei가 나타났다.", 42, boundary_n=5) == ["Rei"]  # 조사 접합은 잡음


def test_prose_leaks_no_false_positive_on_hangul_syllable_boundary() -> None:
    # 결함3(over-block) 회귀 — NFKD 자모 분해로 '미사'가 '미산에'를 오탐 누출 판정하던 것 수정(NFC 재조합).
    rows = [
        NamePolicyRow(
            42, "미사", "미사", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("미사",),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("미산에 올랐다.", 42, boundary_n=5) == []  # 오탐 아님
    assert table.prose_leaks("미사가 도망쳤다.", 42, boundary_n=5) == ["미사"]  # 진짜 등장은 잡음


def test_prose_leaks_cjk_separator_variant_matches_masking() -> None:
    # #2 발산 해소 — 분리자 삽입 CJK 로스터 표면('카·이·도')을 prose_leaks가 잡는다. 검출과 치환
    # (mask_text)이 **한 매처**라 요약 게이트 누출 판정과 gate 치환이 역방향으로 발산하지 않는다
    # (금지 방향 = 치환은 하는데 검출이 놓침. 전 발산 = 검출은 하되 치환은 놓쳐 언마스킹 누출).
    # 두 축의 분리자 반경은 다르다 — **검출 ⊇ 치환**이며 공백 변형('카 이 도')은 검출만 잡는다.
    rows = [
        NamePolicyRow(
            42, "kaido", "카이도", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("카이도",),
        )
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("적장 카·이·도가 나타났다.", 42, boundary_n=5) == ["카이도"]
    assert table.prose_leaks("적장 카 이 도가 나타났다.", 42, boundary_n=5) == ["카이도"]
    # 마침표·아포스트로피 축 — 단일화 전 검출(`_norm`)이 잡던 변형. 통일이 검출을 내려앉히면 요약
    # 게이트가 이 이름을 통과시켜 폐기·원문 폴백이 불발한다(가시적 게이팅 회귀 누출).
    assert table.prose_leaks("적장 카.이.도가 나타났다.", 42, boundary_n=5) == ["카이도"]
    assert table.prose_leaks("적장 카'이'도가 나타났다.", 42, boundary_n=5) == ["카이도"]
    assert table.prose_leaks("평범한 문장이다.", 42, boundary_n=5) == []  # 미등장 오탐 0


def test_prose_leaks_folds_diacritics_and_separators() -> None:
    # #4(게이팅 회귀 금지): 매크론 떨군 EN-base 프로즈에서도 마스킹(발음기호 접힘) + 하이픈↔공백 변형.
    rows = [
        NamePolicyRow(
            42, "a:rentaro", "Rentarō", reveal_start=8, source=NameSource.REGISTRY,
            surfaces=("Rentarō",),
        ),
        NamePolicyRow(
            42, "a:jp", "Jean-Pierre", reveal_start=None, source=NameSource.ROSTER,
            auto_activated=True, surfaces=("Jean-Pierre",),
        ),
    ]
    table = NameExposurePolicyTable.from_rows(rows)
    # 요약 LLM이 매크론을 떨군 'Rentaro'를 출력해도 마스킹 대상(N=3 < reveal 8)으로 포착.
    assert table.prose_leaks("Rentaro confronts the enemy.", 42, boundary_n=3) == ["Rentarō"]
    assert table.prose_leaks("Jean Pierre arrives at noon.", 42, boundary_n=3) == ["Jean-Pierre"]
