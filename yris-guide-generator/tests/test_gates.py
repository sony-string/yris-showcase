"""gate①·② 결정적 테스트 — 접힘-인식 마스킹·다표면·표기 일관성.

마스킹 대상 표면은 `masked_name_surfaces`(정책 다표면 + union 과차단 엔티티의 KO 표시명)로 계산하고
gate에 주입한다 — **프로덕션 동형**(정책 surface=영문, 렌더=한글 표시명). 한글 surface를 정책에
직접 넣어 은폐하지 않는다.
"""

from __future__ import annotations

import pytest
from pipeline.materialize.gates import (
    MASK_TOKEN,
    apply_gate1,
    apply_gate2,
    count_mask_tokens,
    grounded_surfaces,
    masked_name_surfaces,
    notation_stands_as_name,
    payload_text,
)
from pipeline.materialize.models import NameSource

from tests.support.materialize import entity_name, glossary, name_policy


def _g1(payload, *, boundary_n, policy_rows=(), entity_names=(), glossary_rows=()):
    surfaces = masked_name_surfaces(
        policy_rows, boundary_n, entity_names=entity_names, glossary_rows=glossary_rows
    )
    return apply_gate1(payload, masked_surfaces=surfaces)


def _g2(
    payload,
    *,
    boundary_n,
    policy_rows=(),
    entity_names=(),
    glossary_rows=(),
    term_variants=None,
    gate1_masked=(),
):
    surfaces = masked_name_surfaces(
        policy_rows, boundary_n, entity_names=entity_names, glossary_rows=glossary_rows
    )
    return apply_gate2(
        payload,
        masked_surfaces=surfaces,
        glossary_rows=glossary_rows,
        term_variants=term_variants,
        gate1_masked_surfaces=gate1_masked,
    )


def test_gate1_masks_future_name_before_translation():
    """: 회차>N·미래 이름(reveal_start > N)을 번역 전 결정적 마스킹.

    gate①은 **EN 프로즈**(추출 언어)에 걸리므로 이름은 ASCII 경계를 갖는다 — CJK 조사 직결
    잔존은 KO 표면(CJK 부분문자열 경로)이 gate②에서 잡는다(매처와 동형).
    """
    payload = {"summaryBase": [{"title": "t", "description": "Then Kaido appears"}]}
    policy = [name_policy("kaido", "Kaido", reveal_start=50)]
    result = _g1(payload, boundary_n=10, policy_rows=policy)
    desc = result.payload["summaryBase"][0]["description"]
    assert "Kaido" not in desc
    assert MASK_TOKEN in desc


def test_gate1_sentinel_none_masks_all_episodes():
    """자막 부재 이름(reveal_start None sentinel)은 전 회차 마스킹."""
    payload = {"text": "Unknown Name appears"}
    policy = [name_policy("x", "Unknown Name", reveal_start=None)]
    result = _g1(payload, boundary_n=999, policy_rows=policy)
    assert "Unknown Name" not in result.payload["text"]


def test_gate1_keeps_revealed_name_unmasked():
    """reveal_start ≤ N 이름은 마스킹하지 않는다."""
    payload = {"text": "Luffy smiles"}
    policy = [name_policy("luffy", "Luffy", reveal_start=1)]
    result = _g1(payload, boundary_n=10, policy_rows=policy)
    assert result.payload["text"] == "Luffy smiles"


def test_gate1_masks_ko_display_when_union_overblocks_entity_production_shape():
    """defect B(프로덕션 동형): 정책 surface=영문·union sentinel(수동 과차단), 렌더=한글 표시명 →
    resolve가 심는 한글 표시명(entity_names ko)을 gate가 마스킹(크로스 슬라이스 백스톱)."""
    payload = {"characters": [{"name": "빌런본명", "alias": "정체불명"}]}
    policy = [name_policy("villain", "Villain", reveal_start=None, surfaces=("Villain", "Akuma"))]
    names = [entity_name("villain", "빌런본명", reveal=1, lang="ko")]  # resolve는 노출(reveal 1≤N)
    result = _g1(payload, boundary_n=5, policy_rows=policy, entity_names=names)
    assert "빌런본명" not in result.payload["characters"][0]["name"]


def test_gate1_masks_all_multi_surfaces_not_just_representative():
    """defect B: 다표면(로마자 병기 등) 전부 마스킹 — 대표 surface만 잡지 않는다."""
    payload = {"text": "Meet Rentaro and also Rentarou here"}
    policy = [name_policy("r", "Rentarō", reveal_start=None, surfaces=("Rentarō", "Rentarou"))]
    result = _g1(payload, boundary_n=5, policy_rows=policy)
    assert "Rentarou" not in result.payload["text"]  # 병기 표면도 마스킹


def test_gate1_masks_macron_variant_nfkd_folding():
    """defect C: 매크론·발음기호 변형을 NFKD 접힘으로 잡는다('Rentaro' ← surface 'Rentarō')."""
    payload = {"text": "Meet Rentaro today"}  # 매크론 없는 표기
    policy = [name_policy("r", "Rentarō", reveal_start=None)]
    result = _g1(payload, boundary_n=5, policy_rows=policy)
    assert "Rentaro" not in result.payload["text"]
    assert MASK_TOKEN in result.payload["text"]


def test_gate1_masks_nfc_nfd_variant():
    """defect C: NFC/NFD 표기 변형을 동일 정규화로 잡는다(José NFC surface ↔ NFD 텍스트)."""
    import unicodedata

    nfd_text = unicodedata.normalize("NFD", "Meet José now")
    nfc_surface = unicodedata.normalize("NFC", "José")
    policy = [name_policy("j", nfc_surface, reveal_start=None)]
    result = _g1({"text": nfd_text}, boundary_n=5, policy_rows=policy)
    assert "jose" not in unicodedata.normalize("NFKD", result.payload["text"]).lower()


def test_gate1_word_boundary_avoids_substring_false_positive():
    """접힘 후에도 라틴 단어 경계 — 'Ken'이 'broken'의 부분문자열로 오탐하지 않는다(동형)."""
    payload = {"text": "It is broken now"}
    policy = [name_policy("ken", "Ken", reveal_start=None)]
    result = _g1(payload, boundary_n=5, policy_rows=policy)
    assert result.payload["text"] == "It is broken now"


def test_gate2_masks_future_name_substring_in_translated_prose():
    """: 번역물에 미래 이름 잔존 → gate②가 마스킹(치환 자체는 발생 — 신호와 별개)."""
    payload = {"clue": [{"title": "단서", "description": "카이도의 그림자"}]}
    policy = [name_policy("kaido", "Kaido", reveal_start=50, surfaces=("Kaido", "카이도"))]
    result = _g2(payload, boundary_n=10, policy_rows=policy)
    assert "카이도" not in result.payload["clue"][0]["description"]
    assert result.masked_surfaces == ("카이도",)


