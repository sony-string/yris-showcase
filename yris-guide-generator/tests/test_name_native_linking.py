"""로스터 병기(라틴) ↔ 수집된 원어 표기(가나) 연결 — 이름 노출 근거가 자막과 만나는 유일한 축.

자막은 이름을 가나로만 낸다(`ロロノア･ゾロ`). 로스터는 한글·라틴으로만 갖고 있다(`롤로노아 조로`·
`Roronoa Zoro`). 정규화해도 문자 체계가 달라 둘은 영영 안 만나므로, **수집된 원어 병기**가 두
표기를 한 인물로 잇는다. 그 연결이 끊기면 공개된 이름이 전 회차 마스킹으로 남는다.
"""

from __future__ import annotations

from pipeline.process.node import _latin_keys, _native_by_latin_key
from pipeline.process.roster import RosterEntry


class _Name:
    """수집된 캐릭터 이름 대역(`CharacterName`의 두 표기 필드만)."""

    def __init__(self, full: str, native: str | None) -> None:
        self.name_full = full
        self.name_native = native


def test_a_source_that_swaps_the_name_order_still_links() -> None:
    """소스가 성·이름을 뒤집어 주는 일이 흔하다 — 로스터 병기는 작중 표기 순서다.

    실측: AniList가 `Zoro Roronoa`를 주는데 로스터는 `Roronoa Zoro`를 갖고 있어 정규화해도 안
    만났다. 그래서 로스터 309행 중 308행이 노출 미확정이었고 조로도 그 안에 있었다 —
    1화 자막에 이름이 나오는데도 전 회차 마스킹이었다.
    """
    natives = _native_by_latin_key([_Name("Zoro Roronoa", "ロロノア・ゾロ")])

    assert natives.get(_latin_keys("Roronoa Zoro")[0]) == "ロロノア・ゾロ"


def test_the_original_order_still_links() -> None:
    """뒤집힌 형태를 더한다고 원래 형태가 사라지면 안 된다."""
    natives = _native_by_latin_key([_Name("Zoro Roronoa", "ロロノア・ゾロ")])

    assert natives.get(_latin_keys("Zoro Roronoa")[0]) == "ロロノア・ゾロ"


def test_three_token_names_are_not_permuted() -> None:
    """셋 이상은 어느 조각이 성인지 결정적으로 알 수 없다 — 임의 조합은 동명이인 충돌만 키운다."""
    assert _latin_keys("Chopper Tony Tony") == ("choppertonytony",)


def test_a_single_token_name_yields_one_key() -> None:
    assert _latin_keys("Nami") == ("nami",)


def test_two_people_sharing_a_swapped_key_are_dropped_not_guessed() -> None:
    """동명이인의 원어 표기를 한쪽으로 골라 주면 남의 자막 언급이 이 인물의 노출 근거가 된다."""
    natives = _native_by_latin_key(
        [_Name("Zoro Roronoa", "ロロノア・ゾロ"), _Name("Roronoa Zoro", "別の人")]
    )

    assert _latin_keys("Roronoa Zoro")[0] not in natives  # 승자를 발명하지 않는다


def test_a_name_without_a_native_form_links_nothing() -> None:
    """한쪽만 있으면 이을 것이 없다 — 못 이으면 종전대로 마스킹(과차단 방향)."""
    assert _native_by_latin_key([_Name("Nami", None)]) == {}


def test_the_reading_link_reaches_the_roster_entry() -> None:
    """맵이 맞아도 엔트리에 안 실리면 정책이 그 근거를 못 본다 — 배선까지 확인한다."""
    from pipeline.process.node import _readings_with_natives

    entry = RosterEntry(display_ko="롤로노아 조로", original_readings=("Roronoa Zoro",))
    natives = _native_by_latin_key([_Name("Zoro Roronoa", "ロロノア・ゾロ")])

    assert "ロロノア・ゾロ" in _readings_with_natives(entry, natives)


# ── 역방향: 원어 병기 → 수집 라틴 표기 ───────────────────────────────
def test_a_kana_only_entry_gets_back_the_collected_latin_name() -> None:
    """가나 병기만 실은 엔트리는 라틴 표기를 얻을 길이 없어 표시명 하나로 남는다.

    그 행은 두 가지를 동시에 잃는다 — 추출 언어 원문에서 자기 이름을 찾아볼 수 없고(근거 조회
    불능), 레지스트리 표면과 대조할 것도 없어 이미 등장한 인물의 노출 회차를 못 물어온다.
    실측: 노출 미확정 로스터 307행 중 286행이 이 형태였다.
    """
    from pipeline.process.node import _latin_by_native_key, _linked_latin_surfaces

    entry = RosterEntry(display_ko="상디", original_readings=("サンジ",))
    latins = _latin_by_native_key([_Name("Sanji", "サンジ")])

    assert _linked_latin_surfaces(entry, latins) == ("Sanji",)


def test_the_recovered_latin_name_carries_the_in_work_word_order() -> None:
    """소스가 어순을 뒤집어 주므로 작중 순서도 함께 낸다 — 본문이 쓰는 쪽이 그것이다."""
    from pipeline.process.node import _latin_by_native_key, _linked_latin_surfaces

    entry = RosterEntry(display_ko="롤로노아 조로", original_readings=("ロロノア・ゾロ",))
    latins = _latin_by_native_key([_Name("Zoro Roronoa", "ロロノア・ゾロ")])

    assert _linked_latin_surfaces(entry, latins) == ("Zoro Roronoa", "Roronoa Zoro")


def test_two_people_sharing_a_native_form_are_dropped_not_guessed() -> None:
    """동명이인의 라틴 표기를 한쪽으로 골라 주면 남의 등장이 이 인물의 노출 근거가 된다."""
    from pipeline.process.node import _latin_by_native_key

    latins = _latin_by_native_key([_Name("Rika", "リカ"), _Name("Rica", "リカ")])

    assert latins == {}


def test_an_alias_does_not_pull_in_a_latin_name() -> None:
    """이명·가면 표기는 남의 이름과 겹칠 수 있다 — 그 일치를 표시명 행에 전파하지 않는다."""
    from pipeline.process.node import _latin_by_native_key, _linked_latin_surfaces

    entry = RosterEntry(display_ko="상디", aliases=("검은 다리",))
    latins = _latin_by_native_key([_Name("Blackleg", "黒足")])

    assert _linked_latin_surfaces(entry, latins) == ()