def test_gate2_masks_latin_surface_with_korean_josa_junction():
    """결함2(게이팅 회귀 금지): 번역물에서 라틴 미래 이름 + 한글 조사 접합('Historia가')을 gate②가 잡는다.

    파이썬 `\\b`는 라틴↔한글 전이에 서지 않아(한글도 `\\w`) gate①/② 마스킹이 동시 우회됐다 — 명시적
    라틴 경계로 교체. 번역기가 로스터 EN 표면(로마자)을 미래 이름으로 남겨도 여기서 차단된다.
    """
    payload = {"clue": [{"title": "단서", "description": "병사 Historia가 왕좌에 올랐다"}]}
    policy = [name_policy("historia", "Historia", reveal_start=None, surfaces=("Historia", "히스토리아"))]
    result = _g2(payload, boundary_n=5, policy_rows=policy)
    assert "Historia" not in result.payload["clue"][0]["description"]


def test_gate2_masking_fallback_when_gate1_applied_surface_survives_translation():
    """ 재정의 — 폴백 = 「gate①이 이미 적용했던 표면이 gate② 시점에 잔존」.

    도달 경로는 실제 이상뿐이다: 번역 캐시가 마스킹 전 원문을 되돌려주거나, 번역기가 마스킹 토큰을
    무시하고 원어를 재생산한 경우. gate①이 EN payload에서 이미 지운 'Historia'가 번역물에 되살아났다.
    """
    payload = {"clue": [{"title": "단서", "description": "병사 Historia가 왕좌에 올랐다"}]}
    policy = [name_policy("historia", "Historia", reveal_start=None, surfaces=("Historia", "히스토리아"))]
    result = _g2(payload, boundary_n=5, policy_rows=policy, gate1_masked=("Historia",))
    assert result.masking_fallback is True


def test_gate2_no_masking_fallback_when_ko_surface_is_first_masked_at_gate2():
    """ — ko 정상 경로는 폴백이 아니다(직전 정의의 판별력 0을 되돌린 지점).

    로스터 표면은 한국어라 gate①(EN payload)에서 원리적으로 불매칭이고 localize 이후에야 잡힌다.
    「gate② 치환 발생 = 참」이던 직전 정의에서는 이 정상 경로가 곧 상시 폴백이라(실측 ko 19/19 참 ·
    en 0/15) 검수 큐가 오폭을 골라낼 축이 없었다. 치환 사실 자체는 `masked_surfaces`가 남긴다.
    """
    payload = {"clue": [{"title": "단서", "description": "카이도의 그림자"}]}
    policy = [name_policy("kaido", "Kaido", reveal_start=50, surfaces=("Kaido", "카이도"))]
    result = _g2(payload, boundary_n=10, policy_rows=policy, gate1_masked=("Kaido",))
    assert result.masked_surfaces == ("카이도",)  # 치환은 발생
    assert result.masking_fallback is False  # 그러나 gate① 적용분의 잔존이 아니다


def test_gate2_no_masking_fallback_when_clean():
    """미래 이름 없는 번역물은 마스킹 폴백 미발생(clean)."""
    payload = {"text": "루피가 항해한다"}
    policy = [name_policy("luffy", "Luffy", reveal_start=1, surfaces=("Luffy", "루피"))]
    result = _g2(payload, boundary_n=10, policy_rows=policy, gate1_masked=("Luffy",))
    assert result.masking_fallback is False


def test_short_roster_cjk_surface_is_excluded_from_prose_replacement_axis():
    """ — 로스터·자막 출처 2음절 이하 CJK 표면은 프로즈 치환 목록에서 빠진다(구조 필드 전용 축).

    실검수 실측: sentinel 표면 413개 중 1자 3·2자 70개가 ko 뷰 프로즈를 어절째로 갈랐다
    ('해군 병사들'⊃'병사' → '해군 [???]들'). 레지스트리 출처는 이 제외를 받지 않고, 라틴 표면도 아니다.
    """
    rows = [
        name_policy("병사", "병사", reveal_start=None, source=NameSource.ROSTER),
        name_policy("지니", "지니", reveal_start=None, source=NameSource.SUBTITLE),
        name_policy("원피스", "원피스", reveal_start=None, source=NameSource.ROSTER),  # 3음절 — 유지
        name_policy("ace", "Ace", reveal_start=None, source=NameSource.ROSTER),  # 라틴 — 유지
        name_policy("나미", "나미", reveal_start=None, source=NameSource.REGISTRY),  # 레지스트리 — 유지
    ]
    axes = masked_name_surfaces(rows, 10)
    assert set(axes.structural) == {"병사", "지니"}
    assert set(axes.prose) == {"원피스", "Ace", "나미"}
    assert set(axes.all_surfaces()) == {"병사", "지니", "원피스", "Ace", "나미"}


@pytest.mark.parametrize(
    "surface",
    ["지니", "지니.", "지니…", "지니-", "'지니'", "지·니", "지 니", "지니\u200b", "지니\xad"],
    ids=["plain", "period", "ellipsis", "hyphen", "quotes", "middot", "space", "zwsp", "shy"],
)
def test_short_surface_eligibility_counts_the_matcher_folded_core(surface):
    """ 적격 판정은 **매처와 같은 좌표**로 센다 — 접힘·토큰화가 지우는 문자는 이름 글자가 아니다.

    원표면 NFC 길이로 세면 잡음 한 글자로 필터가 무력화됐다: '지니.'·'지·니'·zero-width가 낀 표면은
    3자로 세어져 프로즈 축에 남는데, 매처는 접힘 후 정확히 '지니'로 잡아 어절을 갈랐다
    ('보물을 [???]는' — 수술이 막으려던 그 파손의 재발). 자막 derive content는 무형식 문자열이고
    로스터 표면 위생은 ASCII 따옴표만 떼므로 이 잡음의 유입 경로가 실재한다.
    """
    rows = [name_policy(surface, surface, reveal_start=None, source=NameSource.SUBTITLE)]
    axes = masked_name_surfaces(rows, 10)
    assert axes.prose == ()  # 프로즈 치환 목록에서 빠진다(잡음 유무와 무관)
    assert axes.structural == (surface,)
    payload = {"clue": [{"title": "단서", "description": "보물을 지니는 자였다"}]}
    result = _g1(payload, boundary_n=10, policy_rows=rows)
    assert result.payload["clue"][0]["description"] == "보물을 지니는 자였다"


@pytest.mark.parametrize(
    ("surface", "text", "expected"),
    [
        ("Ａｃ", "그 이름은 Ac였다", f"그 이름은 {MASK_TOKEN}였다"),
        ("Yū", "Yū joined the crew.", f"{MASK_TOKEN} joined the crew."),
        ("㈱미", "㈱미가 나섰다", f"{MASK_TOKEN}가 나섰다"),
    ],
    ids=["fullwidth_latin", "macron_latin", "compat_ideograph"],
)
def test_short_surface_filter_keeps_prose_axis_for_surfaces_the_matcher_folds_wide(
    surface, text, expected
):
    """같은 좌표 불일치의 반대 부호 — 접힘이 넓히는 표면을 짧은 CJK로 오분류하면 **누출**이다.

    전각 라틴('Ａｃ')·발음기호 로마자('Yū')는 원표면이 비ASCII라 CJK로 세어지지만 매처는 접힘이
    ASCII라 라틴 경로로 태운다(`_LATIN` 경계가 어절 내부 부분매칭을 이미 막는 안전 축 — 표면 적격 판정이
    제외 대상으로 삼지 않는 축이다). 호환 문자('㈱미')는 접힘하면 4자다. 프로즈 축에서 빼면 gate
    경로는 백스톱이 없어 미래 이름이 원형으로 게시된다.
    """
    rows = [name_policy(surface, surface, reveal_start=None, source=NameSource.ROSTER)]
    axes = masked_name_surfaces(rows, 10)
    assert axes.prose == (surface,)
    assert axes.structural == ()
    result = _g1({"text": text}, boundary_n=10, policy_rows=rows)
    assert result.payload["text"] == expected


def test_gate_keeps_prose_intact_but_still_masks_structural_field_for_short_surface():
    """ — 제외된 짧은 표면은 프로즈에서 손을 떼고 **구조 필드 전체 일치**로는 계속 가려진다.

    실패 방향은 여전히 과차단이다: 마스킹 대상에서 사라지는 게 아니라 적용 축이 좁아진다. 필드 어휘를
    하드코딩하지 않고 리프 전체 일치만 보므로(프로즈 리프는 문장이라 2음절 표면과 전체 일치 불가) 두
    축이 갈린다.
    """
    payload = {
        "clue": [{"title": "단서", "description": "해군 병사들이 모였다"}],
        "characters": [{"name": "병사", "alias": "정체불명", "members": ["병사", "루피"]}],
    }
    rows = [name_policy("병사", "병사", reveal_start=None, source=NameSource.ROSTER)]
    result = _g2(payload, boundary_n=10, policy_rows=rows)
    assert result.payload["clue"][0]["description"] == "해군 병사들이 모였다"  # 프로즈 무손상
    assert result.payload["characters"][0]["name"] == MASK_TOKEN  # 구조 필드는 계속 가려진다
    assert result.payload["characters"][0]["members"] == [MASK_TOKEN, "루피"]
    assert result.masked_surfaces == ("병사",)


def test_structural_axis_relies_on_the_clean_surface_of_the_same_policy_row():
    """구조 축은 리프 **전체** 접힘-일치라, 잡음 변형 표면 단독으로는 깨끗한 이름 리프를 못 가린다.

    실 정책 행은 같은 이름의 표면을 함께 싣고(`all_surfaces` — KO 표시명 + 로마자 병기 + 별칭)
    깨끗한 표면이 그 리프를 가린다. 잡음 변형만 실린 행은 자기와 전체 일치하는 리프만 가리는 것이
    구조 축의 계약이며(부분문자열 치환 복원은 표면 적격 판정이 제거한 축), 방향은 잔여 위험으로 남는다.
    """
    both = [
        name_policy(
            "지니", "지니", reveal_start=None, source=NameSource.ROSTER, surfaces=("지니", "지니.")
        )
    ]
    payload = {"characters": [{"name": "지니", "description": "보물을 지니는 자였다"}]}
    result = _g1(payload, boundary_n=10, policy_rows=both)
    assert result.payload["characters"][0]["name"] == MASK_TOKEN
    assert result.payload["characters"][0]["description"] == "보물을 지니는 자였다"  # 프로즈 무손상

    noisy_only = [name_policy("지니.", "지니.", reveal_start=None, source=NameSource.ROSTER)]
    residual = _g1(payload, boundary_n=10, policy_rows=noisy_only)
    assert residual.payload["characters"][0]["name"] == "지니"  # 전체 일치 아님 — 잔여 위험


def test_gate2_replaces_variant_with_registered_glossary_spelling():
    """: 등재 용어 다른 표기 렌더 시 등재 표기로 결정적 교체."""
    payload = {"worldMemo": [{"title": "설정", "description": "악마 과일을 먹으면"}]}
    glossary_rows = [glossary("df", "Devil Fruit", display_ko="악마의 열매")]
    result = _g2(
        payload, boundary_n=10, glossary_rows=glossary_rows, term_variants={"악마 과일": "악마의 열매"}
    )
    desc = result.payload["worldMemo"][0]["description"]
    assert "악마 과일" not in desc
    assert "악마의 열매" in desc


def test_gate2_longer_glossary_term_not_corrupted_by_shorter_substring():
    """ 회귀: 짧은 등재어가 긴 등재어의 부분문자열이면 긴 표기 우선 — 손상 없이 일관 교체."""
    payload = {"text": "Conqueror's Haki 사용"}
    glossary_rows = [
        glossary("haki", "Haki", display_ko="패기"),
        glossary("chaki", "Conqueror's Haki", display_ko="패왕색의 패기"),
    ]
    result = _g2(payload, boundary_n=10, glossary_rows=glossary_rows)
    text = result.payload["text"]
    assert "패왕색의 패기" in text
    assert "Conqueror's 패기" not in text


def test_gate2_replaces_untranslated_english_surface_with_display_ko():
    """미번역 EN 원어 유출도 등재 KO로 교체."""
    payload = {"text": "Devil Fruit 능력"}
    glossary_rows = [glossary("df", "Devil Fruit", display_ko="악마의 열매")]
    result = _g2(payload, boundary_n=10, glossary_rows=glossary_rows)
    assert "Devil Fruit" not in result.payload["text"]
    assert "악마의 열매" in result.payload["text"]


def test_count_mask_tokens_counts_every_string_leaf_in_the_payload():
    """ 관측 스탬프의 건수 산식 — 게시본 문자열 리프 전수의 마스킹 토큰 개수(중첩 구조 관통)."""
    payload = {
        "clue": [{"title": MASK_TOKEN, "description": f"{MASK_TOKEN}와 {MASK_TOKEN}"}],
        "note": "가려진 것 없음",
        "count": 7,  # 비문자열 리프는 세지 않는다
        "nested": {"deep": [[MASK_TOKEN]]},
    }
    assert count_mask_tokens(payload) == 4
    assert count_mask_tokens({"text": "깨끗함"}) == 0

def test_gate1_masks_ascii_spelling_of_a_macron_roster_reading():
    """: 장음 헵번 병기가 승격에서 살아남아야 EN 프로즈의 ASCII 표기까지 잡힌다.

    승격 필터가 ASCII 전용이던 동안 이 표면이 통째로 사라져, 매처의 NFKD 접힘이 잡아줄 근거가 없었다.
    """
    from gates.name_exposure import NameExposurePolicyTable
    from pipeline.process.name_policy import RosterName, build_policy

    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="렌고쿠 쿄쥬로", surfaces=("Rengoku Kyōjurō",))],
    )
    (row,) = rows
    assert "Rengoku Kyōjurō" in row.all_surfaces()
    # 요약 생성 축(검출)과 게시 축(치환) 양쪽에서 ASCII 표기가 잡힌다.
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.prose_leaks("Rengoku Kyojuro boards.", 42, 1) == ["Rengoku Kyōjurō"]
    result = _g1({"text": "Rengoku Kyojuro boards."}, boundary_n=1, policy_rows=rows)
    assert "Rengoku Kyojuro" not in result.payload["text"]
    assert MASK_TOKEN in result.payload["text"]


# ── 번역 후 게이트의 원문 근거 좁히기 ────────────────────────────────
def _roster_row():
    """로스터 유래·노출 미확정 이름 — 한글 표기가 보통명사와 겹치는 실측 형태."""
    return name_policy(
        "42:character:poro",
        "포로",
        reveal_start=None,
        source=NameSource.ROSTER,
        surfaces=("포로", "Poro"),
    )


def _g2_grounded(translated, *, source_core, boundary_n=2, policy_rows=()):
    surfaces = masked_name_surfaces(policy_rows, boundary_n)
    return apply_gate2(
        translated,
        masked_surfaces=grounded_surfaces(surfaces, payload_text(source_core)),
    )


def test_gate2_leaves_alone_a_name_the_source_never_mentioned():
    """원문에 흔적이 없는 인물의 이름은 금칙어가 아니다 — 산출의 그 낱말은 그 인물일 수 없다.

    실측: 원문 'Captive'가 「포로」로 정확히 번역됐는데 같은 이름의 로스터 인물이 있어 지워졌다
    (9회 실행 중 3회 재발, 대부분 게시 대상 상태로 나갔다). 로스터는 작품 전체 인물을 담으므로
    그 목록에는 보통명사와 겹치는 이름이 섞인다.
    """
    result = _g2_grounded(
        {"battle": [{"role": "포로"}]},
        source_core={"battle": [{"role": "Captive"}]},
        policy_rows=[_roster_row()],
    )

    assert result.payload["battle"][0]["role"] == "포로"
    assert result.masked_surfaces == ()


def test_gate2_still_masks_a_name_the_source_actually_carries():
    """보호는 그대로다 — 원문에 이름이 있으면 번역기가 되살릴 수 있으니 계속 가린다.

    좁히기가 이 방향까지 무르면 미공개 인물 이름이 그대로 새어 나간다.
    """
    result = _g2_grounded(
        {"battle": [{"role": "포로"}]},
        source_core={"battle": [{"role": "Poro"}]},
        policy_rows=[_roster_row()],
    )

    assert result.payload["battle"][0]["role"] == MASK_TOKEN


def test_a_name_the_source_gate_cannot_see_is_not_masked_here_instead():
    """앞 게이트가 못 본 이름을 여기서 대신 잡으면 두 언어의 판정이 갈린다.

    표면이 한글 표기뿐인 이름은 영어 원문에서 안 잡혀 원어 뷰는 그대로 나가는데, 번역 뷰만
    지워졌다 — 같은 인물·같은 회차인데 판정이 반대다. 그 비대칭이 오폭의 정체였다. 가릴 이름을
    정하는 권위는 번역 전 게이트 하나이고, 커버리지는 거기서 올린다(수집 라틴 표기 연결).
    """
    ko_only = name_policy(
        "42:character:bellemere",
        "벨메일",
        reveal_start=None,
        source=NameSource.ROSTER,
        surfaces=("벨메일",),
    )
    result = _g2_grounded(
        {"summary": "벨메일이 등장한다"},
        source_core={"summary": "Bell-mere appears"},
        policy_rows=[ko_only],
    )

    assert result.payload["summary"] == "벨메일이 등장한다"


def test_a_name_linked_to_its_latin_form_is_masked_from_the_source_evidence():
    """수집 라틴 표기가 붙으면 같은 이름이 원문 근거로 잡힌다 — 커버리지를 올리는 축이 이것이다."""
    linked = name_policy(
        "42:character:bellemere",
        "벨메일",
        reveal_start=None,
        source=NameSource.ROSTER,
        surfaces=("벨메일", "Bell-mere"),
    )
    result = _g2_grounded(
        {"summary": "벨메일이 등장한다"},
        source_core={"summary": "Bell-mere appears"},
        policy_rows=[linked],
    )

    assert MASK_TOKEN in result.payload["summary"]


def test_a_surface_list_with_no_name_grouping_is_not_narrowed():
    """출처를 모르는 직접 주입은 좁히기가 쉰다 — 조용히 마스킹을 잃는 것보다 과차단이 낫다."""
    narrowed = grounded_surfaces(["포로"], "원문에는 그 이름이 전혀 없다")

    assert narrowed.prose == ("포로",)


# ── 노출 근거의 단조성 ────────────────────────────────────────────────
def _row(name_key, *, reveal_start, source=NameSource.SUBTITLE, surfaces=("가",), basis="subtitle"):
    from dataclasses import replace

    # 근거 열이 적힌 뒤의 정상 상태(자막 근거) — 근거 열이 없는 옛 행은 아래 별도 단정이 본다.
    return replace(
        name_policy(
            name_key, surfaces[0], reveal_start=reveal_start, source=source, surfaces=surfaces
        ),
        reveal_basis=basis,
    )


def test_an_earlier_stored_reveal_wins_over_a_later_fresh_one():
    """노출 근거 하나가 비결정적이라 실행마다 흔들린다 — 되돌아가는 방향을 막는다.

    실측: 같은 자막 같은 범위인데 이름 노출 사실이 33건 → 20건으로 줄고 조로의 이름 공개가
    1화 → 3화로 밀렸다. 그러면 이미 공개된 인물이 다시 가려지고, 그 마스킹이 심판 지적 →
    재번역 → 재마스킹의 정체 루프로 번진다(10차: 마스킹 토큰 10건·정체 9건).
    """
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored([_row("zoro", reveal_start=3)], [_row("zoro", reveal_start=1)])

    assert merged.reveal_start == 1


def test_a_legacy_row_without_a_basis_is_recomputed_once():
    """옛 규칙은 자막 근거가 있으면 출처를 자막으로 적었지만 회차는 연결 근거(더 이른 쪽)일 수 있었다 —
    근거 열이 없는 옛 행을 단조로 두면 연결이 준 이른 회차가 영영 굳는다(「리바이 아커만」 4화)."""
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored(
        [_row("levi", reveal_start=49)], [_row("levi", reveal_start=4, basis=None)]
    )

    assert (merged.reveal_start, merged.reveal_basis) == (49, "subtitle")


def test_a_settled_reveal_is_never_pushed_back_to_undetermined():
    """확정된 회차를 미확정으로 덮으면 그 이름이 전 회차 마스킹으로 되살아난다."""
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored([_row("zoro", reveal_start=None)], [_row("zoro", reveal_start=2)])

    assert merged.reveal_start == 2


def test_an_earlier_fresh_reveal_still_moves_the_row_forward():
    """단조는 되돌아감만 막는다 — 더 이른 근거를 새로 찾으면 그쪽이 이긴다."""
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored([_row("zoro", reveal_start=1)], [_row("zoro", reveal_start=3)])

    assert merged.reveal_start == 1


def test_surfaces_from_both_runs_are_kept():
    """이번 실행이 못 찾은 표기를 지우면 그 표기로 걸리던 마스킹이 함께 사라진다(누출 방향)."""
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored(
        [_row("zoro", reveal_start=1, surfaces=("Roronoa Zoro",))],
        [_row("zoro", reveal_start=1, surfaces=("롤로노아 조로",))],
    )

    assert set(merged.all_surfaces()) == {"Roronoa Zoro", "롤로노아 조로"}


def test_a_name_absent_from_storage_passes_through_untouched():
    """처음 보는 이름은 병합할 상대가 없다 — 그대로 나간다."""
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored([_row("new", reveal_start=None)], [])

    assert merged.reveal_start is None


def test_a_human_correction_is_not_blocked_by_an_earlier_stored_reveal():
    """단조는 자동 근거의 흔들림을 막는 규약이지 사람의 판정을 덮는 규약이 아니다.

    예외를 안 두면 잘못 이르게 잡힌 회차가 영구화되고, 되돌릴 유일한 채널인 재차단 교정이
    저장분에 막힌다 — 그 방향은 누출이다.
    """
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored(
        [_row("zoro", reveal_start=5, source=NameSource.MANUAL)],
        [_row("zoro", reveal_start=1)],
    )

    assert merged.reveal_start == 5


def test_a_human_can_push_a_name_back_to_undetermined():
    """사람이 다시 가리기로 판단하면 미확정으로 되돌릴 수 있어야 한다."""
    from pipeline.process.name_policy import merge_with_stored

    (merged,) = merge_with_stored(
        [_row("zoro", reveal_start=None, source=NameSource.MANUAL)],
        [_row("zoro", reveal_start=1)],
    )

    assert merged.reveal_start is None


# ── 글로서리 용어 행과 정책 행의 표면 연결 ────────────────────────────
def _armored_roster(reveal_start=None):
    """로스터 유래 행 — 표시명이 키다(용어 행 `42:term:armored-titan`과 키가 다르다)."""
    return name_policy(
        "갑주의 거인",
        "갑주의 거인",
        reveal_start=reveal_start,
        source=NameSource.ROSTER,
        surfaces=("Armored Titan", "갑주의 거인"),
    )


def _armored_term():
    """용어 스윕이 만든 글로서리 행 — 같은 원어 표면·다른 한국어 표기·다른 키(프로드 실측 형태)."""
    return glossary("42:term:armored-titan", "Armored Titan", display_ko="갑옷 거인", is_person=False)


def test_a_term_row_sharing_a_masked_english_surface_is_masked_by_its_korean_notation():
    """같은 원어 표면이면 같은 이름이다 — 키가 갈려도 용어 행의 표기가 그 이름의 묶음에 든다.

    프로드 실측: 「Armored Titan」 용어 행의 「갑옷 거인」이 로스터 행 「갑주의 거인」과 갈려
    마스킹 우주 밖에 있었고, 번역 뷰 10장에 그 표기가 그대로 났다.
    """
    masked = masked_name_surfaces([_armored_roster()], 3, glossary_rows=[_armored_term()])

    assert "갑옷 거인" in masked.prose
    assert any({"Armored Titan", "갑주의 거인", "갑옷 거인"} <= set(group) for group in masked.groups)


def test_a_term_row_linked_by_surface_is_released_when_the_name_is_revealed():
    """연결은 마스킹 행에만 선다 — 이름이 공개된 경계에서는 용어 행도 함께 풀린다."""
    masked = masked_name_surfaces([_armored_roster(reveal_start=17)], 20, glossary_rows=[_armored_term()])

    assert "갑옷 거인" not in masked.all_surfaces()


def test_a_display_name_of_a_surface_linked_entity_is_masked_too():
    """표면으로 이어진 엔티티의 resolve 표시명도 같은 묶음이다(id 연결과 같은 대우)."""
    masked = masked_name_surfaces(
        [_armored_roster()],
        3,
        entity_names=[entity_name("42:term:armored-titan", "갑옷거인", reveal=None, is_person=False)],
        glossary_rows=[_armored_term()],
    )

    assert "갑옷거인" in masked.prose


def test_gate2_masks_the_term_notation_a_translator_restored_from_the_mask_token():
    """번역기가 [???]를 주입 맵으로 되살린 실측 — 'Reiner transforms into the [???]' →
    「갑옷 거인으로 변신한다」. 원문에 원어 표면이 있으니 묶음이 근거를 얻고 표기가 가려진다."""
    surfaces = masked_name_surfaces([_armored_roster()], 31, glossary_rows=[_armored_term()])
    result = apply_gate2(
        {"summary": "라이너가 월 로제 위에서 갑옷 거인으로 변신한다."},
        masked_surfaces=grounded_surfaces(
            surfaces, "Reiner transforms into the Armored Titan atop Wall Rose."
        ),
        glossary_rows=[_armored_term()],
    )

    assert result.payload["summary"] == f"라이너가 월 로제 위에서 {MASK_TOKEN}으로 변신한다."


def test_a_coordinated_name_is_masked_before_translation_and_grounds_the_korean_notation():
    """병렬 구문은 원어 게이트가 앞 토큰을 가리고, 번역 후 게이트는 같은 원문을 근거로 표기를 가린다."""
    surfaces = masked_name_surfaces([_armored_roster()], 31, glossary_rows=[_armored_term()])
    source = {"summary": "Reiner and Bertholdt reveal themselves as the Armored and Colossal Titans."}

    gate1 = apply_gate1(source, masked_surfaces=surfaces)
    assert gate1.payload["summary"] == (
        f"Reiner and Bertholdt reveal themselves as the {MASK_TOKEN} and Colossal Titans."
    )
    gate2 = apply_gate2(
        {"summary": "라이너와 베르톨트는 갑옷 거인과 초대형 거인이라는 정체를 밝힌다."},
        masked_surfaces=grounded_surfaces(surfaces, payload_text(source)),
    )
    assert gate2.payload["summary"] == f"라이너와 베르톨트는 {MASK_TOKEN}과 초대형 거인이라는 정체를 밝힌다."


def test_injectable_glossary_drops_rows_of_names_masked_at_this_boundary():
    """가리는 이름의 등재 행은 번역기·심판에게 일러 주지 않는다 — 공개 뒤에는 다시 실린다."""
    from pipeline.materialize.gates import injectable_glossary

    wall_rose = glossary("42:term:wall-rose", "Wall Rose", display_ko="월 로제", is_person=False)
    rows = [_armored_term(), wall_rose]

    hidden = injectable_glossary(rows, masked_name_surfaces([_armored_roster()], 3))
    assert [row.surface_en for row in hidden] == ["Wall Rose"]

    revealed = injectable_glossary(rows, masked_name_surfaces([_armored_roster(reveal_start=17)], 20))
    assert [row.surface_en for row in revealed] == ["Armored Titan", "Wall Rose"]
    # 맨 표면 시퀀스(출처 없는 직접 주입)도 같은 판정이다.
    assert [row.surface_en for row in injectable_glossary(rows, ["갑옷 거인"])] == ["Wall Rose"]


def test_a_short_korean_notation_linked_through_a_roster_row_stays_off_the_prose_axis():
    """표면으로 이어진 행의 표기는 그 정책 행의 출처를 물려받는다 — 로스터 행의 2음절 표면 대우.

    로스터 이름 「포로」는 정책 행에서 구조 필드 전용으로 묶여 있다(보통명사와 겹치는 짧은 표면).
    용어 행 「Captive → 포로」가 표면으로 이어질 때 그 표기가 프로즈 축에 되살아나면, 원문에 그
    이름이 있는 뷰에서 보통명사 「포로」까지 가려진다 — 정책 행이 막아 둔 훼손의 우회 경로다.
    """
    term = glossary("42:term:captive", "Captive", display_ko="포로", is_person=False)

    masked = masked_name_surfaces([_roster_row()], 2, glossary_rows=[term])

    assert "포로" in masked.structural
    assert "포로" not in masked.prose
    assert "Poro" in masked.prose  # 로마자 표면은 그대로 프로즈 축이다.
    # 연결된 표시명 행도 같은 대우다.
    display = entity_name("42:term:captive", "포로", reveal=None, is_person=False)
    masked = masked_name_surfaces(
        [_roster_row()], 2, entity_names=[display], glossary_rows=[term]
    )
    assert "포로" in masked.structural and "포로" not in masked.prose


def test_a_short_korean_notation_linked_through_a_registry_row_keeps_the_prose_axis():
    """레지스트리 행에 이어진 표기는 엔티티 권위라 필터가 없다 — id 연결과 같은 대우(대조군)."""
    registry = name_policy("42:character:poro", "Poro", reveal_start=None, surfaces=("Poro",))
    term = glossary("42:term:poro", "Poro", display_ko="포로", is_person=False)

    masked = masked_name_surfaces([registry], 2, glossary_rows=[term])

    assert "포로" in masked.prose


def test_non_person_registry_rows_give_reveal_but_never_mask_their_surface() -> None:
    """능력·용어·전투 엔티티의 정책 행은 **노출 회차만** 준다(안전 union이 참조 회차를 읽는다) — 표면은
    마스킹·누출 검사 대상이 아니다.

    실측(진격거): 36화에 민팅된 능력 「Titan Throwing」·84화 「Ring blade」가 정책 표면이 되어 13~24화
    recap과 3기 시즌 요약이 「누출」로 폐기됐다(원문 폴백). 행 자체를 빼면 그 엔티티를 참조한 보강
    후보가 안전 검사에서 「미확정」으로 전부 불안전이 된다 — 그래서 행은 두고 표면만 거른다.
    """
    from gates.name_exposure import NameExposurePolicyTable
    from pipeline.process.models import EntityName
    from pipeline.process.name_policy import NameSource, build_policy

    rows = build_policy(
        42,
        entity_names=[
            EntityName(
                entity_id="42:character:eren", anime_id=42, surface_en="Eren Jaeger", reveal_episode=1
            ),
            EntityName(
                entity_id="42:ability:titan-throwing",
                anime_id=42,
                surface_en="Titan Throwing",
                reveal_episode=36,
                is_person=False,
            ),
        ],
        derive_facts=[],
    )
    registry = [r for r in rows if r.source is NameSource.REGISTRY]
    assert sorted(r.surface for r in registry) == ["Eren Jaeger", "Titan Throwing"]
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.reveal_episode(42, "42:ability:titan-throwing") == 36
    assert table.reveal_episode(42, "42:character:eren") == 1
    assert table.masked_surfaces_at(42, 20) == []  # 능력 표면은 36화 전에도 가리지 않는다.
    assert table.prose_leaks("Eren shows the Titan Throwing move", 42, 20) == []


def _superseded_rows():
    from pipeline.materialize.models import GlossaryRow

    return [
        GlossaryRow(
            entity_id="42:character:marlo", anime_id=42, lang="ko", surface_en="Marlo", display_ko="마를로"
        ),
        GlossaryRow(
            entity_id="42:character:marlo",
            anime_id=42,
            lang="ko",
            surface_en="말로",
            display_ko="마를로",
            is_superseded=True,
        ),
    ]


def test_superseded_korean_notation_is_replaced_only_at_word_boundaries_with_particle_refit():
    """옛 한국어 표기 교체는 어절 경계다 — 「정말로」 안쪽의 「말로」는 이름이 아니고, 어절 끝의
    조사는 새 표기의 받침에 맞춘다.

    실측(진격거): Marlo의 옛 표기 「말로」가 「정말로」에 걸려 한국어 뷰 16장이 「정마를로」가 됐다.
    """
    from pipeline.materialize.gates import enforce_term_consistency

    rows = _superseded_rows()
    text, fixed = enforce_term_consistency("정말로 죽일 수 있는지 말로는 몰랐고 말로가 왔다", rows)
    assert text == "정말로 죽일 수 있는지 마를로는 몰랐고 마를로가 왔다"
    assert fixed == ["말로"]
    # 받침이 갈리는 조사도 새 표기에 맞춘다(「말로이」류 오결합 없음). 받침과 무관한 조사는 그대로다.
    assert enforce_term_consistency("말로이 왔다", rows)[0] == "마를로가 왔다"
    assert enforce_term_consistency("말로에게 말했다", rows)[0] == "마를로에게 말했다"


def test_superseded_notation_needs_the_entity_in_the_source_when_source_is_given():
    """원문을 받으면 폐용 표기 교체는 그 인물의 등재 원어가 원문에 있는 뷰에서만 — 흔한 낱말과 겹치는
    옛 표기가 인물이 없는 뷰의 멀쩡한 부사를 이름으로 바꾸지 않는다(「말로 압박해」)."""
    from pipeline.materialize.gates import enforce_term_consistency

    rows = _superseded_rows()
    sentence = "아버지를 말로 압박해"
    assert enforce_term_consistency(sentence, rows, source_text="Grisha hesitated")[0] == sentence
    assert (
        enforce_term_consistency(sentence, rows, source_text="Marlo pressed him")[0]
        == "아버지를 마를로 압박해"
    )
    # 원어 유출 교체(라틴 표면)는 원문 근거와 무관하게 종전대로다.
    assert enforce_term_consistency("Marlo가 왔다", rows, source_text="none")[0] == "마를로가 왔다"


def test_gate2_refits_copula_and_quotative_endings_after_a_superseded_swap():
    """「라고·랑·이다」류는 받침에 따라 갈린다 — 무받침 옛 표기가 받침 새 표기로 바뀌면 「이라고」로."""
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import GlossaryRow

    rows = [
        GlossaryRow(
            entity_id="3:c:sr", anime_id=3, lang="ko", surface_en="Scout Regiment", display_ko="조사병단"
        ),
        GlossaryRow(
            entity_id="3:c:sr", anime_id=3, lang="ko", surface_en="스카우트 레지먼트", display_ko="조사병단",
            is_superseded=True,
        ),
    ]
    text = "사람들은 스카우트 레지먼트라고 불렀다. 스카우트 레지먼트랑 함께였다. 그들이 스카우트 레지먼트다."
    fixed, _ = enforce_term_consistency(text, rows)
    assert fixed == "사람들은 조사병단이라고 불렀다. 조사병단이랑 함께였다. 그들이 조사병단이다."


def test_long_superseded_spelling_is_replaced_even_when_the_source_uses_another_name():
    """두 음절을 넘는 옛 표기는 고유한 음차라 원문 대조 없이 바꾼다 — 원문이 「Survey Corps」라 불러도.

    두 음절 이하(「말로」)는 흔한 낱말과 겹쳐 원문에 그 인물이 있을 때만(대소문자 무시) 바꾼다."""
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import GlossaryRow

    rows = [
        GlossaryRow(
            entity_id="3:c:sr", anime_id=3, lang="ko", surface_en="Scout Regiment", display_ko="조사병단"
        ),
        GlossaryRow(
            entity_id="3:c:sr", anime_id=3, lang="ko", surface_en="스카우트 레지먼트", display_ko="조사병단",
            is_superseded=True,
        ),
        GlossaryRow(entity_id="3:c:marlo", anime_id=3, lang="ko", surface_en="Marlo", display_ko="마를로"),
        GlossaryRow(
            entity_id="3:c:marlo",
            anime_id=3,
            lang="ko",
            surface_en="말로",
            display_ko="마를로",
            is_superseded=True,
        ),
    ]
    fixed, _ = enforce_term_consistency(
        "스카우트 레지먼트가 출발했다.", rows, source_text="The Survey Corps set out."
    )
    assert fixed == "조사병단이 출발했다."
    kept, _ = enforce_term_consistency("말로 압박했다.", rows, source_text="They pressed him with words.")
    assert kept == "말로 압박했다."
    swapped, _ = enforce_term_consistency("말로가 웃었다.", rows, source_text="then marlo laughed.")
    assert swapped == "마를로가 웃었다."


@pytest.mark.parametrize(
    ("retired", "current", "english"),
    [
        # 원펀맨 실측 — 옛 표기가 새 표기의 앞머리, 뒤에 띄어쓰기.
        ("바리커스텀", "바리커스텀 반갑다 Z MK Ⅱ", "Varrick Custom Nice to Meet You Z MK II"),
        # 옛 표기가 새 표기의 꼬리(성을 앞에 단 교정).
        ("아카네", "쿠로카와 아카네", "Akane"),
    ],
    ids=["old_is_head_of_new", "old_is_tail_of_new"],
)
def test_a_superseded_notation_inside_its_new_notation_is_not_expanded_twice(retired, current, english):
    """옛 표기가 새 표기 안에 어절로 들어 있으면(이름을 늘린 교정) 이미 새 표기인 자리는 그대로 둔다.

    교체 매처는 옛 표기 앞뒤가 한글 음절이 아니면 이름으로 보는데, 늘린 새 표기 안의 옛 표기는 앞뒤가
    띄어쓰기라 그 조건을 채운다 — 새 표기가 든 본문마다 한 번 더 늘어났다(원펀맨 실측 「바리커스텀
    반갑다 Z MK Ⅱ 반갑다 Z MK Ⅱ」). 새 표기 밖에 홀로 남은 옛 표기만 바꾼다.
    """
    from pipeline.materialize.gates import enforce_term_consistency

    rows = [
        glossary("9:c:x", english, display_ko=current),
        glossary("9:c:x", retired, display_ko=current, is_superseded=True),
    ]
    settled = f"{current}가 나타났다."
    assert enforce_term_consistency(settled, rows) == (settled, [])
    text, fixed = enforce_term_consistency(f"{current}가 나타났다. {retired}의 웃음.", rows)
    assert text == f"{current}가 나타났다. {current}의 웃음."
    assert fixed == [retired]


@pytest.mark.parametrize(
    "written",
    [
        "바리커스텀 반갑다 Z MK II",
        "바리커스텀\u00a0반갑다 Z MK Ⅱ",
        "바리커스텀\u00a0반갑다\u00a0Z\u00a0MK\u00a0II",
        "바리커스텀 반갑다 Z MKⅡ",
        "바리커스텀 반갑다 z mk ii",
    ],
    ids=["ascii_numeral", "nbsp_after_old", "nbsp_everywhere_and_ascii", "spacing_dropped", "lower_case"],
)
def test_the_new_notation_written_with_compatibility_or_spacing_variants_is_still_not_expanded(written):
    """보호 표기는 표기 같음과 같은 기준으로 찾는다 — 호환 문자·띄어쓰기·대소문자가 달라도 같은 표기다.

    번역 산출이 「MK Ⅱ」를 「MK II」로 풀어 쓰거나 띄어쓰기 자리에 NBSP를 두면, 글자 그대로 찾는 보호는
    그 자리를 놓치고 안의 「바리커스텀」(뒤가 NBSP·띄어쓰기라 어절 경계)이 한 번 더 늘어났다. 표기 같음
    판정(옛 표기가 다른 행의 표기와 같은가)은 이미 이 변형들을 같다고 본다 — 보호도 같은 기준이어야 한다.
    """
    from pipeline.materialize.gates import enforce_term_consistency

    current = "바리커스텀 반갑다 Z MK Ⅱ"
    rows = [
        glossary("9:c:x", "Varrick Custom Nice to Meet You Z MK II", display_ko=current),
        glossary("9:c:x", "바리커스텀", display_ko=current, is_superseded=True),
    ]
    settled = f"{written}가 나타났다."
    assert enforce_term_consistency(settled, rows) == (settled, [])
    text, fixed = enforce_term_consistency(f"{written}가 나타났다. 바리커스텀의 웃음.", rows)
    assert text == f"{written}가 나타났다. {current}의 웃음."
    assert fixed == ["바리커스텀"]


def test_a_superseded_notation_inside_another_current_notation_is_left_in_place():
    """옛 표기가 **다른 인물의 현행 표기** 안에 어절로 들어 있으면 그 표기 자리도 건드리지 않는다.

    「에렌」을 「에렌 예거」로 늘린 교정이 「에렌 크루거」의 「에렌」까지 늘리면 남의 이름이 깨진다.
    """
    from pipeline.materialize.gates import enforce_term_consistency

    rows = [
        glossary("3:c:eren", "Eren", display_ko="에렌 예거"),
        glossary("3:c:eren", "에렌", display_ko="에렌 예거", is_superseded=True),
        glossary("3:c:kruger", "Eren Kruger", display_ko="에렌 크루거"),
    ]
    text, _ = enforce_term_consistency("에렌 크루거는 에렌에게 말했다. 에렌 예거가 들었다.", rows)
    assert text == "에렌 크루거는 에렌 예거에게 말했다. 에렌 예거가 들었다."


@pytest.mark.parametrize(
    "other_current",
    ["쿠로카와 아카네", "쿠로카와아카네"],
    ids=["same_spelling", "same_after_spacing_fold"],
)
def test_a_superseded_notation_equal_to_another_rows_notation_follows_the_source(other_current):
    """옛 표기가 **다른 현행 행의 표기**와 같으면(띄어쓰기를 접어 같아도) 원문이 그 다른 행을 한 번도 안
    부르는 뷰에서만 교체한다.

    최애의 아이 실측: 짧은 행 「Akane」의 표기를 「쿠로카와 아카네」에서 「아카네」로 줄인 교정이, 긴 행
    「Akane Kurokawa」의 정상 표기 「쿠로카와 아카네」까지 전부 「아카네」로 바꿨다. 본문의 그 문자열이 어느
    행의 것인지 문자열로는 가를 수 없어 원문으로 가른다 — 원문이 「Akane」만 부르면 본문의 「쿠로카와
    아카네」는 옛 표기 시절 번역이라 교정이 닿아야 하고, 원문이 「Akane Kurokawa」를 부르면 건드리지 않는다.
    원문을 모르면 걸지 않는다.
    """
    from pipeline.materialize.gates import enforce_term_consistency

    rows = [
        glossary("7:c:akane", "Akane", display_ko="아카네"),
        glossary("7:c:akane", "쿠로카와 아카네", display_ko="아카네", is_superseded=True),
        glossary("7:c:akane-k", "Akane Kurokawa", display_ko=other_current),
    ]
    sentence = "쿠로카와 아카네가 연기를 시작했다."
    assert enforce_term_consistency(sentence, rows) == (sentence, [])
    assert enforce_term_consistency(sentence, rows, source_text="Akane Kurokawa began acting.") == (
        sentence,
        [],
    )
    # 원문이 짧은 이름만 부르는 뷰 — 교정이 닿는다.
    assert enforce_term_consistency(sentence, rows, source_text="Akane began acting.") == (
        "아카네가 연기를 시작했다.",
        ["쿠로카와 아카네"],
    )
    # 원문이 다른 행의 이름을 뒤집어 불러도(정확 표면 대조 밖) 그 행의 낱말이 보이면 건드리지 않는다.
    assert enforce_term_consistency(sentence, rows, source_text="Kurokawa Akane began acting.") == (
        sentence,
        [],
    )
    # 이 행의 원어조차 없는 뷰에는 교체할 이름이 없다.
    assert enforce_term_consistency(sentence, rows, source_text="The troupe rehearsed.") == (sentence, [])


def test_a_superseded_notation_owned_by_a_row_of_the_same_english_is_never_replaced():
    """옛 표기를 지금 쓰는 다른 행이 이 행과 **같은 원어**면 원문으로도 어느 쪽인지 못 가른다 — 안 건다."""
    from pipeline.materialize.gates import enforce_term_consistency

    rows = [
        glossary("7:c:akane", "Akane", display_ko="아카네"),
        glossary("7:c:akane", "쿠로카와 아카네", display_ko="아카네", is_superseded=True),
        glossary("7:c:akane-stage", "Akane", display_ko="쿠로카와 아카네"),
    ]
    sentence = "쿠로카와 아카네가 연기를 시작했다."
    assert enforce_term_consistency(sentence, rows, source_text="Akane began acting.") == (sentence, [])


@pytest.mark.parametrize(
    ("notation", "text", "expected"),
    [
        ("과", "과 4가 도착했다.", True),
        ("과", "「과」라는 부서", True),
        ("과", "덴지는 악마들과 싸웠다.", False),
        ("과", "공안과 마인", False),
        ("과", "공안 4과가 기다린다.", False),
        ("과", "과도한 업무", False),
        ("시", "전투가 시작된다.", False),
        ("시", "시 Z가 공격받았다.", True),
        ("시", "Z시가 공격받았다.", False),
        ("급", "그녀의 등급이 올랐다.", False),
        ("급", "S급 히어로", False),
        ("드래곤", "드래곤은 날았다.", True),
        ("드래곤", "레드래곤이 날았다.", False),
        ("드래곤", "Red드래곤", False),
    ],
    ids=[
        "lone-gwa-before-digit",
        "lone-gwa-in-quotes",
        "particle-gwa",
        "gwa-glued-to-hangul",
        "gwa-glued-to-digit",
        "gwa-with-following-syllable",
        "si-word-initial-syllable",
        "lone-si",
        "si-glued-to-latin",
        "geup-glued-to-hangul",
        "geup-glued-to-latin",
        "multi-syllable-with-particle",
        "multi-syllable-inside-word",
        "multi-syllable-glued-to-latin",
    ],
)
def test_notation_stands_as_name_only_where_no_letter_or_digit_is_glued_to_it(notation, text, expected):
    """무른 표기가 번역본에 이름 꼴로 실렸는가 — 문자열 포함이 아니라 경계로 본다.

    한 글자 표기는 한글·숫자·라틴 어느 쪽이 붙어도 낱말 안이고 조사도 받지 않는다(「과도」·「시도」가
    조사 꼴과 같다). 두 글자 이상은 gate② 교체 경계 그대로다 — 조사는 경계, 한글·라틴 이웃은 어절 안.
    """
    assert notation_stands_as_name(notation, text) is expected
