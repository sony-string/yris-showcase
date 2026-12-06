"""결정적 게이트 gate①(번역 전)·gate②(번역 후) — 안전 권위(스포일러 차단은 결정적 코드).

**이름 노출 정책 union(중앙 단일 소스)을 소비**한다 — 별도 어휘 목록 신설 금지(프롬프트는 중앙 버전드 자산).
이 union은
process `name_exposure_policy`가 채우며(가이드·요약·recap·챗·하네스 공통), materialize는
읽어서 미래 이름 마스킹·표기 일관성만 **집행**한다(gate 실행은 소관 — name_exposure).

마스킹 매처는 중앙 union 정본 `gates.name_exposure`를 **위임 소비**한다(NFKD·단어경계·분리자-내성 —
마커 #7 단일화 완료, 로컬 쌍둥이 구현 폐지). 두 축은 한 매처를 쓰되 분리자 반경이 달라 **검출 ⊇ 치환**
이다(동치 아님 — 검출이 더 넓다. 역방향은 C-1이라 금지). ⚠️ **이 모듈의 gate①·②는 검출 축
(`prose_leaks`)을 부르지 않고 `passed`에 무조건 True를 넣는다** — 사용자 게시 payload에서 `mask_text`
가 **유일한 통제**이고, "검출이 잡아 요약 폐기로 받는다"는 fail-safe는 여기 없다(요약/recap 경로 전용).
따라서 치환 반경을 좁히는 변경은 이 경로에서 곧 미래 이름 노출이 된다(A-1c).

마스킹 대상 표면은 (a) 정책 **다표면**(로스터 KO+로마자 포함) + (b) union이 마스킹하는 엔티티의
**resolve 표시명(entity_names)·글로서리 KO** — resolve가 심는 한글 표시명도 union 과차단분이면
gate가 잡는다(크로스 슬라이스 백스톱).

- **gate①(번역 전)**: 미래 이름(reveal_start > N ∨ sentinel) 결정적 마스킹 — 스포일러 원문이
  번역기·번역 캐시에 유입되기 전 차단.
- **gate②(번역 후)**: 번역물 재검사(**gate①이 이미 적용했던 표면**의 잔존 → 마스킹 폴백
  signal_masking_fallback) + 등재 용어 표기 일관성(다른 표기 렌더 시 등재 표기로 결정적 교체).

마스킹 집행은 표면 **적격 2축**이다(`MaskedSurfaces`): 프로즈 치환 적격 표면은 접힘-인식
부분문자열 치환, 로스터·자막 출처 2음절 이하 CJK 표면은 **구조 필드 전체 일치만**. 후자를 프로즈에
걸었던 것이 ko 뷰 프로즈를 어절 내부에서 파괴한 두 원인 중 하나였다(다른 하나 = 매처 무경계).
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field
from functools import lru_cache
from typing import TYPE_CHECKING, Any, NamedTuple

from gates.name_exposure import (
    COMPOUND_NOUN_RIGHT_PREFIXES,
    MASK_TOKEN,
    PLAIN_NOUN_RIGHT_PREFIXES,
    ends_as,
    mask_exact,
    mask_spans,
    mask_text,
    mask_word_text,
    merge_spans,
    one_syllable_tail_ok,
    outside_shields,
    policy_spelling_variants,
    possible_surfaces,
    present_surfaces,
    shield_spans,
    spelling_key,
    spelling_variant_hits,
    surface_match_core,
    surface_spelling_key,
    word_spans,
)
from gates.sourced_names import (
    FUNCTION_WORDS,
    content_tokens,
    is_latin_surface,
    name_pattern,
    name_tokens,
    plain_apostrophes,
    surface_pattern,
)
from lexicon import is_common_word, same_word_family
from registry.entity import normalize_slug

from pipeline.cast import (
    _TITLE_TOKENS,
    MATCH_PATH_ALIAS_PROMOTED,
    fold_variant_slug,
    match_slug,
    near_token,
    surface_slugs,
)
from pipeline.materialize.localize_canon import _PARTICLE_PAIRS, _fit_particle
from pipeline.materialize.models import NameSource
from pipeline.process.glossary import matches_phonetically
from pipeline.process.name_policy import BASIS_MANUAL
from pipeline.process.romanize import transliterates_token_for_token

if TYPE_CHECKING:
    from collections.abc import Callable, Iterable, Mapping, Sequence

    from gates.sourced_names import SourceUpto

    from pipeline.cast import CastGate, CastMember
    from pipeline.materialize.models import (
        EntityNameRow,
        GlossaryRow,
        NamePolicyRow,
        RetiredNotation,
    )

__all__ = [
    "MASK_TOKEN",
    "CastNames",
    "Gate1Result",
    "Gate2Result",
    "MaskedSurfaces",
    "SupersededRule",
    "apply_gate1",
    "apply_gate2",
    "calls_name",
    "count_mask_tokens",
    "current_notations",
    "enforce_term_consistency",
    "injectable_glossary",
    "masked_name_surfaces",
    "shorten_retired",
    "superseded_rule",
    "walk_strings",
]

# — 짧은 표면의 프로즈 치환 제외가 걸리는 출처. 로스터(자막 부재 이름의 전 회차 sentinel)와
# 자막 derive는 **레지스트리 표면 밖** 이름을 문자열째로 정책에 싣기 때문에 1~2음절 잡음이 섞인다
# (실검수 실측: sentinel 표면 413개 중 1자 3·2자 70). 레지스트리·수동 등록분은 사람 또는 추출 권위가
# 정한 이름이라 이 제외를 걸지 않는다 — 짧은 레지스트리 이름의 어절 내부 오폭은 경계가 받는다.
_SHORT_SURFACE_FILTERED_SOURCES: frozenset[NameSource] = frozenset(
    {NameSource.ROSTER, NameSource.SUBTITLE}
)

# 「2음절 이하」의 셈 단위 = **매처가 잇는 이름 문자**(접힘 후 분리자 제거 코어 — `surface_match_core`).
# 매처와 같은 좌표에서 세지 않으면 접힘·토큰화가 지우는 문자 하나로 판정이 뒤집힌다(아래 `_is_short_cjk`).
_SHORT_SURFACE_MAX_CHARS = 2


def _masks_at(reveal_start: int | None, boundary_n: int) -> bool:
    """union 마스킹 판정 — sentinel(None) 또는 reveal_start > N(`is_masked_at` 동형)."""
    return reveal_start is None or reveal_start > boundary_n


def _is_short_cjk(surface: str) -> bool:
    """2음절 이하 CJK 표면인지 — 프로즈 치환 제외 판별식. 판정 좌표 = **매처와 동일**.

    판별식 = `surface_match_core(surface)` → (접힘, 분리자 제거 코어) 위에서 「접힘이 비ASCII(=매처의
    CJK 경로) ∧ 코어 ≤ 2자」. 접힘·경로 분기·토큰화를 매처(`_surface_pattern`)에서 그대로 가져오므로
    적격과 매칭이 같은 것을 센다 — 재구현하지 않는다.

    ⚠️ 원표면 NFC 길이로 세면 안 된다(좌표 불일치 = 필터 무력화): '지니.'·'지·니'·'지 니'·zero-width가
    낀 표면은 3자로 세어져 프로즈 축에 남는데 매처는 접힘 후 정확히 '지니'로 잡아 어절을 가른다
    ('보물을 [???]는'). 같은 뿌리의 반대 부호도 있다 — 전각 라틴('Ａｃ')·발음기호 로마자('Yū')는
    원표면이 비ASCII라 CJK로 세어지지만 매처는 접힘이 ASCII라 **라틴 경로**로 태운다(`_LATIN` 경계가
    어절 내부 부분매칭을 이미 막는 축이라 제외 대상이 아니다) → 제외하면 프로즈 마스킹 상실 = 누출.
    """
    folded, core = surface_match_core(surface)
    return bool(core) and not folded.isascii() and len(core) <= _SHORT_SURFACE_MAX_CHARS


class CastNames(NamedTuple):
    """출연 목록 1인의 라틴 이름(본명·별칭 — 정체 별칭 제외)과 그 인물의 레지스트리 키.

    원어 없는 한국어 표기의 번역 누출 판정 닻 재료다(`masked_name_surfaces`의 `cast_members`). 레지스트리 키는
    출연 목록에 없는 한국어 표기를 그 인물의 글로서리·정책 행에서 찾아 잇는 데 쓴다. `aliases`는 `names`
    가운데 본명이 아닌 것이다 — 한 낱말 별칭이 영어 일반어(「Eyebrow」·「Curse」)면 닻 재료에서 뺀다.
    """

    entity_ref: str
    names: tuple[str, ...]
    aliases: tuple[str, ...] = ()


@dataclass(frozen=True)
class MaskedSurfaces:
    """gate 마스킹 표면 2축 — 프로즈 치환 적격 / 구조 필드 전체 일치 전용.

    `prose` = `mask_text`(접힘-인식 부분문자열 치환) 대상. `structural` = `mask_exact`(리프 전체 일치)
    **전용** — 로스터·자막 출처 2음절 이하 CJK 표면이 여기로 빠진다. 검출 축(`prose_leaks`)·정책 행·
    완결도 비교는 두 축을 **가르지 않는다**(전 표면 그대로) — 이 분리는 프로즈 치환 집행에만 있다.

    실패 방향은 여전히 과차단이다: 빠진 표면은 마스킹 대상에서 사라지는 게 아니라 구조 필드에서 계속
    가려지고(짧은 이름의 name/alias는 그대로 `[???]`), 프로즈에서만 손을 뗀다.
    """

    prose: tuple[str, ...] = ()
    structural: tuple[str, ...] = ()
    # 이름별 표면 묶음 — **원문 근거 판정의 단위**다. 한 이름의 한글 표기와 로마자 병기가 한 묶음에
    # 들어가야, 영어 원문에 로마자가 있는 것을 근거로 그 이름의 한글 표기까지 살릴 수 있다.
    # 비어 있으면(출처를 모르는 직접 주입) 좁히기가 통째로 쉰다 — 마스킹을 잃지 않는 방향.
    groups: tuple[tuple[str, ...], ...] = ()
    # 가린 표면 → 그 자리에 대신 쓸 **이미 공개된 짧은 이름**(같은 인물의 이름 토큰 부분집합). 비면
    # 치환은 예전 그대로 마스킹 토큰이다(`_mask_leaf`가 옛 경로를 탄다).
    fallbacks: tuple[tuple[str, str], ...] = ()
    # 대체를 멈추는 **정체 별칭** 표면 — 가린 표면 → 같은 인물의 다른 이름들(출연 목록 별칭·정체 별칭,
    # 그 별칭의 명단 정책 행 표면, 레지스트리 가면↔본명 링크 너머 이름). 리프를 담은 가장 가까운 객체(사건
    # 1건·인물 노드 1개)에 이 이름이 함께 나오면 대체하지 않고 토큰을 둔다: 'The Beast Titan, Zeke Yeager'를
    # 'The Beast Titan, Zeke'로 바꾸면 [???]가 우연히 가리던 가면↔본명 결합이 드러난다.
    fallback_guards: tuple[tuple[str, tuple[str, ...]], ...] = ()
    # 묶음별 **원천 대조 전용 원어 표면**(`groups`와 같은 순서) — 정책 행의 라틴 읽기, 묶음에 이어진 글로서리
    # 행의 원어 표면(「Colossal Titan」). 가림·근거 판정에는 쓰지 않는다: 원천이 그 이름을 다른 철자로
    # 불렀는지만 본다(정책 표면 「Colossus Titan」 vs 원천 「Colossal Titan」). 비면 묶음 라틴 표면만 본다.
    source_names: tuple[tuple[str, ...], ...] = ()
    # 번역 누출 잔존 표면 — 재번역 뒤에도 번역 산출에 남은 미공개 이름(`translation_name_leaks`가 찾은 것).
    # 프로즈 치환에 더해 **찾은 축 그대로**(낱말 축, `mask_word_text`) 가린다. 치환 축만 쓰면 서술격·접미가
    # 붙은 자리(「히스토리아 레이스임을」)는 찾고도 못 가려, 신호만 켜지고 이름은 게시된다.
    residual: tuple[str, ...] = ()
    # **보통 낱말과 같은 용어 표기** — (비라틴 표기, 그 표기가 옮긴 영어 명칭들의 내용 낱말). 인물 아닌 행의
    # 영어 표면이 일반어로만 된 경우다(능력 「Miracles」→「기적」, 「Psychic Abilities」→「초능력」). 번역
    # 누출 검사와 잔존 가림만 쓴다 — 이 표기는 낱말로 선 자리(뒤에 조사·서술격)만 이름으로 보고, 한 낱말
    # 용어는 그 문자열의 영어 원문이 그 낱말을 썼으면 재번역 뒤에 남아도 원문 낱말의 번역으로 본다. 가림
    # 목록·근거 판정은 그대로다.
    common_notations: tuple[tuple[str, tuple[tuple[str, ...], ...]], ...] = ()
    # **사람 이름** 표기 — 인물 행(레지스트리 인물·명단·자막, 인물 글로서리)에서 온 비라틴 표기. 번역 누출
    # 검사와 잔존 가림만 쓴다: 사람 이름은 번역에서 이름 안에 띄어쓰기가 들어가지 않으므로, 표면에 없는 공백이
    # 낀 등장(「하나 미만」의 「하나 미」)은 그 이름이 아니다. 띄어 쓴 변형은 합성 용어(「땅 울림」·「트로스트
    # 구」)에만 있다.
    person_names: tuple[str, ...] = ()
    # **철자 변형 색인** — (낱말별 철자 키, 가리는 표면). 리프마다 본문에서 키가 같은 구간을 찾아 그 표면처럼
    # 가린다(`spelling_variant_hits`). 「Ryuu Tadera」만 정책에 있을 때 본문의 「Ryu Tadera」가 그 자리다.
    spelling_variants: tuple[tuple[tuple[str, ...], str], ...] = ()
    # **원어 없는 한국어 표기의 문자열 닻** — (한국어 표기, 이름 닻, 소유자 닻). 닻은 출연 목록·인물
    # 글로서리의 라틴 이름 가운데 그 표기가 이름 전체(직함 낱말만 뗀 것)를 토큰 대 토큰으로 옮긴 것이다
    # (「레이븐」→「Lieutenant General Raven」의 「Raven」, 「그리드의 부하」의 소유자 「그리드」→「Greed」 —
    # 소유자 닻은 꼬리가 사람 사이 소속·동행 낱말일 때만). 이름 일부(「Eren Krueger」의 「Krueger」)에는 닻을
    # 두지 않는다. 그 라틴
    # 이름이 이미 다른 한국어 표기를 가졌거나(「Reiner Braun」→「라이너 브라운」이면 「브루노」는 닻 없음)
    # 서로 다른 라틴 이름 둘 이상에 맞은 표기는 닻이 없다. 번역 누출 검사만 쓴다 — 번역한 그 문자열의 원문이
    # 닻을 이름 꼴로 부르면(소유자 닻은 소유격·「of」 꼴에 영어 소속·동행 낱말이 붙어야) 그 표기는 원문
    # 이름의 번역이다. 원문의 가림 토큰을 번역이 덜 옮긴 문자열에서는 쓰지 않는다. 가림 목록·근거 판정은
    # 그대로다.
    korean_anchors: tuple[tuple[str, tuple[str, ...], tuple[str, ...]], ...] = ()
    # **공개된 이름 방패** — 이 회차에 이미 공개된 이름 가운데 가리는 표기를 토막으로 품은 것(「에렌 예거」 ⊃
    # 「예거」). 본문에서 방패의 등장 안에 통째로 든 가림 구간은 가리지 않는다(`outside_shields`). 성만 남은
    # 미공개 인물의 표기(「Jaeger (physician)」 → 「예거」)가 공개된 가족 이름의 성까지 [???]로 만들던 자리다.
    shields: tuple[str, ...] = ()
    # 정책 행 없는 용어·공개된 가림 제외 행에서 선 방패의 **원어**(라틴 표기) — 번역 뷰 해시가 방패를 이
    # 원어로 싣는다. 한국어 표기만 방패가 되는 경우에도 해시가 움직이고, 기계 한국어 표기는 해시에 안 든다.
    shield_sources: tuple[str, ...] = ()

    def all_surfaces(self) -> tuple[str, ...]:
        """두 축 합집합(진단·정합 단정용) — 긴 표면 우선 정렬."""
        return _ordered(set(self.prose) | set(self.structural))

    def grounded_in(self, source_text: str) -> MaskedSurfaces:
        """**이 뷰의 원문에 근거가 있는 이름**만 남긴 표면 — 번역 후 게이트 전용이다.

        번역 전 게이트는 원문을 직접 훑으니 원문에 없는 이름을 가릴 일이 없다. 번역 후 게이트만
        목록과 산출을 맞대는데, 그 목록이 정책의 마스킹 행 전량이라 **원문에 흔적조차 없는 인물의
        이름까지 금칙어**가 된다. 로스터가 작품 전체 인물을 담으므로 그 목록에는 보통명사와 겹치는
        이름이 섞이고, 그때 산출의 멀쩡한 낱말이 지워진다.

        실측이 이렇다: 원문 'Captive'가 「포로」로 정확히 번역됐는데 같은 이름의 로스터 인물이 있어
        지워졌다(9회 실행 중 3회 재발). 그 인물은 원문에 흔적이 없다 — 있을 수가 없다. 반대로
        원문에 이름이 있으면 번역기가 그 이름을 되살릴 수 있으니 목록에 남아야 한다.

        **가릴 이름을 정하는 권위는 번역 전 게이트 하나다.** 여기는 독립 검사관이 아니라 회귀
        검사관이다 — 앞 게이트가 가린 표면이 번역을 지나 되살아났는지를 본다. 앞 게이트가 원문에서
        못 본 이름을 여기서 대신 잡아 주면 두 언어의 판정이 갈린다: 표면이 대상 언어 표기뿐인 이름은
        영어 원문에서 안 잡혀 원어 뷰는 그대로 나가는데 번역 뷰만 지워진다(같은 인물·같은 회차인데
        판정이 반대다). 그 비대칭이 곧 오폭의 정체였고, 커버리지는 앞 게이트에서 올릴 일이다.

        근거 판정은 **검출 축**(넓은 반경)을 쓴다 — 좁은 축으로 놓치면 앞 게이트가 실제로 가린
        표면을 여기서 못 지켜, 회귀 검사라는 이 함수의 목적 자체가 새기 때문이다.
        """
        if not self.groups:
            return self
        # 2단으로 판정한다. 먼저 값싼 필요조건 선별기가 「매칭이 가능하기라도 한」 표면만 남기고,
        # 통과분에만 매처를 돌린다. 종전엔 표면마다 텍스트를 다시 접어(`contains_surface`) 정책
        # 350행·본문 3KB에서 781ms가 들었다 — 레인마다 무는 비용이다. 선별기는 한쪽으로만 틀리므로
        # (놓치지 않는다) 판정 결과는 전량 스캔과 같다.
        candidates = possible_surfaces(source_text, self.all_surfaces())
        # 근거도 **이름 꼴**로만 센다(`cased=True`) — 번역 전 게이트가 대소문자로 거른 보통 낱말
        # ('attack and kill other Titans'·'a beam of light')을 여기서 근거로 세면, 앞 게이트가 가리지도
        # 않은 이름의 한국어 표기가 번역 산출의 보통 낱말을 지운다. 넓은 분리자 반경은 그대로라
        # 「근거 ⊇ 앞 게이트가 실제로 가린 것」은 유지된다.
        present = set(present_surfaces(source_text, candidates, strict=False, cased=True))
        # 원문이 다른 철자로 부른 이름도 근거다 — 앞 게이트가 그 구간을 이 표면으로 가렸다.
        present |= {surface for _, surface in spelling_variant_hits(source_text, self.spelling_variants)}
        kept: set[str] = set()
        for group in self.groups:
            if any(surface in present for surface in group):
                kept |= set(group)
        grouped = {surface for group in self.groups for surface in group}
        # 묶음 밖 표면은 출처를 모르니 건드리지 않는다(좁히기가 조용히 마스킹을 지우지 않게).
        kept |= {surface for surface in self.all_surfaces() if surface not in grouped}
        return MaskedSurfaces(
            prose=_ordered({s for s in self.prose if s in kept}),
            structural=_ordered({s for s in self.structural if s in kept}),
            groups=self.groups,
            fallbacks=tuple((s, r) for s, r in self.fallbacks if s in kept),
            fallback_guards=tuple((s, g) for s, g in self.fallback_guards if s in kept),
            source_names=self.source_names,
            common_notations=self.common_notations,
            person_names=self.person_names,
            spelling_variants=tuple((k, s) for k, s in self.spelling_variants if s in kept),
            korean_anchors=self.korean_anchors,
            # 방패는 좁히지 않는다 — 가림을 빼는 쪽이라, 좁히면 번역 후 게이트에서만 공개 이름이 가려진다.
            shields=self.shields,
            shield_sources=self.shield_sources,
        )


# 번역이 원천 표현을 미공개 고유명으로 옮겼을 때 재번역에 싣는 지적(기존 수리 지적 슬롯 — 문자열 한정).
UNSOURCED_KO_NOTE = """[비공개] 원문에 없는 고유명({surfaces})으로 옮긴 번역의 재번역 지적. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


def translation_name_leaks(
    rendered: Sequence[tuple[str, str]],
    masked_surfaces: MaskedSurfaces | Sequence[str],
    core_text: str,
    source: SourceUpto,
    *,
    release: bool = False,
) -> dict[str, tuple[str, ...]]:
    """번역 산출에 나온 **미공개 이름의 한국어 표면** — {번역 원문 문자열: 표면들} (결정적).

    대상은 이 경계에서 가려지는 정책 묶음 가운데 셋을 모두 만족하는 것이다.
      ① 묶음이 이 뷰의 원문에 근거가 없다 — 근거가 있으면 번역 뒤 게이트가 이미 가린다(회귀 검사 축).
      ② 묶음의 라틴 표면·원천 대조 전용 원어 표면이 N 이하 원천에 없다 — 원천이 불렀는데 가려진 것은
         번역 누출이 아니라 공개 회차 데이터 결함이다(데이터 교정 경로 몫).
      ③ 그 한국어 표면이 번역 산출에 나왔다 — 번역기가 원천 서술('a colossal 60-meter Titan')을 공식
         번역명(「초대형 거인」)으로 옮겼다. 원문에 흔적이 없으니 번역 뒤 게이트는 이 이름을 보지 못한다.
    한국어 표면은 **프로즈 치환 적격분**만 본다 — 로스터·자막 출처 2음절 이하 표면(「포로」·「닉」)은 보통
    낱말과 갈라낼 수 없어 구조 필드 전용으로 빠진 것들이고, 여기서 다시 세면 'Captive'→「포로」 오폭이
    재발한다.

    판정 순서는 ③ → ① → ②다. 번역 산출에 한국어 표면이 하나도 없으면(대부분의 레인) 원천 검색 없이
    끝나고, 원천 대조는 산출에 실제로 나온 표면의 묶음에만 한다(결과는 순서와 무관하다).

    ③의 등장은 검출 축에 **어절 첫머리** 조건을 더해 찾는다(`present_surfaces(word=True)`). 검출 축만
    쓰면 띄어쓰기·어절을 넘어 이어 붙여 「~으로 그의」에서 「로그」를, 「경우도」에서 「우도」를, 「언젠가
    비행선」에서 「가비」를 잡는다(진격거 한 잡의 재번역 185콜 중 150콜 — 가린 것 없이 검수 신호만 켰다).
    치환 축으로 좁히면 반대로 서술격·접미가 붙은 이름(「히스토리아 레이스임을」·「여성형 거인임을」)을
    놓친다. 한국어 이름은 어절 첫머리에서 시작하고 뒤에는 무엇이든 붙으니, 왼쪽 경계를 세우고 오른쪽은
    짧은 표면에만 조건을 건다 — 두 음절 이하 표면 뒤에 조사·접미·서술격 축약이 아닌 음절이 붙으면
    (「마이너스」·「기적같은」), 세 음절 이하 표면 사이에 공백이 끼면(「하나 미만」) 보통 낱말이다
    (`_word_shaped`). 이 오탐은 재번역해도 그대로 남아(맞는 번역이다) 뷰를 다시 만들 때마다 재번역 1콜을
    쓰고 검수 신호만 켰다(운영 한국어 뷰 143장 — 가린 자리 0인데 마스킹 폴백 참).

    찾은 자리는 재번역 뒤에도 남으면 **같은 축으로** 가려진다(`MaskedSurfaces.residual`) — 찾기와 가리기가
    같은 매처라, 찾았는데 못 가린 이름이 신호만 켠 채 게시되는 틈이 없다.

    보통 낱말과 같은 용어 표기(`MaskedSurfaces.common_notations` — 「기적」·「초능력」)는 낱말로 선 자리만
    센다(뒤에 조사·서술격 — 「초능력자」·「공명하여」·「기적적으로」는 그 낱말이다). `release`(재번역 뒤
    잔존 판정)면 한 낱말 용어 표기를 **그 문자열의** 영어 원문이 그 낱말을 썼을 때 뺀다(「miraculously」→
    「기적적으로」). 첫 판정에는 걸지 않는다 — 공개 뒤 경계의 번역이 공유 캐시로 넘어온 자리(원문
    「convergence」 → 캐시의 「백란」)는 재번역 한 번이 고친다. 문자열 단위·표기 단위라, 다른 문자열의
    일반어(「rumbles」)나 같은 묶음의 다른 표기(「Purple」 → 「허식 「자색」」)는 풀리지 않는다.

    사람 이름 표기(`MaskedSurfaces.person_names`)는 표면에 없는 공백이 낀 등장을 세지 않는다 — 번역은 사람
    이름 안을 띄우지 않으므로 「하나 미만」은 「하나미」가 아니다. 띄어 쓴 변형은 합성 용어(「땅 울림」)만
    받는다.

    원어가 하나도 없는 묶음(한국어 위키 명단의 병기 없는 행 — 「레이븐」·「그리드의 부하」)은 ①·② 어느
    쪽으로도 물어볼 이름이 없어 산출에 나오기만 하면 누출이었다. 번역 뒤 게이트는 이 묶음을 원문 근거로
    좁혀 늘 버리므로(원문은 영어다) 이 묶음이 가린 자리는 전부 여기서 나왔고, 그 대부분은 **그 문자열의
    영어 원문이 이름을 부른 자리**였다(운영 강철의 연금술사: 영어 뷰는 「Lieutenant General Raven」인데
    한국어 뷰만 「[???] 중장」). 그래서 이런 묶음의 표기는 그 문자열의 원문(번역 전 게이트를 지난 영어)이 그
    표기의 닻(`MaskedSurfaces.korean_anchors` — 출연 목록·인물 글로서리의 라틴 이름 가운데 그 표기가 이름
    전체를 토큰 대 토큰으로 옮긴 것)을 이름 꼴로 부르면 세지 않는다. 원문에 그 이름이 남아 있다는 것은 번역
    전 게이트가 가리지 않았다는 뜻이라 영어 뷰가 이미 게시하는 이름이다 — 한국어 표기를 풀어도 영어보다 더
    알려 주는 것이 없다. 원문이 서술만 한 자리(「the Control Devil」 없이 「지배의 악마」)는 종전대로
    누출이다. 소유자 닻(「그리드의 부하」의 「Greed」)은 원문이 소유자를 소유격·「of」로 부르고 몇 낱말 안에
    영어 소속·동행 낱말을 붙였을 때만 푼다(「Greed's subordinate」 — 「Greed's plan fails」는 누출).
    원문에 가림 토큰이 있는데 번역에 그보다 적게 남은 문자열에서는 닻으로 풀지 않는다 — 번역기가 원문이 가린
    이름을 한국어 표기로 되살렸을 수 있고, 닻은 소리 대응일 뿐이라 소리만 비슷한 다른 인물이 닻이면(진격거
    「마레인」↔「Marlene」) 원문의 그 인물 이름이 되살린 표기를 풀어 준다. 원문이 가린 것이 없거나 번역이
    토큰을 다 옮겼으면 종전대로 닻으로 판정한다.
    """
    masked = _as_masked_surfaces(masked_surfaces)
    if not masked.groups or not rendered:
        return {}
    prose = set(masked.prose)
    watch_by_group = {
        index: [s for s in group if s in prose and not is_latin_surface(s)]
        for index, group in enumerate(masked.groups)
    }
    watch = sorted({s for surfaces in watch_by_group.values() for s in surfaces})
    if not watch:
        return {}
    bounded = _bounded_followers(masked)
    persons = set(masked.person_names)
    unlinked = _unlinked_korean_surfaces(masked, watch_by_group)
    anchors = {surface: (names, owners) for surface, names, owners in masked.korean_anchors}
    found_by_source: dict[str, list[str]] = {}
    for original, translated in rendered:
        found = present_surfaces(translated, possible_surfaces(translated, watch), strict=False, word=True)
        if found and masked.shields:
            # 공개된 이름 안의 토막(「에렌 예거」의 「예거」)은 누출이 아니다 — 가림과 같은 방패를 건다.
            # 안 걸면 가리지도 않을 자리를 누출로 세어, 뷰를 만들 때마다 그 성을 빼라는 지적과 재번역
            # 1콜을 쓴다.
            shielded = shield_spans(translated, masked.shields)
            found = [
                s for s in found
                if outside_shields([(a, b) for _, a, b in word_spans(translated, [s])], shielded)
            ]
        found = [s for s in found if s not in bounded or _stands_as_word(translated, s, bounded[s])]
        found = [s for s in found if s not in persons or _unspaced_present(translated, s)]
        if not _restores_masks(original, translated):
            found = [s for s in found if s not in unlinked or not _anchored_in(original, anchors.get(s))]
        if found:
            found_by_source[original] = found
    if not found_by_source:
        return {}
    hit = {s for found in found_by_source.values() for s in found}
    relevant = [index for index, surfaces in watch_by_group.items() if hit & set(surfaces)]
    candidates = possible_surfaces(
        core_text, sorted({s for index in relevant for s in masked.groups[index]})
    )
    grounded = set(present_surfaces(core_text, candidates, strict=False, cased=True))
    leaking: set[str] = set()
    for index in relevant:
        group = masked.groups[index]
        if any(surface in grounded for surface in group):
            continue
        # 원천 대조는 묶음 라틴 표면에 더해 원천 대조 전용 원어 표면(정책 읽기·이어진 글로서리 원어)까지 —
        # 정책 표면 「Colossus Titan」과 원천 「Colossal Titan」처럼 철자가 달라도 원천이 부른 이름이면
        # 번역 누출이 아니다.
        # 철자 근사까지 본다(「Levi Ackerman」 대 원천 「Levi Ackermann」) — 원천이 다른 철자로 이미 부른
        # 이름을 누출로 보면 멀쩡한 번역에 사실과 다른 지적이 실리고 한국어만 [???]가 된다.
        if any(source.calls_near(name) for name in group_latin_names(masked, index)):
            continue
        leaking |= set(watch_by_group[index])
    single = (
        {display: _single_words(phrases) for display, phrases in masked.common_notations} if release else {}
    )
    leaks: dict[str, tuple[str, ...]] = {}
    for original, found in found_by_source.items():
        kept = tuple(
            dict.fromkeys(
                s
                for s in found
                if s in leaking and not (single.get(s) and _translates_source_word(single[s], original))
            )
        )
        if kept:
            leaks[original] = kept
    return leaks


_ENGLISH_WORD_RE = re.compile(r"[A-Za-z]+")


def leak_group_surfaces(masked: MaskedSurfaces | Sequence[str], surfaces: Sequence[str]) -> tuple[str, ...]:
    """남은 누출 표면 + 그 표면이 속한 묶음의 다른 비라틴 프로즈 표기(긴 표면 우선, 결정적).

    gate②는 가리기 전에 표기 일관성 교체를 건다 — 남은 표기가 알려진 변형이면 등재 표기로 바뀐다(「갑옷
    거인」→「갑주의 거인」). 찾은 표기만 가리면 바뀐 표기는 가림 목록 밖이라 이름이 그대로 게시된다. 같은
    묶음의 표기는 같은 이름이고 그 묶음은 이 뷰에서 원천 밖으로 판정됐으므로 함께 가린다.
    """
    axes = _as_masked_surfaces(masked)
    found = set(surfaces)
    prose = set(axes.prose)
    # 보통 낱말과 같은 용어 표기는 넓히지 않는다 — 같은 묶음의 고유 표기(「허식 「자색」」)가 남았다고 뷰
    # 전체의 보통 낱말(「자색 연기」)까지 지우지 않는다. 그 표기 자체가 남았으면 찾은 표면으로 들어 있다.
    common = {display for display, _ in axes.common_notations}
    out = set(found)
    for group in axes.groups:
        if found & set(group):
            out |= {s for s in group if s in prose and not is_latin_surface(s) and s not in common}
    return _ordered(out)


def group_latin_names(masked: MaskedSurfaces, index: int) -> tuple[str, ...]:
    """묶음 `index`의 라틴 표면 + 원천 대조 전용 원어 표면(중복 제거, 원형)."""
    group = masked.groups[index]
    extra = masked.source_names[index] if index < len(masked.source_names) else ()
    return tuple(dict.fromkeys([*(s for s in group if is_latin_surface(s)), *extra]))


def mentions_group_variant(text: str, masked: MaskedSurfaces, surfaces: Sequence[str]) -> bool:
    """원문 문자열에 `surfaces`(한국어 누출 표면)가 속한 묶음의 라틴 변형이 있는가 — 토큰 부분 일치 포함.

    변형 = 묶음 라틴 표면·원천 대조 전용 원어 표면의 통째 등장, 또는 그 가운데 일반어가 아닌 3자 이상
    토큰의 등장(대소문자 무시). 있으면 그 문자열의 서술형 번역은 공개 전 경계에서만 맞는 번역이라 공유
    캐시에 쓰지 않는다 — 공개 뒤 경계가 이름 없는 번역을 물려받지 않게.
    """
    wanted = set(surfaces)
    for index, group in enumerate(masked.groups):
        if not wanted & set(group):
            continue
        for name in group_latin_names(masked, index):
            tokens = name_tokens(name)
            pattern = name_pattern(name)
            if pattern is not None and pattern.search(text):
                return True
            for token in tokens:
                if len(token) >= 3 and not is_common_word(token):
                    single = surface_pattern([token])
                    if single is not None and single.search(text):
                        return True
    return False


def _ordered(surfaces: set[str]) -> tuple[str, ...]:
    """긴 표면 우선 결정적 정렬 — 짧은 표면이 긴 표면을 부분 마스킹으로 깨지 않게(기존 계약 유지)."""
    return tuple(sorted(surfaces, key=lambda s: (-len(s), s)))


def _as_masked_surfaces(value: MaskedSurfaces | Sequence[str]) -> MaskedSurfaces:
    """gate 입력 정규화 — 맨 표면 시퀀스는 **전량 프로즈 적격**으로 읽는다(과차단 방향).

    적격 분리는 `masked_name_surfaces`가 정책 출처를 봐야 낼 수 있다. 출처를 모르는 호출(테스트·
    직접 주입)이 조용히 마스킹을 잃는 것보다 전량 프로즈로 두는 편이 실패 방향에 맞다.
    """
    return value if isinstance(value, MaskedSurfaces) else MaskedSurfaces(prose=tuple(value))


def masked_name_surfaces(
    policy_rows: Sequence[NamePolicyRow],
    boundary_n: int,
    *,
    entity_names: Sequence[EntityNameRow] = (),
    glossary_rows: Sequence[GlossaryRow] = (),
    cast_gate: CastGate | None = None,
    name_source: SourceUpto | None = None,
    cast_members: Sequence[CastNames] = (),
) -> MaskedSurfaces:
    """회차 N에서 마스킹할 표면 전체 — 정책 다표면 + union 과차단 엔티티의 KO 표시명·글로서리.

    (a) 정책 union의 마스킹 행 **다표면**(`all_surfaces` — 로스터 KO+로마자). (b) union이 마스킹하는
    엔티티(reveal_start None/>N)의 **resolve 표시명**(entity_names.surface)·**글로서리 KO**(display_ko)
    — resolve가 심는 한글 표시명이 union 과차단분(수동/자동)일 때 gate가 잡게 한다(게이팅 회귀 금지). 결정적.

    산출은 프로즈 치환 적격/구조 필드 전용 2축이다 — 로스터·자막 출처 2음절 이하 CJK 표면만
    후자로 간다. (b) 축은 분리하지 않는다: resolve 표시명·글로서리 KO는 레지스트리 엔티티의 표시명이라
    로스터 잡음 축이 아니다. 같은 표면이 두 출처에 걸치면 **프로즈 적격이 이긴다**(보수 방향).

    (b)의 연결은 엔티티 id **와 표면** 두 축이다. 글로서리 용어 행은 정책 행과 키가 다르다 —
    용어 스윕이 `{작품}:term:{표면}` 키로 행을 만들고 로스터 행은 표시명이 키라, 같은 이름이
    두 우주에 따로 산다. id로만 이으면 그 용어 행의 한국어 표기는 마스킹 우주 밖이고, 번역기는
    그 표기를 매 콜 주입받는다(프로드 실측: 「Armored Titan」 용어 행의 「갑옷 거인」이 로스터 행
    「갑주의 거인」과 갈려 번역 뷰에 그대로 났다). 그래서 글로서리·표시명 행의 원어 표면이 마스킹
    행의 표면과 매처 좌표에서 같으면 그 행의 표기도 **그 이름의 묶음**으로 들어간다 — 번역 후
    게이트의 원문 근거 판정이 그 표기를 원어 표면의 등장으로 살릴 수 있게.

    `name_source`(N 이하 원천)를 받으면 능력·전투 레지스트리 행 가운데 원천이 이미 부른 이름은 가리지
    않는다(`_sourced_registry_surfaces`). `cast_gate`는 짧은 이름 대체를 멈추는 정체 별칭의 재료다
    (`_revealed_short_names`). 둘 다 없으면 종전과 같다.

    원어가 하나도 없는 한국어 전용 묶음은 「인물 아닌 글로서리 표기 + 인」 꼴일 때 그 글로서리 원어를
    원천 대조 전용으로 얻는다(`_bridge_korean_only_groups`) — 가림 목록은 바뀌지 않는다. 그래도 원어가 없는
    묶음의 표기는 `cast_members`(출연 목록의 라틴 이름)·인물 글로서리 원어에서 문자열 닻을 얻는다
    (`_korean_anchors` — 그 이름이 이미 다른 한국어 표기를 가졌거나 여러 이름에 맞는 닻은 버린다) — 번역 누출
    검사만 쓰고 가림 목록은 바뀌지 않는다.
    """
    by_entity: dict[str, int | None] = {}
    prose: set[str] = set()
    structural: set[str] = set()
    # 이름 단위 묶음 — 번역 후 게이트가 「이 이름이 원문에 있었나」를 이름 하나로 묻게 한다.
    groups: dict[str, set[str]] = {}
    # 마스킹 행의 표면 좌표 → (행 키, 짧은 표면 필터 적용 여부). 글로서리·표시명 행을 id가 아니라
    # 표면으로 잇는 축이다 — 이어진 행의 표기는 **그 정책 행의 출처를 물려받는다**.
    masked_surface_keys: dict[str, tuple[str, bool]] = {}
    # 가리는 레지스트리 정책 행의 제 표면(물리 엔티티 → 표면) — 짧은 이름 대체의 인물 근거.
    registry_surfaces: dict[str, set[str]] = {}
    # 묶음별 원천 대조 전용 원어 표면(정책 라틴 읽기·이어진 글로서리 원어) — 번역 누출 검사의 몫.
    origins: dict[str, set[str]] = {}
    # 원천이 이미 부른 능력·전투 행 표면(행 키 → 표면 좌표) — 행의 다른 표면은 계속 가리므로, id로 이어진
    # 이름 행이 그 표면을 도로 싣지 않게 막는 재료다.
    released: dict[str, set[str]] = {}
    for row in policy_rows:
        if not row.masks_surfaces:
            # 집단·서술 지칭(사람 이름이 아니다) — 표면도, id로 이어진 표기(「조사병단」)도 가리지 않는다.
            continue
        masks = _masks_at(row.reveal_start, boundary_n)
        called = _called_surfaces(row, name_source) if masks else frozenset()
        if called is None:
            # 능력·전투 레지스트리 행의 라틴 이름을 N 이하 원천이 전부 불렀다(35~36화 「The Coordinate」) —
            # 추출 회차 전이라는 이유로 가리지 않는다. id·표면으로 이어진 한국어 표기(「좌표」)도 따라 풀린다.
            continue
        by_entity[row.name_key] = row.reveal_start
        if not masks:
            continue
        _note_masking_row(row, called, registry_surfaces, origins, released)
        filtered = row.source in _SHORT_SURFACE_FILTERED_SOURCES
        for surface in row.all_surfaces():
            if surface and surface not in called:
                groups.setdefault(row.name_key, set()).add(surface)
                masked_surface_keys.setdefault(_surface_core(surface), (row.name_key, filtered))
                (structural if filtered and _is_short_cjk(surface) else prose).add(surface)

    linked_by_surface: dict[str, tuple[str, bool]] = {}
    for entry in glossary_rows:
        for surface in (entry.surface_en, entry.display_ko):
            link = masked_surface_keys.get(_surface_core(surface)) if surface else None
            if link is not None:
                linked_by_surface.setdefault(entry.entity_id, link)

    def _masked_key(entity_id: str) -> tuple[str, bool] | None:
        """(묶음 키, 짧은 표면 필터 적용 여부) — id 연결은 엔티티 권위라 필터 없음, 표면 연결은 상속.

        id로 이어진 행의 표기는 레지스트리 엔티티의 표시명이라 로스터 잡음 축이 아니다(필터 없음 —
        위 docstring (b)). 표면으로만 이어진 행은 그 표면을 마스킹하는 **정책 행의 출처가 권위**다:
        로스터·자막 행에 이어졌으면 그 행의 2음절 이하 표면이 받는 것과 같은 대우를 받는다. 안 그러면
        로스터 이름 「포로」와 용어 행 「Captive → 포로」가 만나는 순간, 정책 행에서는 구조 필드 전용으로
        묶어 둔 그 표기가 글로서리 경유로 프로즈 축에 되살아나 보통명사 「포로」까지 가린다.
        """
        if entity_id in by_entity and _masks_at(by_entity[entity_id], boundary_n):
            return entity_id, False
        return linked_by_surface.get(entity_id)

    def _add_linked(surface: str, link: tuple[str, bool]) -> None:
        key, filtered = link
        if key in released and _surface_core(surface) in released[key]:
            return  # 원천이 이미 부른 능력·전투 이름 — 이름 행으로 도로 싣지 않는다.
        groups.setdefault(key, set()).add(surface)
        if filtered and _is_short_cjk(surface):
            structural.add(surface)
        else:
            prose.add(surface)

    for name in entity_names:
        # 이름 행은 그 이름을 가진 **물리 엔티티**의 정책 행에 잇는다 — `entity_id`는 병합 대표라,
        # 대표 키로 이으면 무리의 한 이름이 가려질 때 먼저 공개된 다른 이름까지 함께 가려지거나(과차단)
        # 대표 행이 풀린 뒤 늦은 이름의 표기가 새어 나간다.
        link = _masked_key(name.owner_id) if name.surface else None
        if link is not None:
            _add_linked(name.surface, link)
    for entry in glossary_rows:
        link = _masked_key(entry.entity_id) if entry.display_ko else None
        if link is not None:
            _add_linked(entry.display_ko, link)
            if entry.surface_en and is_latin_surface(entry.surface_en):
                origins.setdefault(link[0], set()).add(entry.surface_en)
    # 원어가 하나도 없는 한국어 전용 묶음 — 「글로서리 표기 + 접미」 꼴이면 그 원어로 원천을 대조한다.
    _bridge_korean_only_groups(groups, origins, glossary_rows)
    fallbacks, fallback_guards = _revealed_short_names(
        prose,
        structural,
        registry_surfaces,
        boundary_n=boundary_n,
        masked_keys=by_entity,
        entity_names=entity_names,
        policy_rows=policy_rows,
        glossary_rows=glossary_rows,
        groups=groups,
        cast_gate=cast_gate,
    )
    ordered_groups = sorted(groups.items())
    return MaskedSurfaces(
        prose=_ordered(prose),
        structural=_ordered(structural - prose),
        groups=tuple(_ordered(surfaces) for _, surfaces in ordered_groups),
        fallbacks=fallbacks,
        fallback_guards=fallback_guards,
        source_names=tuple(_ordered(origins.get(key, set())) for key, _ in ordered_groups),
        common_notations=_linked_common_notations(entity_names, glossary_rows, _masked_key, groups),
        person_names=_person_notations(
            policy_rows, boundary_n, entity_names, glossary_rows, _masked_key, prose
        ),
        spelling_variants=policy_spelling_variants(policy_rows, boundary_n),
        korean_anchors=_korean_anchors(
            groups,
            origins,
            prose,
            policy_rows=policy_rows,
            glossary_rows=glossary_rows,
            cast_members=cast_members,
        ),
        **dict(
            zip(
                ("shields", "shield_sources"),
                _revealed_name_shields(
                    prose,
                    structural,
                    policy_rows=policy_rows,
                    boundary_n=boundary_n,
                    by_entity=by_entity,
                    entity_names=entity_names,
                    glossary_rows=glossary_rows,
                    origin_names=[s for names in origins.values() for s in names],
                    latin_by_core=_latin_names_by_core(groups, origins, prose),
                    name_source=name_source,
                ),
                strict=True,
            )
        ),
    )


@lru_cache(maxsize=16384)
def _match_core(surface: str) -> str:
    """매처 좌표의 코어(`surface_match_core`) — 방패 판정이 같은 표면을 뷰마다 되접지 않게 기억한다."""
    return surface_match_core(surface)[1]


def _opened_term_shields(
    *,
    policy_rows: Sequence[NamePolicyRow],
    glossary_rows: Sequence[GlossaryRow],
    by_entity: Mapping[str, int | None],
    boundary_n: int,
    inner_masked: Callable[[str], list[str]],
    masked_tokens: frozenset[str],
    latin_by_core: Mapping[str, frozenset[str]],
    name_source: SourceUpto | None,
) -> tuple[set[str], set[str]]:
    """정책 행 없는 용어(원문 첫 등장 ≤ N)·공개된 가림 제외 행에서 서는 방패 표기와 그 원어(라틴 표기).

    표기 안에 든 가리는 이름마다 그 이름의 로마자가 원어 낱말의 첫머리에 있어야 하고, 한국어 표기 안에서는
    그 이름이 더 긴 낱말의 앞부분이어야 한다. 한국어 표기의 띄어쓰기만으로는 가를 수 없다 — 「카이셀린」과
    붙여 쓴 「리바이반」이 같은 모양이다. 그래서 문자 체계를 건너 묻는다: 가리는 이름(그 묶음의 라틴 표면·원어
    연결)이 원어 낱말의 첫머리에 있으면 원천이 부른 용어의 토막이고(Kaisel→Kaiselin·Kai→Kairos), 아니면
    원어에 없는 이름을 한국어 표기가 덧붙인 것이다(Levi⊄Special Operations Squad). 낱말 중간 일치는 받지
    않는다 — 짧은 로마자는 무관한 원어에 우연히 들어간다(Al·Cia⊂Special). 한국어 표기 안에서 그 이름 뒤가
    비었거나 조사·호칭·서술격뿐이면(「카이가」·「유키와」·「린네」·「리바이 반」) 방패가 아니다 — 본문의
    「이름+조사」를 용어로 읽어 그 이름이 나간다. 원어 토큰이 가리는 이름 토큰과 같은 이름이면(「Eren Kruger's
    Legacy」·「Tadera Style」↔「Ryū Tadera」·「Ackermans」) 어느 표기도 세우지 않는다. 가림 제외 행은 라틴
    표면 전부를 원어로 본다. 판정이 원어 기준이라 기계 한국어 표기가 다시 뽑혀도 원어 표기의 방패는 바뀌지
    않는다.
    """

    def _shielded(labels: Sequence[str], latin_sources: Sequence[str]) -> list[str]:
        latin = [s for s in latin_sources if s and _ANY_LATIN.search(s)]
        if not latin or any(_same_name_token(t, masked_tokens) for src in latin for t in _shield_tokens(src)):
            return []
        token_starts = [_token_start_cores(src) for src in latin]
        out: list[str] = []
        for label in labels:
            inner = inner_masked(label) if label else []
            if not inner or not all(
                any(
                    joined.startswith(name, start)
                    for name in latin_by_core.get(core, ())
                    for joined, starts in token_starts
                    for start in starts
                )
                for core in inner
            ):
                continue
            if not _ANY_LATIN.search(label) and any(_name_word_in(label, core) for core in inner):
                continue
            out.append(label)
        return out

    exempt_latin = {
        row.name_key: [s for s in row.all_surfaces() if s and _ANY_LATIN.search(s)]
        for row in policy_rows
        if not row.masks_surfaces
        and row.reveal_start is not None
        and not _masks_at(row.reveal_start, boundary_n)
    }
    revealed: set[str] = set()
    sources: set[str] = set()
    for row in policy_rows:
        latin_of_row = exempt_latin.get(row.name_key)
        if latin_of_row is not None and (opened := _shielded(row.all_surfaces(), latin_of_row)):
            revealed.update(opened)
            sources.update(latin_of_row)
    for entry in glossary_rows:
        if getattr(entry, "is_superseded", False) or entry.entity_id in by_entity or not entry.surface_en:
            continue
        first = getattr(entry, "first_episode", None)
        if entry.entity_id in exempt_latin or (
            not getattr(entry, "is_person", True)
            and first is not None
            and first <= boundary_n
            # 원천을 받으면 N 이하 원천이 그 용어를 부른 것까지 본다 — 용어 첫 등장은 추출문에서 센 회차다.
            and (name_source is None or name_source.calls(entry.surface_en))
        ):
            latin = [entry.surface_en, *exempt_latin.get(entry.entity_id, ())]
            if opened := _shielded((entry.surface_en, entry.display_ko or ""), latin):
                revealed.update(opened)
                sources.update(latin)
    return revealed, sources


def _revealed_name_shields(
    prose: set[str],
    structural: set[str],
    *,
    policy_rows: Sequence[NamePolicyRow],
    boundary_n: int,
    by_entity: Mapping[str, int | None],
    entity_names: Sequence[EntityNameRow],
    glossary_rows: Sequence[GlossaryRow],
    origin_names: Iterable[str] = (),
    latin_by_core: Mapping[str, frozenset[str]] | None = None,
    name_source: SourceUpto | None = None,
) -> tuple[tuple[str, ...], tuple[str, ...]]:
    """이 회차에 공개된 이름 가운데 가리는 표기를 토막으로 품은 것 — 가림의 방패(결정적).

    공개된 이름은 공개 회차가 N 이하인 가리는 정책 행의 표면, 그리고 그런 엔티티에 이어진 표시명·글로서리
    표기(한국어·원어)다. 공개 회차를 모르는 행(용어 등 정책 행이 없는 엔티티)은 방패가 아니다 — 방패는 가림을
    빼는 쪽이라, 공개됐다는 근거가 있는 이름만 세운다.

    판정은 문자열이 아니라 **매처 좌표**(`surface_match_core`)로 한다. 매처가 무시하는 문자만 다른 이름
    (「예거.」·「예거 」)을 다른 이름으로 세면 가리는 표기와 같은 패턴의 방패가 서서 그 표기의 가림이 전부
    풀리고, 접힘으로만 같아지는 표기(NFD 한글·매크론)는 방패를 못 얻는다. 가리는 표기와 코어가 같은 이름은
    방패가 아니다(같은 표기를 두 엔티티가 나눠 쓰면 가리는 쪽이 이긴다). 방패가 덮는 것은 프로즈 가림뿐이라
    (구조 필드는 리프 전체 일치) 토막 판정도 프로즈 표면으로만 한다.

    실측(진격거): 글로서리가 「Jaeger (physician)」(63화 공개)의 표기를 「예거」로 교정하자 1~62화 한국어
    뷰 382장에서 「에렌 예거」·「그리샤 예거」의 성이 [???]가 됐다(공개 이름 안의 토막까지 가렸다).

    정책 행이 없는 이름도 공개 근거가 있으면 방패다 — 인물이 아닌 글로서리 행은 원문이 처음 부른 회차
    (`first_episode`)가 N 이하이고(원천을 받으면 N 이하 원천이 그 용어를 부른 것까지), 가림 제외 행(집단·서술
    지칭)은 공개 회차가 N 이하일 때. 실측(나혼렙): 20화 공개 용어 「카이셀린」 안의 「카이셀」(늦게 공개되는
    이름)이 가려져 「[???]린」이 됐다. 다만 가리는 이름을 **낱말로** 품은 표기는 세우지 않는다 — 치환 축이
    표기 안에서 그 이름을 찾거나(한국어 표기에만 든 「리바이 반」·「시조 유미르」), 원어 토큰이 가리는 이름
    토큰과 같은 이름이면(철자 접기·복수형·근사 — 「Eren Kruger's Legacy」·「Ackermans」·「Tadera Style」↔
    「Ryū Tadera」) 방패가 그 인물 이름을 용어에 태워 먼저 내보낸다. 기능어(of·the)는 대조에서 뺀다 —
    가리는 표면이 많은 작품에는 거의 늘 들어 있어, 기능어 하나로 무관한 용어의 방패까지 꺼진다.
    """
    if not prose:
        return (), ()
    latin_by_core = latin_by_core or {}
    revealed: set[str] = set()
    for row in policy_rows:
        if row.masks_surfaces and not _masks_at(row.reveal_start, boundary_n):
            revealed.update(s for s in row.all_surfaces() if s)

    def _open(entity_id: str) -> bool:
        return entity_id in by_entity and not _masks_at(by_entity[entity_id], boundary_n)

    for name in entity_names:
        if name.surface and _open(name.owner_id):
            revealed.add(name.surface)
    for entry in glossary_rows:
        if _open(entry.entity_id):
            revealed.update(s for s in (entry.display_ko, entry.surface_en) if s)

    masked_cores = {_match_core(m) for m in prose | structural} - {""}
    prose_cores = {_match_core(m) for m in prose} - {""}
    # 공개 이름 코어의 부분 문자열을 가리는 코어 집합에 조회한다 — 「공개 이름 × 가리는 표기」 전수 비교는
    # 정책 수백 행 작품에서 이 함수 시간을 두 배로 늘렸다(물질화가 뷰마다 여러 번 부른다).
    lengths = sorted({len(c) for c in prose_cores})

    def _inner_masked(name: str) -> list[str]:
        """이름 코어 안에 토막으로 든 가리는 프로즈 코어(가리는 표기와 코어가 같은 이름은 빈 목록)."""
        core = _match_core(name)
        if not core or core in masked_cores:
            return []
        return [
            core[i : i + size]
            for size in lengths
            if size < len(core)
            for i in range(len(core) - size + 1)
            if core[i : i + size] in prose_cores
        ]

    # 정책 행 없는 용어·공개된 가림 제외 행 — 가리는 이름을 품은 표기만 후보라 그 표기만 따진다.
    masked_tokens = frozenset(
        token for surface in (*prose, *structural, *origin_names) for token in _shield_tokens(surface)
    )
    opened, sources = _opened_term_shields(
        policy_rows=policy_rows,
        glossary_rows=glossary_rows,
        by_entity=by_entity,
        boundary_n=boundary_n,
        inner_masked=_inner_masked,
        masked_tokens=masked_tokens,
        latin_by_core=latin_by_core,
        name_source=name_source,
    )
    revealed |= opened
    shields = _ordered({name for name in revealed if _inner_masked(name)})
    return shields, _ordered(sources) if shields else ()


# 한국어 전용 묶음을 원천 대조에 잇는 접미 — 출신(「인」) 하나. 이름에 새 정체를 보태지 않는 꼬리라, 떼어 낸
# 몸통(나라·지명 용어)의 원어를 원천이 불렀으면 이 표기도 원천이 부른 이름이다. 호칭(「씨」·「공」·「님」)은
# 싣지 않는다 — 성씨 몸통은 여러 인물이 나눠 써서(「아커만 씨」) 원천이 다른 가족을 부른 것만으로 풀린다.
_KO_DEMONYM_SUFFIX = "인"


_ANY_LATIN = re.compile(r"[A-Za-zÀ-ÖØ-öø-ÿĀ-ʯ]")


def _latin_fold(surface: str) -> str:
    """라틴 표기의 접은 코어 — 결합 부호·굽은 따옴표·대소문자·기호를 접은 영숫자열(라틴 없으면 빈 문자열)."""
    if not surface or not _ANY_LATIN.search(surface):
        return ""
    decomposed = unicodedata.normalize("NFKD", plain_apostrophes(surface))
    plain = "".join(c for c in decomposed if not unicodedata.combining(c))
    return re.sub(r"[^a-z0-9]", "", fold_variant_slug(normalize_slug(plain)))


def _token_start_cores(surface: str) -> tuple[str, tuple[int, ...]]:
    """원어의 접은 코어와 그 안의 낱말 첫머리 위치 — 로마자가 낱말 첫머리에서 맞는지 보는 재료."""
    decomposed = unicodedata.normalize("NFKD", plain_apostrophes(surface))
    plain = "".join(c for c in decomposed if not unicodedata.combining(c))
    tokens = [t for t in re.split(r"[^a-z0-9]+", fold_variant_slug(normalize_slug(plain))) if t]
    starts: list[int] = []
    offset = 0
    for token in tokens:
        starts.append(offset)
        offset += len(token)
    return "".join(tokens), tuple(starts)


_HANGUL_TAIL = re.compile(r"[가-힣]*")
# 이름 뒤에 붙을 수 있는 말의 닫힌 목록 — 조사(홑·겹)·호칭·접미·서술격 「이다」 활용의 머리.
# `one_syllable_tail_ok`의 문법과 같은 집합이다. 용어 표기의 꼬리가 이 가운데 하나의 **앞부분**이기만 해도
# 본문에서는 이름 뒤 조사가 될 수 있다(「신조」의 「조」 ⊂ 「조차」 — 본문 「신조차」).
_NAME_TAIL_WORDS: tuple[str, ...] = (
    # 홑조사·호격
    "은", "는", "이", "가", "을", "를", "의", "도", "야", "여", "아", "이여", "이야", "나", "이나",
    "든", "이든", "라도", "이라도", "요", "이요",
    # 겹칠 수 있는 조사
    "에게서", "에게", "에서", "에", "께서", "께", "한테서", "한테", "와", "과", "이랑", "랑", "하고",
    "까지", "부터", "처럼", "보다", "만큼", "만", "으로서", "으로써", "으로", "로서", "로써", "로",
    "조차", "마저", "밖에", "대로", "마냥", "쯤", "뿐",
    # 호칭·접미
    "씨", "님", "군", "양", "짱", "들", "측", "네", "답게", "다운", "다워", "스러운", "스럽게", "스러워",
    "식", "풍", "류",
    # 서술격
    "이다", "이었", "이였", "이라", "이란", "이며", "이고", "이면", "이지", "이니", "인", "임", "일",
)


def _name_word_in(label: str, core: str) -> bool:
    """한국어 표기 안에서 가리는 이름이 **이름 꼴로** 서 있는가 — 그 이름 뒤 어절 꼬리가 비었거나 조사·호칭·
    서술격뿐이거나 그런 말의 앞부분이다(「리바이 반」·「카이가」·「유키와」·「린네」·「신조」⊂「신조차」).
    꼬리가 그 밖의 음절로 이어지면(「카이셀린」의 「린」·「카이로스」의 「로스」) 더 긴 낱말의 앞부분이다."""
    spaced = surface_match_core(label)[0]
    positions = [i for i, ch in enumerate(spaced) if not ch.isspace()]
    joined = "".join(spaced[i] for i in positions)
    start = joined.find(core)
    while start >= 0:
        end = positions[start + len(core) - 1] + 1
        tail = _HANGUL_TAIL.match(spaced, end).group()
        if not tail or one_syllable_tail_ok(core, tail) or any(w.startswith(tail) for w in _NAME_TAIL_WORDS):
            return True
        start = joined.find(core, start + 1)
    return False


def _latin_names_by_core(
    groups: Mapping[str, set[str]], origins: Mapping[str, set[str]], prose: set[str]
) -> dict[str, frozenset[str]]:
    """가리는 프로즈 표면 코어 → 그 이름 묶음 로마자(라틴 표면·원어 연결)의 접은 코어.

    방패 교차 대조의 재료다(`_revealed_name_shields`).
    """
    out: dict[str, set[str]] = {}
    for key, surfaces in groups.items():
        latin = {_latin_fold(s) for s in (*surfaces, *origins.get(key, ()))} - {""}
        for surface in surfaces:
            if surface in prose and (core := _match_core(surface)):
                out.setdefault(core, set()).update(latin)
    return {core: frozenset(names) for core, names in out.items()}


def _shield_tokens(surface: str) -> frozenset[str]:
    """방패 대조용 이름 토큰 — 결합 부호·굽은 따옴표를 접은 슬러그 토큰(기능어·한 글자 제외).

    장음 부호를 떼지 않고 슬러그로 접으면 「Ryū」가 「ry」가 돼 「Ryu」와 만나지 못한다.
    """
    if not surface or not _ANY_LATIN.search(surface):
        return frozenset()
    decomposed = unicodedata.normalize("NFKD", plain_apostrophes(surface))
    plain = "".join(c for c in decomposed if not unicodedata.combining(c))
    return frozenset(
        token
        for token in fold_variant_slug(normalize_slug(plain)).split("-")
        if len(token) >= 2 and token not in FUNCTION_WORDS
    )


def _same_name_token(token: str, masked: frozenset[str]) -> bool:
    """가리는 이름 토큰과 같은 이름인가 — 접은 토큰의 정확 일치와 복수형(-s/-es)만.

    편집거리 근사는 쓰지 않는다 — 「Kaiselin」과 「Kaisel」이 같은 이름이 돼, 낱말 속 토막을 지키려는 방패가
    바로 그 경우에 서지 못한다. 철자가 갈린 성씨(「Yeager」↔「Jaeger」)는 한국어 표기의 낱말 검사가 잡는다.
    """
    if token in masked:
        return True
    return token.endswith("s") and any(len(stem) >= 3 and stem in masked for stem in (token[:-1], token[:-2]))


def _bridge_korean_only_groups(
    groups: dict[str, set[str]],
    origins: dict[str, set[str]],
    glossary_rows: Sequence[GlossaryRow],
) -> None:
    """원어가 하나도 없는 묶음에 글로서리 원어를 원천 대조 전용으로 잇는다(결정적) — 번역 누출 검사의 재료.

    한국어 위키 명단에는 병기 없는 한글 전용 행이 있다(「마레인」). 이런 묶음은 원천을 찾아볼 원어가 없어
    번역 누출 검사가 늘 「원천이 부른 적 없다」로 판정한다 — 원문 'Marleyans'를 옮긴 멀쩡한 번역이 지적·
    재번역 뒤 [???]가 됐다(진격거 59~78화 한국어 10장). 글로서리는 같은 말을 「Marleyan → 마레」로 적어
    표면 연결로도 이어지지 않는다.

    그래서 표면이 「글로서리 한국어 표기 + 인」과 같을 때만 그 행의 원어를 잇는다. 이을 수 있는 글로서리
    행은 좁다: 인물이 아닌 행(나라·지명 용어 — 「케롤라」 같은 인물 이름 뒤 「인」은 이름의 끝 음절이다),
    두 글자 이상 몸통(한 글자 몸통은 남의 이름과 우연히 맞기 쉽다), 영어 일반어가 아닌 원어(「Power」는
    원천의 보통 명사 'power'로도 불린 것이 된다). 이어지지 않은 묶음(「지배의 악마」)은 종전대로 보수
    판정이다. 원천이 몸통의 원어를 아직 부르지 않았으면 이어진 묶음도 누출로 남는다.
    """
    by_display: dict[str, set[str]] = {}
    for entry in glossary_rows:
        display = (entry.display_ko or "").strip()
        english = entry.surface_en or ""
        if (
            len(display) >= 2
            and not getattr(entry, "is_person", True)
            and is_latin_surface(english)
            and not is_common_word(english)
        ):
            by_display.setdefault(display, set()).add(english)
    by_token = _origin_tokens_by_display_token(glossary_rows)
    if not by_display and not by_token:
        return
    for key, surfaces in groups.items():
        if origins.get(key) or any(is_latin_surface(s) for s in surfaces):
            continue
        linked: list[set[str]] = []
        for surface in surfaces:
            body = _demonym_body(surface)
            if body in by_display:
                linked.append(by_display[body])
            elif (token := _titled_body(surface)) in by_token:
                linked.append(by_token[token])
            else:
                break
        # 묶음의 표면이 **전부** 이어질 때만 — 원천 대조는 묶음 단위라, 한 표면만 이어도 같은 묶음의 다른
        # 표면까지 원천이 몸통을 부른 것으로 풀린다.
        if linked and len(linked) == len(surfaces):
            for names in linked:
                origins.setdefault(key, set()).update(names)


# 명단 표기에 이름과 띄어 붙는 직함 — 떼고 남은 몸통으로 글로서리 표기를 찾는다(「다흐 백작」→「다흐」).
_KO_TITLE_TOKENS = frozenset(
    {
        "백작", "공작", "후작", "남작", "자작", "영주", "현자", "왕", "여왕", "왕자", "공주", "황제", "황후",
        "기사", "장군", "대장", "단장", "사제", "주교", "교주", "박사", "선생", "마법사", "대마법사",
    }
)


def _titled_body(surface: str) -> str:
    """직함을 뗀 몸통 낱말 하나(두 글자 이상) — 「다흐 백작」→「다흐」, 「에비히」→「에비히」. 없으면 ""."""
    tokens = [t for t in surface.split() if t not in _KO_TITLE_TOKENS]
    return tokens[0] if len(tokens) == 1 and len(tokens[0]) >= 2 else ""


def _origin_tokens_by_display_token(glossary_rows: Sequence[GlossaryRow]) -> dict[str, set[str]]:
    """글로서리 한국어 표기의 낱말 → 그 낱말이 옮긴 원어 토큰들(원천 대조 전용, 결정적).

    한국어 위키 명단은 이름만 적고(「에비히」·「다흐 백작」) 글로서리는 직함까지 함께 옮긴다(「Ewig the Sage
    → 현자 에비히」·「Graf Dach → 그라프 다흐」). 표기가 통째로 같지 않아 표면 연결이 안 붙고, 그래서 원문이
    「Ewig」를 불러도 번역의 「에비히」가 원천 밖 이름으로 잡혀 한국어 뷰만 [???]가 됐다(운영 프리렌). 표기가
    두 낱말 이상인 행에서 낱말마다 원어 토큰을 잇는다 — 원어 토큰은 영어 일반어가 아니고(「Sage」 제외),
    표기의 **다른 낱말**과 발음이 맞지 않는 것(「Graf」는 「그라프」와 맞으니 「다흐」에는 잇지 않는다)이다.
    """
    out: dict[str, set[str]] = {}
    for entry in glossary_rows:
        display_tokens = (entry.display_ko or "").split()
        english = entry.surface_en or ""
        if len(display_tokens) < 2 or not is_latin_surface(english):
            continue
        names = [t for t in content_tokens(english) if not is_common_word(t)]
        for token in display_tokens:
            if len(token) < 2 or token in _KO_TITLE_TOKENS:
                continue
            others = [o for o in display_tokens if o != token]
            kept = {n for n in names if not any(matches_phonetically(o, n) for o in others)}
            # 남는 원어가 **하나**일 때만 — 대결·사건 행(「… 유지·나나미 VS 마히토」)은 남는 원어가 여럿이라
            # 어느 것이 이 낱말의 원어인지 모른다. 엉뚱한 원어(Yuji)를 이으면 원천이 그 이름을 부른 것만으로
            # 숨은 이름이 풀린다.
            if len(kept) == 1:
                out.setdefault(token, set()).update(kept)
    return out


def _demonym_body(surface: str) -> str:
    """「몸통 + 인」 표면의 몸통 — 그 꼴이 아니면 빈 문자열."""
    text = surface.strip()
    if len(text) > 1 and text.endswith(_KO_DEMONYM_SUFFIX):
        return text[: -len(_KO_DEMONYM_SUFFIX)].rstrip()
    return ""


# 원천 대조로 가림을 푸는 레지스트리 종류 — 사람 이름이 아닌 능력·전투 행만. 인물 행·로스터·자막 행은
# 공개 회차가 스포일러 판정 축이라 원천 등장만으로 풀지 않는다.
_SOURCE_UNMASKED_KINDS = frozenset({"ability", "battle"})


def _note_masking_row(
    row: NamePolicyRow,
    called: frozenset[str],
    registry_surfaces: dict[str, set[str]],
    origins: dict[str, set[str]],
    released: dict[str, set[str]],
) -> None:
    """가리는 정책 행 하나의 곁가지 기록 — 짧은 이름 대체의 인물 근거·원천 대조 원어·풀린 표면."""
    if called:
        # 표면 일부만 불렸다(병합으로 별칭이 여럿 붙은 행) — 불린 표면만 풀고 나머지·한국어 표기는 가린다.
        released[row.name_key] = {_surface_core(s) for s in called}
    if row.source == NameSource.REGISTRY:
        registry_surfaces.setdefault(row.name_key, set()).update(
            s for s in row.all_surfaces() if s and s not in called
        )
    origins.setdefault(row.name_key, set()).update(
        r for r in row.readings if r and is_latin_surface(r) and r not in called
    )


def _called_surfaces(row: NamePolicyRow, source: SourceUpto | None) -> frozenset[str] | None:
    """가림 행 하나에서 원천이 이미 부른 표면 — None이면 행 전체를 풀고, 빈 집합이면 종전대로 가린다.

    행의 라틴 표면이 전부 불렸을 때만 행째 푼다. 일부만 불렸으면 그 표면만 푼다 — 병합으로 별칭이 여럿
    붙은 행에서 원천이 한 별칭만 불렀다고 원천에 없는 다른 별칭까지 드러내지 않는다.

    사람이 공개 회차를 고정한 행(근거 `manual`)은 풀지 않는다 — 원천이 그 이름을 먼저 불렀어도 어드민이 공개를
    늦춘 판정이 앞선다.
    """
    if source is None or row.reveal_basis == BASIS_MANUAL:
        return frozenset()
    called = _sourced_registry_surfaces(row, source)
    if called and called >= {s for s in row.all_surfaces() if s and is_latin_surface(plain_apostrophes(s))}:
        return None
    return called


def _sourced_registry_surfaces(row: NamePolicyRow, source: SourceUpto) -> frozenset[str]:
    """능력·전투 레지스트리 행의 라틴 표면 가운데 N 이하 원천이 **이름으로** 부른 것(결정적).

    통째 등장만 센다 — 「Colossal Titan intense heat release」의 몸통 「Colossal Titan」은 다른 이름이라,
    원천이 거인 이름을 불렀다고 능력명까지 불린 것이 아니다. 기능어를 뺀 내용 토큰이 하나뿐인 이름
    (「The Coordinate」·「Resonance」·「Hardening」)은 대소문자를 보존한 원천에서 문장 첫머리가 아닌 대문자
    등장이나 따옴표 안 등장이 있어야 한다 — 보통명사 「a strange resonance」는 기술명을 부른 것이 아니다.
    일반어 사전 등재 여부는 보지 않는다(사전이 「coordinate」를 일반어로 모른다 — 모든 한 낱말 명칭에 건다).
    판정은 말뭉치가 표면별 첫 회차로 기억하므로, 표면 하나의 원천 검색은 잡 전체에서 한 번이다. 이 경계에서
    가리지 않는 행(이미 공개)은 부르지 않는다(호출자가 `_masks_at`로 먼저 거른다).
    """
    if getattr(row.source, "value", row.source) != NameSource.REGISTRY.value:
        return frozenset()
    parts = row.name_key.split(":")
    if len(parts) < 3 or parts[1] not in _SOURCE_UNMASKED_KINDS:
        return frozenset()
    # 굽은 작은따옴표(「Granny’s」)는 라틴 판정 전에 접는다 — 그 글자 하나로 비라틴이 되면 원천이 이름을
    # 그대로 불러도 해제 대상에서 빠진다.
    return frozenset(
        surface
        for surface in row.all_surfaces()
        if surface and is_latin_surface(plain_apostrophes(surface)) and source.calls_as_name(surface)
    )


_NAME_TOKEN_SPLIT = re.compile(r"[\s\-‐-―−－·・.'’]+")
# 대체 이름의 최소 길이(매처 코어 글자 수) — 한 글자 이름(「닉」)은 대체하지 않는다.
_FALLBACK_MIN_CORE = 2


def _name_tokens(surface: str) -> frozenset[str]:
    folded, _ = surface_match_core(surface)
    return frozenset(t for t in _NAME_TOKEN_SPLIT.split(folded) if t)


# 명단 이름 행의 출처 — 이 행들의 정책 키가 곧 그 이름의 표시명이다(출연 목록 인물 하나의 이름 행).
_ROSTER_NAME_SOURCES = frozenset({NameSource.ROSTER.value, NameSource.SUBTITLE.value})


def promoted_name_owners(
    policy_rows: Sequence[NamePolicyRow], cast_gate: CastGate | None
) -> tuple[tuple[str, CastMember, NamePolicyRow], ...]:
    """애칭에서 본명 일치로 올라온 인물마다 (그 애칭 엔티티, 출연 목록 인물, 그 인물의 본명 명단 행) — 결정적.

    출연 대조 게이트가 애칭 별칭(「Dera」)을 「Ryuu Tadera」의 본명 일치로 올리면, 글로서리 단계는 그 인물을
    로스터와 잇지 않는다(이으면 로스터 전체 이름 행이 애칭의 1화를 물려받아 본명이 일찍 풀린다). 그래서 본명
    명단 행 「타데라 류」는 애칭 엔티티와 어떤 저장 연결도 없다. 여기서 출연 목록 본명과 라틴 표면이 같은 명단
    이름 행(명단·자막 출처, 사람 이름 행)을 **정확히 하나** 찾을 때만 잇는다 — 없거나 둘 이상이면 어느 행이
    그 사람인지 모른다. 번역 입력의 본명 표기 행(`promoted_real_name_rows`)과 공개된 짧은 이름 대체
    (`_revealed_short_names`)가 이 연결 하나를 쓴다.
    """
    if cast_gate is None:
        return ()
    out: list[tuple[str, CastMember, NamePolicyRow]] = []
    for entity_id in sorted(cast_gate.matched):
        match = cast_gate.matched[entity_id]
        if match.path != MATCH_PATH_ALIAS_PROMOTED:
            continue
        target = fold_variant_slug(match_slug(match.member.name_full))
        if not target:
            continue
        owners = {
            row.name_key: row
            for row in policy_rows
            if getattr(row.source, "value", row.source) in _ROSTER_NAME_SOURCES
            and row.masks_surfaces
            and any(
                is_latin_surface(s) and fold_variant_slug(match_slug(s)) == target for s in row.all_surfaces()
            )
        }
        if len(owners) == 1:
            out.append((entity_id, match.member, next(iter(owners.values()))))
    return tuple(out)


def _alias_slugs(member: CastMember) -> frozenset[str]:
    """출연 목록 인물의 **일반 별칭** 대조 슬러그(괄호 병기 갈라서) — 정체 별칭은 넣지 않는다."""
    return frozenset(
        slug
        for alias in member.alt_names
        for part in _alias_parts(alias)
        if (slug := fold_variant_slug(match_slug(part)))
    )


def _listed_nicknames(
    policy_rows: Sequence[NamePolicyRow],
    cast_gate: CastGate | None,
    entity_names: Sequence[EntityNameRow],
    revealed: Mapping[str, set[str]],
    masked_cores: set[str],
) -> dict[str, tuple[frozenset[str], frozenset[str]]]:
    """승격 애칭 인물마다 (가리는 본명 명단 행 표면 좌표, 그 자리에 쓸 공개된 애칭) — 결정적.

    애칭은 그 엔티티의 공개된 이름(`revealed`) 가운데 원어가 출연 목록의 **일반 별칭**과 같은 이름 행의
    원어·그 언어 표기다(「Dera」·「데라」). 정체 별칭으로 적힌 이름은 애초에 승격되지 않는다.
    """
    out: dict[str, tuple[frozenset[str], frozenset[str]]] = {}
    for entity_id, member, row in promoted_name_owners(policy_rows, cast_gate):
        cores = frozenset(_surface_core(s) for s in row.all_surfaces() if s) & masked_cores
        shown = revealed.get(entity_id, set())
        aliases = _alias_slugs(member)
        listed = frozenset(
            surface
            for name in entity_names
            if name.entity_id == entity_id and fold_variant_slug(match_slug(name.source_surface)) in aliases
            for surface in (name.surface, name.source_surface)
            if surface in shown
        )
        if cores and listed:
            out[entity_id] = (cores, listed)
    return out


def _revealed_short_names(
    prose: set[str],
    structural: set[str],
    registry_surfaces: Mapping[str, set[str]],
    *,
    boundary_n: int,
    masked_keys: Mapping[str, int | None],
    entity_names: Sequence[EntityNameRow],
    policy_rows: Sequence[NamePolicyRow] = (),
    glossary_rows: Sequence[GlossaryRow] = (),
    groups: Mapping[str, set[str]] | None = None,
    cast_gate: CastGate | None = None,
) -> tuple[tuple[tuple[str, str], ...], tuple[tuple[str, tuple[str, ...]], ...]]:
    """가린 전체 이름마다 **같은 인물의 이미 공개된 짧은 이름** — 없으면 그 표면은 대체하지 않는다.

    대체 조건 셋이 전부 서야 한다. ① 같은 인물: 가린 표면과 후보가 같은 대표 엔티티(병합 대표 id)에
    속한다. 표면을 대표 엔티티로 잇는 근거는 그 표면을 가진 이름 행·글로서리 행·레지스트리 정책 행이고,
    한 이름 묶음이 대표 엔티티 둘 이상으로 이어지면(오연결 의심) 대체하지 않는다. ② 이미 공개: 후보 이름
    행의 공개 회차 ≤ N이고, 후보 자신은 이 회차 가림 표면이 아니며 그 물리 엔티티의 정책 행도 가리지
    않는다 — 생성기가 그 짧은 이름을 직접 썼어도 게이트를 통과했을 이름만 쓴다. ③ 이름의 일부: 후보의
    토큰이 가린 표면 토큰의 진부분집합이다(성을 떼거나 이름을 떼는 방향만 — 다른 칭호·별칭은 안 된다).
    공개 회차 자체는 건드리지 않는다: 가린 전체 이름은 그대로 가림 대상이고 쓰는 것은 이미 공개된 조각이다.

    애칭에서 본명 일치로 올라온 인물(`promoted_name_owners`)은 ①·③을 출연 목록이 대신 선다. 그 인물의 본명
    명단 행(「타데라 류」 — 글로서리가 일부러 잇지 않아 이름 행·레지스트리 근거가 없다)의 표면은 그 애칭
    엔티티의 이름이고, 대체 이름은 그 엔티티의 공개된 이름 가운데 출연 목록이 그 인물의 일반 별칭으로 적은
    것(「Dera」·그 한국어 표기 「데라」)뿐이다. 애칭은 본명 낱말의 부분집합이 아니지만 출연 목록이 같은 사람의
    정체 아닌 별칭으로 적었고 이미 공개됐으니, 그 자리에 쓰면 그 이름을 직접 부른 문장과 같다. ②는 같다.

    둘째 반환값은 대체를 멈추는 정체 별칭이다(`_identity_guards`).
    """
    masked = prose | structural
    if not masked or not entity_names:
        return (), ()
    masked_cores = {_surface_core(s) for s in masked if s}
    rep_of_owner: dict[str, str] = {}
    for name in entity_names:
        rep_of_owner.setdefault(name.owner_id, name.entity_id)

    revealed: dict[str, set[str]] = {}
    for name in entity_names:
        if not name.is_person or name.reveal_episode is None or name.reveal_episode > boundary_n:
            continue
        owner = name.owner_id
        if owner in masked_keys and _masks_at(masked_keys[owner], boundary_n):
            continue
        for surface in {name.surface, name.source_surface}:
            if surface and _surface_core(surface) not in masked_cores:
                revealed.setdefault(name.entity_id, set()).add(surface)
    if not revealed:
        return (), ()
    nicknames = _listed_nicknames(policy_rows, cast_gate, entity_names, revealed, masked_cores)

    # 표면 → 대표 엔티티. 근거는 **레지스트리 권위만** 쓴다: 그 표면을 제 이름으로 가진 이름 행, 그리고
    # 그 표면을 가진 레지스트리 정책 행(물리 엔티티). 글로서리 연결·이름 묶음 전파는 쓰지 않는다 —
    # 글로서리는 LLM 판정이 다른 인물로 잇기도 하고(「Nicolo」→「닉」 실측), 그 연결로 짧은 이름을
    # 고르면 다른 인물의 이름이 가린 자리에 들어선다(「The Owl, Eren Kruger」→「The Owl, Eren」).
    reps_by_core: dict[str, set[str]] = {}
    for name in entity_names:
        for surface in {name.surface, name.source_surface}:
            core = _surface_core(surface) if surface else ""
            if core in masked_cores:
                reps_by_core.setdefault(core, set()).add(name.entity_id)
    for key, rows_surfaces in registry_surfaces.items():
        if key in rep_of_owner:
            for surface in rows_surfaces:
                reps_by_core.setdefault(_surface_core(surface), set()).add(rep_of_owner[key])
    for entity_id, (cores, _) in nicknames.items():
        for core in cores:
            reps_by_core.setdefault(core, set()).add(entity_id)

    out: list[tuple[str, str]] = []
    targets: list[tuple[str, str, str]] = []
    for surface in sorted(prose):
        reps = reps_by_core.get(_surface_core(surface), set())
        if len(reps) != 1:
            continue
        (rep,) = reps
        tokens = _name_tokens(surface)
        latin = surface_match_core(surface)[0].isascii()
        # 승격 애칭 인물의 본명 명단 행 표면이면 출연 목록이 적은 애칭도 후보다(낱말 부분집합 조건 없이).
        cores, listed = nicknames.get(rep, (frozenset(), frozenset()))
        if _surface_core(surface) not in cores:
            listed = frozenset()
        best: tuple[int, int, str] | None = None
        for candidate in revealed.get(rep, ()):
            folded, core = surface_match_core(candidate)
            if folded.isascii() != latin or len(core) < _FALLBACK_MIN_CORE:
                continue
            cand_tokens = _name_tokens(candidate)
            if not cand_tokens or not (cand_tokens < tokens or candidate in listed):
                continue
            score = (len(cand_tokens), len(core), candidate)
            if best is None or score > best:
                best = score
        if best is not None:
            out.append((surface, best[2]))
            targets.append((surface, best[2], rep))
    if not targets:
        return (), ()
    guards = _identity_guards(
        targets,
        rep_of_owner=rep_of_owner,
        entity_names=entity_names,
        policy_rows=policy_rows,
        glossary_rows=glossary_rows,
        groups=groups or {},
        cast_gate=cast_gate,
    )
    return tuple(out), guards


# 이름 토큰 비교에서 빼는 기능어 — 별칭과 본명이 이 낱말만 공유하면 같은 이름이 아니다.
_GUARD_STOP_TOKENS = frozenset({"the", "a", "an", "of", "no", "de", "von", "van"})
_PAREN_PART = re.compile(r"\(([^)]*)\)")


def _latin_tokens(surface: str) -> frozenset[str]:
    """대조용 라틴 이름 토큰(분음 부호 접기·장모음 접기, 기능어 제외) — 라틴이 아니면 빈 집합."""
    if not is_latin_surface(surface) and not surface_match_core(surface)[0].isascii():
        return frozenset()
    return frozenset(
        t
        for slug in surface_slugs(surface)
        for t in fold_variant_slug(slug).split("-")
        if t and t not in _GUARD_STOP_TOKENS
    )


def _alias_parts(alias: str) -> list[str]:
    """출연 목록 별칭 한 칸의 표면들 — 괄호 병기를 바깥·안쪽으로 가른다(「Levi Heichou (リヴァイ兵長)」)."""
    outer = re.sub(r"\s+", " ", _PAREN_PART.sub(" ", alias)).strip()
    return [p for p in (outer, *(q.strip() for q in _PAREN_PART.findall(alias))) if p]


def _is_own_name(surface: str, base: frozenset[str]) -> bool:
    """이 라틴 표면이 대상 인물 자신의 이름 표기인가 — 이름 토큰을 공유하거나, 토큰 전부가 철자 근사.

    공유 축: 「Captain Levi」·「Levi Heichou」·「Eren Jaeger」는 대상의 이름 토큰을 그대로 품어, 짧은 이름
    옆에 나와도 새로 드러나는 결합이 없다. 근사 축: 「Christa」는 본명 「Krista Lenz」의 이름 철자 변형이다.
    """
    tokens = _latin_tokens(surface)
    if not tokens or not base:
        return False
    if tokens & base:
        return True
    return all(any(near_token(t, b, loose=True) for b in base) for t in tokens)


def _identity_guards(
    targets: Sequence[tuple[str, str, str]],
    *,
    rep_of_owner: Mapping[str, str],
    entity_names: Sequence[EntityNameRow],
    policy_rows: Sequence[NamePolicyRow],
    glossary_rows: Sequence[GlossaryRow],
    groups: Mapping[str, set[str]],
    cast_gate: CastGate | None,
) -> tuple[tuple[str, tuple[str, ...]], ...]:
    """대체 대상마다 대체를 멈추는 **정체 별칭** 표면 — (가린 표면, 별칭들).

    재료는 셋이다. ① 대체 대상과 같은 대표 엔티티에 이어진 출연 목록 인물의 별칭·정체 별칭(`alt_names`·
    `alt_spoiler_names`, 괄호 병기는 갈라서). ② 레지스트리 가면↔본명 링크(`alias_of`) 너머 엔티티의 이름 —
    링크는 두 방향 모두 받는다. 등록 규약은 본명 행이 가면 엔티티를 가리키는 것이지만 거꾸로 들어온 행도
    같은 결합이다. ③ ①②의 라틴 별칭과 같은 표면을 가진 정책 행(명단 별칭 행 「짐승 거인 / Beast Titan」)의
    다른 표면·글로서리 한국어 표기·같은 원어의 이름 행 — 번역 뒤 게이트가 한국어 문장에서 보는 몫이다.

    대상 자신의 이름 표기는 빼야 한다. 리바이·히스토리아처럼 대체하려는 전체 이름이 곧 출연 목록의 정체
    별칭이면, 빼지 않은 가드가 대상 자신을 막는다. 그래서 대상 표면·같은 묶음의 다른 표기·그 원어, 출연
    목록 본명과 이름 토큰을 공유하거나 철자만 다른 별칭(「Captain Levi」·「Christa」), 대체 이름 자신은
    넣지 않는다.
    같은 대표로 병합된 엔티티의 링크도 제 이름이라 넣지 않는다.
    """
    by_rep: dict[str, list[EntityNameRow]] = {}
    for name in entity_names:
        by_rep.setdefault(name.entity_id, []).append(name)
    linked: dict[str, set[str]] = {}
    for name in entity_names:
        if not name.alias_of:
            continue
        other = rep_of_owner.get(name.alias_of, name.alias_of)
        if other == name.entity_id:
            continue
        linked.setdefault(name.entity_id, set()).add(other)
        linked.setdefault(other, set()).add(name.entity_id)
    group_of: dict[str, set[str]] = {}
    for surfaces in groups.values():
        for surface in surfaces:
            group_of.setdefault(surface, set()).update(surfaces)

    index: dict[str, set[str]] | None = None

    def _expansions() -> dict[str, set[str]]:
        # 라틴 별칭 좌표 → 같은 이름의 다른 표기(정책 행 표면·글로서리 한국어 표기·이름 행 표면).
        nonlocal index
        if index is None:
            index = {}
            for row in policy_rows:
                surfaces = [s for s in row.all_surfaces() if s]
                for surface in surfaces:
                    if is_latin_surface(surface):
                        index.setdefault(_surface_core(surface), set()).update(surfaces)
            for entry in glossary_rows:
                if entry.surface_en and entry.display_ko and is_latin_surface(entry.surface_en):
                    index.setdefault(_surface_core(entry.surface_en), set()).add(entry.display_ko)
            for name in entity_names:
                source = name.source_surface
                if source and name.surface and is_latin_surface(source):
                    index.setdefault(_surface_core(source), set()).add(name.surface)
        return index

    out: list[tuple[str, tuple[str, ...]]] = []
    for surface, fallback, rep in targets:
        own = {surface, fallback, *group_of.get(surface, ())}
        own |= {
            name.source_surface
            for name in by_rep.get(rep, ())
            if name.surface and _surface_core(name.surface) == _surface_core(surface)
        }
        base: frozenset[str] = frozenset().union(*(_latin_tokens(s) for s in own))
        match = cast_gate.match_of(rep) if cast_gate is not None else None
        if match is not None:
            base |= _latin_tokens(match.member.name_full)
        own_cores = {_surface_core(s) for s in own if s}

        found: set[str] = set()
        if match is not None:
            member = match.member
            for alias in (*member.alt_names, *member.alt_spoiler_names):
                parts = _alias_parts(alias)
                # 한 칸의 원어 병기는 바깥 표기와 같은 이름이다 — 바깥이 대상 자신이면 칸째 뺀다.
                if any(_is_own_name(p, base) or _surface_core(p) in own_cores for p in parts):
                    continue
                found.update(parts)
        for other in sorted(linked.get(rep, ())):
            for name in by_rep.get(other, ()):
                for candidate in (name.surface, name.source_surface):
                    if candidate and not _is_own_name(candidate, base):
                        found.add(candidate)
        if found:
            expansions = _expansions()
            for latin in [s for s in found if is_latin_surface(s)]:
                found |= expansions.get(_surface_core(latin), set())
        guard = sorted(
            s for s in found if s and _surface_core(s) not in own_cores and not _is_own_name(s, base)
        )
        if guard:
            out.append((surface, tuple(guard)))
    return tuple(out)


def _common_word_notation(display: str, surface_en: str, is_person: bool) -> tuple[str, ...]:
    """인물 아닌 행의 비라틴 표기가 **영어 일반어만으로 된 명칭의 번역**이면 그 내용 낱말들, 아니면 ().

    능력 「Miracles」의 한국어 표기 「기적」은 원문 「a miracle」의 정확한 번역과 같다. 번역 누출 검사가 이
    표기를 원천 밖 이름으로 보면 멀쩡한 번역을 재번역하고, 남으면 「[???]적으로 살아남았다」가 된다(운영
    주술회전). 판정은 기존 영어 사전이다(`content_tokens` + `is_common_word`). 인물 이름은 일반어와 겹쳐도
    (「Hope」) 대상이 아니다.
    """
    if is_person or not display or not surface_en or is_latin_surface(display):
        return ()
    tokens = content_tokens(surface_en)
    return tuple(tokens) if tokens and all(is_common_word(t) for t in tokens) else ()


def _linked_common_notations(
    entity_names, glossary_rows, masked_key, groups
) -> tuple[tuple[str, tuple[tuple[str, ...], ...]], ...]:
    """가리는 묶음에 실린 비라틴 표기 가운데 보통 낱말과 같은 용어 표기 — (표기, 옮긴 영어 명칭들의 내용
    낱말), 결정적. 한 표기가 여러 명칭의 번역일 수 있다(「Miracle」·「Miracles」 → 「기적」)."""
    out: dict[str, set[tuple[str, ...]]] = {}
    linked = [
        *((name.owner_id, name.surface, name.source_surface, name.is_person) for name in entity_names),
        *((entry.entity_id, entry.display_ko, entry.surface_en, entry.is_person) for entry in glossary_rows),
    ]
    for owner, display, surface_en, is_person in linked:
        link = masked_key(owner) if display else None
        words = _common_word_notation(display, surface_en, is_person) if link is not None else ()
        if words and display in groups.get(link[0], ()):
            out.setdefault(display, set()).add(words)
    return tuple((display, tuple(sorted(phrases))) for display, phrases in sorted(out.items()))


def _person_notations(
    policy_rows, boundary_n, entity_names, glossary_rows, masked_key, prose
) -> tuple[str, ...]:
    """이 경계에서 가리는 프로즈 표기 가운데 **사람 이름**인 것(용어 행에도 실린 표기는 뺀다), 결정적.

    인물 판정은 행의 출처로 한다 — 레지스트리 행은 키의 종류가 인물(character)일 때, 명단·자막 행은 인물
    목록에서 온 이름이라 늘 사람 이름이다. 글로서리·표시명 행은 행의 인물 여부를 따른다.
    """
    persons: set[str] = set()
    terms: set[str] = set()
    for row in policy_rows:
        if not row.masks_surfaces or not _masks_at(row.reveal_start, boundary_n):
            continue
        notations = {s for s in row.all_surfaces() if s and not is_latin_surface(s)}
        (persons if _policy_row_is_person(row) else terms).update(notations)
    linked = [
        *((name.owner_id, name.surface, name.is_person) for name in entity_names),
        *((entry.entity_id, entry.display_ko, entry.is_person) for entry in glossary_rows),
    ]
    for owner, display, is_person in linked:
        if display and not is_latin_surface(display) and masked_key(owner) is not None:
            (persons if is_person else terms).add(display)
    return _ordered({s for s in persons - terms if s in prose})


def _policy_row_is_person(row: NamePolicyRow) -> bool:
    """정책 행이 사람 이름 행인가 — 레지스트리는 키의 종류(`{작품}:character:{슬러그}`), 명단·자막은 늘
    사람."""
    if getattr(row.source, "value", row.source) != NameSource.REGISTRY.value:
        return True
    parts = row.name_key.split(":")
    return len(parts) < 3 or parts[1] == "character"


# 한국어 전용 표기의 「소유자의 꼬리」 꼴 — 「의」 앞까지가 소유자다(「그리드의 부하」).
_KO_POSSESSIVE = "의"
# 소유자 닻을 받는 꼬리 — 사람 사이 소속·동행을 뜻하는 낱말뿐이다. 소유자 닻은 원문이 소유자를 소유격으로
# 부르기만 하면 표기 전체를 풀기 때문에, 꼬리가 고유 명칭인 용어형(「유미르의 백성」·「짐승의 거인」·
# 「지배의 악마」)은 원문의 「Ymir's」에 번역이 세계 지식으로 그 명칭을 붙여 써도 풀린다. 혈연(「아들」·
# 「딸」)도 받지 않는다 — 누구의 자식인지가 그 자체로 반전인 일이 많다.
_KO_RELATION_TAILS = frozenset(
    {"부하", "수하", "부관", "측근", "심복", "호위", "동료", "일행", "부대", "일당", "패거리", "무리", "졸개"}
)
_HANGUL_TOKEN_RE = re.compile(r"[가-힣]+")
_HANGUL_RE = re.compile(r"[가-힣]")
# 한국어 표기의 낱말 경계 — 공백과 가운뎃점.
_KO_WORD_SPLIT = re.compile(r"[\s·・]+")
# 원문에서 소유자 닻 곁에 와야 하는 영어 소속·동행 낱말 — 한국어 꼬리(부하·부관·호위·동료·부대·일당·무리
# 등)를 옮길 때 번역이 쓰는 말이다. 소유격·「of」가 이 낱말과 이어지지 않은 문자열(「Greed's plan fails」)은
# 소유자를 불렀을 뿐 그 무리를 부른 것이 아니라서, 번역이 세계 지식으로 「그리드의 부하」를 써 넣어도
# 풀리지 않게 한다. 사람 사이 관계로만 쓰이는 낱말은 소유격·「of」와 사이에 낱말 몇 개가 끼어도 받는다.
_EN_RELATION_WORDS = (
    r"subordinates?|underlings?|minions?|henchm[ae]n|lackeys?|men|aides?|adjutants?|bodyguards?"
    r"|retainers?|servants?|confidants?|comrades?|companions?|colleagues?|followers?|entourage|cohorts?"
    r"|right-hand"
)
# 동사나 일반 명사로 흔한 무리 낱말 — 소유격 바로 뒤나 「of」 바로 앞에 붙을 때만 받는다(「Greed's guards」·
# 「the army of Greed」). 사이에 낱말이 끼면 그 낱말이 문장의 주어가 되고 무리 낱말이 동사나 다른 무리를
# 가리키는 일이 흔하다(「Greed's chimeras guard the bar.」·「Greed's attack scatters the army.」).
_EN_GROUP_WORDS = (
    r"guards?|escorts?|associates?|ally|allies|units?|squads?|troops?|forces|army|armies|gangs?|crews?"
    r"|bands?|groups?|party|parties|teams?"
)
# 소유격·「of」와 관계 낱말 사이에 끼어도 되는 낱말 수(「Greed's loyal chimera subordinates」).
_RELATION_GAP_WORDS = 2
# 닻 구간 메모의 작품 수 — 라틴 이름 목록(출연 목록·인물 글로서리) 하나가 작품·레인 하나다.
_ANCHOR_MEMO_WORKS = 32


def _unlinked_korean_surfaces(
    masked: MaskedSurfaces, watch_by_group: Mapping[int, Sequence[str]]
) -> frozenset[str]:
    """원어가 하나도 없는 묶음에만 속한 감시 표면 — 원천에 물어볼 이름이 없는 한국어 전용 표기.

    원어 있는 묶음에도 속한 표면은 뺀다 — 그 묶음은 종전대로 원천 대조가 판정한다.
    """
    unlinked: set[str] = set()
    linked: set[str] = set()
    for index, surfaces in watch_by_group.items():
        (linked if group_latin_names(masked, index) else unlinked).update(surfaces)
    return frozenset(unlinked - linked)


def _anchored_in(original: str, anchors: tuple[tuple[str, ...], tuple[str, ...]] | None) -> bool:
    """번역 원문 문자열이 한국어 전용 표기의 닻을 부르는가 — 이름 닻은 이름 꼴(대소문자 그대로·낱말
    경계)로, 소유자 닻은 소유격(「Greed's」)이나 「of」 뒤(「of Greed」)로 부르되 몇 낱말 안에 영어 소속·동행
    낱말이 붙어야 한다(「Greed's subordinate」·「a subordinate of Greed」 — 흔한 무리 낱말은 바로 붙어야:
    「Greed's guards」). 소문자 보통 낱말(「a raven」)은 이름이 아니다."""
    if not anchors:
        return False
    names, owners = anchors
    if any(_name_pattern(name).search(original) for name in names):
        return True
    return any(_owner_pattern(owner).search(original) for owner in owners)


def _restores_masks(original: str, translated: str) -> bool:
    """번역이 원문의 가림 토큰을 덜 옮겼는가 — 원문에 [???]가 있는데 번역에 그보다 적게 남았으면 번역기가
    가린 이름을 되살렸을 수 있다(토큰을 다른 꼴로 바꿔 적은 것도 같이 센다 — 그쪽으로 틀려도 가림이 남을
    뿐이다)."""
    masks = original.count(MASK_TOKEN)
    return masks > 0 and translated.count(MASK_TOKEN) < masks


@lru_cache(maxsize=4096)
def _name_pattern(name: str) -> re.Pattern[str]:
    return re.compile(rf"(?<![A-Za-z]){re.escape(name)}(?![A-Za-z])")


@lru_cache(maxsize=4096)
def _owner_pattern(owner: str) -> re.Pattern[str]:
    body = re.escape(owner)
    relation = rf"(?i:{_EN_RELATION_WORDS})"
    group = rf"(?i:{_EN_GROUP_WORDS})"
    gap = rf"(?:[A-Za-z'’-]+\s+){{0,{_RELATION_GAP_WORDS}}}"
    forms = (
        rf"(?<![A-Za-z]){body}['’]s?\s+{gap}{relation}(?![A-Za-z])",
        rf"(?<![A-Za-z]){relation}\s+{gap}of\s+{body}(?![A-Za-z])",
        rf"(?<![A-Za-z]){body}['’]s?\s+{group}(?![A-Za-z])",
        rf"(?<![A-Za-z]){group}\s+of\s+{body}(?![A-Za-z])",
    )
    return re.compile("|".join(forms))


def _korean_anchors(
    groups: Mapping[str, set[str]],
    origins: Mapping[str, set[str]],
    prose: set[str],
    *,
    policy_rows: Sequence[NamePolicyRow],
    glossary_rows: Sequence[GlossaryRow],
    cast_members: Sequence[CastNames],
) -> tuple[tuple[str, tuple[str, ...], tuple[str, ...]], ...]:
    """원어 없는 묶음의 한국어 표기마다 문자열 닻을 찾는다(결정적) — 번역 누출 검사 전용.

    닻 후보는 출연 목록·인물 글로서리의 라틴 이름뿐이다(원문의 아무 대문자 낱말이 아니다). 원문 낱말과 직접
    맞대면 자음 골격이 우연히 같은 낱말이 너무 많다(원피스 영어 뷰 32장의 300자리 — 「마키노」↔「Man」류).
    표기가 이름 **전체**(직함 낱말 `_TITLE_TOKENS`만 뗀 것)를 토큰 대 토큰으로 옮겼을 때만 닻을 둔다
    (`transliterates_token_for_token` — 「레이븐」↔「Lieutenant General Raven」의 「Raven」, 「사카모토
    아오이」↔「Aoi Sakamoto」). 이름 일부에는 닻을 두지 않는다 — 소리만 맞은 다른 사람의 성이나 이름 하나에
    닻이 내리면(「카르가라」↔「Eren Krueger」의 「Krueger」, 「카시마」↔「Kasumi Miwa」의 「Kasumi」) 그
    인물을 부른 문자열에서 번역이 세계 지식으로 넣은 표기가 풀린다. 출연 목록의 한 낱말 별칭이 영어
    일반어(「Eyebrow」·「Waiter」·「Curse」)면 닻 재료에서 뺀다 — 문장 첫머리 대문자 보통 낱말이 이름 꼴로
    맞는다. 본명은 일반어여도 쓴다(「Raven」·「Greed」). 「소유자의 꼬리」 꼴은 꼬리가 소속·동행
    낱말(`_KO_RELATION_TAILS`)일 때만 소유자 닻을 둔다(「그리드의 부하」는 받고 「유미르의 백성」은 받지
    않는다).

    소리 대응만으로는 상관없는 인물에도 닻이 내린다(「카라스」↔「Grisha」, 「카비 브라운」↔「Gabi Braun」).
    그래서 맞은 이름을 둘 중 하나면 버린다(`_settled_windows`) — 서로 다른 라틴 이름 둘 이상에 맞았거나, 그
    이름의 낱말을 가진 이름이 이미 한국어 표기를 갖고 그 표기 낱말에 이 표기가 그 낱말로 옮긴 낱말이 없을 때
    (「Grisha Yeager」→「그리샤 예거」이니 「카라스」는 「Grisha」의 표기가 아니고, 「Gabi Braun」→「가비
    브라운」이니 「카비 브라운」의 「카비」는 「Gabi」의 표기가 아니다). 그리고 그렇게 남은 이름 닻이 다른
    한국어 전용 표기에도 남으면 둘 다 버린다(`_names_claimed_twice`). 그 이름의 한국어 표기가 없거나 이
    표기를 품으면(「Lieutenant General Raven」→「레이븐 중장」) 닻은 남는다.
    """
    material = [
        name
        for member in cast_members
        for name in member.names
        if name not in member.aliases or not _common_word_alias(name)
    ]
    person_glossary = [e.surface_en for e in glossary_rows if getattr(e, "is_person", False) and e.surface_en]
    token_lists = tuple(
        dict.fromkeys(
            core for name in (*material, *person_glossary) if name and (core := _anchor_name_core(name))
        )
    )
    if not token_lists:
        return ()
    memo = _anchor_window_memo(token_lists)
    candidates: list[tuple[str, tuple[str, ...], tuple[str, ...], tuple[str, ...], tuple[str, ...]]] = []
    for key, surfaces in sorted(groups.items()):
        if origins.get(key) or any(is_latin_surface(s) for s in surfaces):
            continue
        for surface in sorted(surfaces):
            if surface not in prose:
                continue
            tokens = tuple(surface.split())
            names = _memo_windows(memo, tokens, token_lists)
            owner_tokens: tuple[str, ...] = ()
            owners: tuple[str, ...] = ()
            if len(tokens) > 1 and tokens[-1] in _KO_RELATION_TAILS:
                owner = tokens[-2]
                if owner.endswith(_KO_POSSESSIVE) and len(owner) > len(_KO_POSSESSIVE):
                    owner_tokens = (*tokens[:-2], owner[: -len(_KO_POSSESSIVE)])
                    owners = _memo_windows(memo, owner_tokens, token_lists)
            if names or owners:
                candidates.append((surface, tokens, names, owner_tokens, owners))
    if not candidates:
        return ()
    renderings = _latin_renderings(policy_rows, glossary_rows, cast_members)
    settled = {tokens: _settled_windows(tokens, named, renderings) for _, tokens, named, _, _ in candidates}
    shared = _names_claimed_twice(settled, policy_rows, renderings)
    out: list[tuple[str, tuple[str, ...], tuple[str, ...]]] = []
    for surface, tokens, _, owner_tokens, owned in candidates:
        names = settled[tokens]
        if any(_latin_name_identity(window) in shared for window in names):
            names = ()
        owners = _settled_windows(owner_tokens, owned, renderings)
        if names or owners:
            out.append((surface, names, owners))
    return tuple(out)


@lru_cache(maxsize=_ANCHOR_MEMO_WORKS)
def _anchor_window_memo(token_lists: tuple[tuple[str, ...], ...]) -> dict[tuple[str, ...], tuple[str, ...]]:
    """라틴 이름 목록(작품·레인 하나) → 한국어 표기 낱말 → 맞은 이름. 빈 표로 시작해 `_memo_windows`가 채운다.

    뷰마다 같은 명단 표기를 같은 이름 목록과 다시 맞댄다. 짝 단위 기억(`transliterates_token_for_token`)만
    두면 명단 표기 × 이름이 그 기억 크기를 넘는 작품(원어 없는 명단 수백 행 × 출연 목록 수백 명)에서
    호출마다 짝을 처음부터 다시 맞대 뷰 한 장에 1초 가까이 걸렸다. 표기 단위로 기억하면 첫 호출 뒤에는
    표기마다 사전 조회 한 번이다.
    """
    return {}


def _memo_windows(
    memo: dict[tuple[str, ...], tuple[str, ...]],
    tokens: tuple[str, ...],
    token_lists: tuple[tuple[str, ...], ...],
) -> tuple[str, ...]:
    found = memo.get(tokens)
    if found is None:
        found = _windows_named_by(tokens, token_lists)
        memo[tokens] = found
    return found


def _windows_named_by(tokens: Sequence[str], token_lists: Sequence[tuple[str, ...]]) -> tuple[str, ...]:
    """한국어 낱말들이 토큰 대 토큰으로 옮긴 라틴 이름(직함 낱말을 뗀 이름 전체, 원형 철자, 중복 제거).

    낱말 수가 다른 이름은 닻이 되지 않는다 — 「카르가라」는 「Eren Krueger」의 「Krueger」에 닻을 두지 않는다.
    다만 이름 전체에 맞은 표기가 더 긴 이름의 이어진 일부에도 맞으면 그 일부도 함께 돌려준다. 그러면 서로
    다른 이름 둘에 맞은 표기로 세져 호출부의 모호 판정이 닻을 버린다 — 이름 전체 대응만 남기면 다른 사람
    이름의 일부와도 맞는 소리 우연(「브루노」가 「Furuno」 전체와 다른 이름의 한 낱말에 함께 맞는 경우)이
    닻으로 살아난다. 일부에만 맞은 표기는 여전히 아무것도 돌려주지 않는다.
    """
    if not tokens or not all(_HANGUL_TOKEN_RE.fullmatch(token) for token in tokens):
        return ()
    width = len(tokens)
    korean = " ".join(tokens)
    whole: list[str] = []
    partial: list[str] = []
    for words in token_lists:
        if len(words) == width:
            name = " ".join(words)
            if transliterates_token_for_token(korean, name):
                whole.append(name)
        elif len(words) > width:
            for start in range(len(words) - width + 1):
                window = " ".join(words[start : start + width])
                if transliterates_token_for_token(korean, window):
                    partial.append(window)
    if not whole:
        return ()
    return tuple(dict.fromkeys([*whole, *partial]))


def _anchor_name_core(name: str) -> tuple[str, ...]:
    """닻 재료 이름의 대조 낱말 — 끝 문장부호를 떼고 직함 낱말(`_TITLE_TOKENS`)을 뺀 것(「Lieutenant General
    Raven」→「Raven」). 직함뿐인 이름은 빈 튜플이다(닻 재료가 아니다)."""
    words = (word.strip(",.'’\"()") for word in name.split())
    return tuple(word for word in words if word and word.lower().rstrip(".") not in _TITLE_TOKENS)


def _common_word_alias(name: str) -> bool:
    """별칭이 직함을 뗀 뒤 한 낱말이고 그 낱말이 영어 일반어인가(「Eyebrow」·「Waiter」·「Curse」)."""
    core = _anchor_name_core(name)
    return len(core) == 1 and is_common_word(core[0])


def _names_claimed_twice(
    settled: Mapping[tuple[str, ...], tuple[str, ...]],
    policy_rows: Sequence[NamePolicyRow],
    renderings: Mapping[str, Sequence[frozenset[str]]],
) -> frozenset[frozenset[str]]:
    """서로 다른 한국어 전용 표기 둘 이상이 닻으로 남는 라틴 이름 — 소리 대응이 그 이름을 가려내지 못한
    것이다(「카르네」·「카이렌」이 둘 다 「Karina」). 이미 알려진 한국어 표기와 어긋나 버려질 표기는 세지
    않는다(원피스 「Rika → 리카」면 같은 골격의 「라키」·「리키」는 버려지고 「리카」만 남는다). 이번 회차에
    가리는 표기(`settled` — 표기 낱말 → 남은 이름)뿐 아니라 원어 없는 정책 행의 표기 전부를 센다 — 한쪽이 먼저
    공개됐다고 남은 쪽이 그 이름을 차지하지 않게. 나머지 표기는 남은 이름하고만 맞대므로 출연 목록 전체를
    다시 훑지 않는다. 소유자 닻은 세지 않는다(「그리드의 부하」·「그리드의 동료」는 같은 소유자를 부르는
    것이 맞다).
    """
    claims: dict[frozenset[str], set[tuple[str, ...]]] = {}
    windows: dict[frozenset[str], set[str]] = {}
    for tokens, named in settled.items():
        for window in named:
            identity = _latin_name_identity(window)
            claims.setdefault(identity, set()).add(tokens)
            windows.setdefault(identity, set()).add(window)
    if not claims:
        return frozenset()
    for row in policy_rows:
        surfaces = [s for s in row.all_surfaces() if s] if row.masks_surfaces else []
        if not surfaces or any(is_latin_surface(s) for s in surfaces):
            continue
        for surface in surfaces:
            tokens = tuple(surface.split())
            if tokens in settled or not all(_HANGUL_TOKEN_RE.fullmatch(token) for token in tokens):
                continue
            korean = " ".join(tokens)
            for identity, named in windows.items():
                if any(
                    transliterates_token_for_token(korean, window)
                    and _settled_windows(tokens, (window,), renderings)
                    for window in sorted(named)
                ):
                    claims[identity].add(tokens)
    return frozenset(identity for identity, owners in claims.items() if len(owners) > 1)


def _settled_windows(
    korean_tokens: tuple[str, ...],
    windows: tuple[str, ...],
    renderings: Mapping[str, Sequence[frozenset[str]]],
) -> tuple[str, ...]:
    """맞은 이름 가운데 닻으로 둘 것 — 서로 다른 라틴 이름 둘 이상에 맞았거나(철자 흔들림 「Yuuji」·「Yuji」와
    낱말 순서는 같은 이름으로 접는다), 이름 낱말마다 그 낱말을 가진 이름의 한국어 표기 가운데 이 표기가 그
    낱말로 옮긴 한국어 낱말을 품지 않은 것이 있으면 하나도 두지 않는다(「카비 브라운」의 「카비」는 「Gabi
    Braun → 가비 브라운」에 없다 — 성만 같다)."""
    if not windows or len({_latin_name_identity(window) for window in windows}) > 1:
        return ()
    for window in windows:
        if not any(renderings.get(_latin_word_key(word)) for word in window.split()):
            continue
        for word, korean in _aligned_words(korean_tokens, window):
            if any(korean not in rendered for rendered in renderings.get(_latin_word_key(word), ())):
                return ()
    return windows


def _aligned_words(korean_tokens: tuple[str, ...], name: str) -> tuple[tuple[str, str], ...]:
    """라틴 이름 낱말마다 그 낱말을 옮긴 한국어 낱말 — 같은 순서나 뒤집은 순서
    (`transliterates_token_for_token`과 같다). 어느 순서로도 낱말마다 맞지 않으면 한국어 낱말을 빈 문자열로
    둔다(그 낱말에 알려진 한국어 표기가 있으면 닻을 버린다)."""
    words = name.split()
    if len(words) == len(korean_tokens) == 1:
        return ((words[0], korean_tokens[0]),)
    if len(words) == len(korean_tokens):
        for order in (words, words[::-1]):
            pairs = tuple(zip(order, korean_tokens, strict=True))
            if all(transliterates_token_for_token(korean, word) for word, korean in pairs):
                return pairs
    return tuple((word, "") for word in words)


def _latin_name_identity(name: str) -> frozenset[str]:
    return frozenset(_latin_word_key(word) for word in name.split()) - {""}


@lru_cache(maxsize=16384)
def _latin_word_key(word: str) -> str:
    return spelling_key(word)


def _latin_renderings(
    policy_rows: Sequence[NamePolicyRow],
    glossary_rows: Sequence[GlossaryRow],
    cast_members: Sequence[CastNames],
) -> dict[str, list[frozenset[str]]]:
    """라틴 이름 낱말(철자 키) → 그 낱말을 품은 이름마다 이미 알려진 한국어 표기 낱말 — 닻 거르기 재료.

    표기 출처는 사람 이름 정책 행(한 행의 라틴 표면 ↔ 한글 표면 — 공개 여부와 무관하게 전부)·인물 글로서리
    (원어 ↔ 표시)·출연 목록 1인이다. 출연 목록에는 한국어가 없으므로 같은 라틴 표면이나 그 인물의 레지스트리
    키로 이어진 앞 두 출처의 표기를 쓴다. 레지스트리 키로 잇는 것은 그 키의 라틴 이름과 낱말을 나눠 가진
    이름(「Grisha Yeager」 행에 대한 별칭 「Grisha Jaeger」)뿐이다 — 낱말이 전혀 다른 별칭(「Beast Titan」)은
    다른 이름이라 본명의 표기를 물려받지 않는다.
    """
    by_ref: dict[str, list[tuple[frozenset[str], set[str]]]] = {}
    by_latin: dict[str, set[str]] = {}
    pairs: list[tuple[str, set[str]]] = []

    def note(ref: str, latin: Sequence[str], korean: set[str]) -> None:
        if not korean:
            return
        for name in latin:
            by_ref.setdefault(ref, []).append((_latin_name_identity(name), korean))
            by_latin.setdefault(name.casefold(), set()).update(korean)
            pairs.append((name, korean))

    for row in policy_rows:
        if not row.masks_surfaces or not _policy_row_is_person(row):
            continue
        surfaces = [s for s in row.all_surfaces() if s]
        note(
            row.name_key,
            [s for s in surfaces if is_latin_surface(s)],
            {w for s in surfaces if _HANGUL_RE.search(s) for w in _KO_WORD_SPLIT.split(s) if w},
        )
    for entry in glossary_rows:
        if not getattr(entry, "is_person", False) or not entry.surface_en or not entry.display_ko:
            continue
        if is_latin_surface(entry.surface_en):
            korean = {w for w in _KO_WORD_SPLIT.split(entry.display_ko) if w}
            note(entry.entity_id, [entry.surface_en], korean)
    for member in cast_members:
        linked = by_ref.get(member.entity_ref, ()) if member.entity_ref else ()
        for name in member.names:
            words = _latin_name_identity(name)
            korean = set(by_latin.get(name.casefold(), ()))
            for latin_words, rendered in linked:
                if latin_words & words:
                    korean |= rendered
            if korean:
                pairs.append((name, korean))
    index: dict[str, list[frozenset[str]]] = {}
    for name, korean in pairs:
        frozen = frozenset(korean)
        for word in name.split():
            key = _latin_word_key(word)
            if key:
                index.setdefault(key, []).append(frozen)
    return index


def _single_words(phrases: Sequence[tuple[str, ...]]) -> tuple[str, ...]:
    """한 낱말 명칭들의 그 낱말 — 「Miracles」→(Miracles,). 여러 낱말 명칭은 원문 낱말로 풀지 않는다."""
    return tuple(phrase[0] for phrase in phrases if len(phrase) == 1)


def _bounded_followers(masked: MaskedSurfaces) -> dict[str, tuple[str, ...]]:
    """보통 낱말과 같은 용어 표기 → 이름으로 볼 때 뒤에 와도 되는 음절(한 낱말 용어는 「하」·「적」 제외,
    여러 낱말 용어는 보조사·명사 음절까지)."""
    return {
        display: PLAIN_NOUN_RIGHT_PREFIXES if _single_words(phrases) else COMPOUND_NOUN_RIGHT_PREFIXES
        for display, phrases in masked.common_notations
    }


def _stands_as_word(text: str, surface: str, followers: Sequence[str]) -> bool:
    """표기가 텍스트에서 낱말로 선 자리(뒤에 한글이 없거나 `followers`로 시작)에 한 번이라도 나오는가."""
    return any(ends_as(text, end, followers) for _, _, end in word_spans(text, [surface]))


def _unspaced_present(text: str, surface: str) -> bool:
    """사람 이름 표기가 표면에 없는 공백 없이 한 번이라도 나오는가 — 「하나 미만」의 「하나 미」는 아니다."""
    return any(
        not _has_inner_space(surface, text[start:end]) for _, start, end in word_spans(text, [surface])
    )


def _has_inner_space(surface: str, matched: str) -> bool:
    """등장에 표면에 없는 공백이 끼었는가."""
    return not any(ch.isspace() for ch in surface) and any(ch.isspace() for ch in matched)


def _translates_source_word(words: Sequence[str], original: str) -> bool:
    """영어 원문 문자열이 그 일반어(굴절형·파생어 포함 — 「miracle」·「miraculously」)를 쓰는가."""
    used = set(_ENGLISH_WORD_RE.findall(original))
    return any(same_word_family(word, token) for word in words for token in used)


def _surface_core(surface: str) -> str:
    """표면의 매처 좌표(접힘·분리자 제거 코어) — 표면 동일성은 문자열이 아니라 이 좌표로 묻는다."""
    return surface_match_core(surface)[1]


def injectable_glossary(
    glossary_rows: Sequence[GlossaryRow], masked_surfaces: MaskedSurfaces | Sequence[str]
) -> tuple[GlossaryRow, ...]:
    """이 경계에서 번역기·심판에게 **일러 줘도 되는** 등재 행 — 가리는 이름의 행은 뺀다.

    번역기는 등재 표기 맵을 매 콜 강제 주입받는다. 가리는 이름의 행이 그 맵에 있으면 원문의
    `[???]` 옆에 「이 원어는 이 한국어 표기다」가 함께 실리는 셈이라, 번역기가 토큰을 그 표기로
    되살릴 재료가 된다(프로드 실측: 'Reiner transforms into the [???]'가 「갑옷 거인으로 변신한다」로
    옮겨졌다 — 원문에는 이름이 없고 주입 맵에만 있었다). 가리는 이름은 어차피 산출에 나올 수 없는
    표기라 주입에서 빼도 잃는 것이 없고, 심판도 같은 맵을 봐야 하므로 두 쪽이 이 함수 하나를 쓴다.

    번역 후 게이트의 표기 일관성 교체는 이 필터를 거치지 않는다 — 그쪽은 산출에 남은 원어를
    등재 표기로 바꾼 뒤 곧바로 가리므로, 빼든 두든 결과가 마스킹 토큰이다.
    """
    axes = _as_masked_surfaces(masked_surfaces)
    masked = {_surface_core(s) for s in axes.all_surfaces() if s}
    if not masked:
        return tuple(glossary_rows)
    # 가리는 이름의 다른 철자로 등재된 원어(「Ryu Tadera」 — 정책은 「Ryuu Tadera」)도 같은 이름이다.
    variant_keys = {key for key, _ in axes.spelling_variants}
    return tuple(
        row
        for row in glossary_rows
        if not any(
            surface and _surface_core(surface) in masked
            for surface in (row.surface_en, row.display_ko)
        )
        and not (variant_keys and row.surface_en and surface_spelling_key(row.surface_en) in variant_keys)
    )


def grounded_surfaces(
    masked_surfaces: MaskedSurfaces | Sequence[str], source_text: str
) -> MaskedSurfaces:
    """표면 목록 정규화 + 원문 근거 좁히기(`MaskedSurfaces.grounded_in`) — 호출부 편의."""
    return _as_masked_surfaces(masked_surfaces).grounded_in(source_text)


def payload_text(payload: Mapping[str, Any], *, skip_paths: frozenset[str] = frozenset()) -> str:
    """payload의 문자열 리프 전문 — 「이 이름이 원문에 있었나」를 묻는 근거 텍스트다.

    키는 담지 않는다. 필드 이름은 계약 어휘라 사람이 읽는 내용이 아니고, 담으면 이름과 우연히
    겹친 필드명이 근거로 둔갑한다.
    """
    parts: list[str] = []

    def _collect(text: str) -> tuple[str, bool]:
        parts.append(text)
        return text, False

    walk_strings(dict(payload), _collect, skip_paths=skip_paths)
    return "\n".join(parts)


def walk_strings(
    value: Any, transform, *, skip_paths: frozenset[str] = frozenset()
) -> tuple[Any, bool]:
    """payload(dict/list/str)의 모든 문자열 리프에 transform 적용. (변환값, 변경여부) 반환.

    transform(str) -> (str, changed). 진단 필드가 아니라 렌더 문자열 전수에 게이트를 건다(사용자에게 닿는 모든
    바이트가 게이팅 대상).

    `skip_paths`에 걸린 문자열은 transform을 **거치지 않고** 원값으로 남는다. 경로는 점 표기이며
    배열은 경로를 늘리지 않는다(`characters.relations.characterName`) — 항목이 몇 번째인지는 그
    필드가 코드 소유인지와 무관하다. 값 모양이 아니라 필드로 판별해야 하는 값(열거·기계 형식)의
    자리이고, 기본값이 빈 집합이라 마스킹 게이트는 예전처럼 전수를 훑는다.
    """
    return _walk_strings(value, transform, skip_paths, "")


def _walk_strings(
    value: Any, transform, skip_paths: frozenset[str], path: str
) -> tuple[Any, bool]:
    if isinstance(value, str):
        if path in skip_paths:
            return value, False
        new, changed = transform(value)
        return new, changed
    if isinstance(value, dict):
        out: dict[str, Any] = {}
        any_changed = False
        for k, v in value.items():
            nv, changed = _walk_strings(v, transform, skip_paths, f"{path}.{k}" if path else k)
            out[k] = nv
            any_changed = any_changed or changed
        return out, any_changed
    if isinstance(value, list):
        out_list = []
        any_changed = False
        for item in value:
            nv, changed = _walk_strings(item, transform, skip_paths, path)
            out_list.append(nv)
            any_changed = any_changed or changed
        return out_list, any_changed
    return value, False


def count_mask_tokens(value: Any) -> int:
    """payload에 남은 마스킹 토큰 총 개수 — 뷰 행 관측 스탬프의 「마스킹 건수」.

    게시본(gate②·프로젝션 이후)의 문자열 리프를 전수 세므로 검수 화면이 보는 수와 같다 — 게이트가
    몇 번 발동했는지가 아니라 **사용자가 실제로 볼 `[???]`가 몇 개인지**가 과차단 실측이다.
    """
    if isinstance(value, str):
        return value.count(MASK_TOKEN)
    if isinstance(value, dict):
        return sum(count_mask_tokens(v) for v in value.values())
    if isinstance(value, list):
        return sum(count_mask_tokens(v) for v in value)
    return 0


def _mask_leaf(
    text: str, axes: MaskedSurfaces, context: str | None = None
) -> tuple[str, list[str]]:
    """한 문자열 리프에 마스킹 2축 적용 — 구조 필드 전체 일치 우선, 그다음 프로즈 치환.

    전체 일치가 걸리면 리프가 통째로 마스킹 토큰이 되므로 프로즈 축을 더 걸 것이 남지 않는다.
    `context`는 정체 별칭 가드가 보는 범위(리프를 담은 가장 가까운 객체의 문자열 전부)다. 없으면 리프 자신.
    """
    new, exact = mask_exact(text, axes.structural)
    if exact:
        return new, exact
    prose = axes.prose
    fallbacks = dict(axes.fallbacks)
    guards = dict(axes.fallback_guards)
    # 철자 변형 — 본문이 정책 표면과 다른 철자로 부른 구간을 그 표면처럼 가린다. 공개된 짧은 이름 대체와
    # 정체 별칭 가드도 그 표면의 것을 물려받는다(같은 이름이다).
    for variant, surface in spelling_variant_hits(text, axes.spelling_variants):
        prose = (*prose, variant)
        if surface in fallbacks:
            fallbacks[variant] = fallbacks[surface]
        if surface in guards:
            guards[variant] = guards[surface]
    if not fallbacks:
        text, masked = mask_text(text, list(prose), shields=axes.shields)
    else:
        text, masked = _mask_with_fallback(
            text, prose, fallbacks, guards, context=context, shields=axes.shields
        )
    if not axes.residual:
        return text, masked
    # 번역 누출 잔존 — 치환 축이 남긴 자리를 낱말 축으로 마저 가린다(이미 가린 자리는 토큰이라 안 잡힌다).
    text, residual = mask_word_text(
        text,
        axes.residual,
        bounded=_bounded_followers(axes),
        unspaced=frozenset(axes.person_names),
        shields=axes.shields,
    )
    return text, [*masked, *(s for s in residual if s not in masked)]


def _object_text(value: Any, skip_paths: frozenset[str], path: str) -> str:
    """객체 하나(하위 포함)의 게이트 대상 문자열을 이은 것 — 정체 별칭 가드의 판정 범위."""
    parts: list[str] = []

    def _collect(text: str) -> tuple[str, bool]:
        parts.append(text)
        return text, False

    _walk_strings(value, _collect, skip_paths, path)
    return "\n".join(parts)


def _walk_with_context(
    value: Any,
    transform,
    skip_paths: frozenset[str],
    path: str = "",
    context: str | None = None,
    *,
    depth: int = 0,
    fresh: bool = True,
) -> tuple[Any, bool]:
    """`walk_strings`와 같은 순회에 리프마다 **그 리프가 속한 항목의 문자열**을 함께 넘긴다.

    범위는 **항목 객체**다 — 뷰 본문 아래 첫 객체(전투 1건·인물 노드 1개·사건 1건)가 범위를 세우고, 그 안의
    하위 객체(진영·관계 목록)는 새 범위를 만들지 않고 항목 범위를 물려받는다. 그래서 진영 이름 「Beast
    Titan」과 구성원 「Zeke Yeager」, 노드 이름과 관계 설명이 한 범위에서 결합으로 읽힌다. 뷰 본문 직계
    문자열(요약문 등)은 본문 전체가 범위다(넓게 잡는 쪽이 가림을 남기는 쪽이다). 배열은 범위를 만들지
    않는다. 기계 필드(`skip_paths`)는 범위 문자열에도 넣지 않는다.
    """
    if isinstance(value, str):
        if path in skip_paths:
            return value, False
        return transform(value, context)
    if isinstance(value, dict):
        if fresh:
            context = _object_text(value, skip_paths, path)
        out: dict[str, Any] = {}
        any_changed = False
        for k, v in value.items():
            nv, changed = _walk_with_context(
                v,
                transform,
                skip_paths,
                f"{path}.{k}" if path else k,
                context,
                depth=depth + 1,
                # 본문 루트 아래 객체는 저마다 항목 범위를 세운다. 항목 아래 객체는 물려받는다.
                fresh=depth == 0,
            )
            out[k] = nv
            any_changed = any_changed or changed
        return out, any_changed
    if isinstance(value, list):
        out_list = []
        any_changed = False
        for item in value:
            nv, changed = _walk_with_context(
                item, transform, skip_paths, path, context, depth=depth, fresh=fresh
            )
            out_list.append(nv)
            any_changed = any_changed or changed
        return out_list, any_changed
    return value, False


def _walk_gate(payload: Mapping[str, Any], axes: MaskedSurfaces, transform, skip_paths: frozenset[str]):
    """게이트 순회 — 정체 별칭 가드가 있을 때만 객체 범위를 계산한다(없으면 종전 순회 그대로)."""
    if axes.fallbacks and axes.fallback_guards:
        return _walk_with_context(dict(payload), transform, skip_paths)
    return walk_strings(dict(payload), lambda text: transform(text, None), skip_paths=skip_paths)


_LATIN_TOKEN_SPLIT = re.compile(r"[\s\-‐-―−－·・]+")


def _mask_with_fallback(
    text: str,
    surfaces: Sequence[str],
    fallbacks: Mapping[str, str],
    guards: Mapping[str, Sequence[str]] | None = None,
    *,
    context: str | None = None,
    shields: Sequence[str] = (),
) -> tuple[str, list[str]]:
    """`mask_text`와 같은 구간을 치환하되, 공개된 짧은 이름이 있는 표면은 그 이름으로 바꾼다.

    구간이 표면 하나의 온전한 등장일 때만 대체한다. 병렬 구문 규칙이 앞 토큰만 잡은 구간은 그 토큰이
    대체 이름 자체일 때 원문을 그대로 두고(이미 공개된 이름이다), 아니면 마스킹 토큰이다. 여러 표면이
    겹친 구간도 마스킹 토큰이다. 한국어 대체는 뒤 조사를 새 이름의 받침에 맞춘다. 가드 범위(`context`,
    없으면 이 리프)에 그 인물의 정체 별칭(`guards`)이 함께 나오면 그 표면은 대체하지 않는다.
    """
    spans = mask_spans(text, surfaces, shields=shields)
    if not spans:
        return text, []
    guards = guards or {}
    scope = text if context is None else context
    # 가드 판정은 이 리프에 실제로 나온 대체 대상만, 범위·가드 짝마다 한 번만 한다(형제 리프가 같은 범위를
    # 공유하므로 범위를 리프마다 다시 접지 않는다).
    blocked = {
        surface
        for surface, _, _ in spans
        if surface in fallbacks and guards.get(surface) and _guard_present(scope, tuple(guards[surface]))
    }
    matched = list(dict.fromkeys(surface for surface, _, _ in spans))
    out = text
    for start, end in sorted(merge_spans([(s, e) for _, s, e in spans]), key=lambda r: -r[0]):
        inside = {surface for surface, s, e in spans if s >= start and e <= end}
        exact = [surface for surface, s, e in spans if s == start and e == end]
        replacement = MASK_TOKEN
        if len(inside) == 1 and exact and exact[0] in fallbacks and exact[0] not in blocked:
            replacement = _fallback_for(text[start:end], exact[0], fallbacks[exact[0]])
        tail = out[end:]
        if replacement != MASK_TOKEN and _HANGUL_ANY.search(replacement):
            tail = _refit_leading_particle(tail, replacement)
        out = out[:start] + replacement + tail
    return out, matched



@lru_cache(maxsize=4096)
def _guard_present(scope: str, guards: tuple[str, ...]) -> bool:
    """범위 문자열에 정체 별칭 가운데 하나라도 이름 꼴로 나오는가(범위·가드 짝마다 기억)."""
    return bool(present_surfaces(scope, list(guards), strict=False, cased=True))


def _fallback_for(original: str, surface: str, fallback: str) -> str:
    """한 구간의 대체 문자열 — 온전한 등장은 대체 이름(+소유격), 앞 토큰만 잡힌 구간은 원문 또는 토큰."""
    folded_surface, _ = surface_match_core(surface)
    if not folded_surface.isascii():
        return fallback
    possessive = ""
    body = original
    for suffix in ("'s", "’s"):
        if original.endswith(suffix) and not surface.endswith(suffix):
            possessive, body = suffix, original[: -len(suffix)]
            break
    orig_tokens = [t for t in _LATIN_TOKEN_SPLIT.split(surface_match_core(body)[0]) if t]
    surface_tokens = [t for t in _LATIN_TOKEN_SPLIT.split(folded_surface) if t]
    if len(orig_tokens) < len(surface_tokens):
        # 병렬 구문의 앞 토큰만 잡힌 구간 — 그 토큰이 곧 공개된 이름이면 원문 그대로 둔다.
        same = surface_match_core(body)[1] == surface_match_core(fallback)[1]
        return original if same else MASK_TOKEN
    return fallback + possessive


def _refit_leading_particle(tail: str, word: str) -> str:
    """대체 이름 바로 뒤 조사를 그 이름의 받침에 맞춘다(「아커만은」→「리바이는」)."""
    match = _LEADING_PARTICLE.match(tail)
    if match is None:
        return tail
    close, particle = match.group("close") or "", match.group("particle")
    return close + _refit_particle(particle, word) + tail[match.end() :]


@dataclass(frozen=True)
class Gate1Result:
    """gate① 산출 — 번역 전 마스킹된 payload + 통과 여부."""

    payload: Mapping[str, Any]
    passed: bool
    masked_surfaces: tuple[str, ...] = ()


def apply_gate1(
    payload: Mapping[str, Any],
    *,
    masked_surfaces: MaskedSurfaces | Sequence[str],
    skip_paths: frozenset[str] = frozenset(),
) -> Gate1Result:
    """gate① — 미래 이름 접힘-인식 결정적 마스킹(번역 전). 항상 통과(결정적 처리 완료).

    `masked_surfaces` = `masked_name_surfaces(...)` 산출(정책 다표면 + 엔티티 KO). 스포일러 원문이
    번역기에 유입되기 전 차단. 마스킹은 payload 문자열 전수에 NFKD 매처로 적용(사용자에게 닿는 모든 바이트가
    게이팅 대상·게이팅 회귀 금지).

    `masked_surfaces`가 2축(`MaskedSurfaces`)이면 프로즈 치환·구조 필드 전체 일치가 갈리고,
    맨 시퀀스면 전량 프로즈 적격으로 읽는다(`_as_masked_surfaces` — 과차단 방향).
    """
    axes = _as_masked_surfaces(masked_surfaces)
    all_masked: list[str] = []

    def _transform(text: str, context: str | None) -> tuple[str, bool]:
        new, masked = _mask_leaf(text, axes, context)
        all_masked.extend(masked)
        return new, bool(masked)

    gated, _ = _walk_gate(payload, axes, _transform, skip_paths)
    return Gate1Result(payload=gated, passed=True, masked_surfaces=tuple(dict.fromkeys(all_masked)))


@dataclass(frozen=True)
class Gate2Result:
    """gate② 산출 — 재검사·표기 일관성 후 payload + 마스킹 폴백 발생 여부.

    `masking_fallback`은 **치환 발생 여부가 아니다**(아래 `apply_gate2` 참조). 발생 여부는
    `masked_surfaces`가 답한다.
    """

    payload: Mapping[str, Any]
    passed: bool
    masking_fallback: bool = False
    masked_surfaces: tuple[str, ...] = ()
    consistency_fixed: tuple[str, ...] = field(default_factory=tuple)


def enforce_term_consistency(
    text: str,
    glossary_rows: Sequence[GlossaryRow],
    *,
    variants: Mapping[str, str] | None = None,
    source_text: str | None = None,
) -> tuple[str, list[str]]:
    """등재 용어 표기 일관성 — 미번역 EN 원어 유출·알려진 변형 표기를 등재 KO로 결정적 교체.

    `variants`(변형 KO → 등재 KO)는 정규화 사전·localize 산출 대조에서 온다(다른 표기 렌더 교정).
    긴 surface_en 우선(짧은 등재어가 긴 등재어의 부분문자열일 때 손상 방지 — QC-4).

    `source_text`(이 뷰의 번역 전 원문)를 받으면 **두 음절 이하의 폐용 표기 행**은 그 엔티티의 등재
    원어가 원문에 있는 뷰에서만 교체한다. 짧은 옛 표기는 흔한 낱말과 겹칠 수 있는데(실측: 「Marlo」의
    옛 표기 「말로」가 「말로 압박해」의 부사를 「마를로」로 바꿨다), 그 인물이 원문에 없는 뷰에는
    교체할 이름이 애초에 없다. 긴 옛 표기는 고유한 음차라 원문 대조 없이 교체한다 — 원문이 그 대상을
    다른 말로 불러도(「Survey Corps」) 옛 표기가 남으면 안 된다. 원문을 안 받는 호출은 전량 적용한다.

    폐용 표기 교체는 현행 표기를 깨지 않는다(`SupersededRule`): 옛 표기가 새 표기나 다른 행의 현행 표기
    안에 어절로 들어 있으면 그 표기 자리는 건너뛰고, 옛 표기가 다른 행의 현행 표기 자체면 원문이 그 행을
    한 번도 안 부르는 뷰에서만 건다(원문을 모르면 걸지 않는다).
    """
    variants = variants or {}
    fixed: list[str] = []
    ordered = sorted(glossary_rows, key=lambda r: (-len(r.surface_en or ""), r.surface_en or ""))
    english_of = {
        row.entity_id: row.surface_en
        for row in glossary_rows
        if not row.is_superseded and row.surface_en
    }
    current = current_notations(glossary_rows)
    for row in ordered:
        if not row.display_ko:
            continue
        if source_text is not None and row.is_superseded and _needs_source_check(row.surface_en):
            english = english_of.get(row.entity_id)
            if not english or not _mentions(english, source_text):
                continue
        # 원어 유출 교체는 **어절 경계**다 — 맨 부분 문자열이면 짧은 등재 표면이 긴 딴 낱말
        # 안쪽에 걸려 프로즈를 깬다(같은 계열 실측: 두 글자 표면 「Mi」가 「Mixed」 안쪽에 걸렸다).
        # 두 글자 미만 표면은 경계가 있어도 우연 일치가 많아 교체 재료로 쓰지 않는다.
        pattern = _surface_leak_pattern(row.surface_en)
        if pattern is None or not pattern.search(text):
            continue
        keep: tuple[str, ...] = ()
        if row.is_superseded:
            rule = superseded_rule(row, glossary_rows, current)
            if not rule.applies_to(source_text):
                continue
            keep = rule.keep
        swapped = _substitute_surface(text, pattern, row.display_ko, keep=keep)
        if swapped != text:
            text = swapped
            fixed.append(row.surface_en)
    for variant, canonical in sorted(variants.items(), key=lambda kv: (-len(kv[0]), kv[0])):
        pattern = _surface_leak_pattern(variant) if variant and variant != canonical else None
        if pattern is not None and pattern.search(text):
            text = _substitute_surface(text, pattern, canonical)
            fixed.append(variant)
    return text, fixed


_HANGUL_ANY = re.compile(r"[가-힣]")
# 한글 표면 뒤에 붙을 수 있는 조사 — 받침 민감 조사(정본 치환과 같은 표)는 교체 뒤 새 표기의 받침에
# 맞추고, 받침과 무관한 조사는 그대로 되붙인다. 목록 밖의 한글 음절이 바로 이어지면 어절 안이다.
_NEUTRAL_PARTICLES = (
    "의", "에", "에서", "에게", "에게서", "도", "만", "까지", "부터", "처럼", "보다", "께", "한테",
    "마다", "조차", "마저", "밖에", "하고", "에서의", "에게의",
    # 호칭·관형 서술격 — 받침과 무관하다(「리바이인」·「아커만인」 둘 다 맞다).
    "님", "씨", "인",
    # 겹친 조사 — 뒤의 보조사까지 한 덩어리로 잡아야 교체가 비껴가지 않는다(실측 「에게는」 2건).
    "에게는", "에게도", "에게만", "에서는", "에서도", "에서만", "까지는", "까지도", "보다는",
    "한테는", "한테도", "께서", "께서는", "마저도", "조차도",
)
# 받침 민감 어미·조사 중 정본 치환 표(`_PARTICLE_PAIRS`)에 없는 것 — gate② 교체 뒤 새 표기 받침에
# 맞춘다(「스카우트 레지먼트라고」→「조사병단이라고」). 정본 표에 넣지 않는 이유: 그 표는 어간에서 조사를
# 떼는 데도 쓰여, 「다」·「나」가 들어가면 「야마다」·「하나」 같은 이름 끝을 조사로 뗀다.
_REFIT_PAIRS: tuple[tuple[str, str], ...] = (
    ("이라고", "라고"), ("이라는", "라는"), ("이랑", "랑"), ("이나", "나"), ("이며", "며"),
    ("이든", "든"), ("이야", "야"), ("이었다", "였다"), ("이다", "다"),
    # 긴 표기를 짧은 표기로 줄이면 끝 음절 받침이 사라진다(「아커만」→「리바이」) — 받침 민감 어미가
    # 목록 밖이면 교체가 통째로 비껴가거나(「리바이 아커만이자」) 조사가 어긋난다(「리바이과의」).
    ("과의", "와의"), ("이자", "자"), ("이고", "고"), ("이지만", "지만"), ("이란", "란"),
    ("이라면", "라면"), ("이라서", "라서"), ("이었던", "였던"), ("이었고", "였고"), ("이여", "여"),
    ("이에요", "예요"), ("과는", "와는"), ("과도", "와도"), ("으로는", "로는"), ("으로도", "로도"),
)
_TRAILING_PARTICLES = "|".join(
    sorted(
        {p for pair in (*_PARTICLE_PAIRS, *_REFIT_PAIRS) for p in pair} | set(_NEUTRAL_PARTICLES),
        key=lambda p: (-len(p), p),
    )
)
# 한글 표면과 조사 사이에 올 수 있는 닫는 괄호·따옴표 한 글자.
_CLOSERS = r"[」』\"'’”)\]]"
# 대체 이름 바로 뒤에 붙은 닫는 부호·조사 — 받침 맞춤 대상(`_refit_leading_particle`).
_LEADING_PARTICLE = re.compile(rf"(?P<close>{_CLOSERS}?)(?P<particle>{_TRAILING_PARTICLES})(?![가-힣])")
# 폐용 표기 교체에 원문 대조를 거는 표기 길이(한글 음절) — 두 음절 이하 옛 표기는 흔한 낱말과 겹친다
# (「말로」=부사). 그보다 긴 옛 표기(「스카우트 레지먼트」·「패스터 닉」)는 고유한 음차라 원문 대조 없이
# 어절 경계에서 교체한다 — 원문이 그 인물을 다른 말(「Survey Corps」)로 불러도 옛 표기가 남지 않게.
_COMMON_WORD_MAX_SYLLABLES = 2


@lru_cache(maxsize=512)
def _surface_leak_pattern(surface_en: str) -> re.Pattern[str] | None:
    """등재 표면의 어절 경계 패턴 — 두 글자 미만 표면은 재료 미달(None).

    경계는 표면의 문자 계열을 따른다. 라틴 표면은 라틴 문자가 이웃이면 어절 안이고, **한글 표면은
    한글 음절이 이웃이면 어절 안**이다 — 라틴 경계만 보던 동안 옛 표기 「말로」가 「정말로」 안쪽에
    걸려 「정마를로」가 됐다(실측 한국어 뷰 16장). 한글 표면 뒤의 조사는 어절의 일부가 아니라 경계다
    (「말로는」의 「는」) — 잡아서 새 표기의 받침에 맞춘다.
    """
    if not surface_en or len(surface_en) < 2:
        return None
    if _HANGUL_ANY.search(surface_en):
        # 닫는 괄호·따옴표가 이름과 조사 사이에 올 수 있다(「「리바이 아커만」은」) — 조사는 그 뒤에서 잡는다.
        return re.compile(
            r"(?<![A-Za-z가-힣])"
            + re.escape(surface_en)
            + rf"(?P<close>{_CLOSERS}?)(?P<particle>{_TRAILING_PARTICLES})?(?![가-힣])"
        )
    return re.compile(r"(?<![A-Za-z])" + re.escape(surface_en) + r"(?![A-Za-z])")


@lru_cache(maxsize=512)
def _lone_notation_pattern(notation: str) -> re.Pattern[str]:
    """한 글자 표기가 **홀로 선** 자리 — 앞뒤 어느 쪽에도 글자·숫자가 붙지 않는다.

    한 음절 표기(「과」·「시」·「급」)는 한국어에서 셈말·등급 접미로 앞 낱말에 붙는다 — 한글뿐 아니라
    숫자·라틴 글자 뒤도 낱말 안이다(「4과」·「3시」·「S급」·「Z시」). 조사도 받지 않는다: 한 음절 뒤에
    조사를 열어 두면 「과도」·「시도」·「급히」처럼 보통 낱말이 그대로 걸린다.
    """
    return re.compile(r"(?<!\w)" + re.escape(notation) + r"(?!\w)")


def notation_stands_as_name(notation: str, text: str) -> bool:
    """한국어 표기가 번역본에 **이름 꼴로** 실렸는가 — 더 긴 낱말의 한 음절로 든 자리는 아니다.

    두 글자 이상 표기는 gate② 교체와 같은 경계를 쓴다(`_surface_leak_pattern` — 한글·라틴 이웃은 어절
    안, 조사는 경계). 한 글자 표기는 그 매처가 재료 미달로 포기하는 길이라 홀로 선 자리만 본다
    (`_lone_notation_pattern`). 문자열 포함으로 보면 「Division → 과」 표기가 조사 「과」와 「공안과」에,
    「City → 시」가 「시작」에 걸린다.
    """
    if not notation or notation not in text:
        return False
    pattern = _surface_leak_pattern(notation) or _lone_notation_pattern(notation)
    return pattern.search(text) is not None


def current_notations(glossary_rows: Sequence[GlossaryRow]) -> frozenset[str]:
    """지금 쓰는 한국어 표기 — 폐용이 아닌 행의 확정 표기 전부(엔티티 가리지 않음)."""
    return frozenset(row.display_ko for row in glossary_rows if not row.is_superseded and row.display_ko)


@dataclass(frozen=True)
class SupersededRule:
    """폐용 표기 교체 규칙(옛 표기 → 새 표기)과 그 규칙이 현행 표기를 깨지 않게 하는 조건.

    교체 매처는 옛 표기 앞뒤가 한글 음절이 아니면 이름으로 본다. 그래서 현행 표기 안에 옛 표기가 어절로
    들어 있으면 이미 맞게 쓴 표기까지 바꾼다. 두 갈래가 실측됐다:

    - 이름을 늘린 교정 — 옛 표기가 새 표기의 앞머리라 새 표기가 든 본문마다 한 번 더 늘어났다(원펀맨
      「바리커스텀」→「바리커스텀 반갑다 Z MK Ⅱ 반갑다 Z MK Ⅱ」). 새 표기, 그리고 옛 표기를 어절로 품은 다른
      행의 현행 표기(「에렌」을 늘린 교정 앞의 「에렌 크루거」)가 `keep`이다 — 본문에서 그 구간을 먼저
      보호하고 남은 자리만 바꾼다.
    - 옛 표기가 **다른 행의 현행 표기 자체**인 경우 — 최애의 아이에서 짧은 행 「Akane」의 옛 표기 「쿠로카와
      아카네」가 긴 행 「Akane Kurokawa」의 정상 표기라, 그 행의 등장이 전부 「아카네」가 됐다. 본문의 그
      문자열이 어느 행의 것인지 문자열로는 가를 수 없어 원문으로 가른다(`applies_to`): 그 뷰의 원문이 이 행의
      원어를 부르고 다른 행의 원어(`rival_en`)는 한 번도 안 부를 때만 건다 — 그때 본문의 옛 표기는 전부 이
      행의 것이다. 두 행의 원어가 같아 원문으로도 못 가르면 걸지 않는다. 「안 부른다」는 넓게 본다: 다른
      행 원어에만 있는 내용 낱말(`rival_tokens` — 「Kurokawa」)이 원문 어디에든 나오면 걸지 않는다.
      원문이 그 이름을 뒤집어 부르거나(「Kurokawa Akane」) 풀어 쓴 자리
      (「the battle for Trost」 → 「트로스트구 공방전」)는 정확 표면 대조가 못 보는데, 그 자리의 긴 표기는
      번역기가 원문에서 옮긴 정상 표기다. 같음은 띄어쓰기·호환 문자를 접어 본다(「쿠로카와아카네」도 같은
      이름이다). 규칙의 새 표기 자신은 비교에서 뺀다 — 띄어쓰기만 고친 교정(「쿠로카와아카네」→「쿠로카와
      아카네」)은 그대로 걸린다.

    입력 해시의 표기 치환 성분(`node._term_substitutions`)이 같은 객체·같은 판정을 쓴다 — 원문 조건으로
    걸리지 않는 뷰에서는 성분에서도 빠지고, 걸리는 뷰에서는 레인마다의 판정이 표지로 실리며, 보호 표기가
    붙은 규칙은 그 표기까지 성분에 싣는다. 보호 구간은 이 같음과 같은 기준(`_notation_key`)으로 찾는다 —
    본문이 「MK Ⅱ」를 「MK II」로 쓰거나 띄어쓰기 자리에 NBSP를 둬도 보호한다.
    """

    retired_ko: str
    current_ko: str
    keep: tuple[str, ...] = ()
    # 옛 표기와 같은(접어서 같은) 다른 행의 현행 표기 — 비면 원문 조건 없는 규칙이다.
    rivals: tuple[str, ...] = ()
    # 이 규칙 행의 등재 원어(같은 엔티티·같은 새 표기의 현행 행) — 원문 조건이 있을 때만 쓴다.
    own_en: tuple[str, ...] = ()
    # 그 다른 행들의 원어. 이 행과 같은 원어뿐이면 비고, 그때는 원문으로도 못 가르니 걸지 않는다.
    rival_en: tuple[str, ...] = ()
    # 다른 행 원어에만 있는 내용 낱말(이 행 원어의 낱말·기능어 제외).
    rival_tokens: tuple[str, ...] = ()

    def applies_to(self, source_text: str | None) -> bool:
        """이 원문의 뷰에 규칙을 거는가 — 다른 행과 겹치지 않는 규칙은 언제나 건다."""
        if not self.rivals:
            return True
        if source_text is None or not self.own_en or not self.rival_en:
            return False
        if not present_surfaces(source_text, self.own_en, strict=False):
            return False
        if calls_name(source_text, self.rival_en):
            return False
        return not any(
            (pattern := surface_pattern([token])) is not None and pattern.search(source_text)
            for token in self.rival_tokens
        )


def superseded_rule(
    row: GlossaryRow, glossary_rows: Sequence[GlossaryRow], current: frozenset[str] | None = None
) -> SupersededRule:
    """폐용 표기 행 하나의 교체 규칙 — `current`는 `current_notations(glossary_rows)`(호출자가 재사용)."""
    retired, new = row.surface_en, row.display_ko or ""
    current = current_notations(glossary_rows) if current is None else current
    key = _notation_key(retired)
    rivals = frozenset(c for c in current if c != new and _notation_key(c) == key)
    pattern = _surface_leak_pattern(retired)
    keep = sorted(
        (c for c in {*current, new} if c not in rivals and retired in c and pattern and pattern.search(c)),
        key=lambda s: (-len(s), s),
    )
    if not rivals:
        return SupersededRule(retired, new, tuple(keep))
    live = [r for r in glossary_rows if not r.is_superseded and r.surface_en and r.display_ko]
    own = {r.surface_en for r in live if r.entity_id == row.entity_id and r.display_ko == new}
    rival = {r.surface_en for r in live if r.display_ko in rivals} - own
    own_tokens = {t.casefold() for surface in own for t in content_tokens(surface)}
    rival_tokens = {t.casefold() for surface in rival for t in content_tokens(surface)} - own_tokens
    return SupersededRule(
        retired,
        new,
        tuple(keep),
        rivals=tuple(sorted(rivals)),
        own_en=tuple(sorted(own)),
        rival_en=tuple(sorted(rival)),
        rival_tokens=tuple(sorted(rival_tokens)),
    )


@lru_cache(maxsize=4096)
def _notation_key(notation: str) -> str:
    """표기 같음의 비교 키 — 호환 문자 접기(NFKC)·띄어쓰기 제거·대소문자 접기."""
    return "".join(unicodedata.normalize("NFKC", notation).split()).casefold()


def _substitute_surface(
    text: str, pattern: re.Pattern[str], replacement: str, *, keep: Sequence[str] = ()
) -> str:
    """패턴 자리를 새 표기로 — 잡힌 조사는 새 표기의 받침에 맞춰 되붙인다.

    `keep`에 든 표기가 본문에 나온 구간과 겹치는 자리는 그대로 둔다(현행 표기 보호).
    """
    kept = _kept_spans(text, keep)

    def _swap(match: re.Match[str]) -> str:
        if any(start < match.end() and match.start() < end for start, end in kept):
            return match.group(0)
        close = match.groupdict().get("close") or ""
        particle = match.groupdict().get("particle")
        if not particle:
            return replacement + close
        return replacement + close + _refit_particle(particle, replacement)

    return pattern.sub(_swap, text)


def _kept_spans(text: str, keep: Sequence[str]) -> list[tuple[int, int]]:
    """본문에서 보호 표기가 나온 구간(원래 좌표) — 표기 같음과 같은 기준(`_notation_key`)으로 찾는다.

    번역 산출은 등재 표기를 글자 그대로 옮기지 않을 때가 있다. 「MK Ⅱ」를 「MK II」로 풀어 쓰거나 띄어쓰기
    자리에 NBSP를 두거나 띄어쓰기를 빼면, 글자 그대로 찾는 보호는 그 자리를 놓치고 안에 든 옛 표기가 다시
    늘어난다(「바리커스텀 반갑다 Z MK II」의 「바리커스텀」은 뒤가 NBSP여도 어절 경계다). 그래서 본문을
    글자마다 호환 문자 접기·대소문자 접기로 펴 두고, 보호 표기의 비교 키를 글자 사이 공백 유무와 종류를
    가리지 않는 패턴으로 찾은 뒤 원래 좌표로 되돌린다. 한 글자가 여러 글자로 펴진 자리(「Ⅱ」)의 중간에서
    끝나도 그 글자 전체를 보호한다 — 보호가 넓어지는 쪽은 옛 표기를 남길 뿐 새 이름을 들이지 않는다.
    """
    if not keep:
        return []
    folded: list[str] = []
    origin: list[int] = []
    for index, char in enumerate(text):
        for piece in unicodedata.normalize("NFKC", char).casefold():
            folded.append(piece)
            origin.append(index)
    haystack = "".join(folded)
    spans: list[tuple[int, int]] = []
    for surface in keep:
        key = _notation_key(surface)
        if not key:
            continue
        for match in re.finditer(r"\s*".join(map(re.escape, key)), haystack):
            spans.append((origin[match.start()], origin[match.end() - 1] + 1))
    return spans


def _refit_particle(particle: str, word: str) -> str:
    """조사·어미를 새 표기의 받침에 맞춘다 — gate② 전용 어미 표를 먼저, 그다음 정본 치환 표."""
    last = word[-1] if word else ""
    for with_final, without_final in _REFIT_PAIRS:
        if particle in (with_final, without_final) and "가" <= last <= "힣":
            return with_final if (ord(last) - 0xAC00) % 28 else without_final
    return _fit_particle(particle, word)


def _needs_source_check(superseded_ko: str) -> bool:
    return len(_HANGUL_ANY.findall(superseded_ko)) <= _COMMON_WORD_MAX_SYLLABLES


def _mentions(surface_en: str, source_text: str) -> bool:
    """원문이 이 엔티티를 부르는가 — 대소문자 무시·복수형 허용(해시·캐시 쪽 표면 판정과 같은 너비)."""
    pattern = re.compile(r"(?<![A-Za-z])" + re.escape(surface_en) + r"s?(?![A-Za-z])", re.IGNORECASE)
    return pattern.search(source_text) is not None


def calls_name(source_text: str, names: Sequence[str]) -> bool:
    """원문이 그 이름들 중 하나를 부르는가 — 정확 매처 먼저, 그다음 토큰별 철자 변형.

    옛 표기가 맞는 원어 표면(`RetiredNotation.legit_en`)은 출연 목록 철자(「Levi Ackerman」·「Zeke Yeager」)
    인데 원문은 위키 철자(「Levi Ackermann」·「Zeke Jaeger」)로 부른다. 정확 매처만 쓰면 성까지 부른 자리를
    못 알아봐 옳은 긴 표기를 옛 표기로 오판한다. 토큰 수가 같고 토큰마다 같거나 철자 변형(`near_token`)
    이며 **이어져 있을 때만** 부른 것으로 본다(한 토큰 이름은 정확 매처가 이미 봤다).
    """
    names = [name for name in names if name]
    if not names:
        return False
    if present_surfaces(source_text, names, strict=False):
        return True
    words = [w for w in fold_variant_slug(match_slug(source_text)).split("-") if w]
    for name in names:
        tokens = [t for t in fold_variant_slug(match_slug(name)).split("-") if t]
        width = len(tokens)
        if width < 2:
            continue
        for start in range(len(words) - width + 1):
            if all(near_token(words[start + i], tokens[i]) for i in range(width)):
                return True
    return False


def shorten_retired(
    text: str, retired: Sequence[RetiredNotation], source_text: str | None
) -> tuple[str, list[str]]:
    """원문이 짧게 부른 인물의 **긴 옛 표기**를 지금의 짧은 표기로 — 번역 뒤 결정적 안전망.

    한국어는 원어가 부른 만큼만 쓴다(「Levi」→「리바이」). 번역 캐시 판정이 옛 번역을 걸러도, 번역기가
    세계 지식으로 성을 덧붙이거나(「리바이 아커만」) 판정이 못 본 경로가 있으면 성이 원문보다 먼저 나간다.
    번역 후 마스킹은 원문에 흔적이 있는 이름 묶음만 보므로(`grounded_in`) 여기서도 안 잡힌다.

    교체는 **뷰 단위 원문**으로 판정한다: 원문이 그 인물을 짧은 이름으로 부르고, 옛 표기가 맞는 원어
    표면(`legit_en` — 성까지 부른 이름)은 뷰 어디에도 없을 때만. 원문 어딘가가 성까지 불렀으면 그 뷰에서
    성은 이미 공개된 것이라 건드리지 않는다. 표기가 줄어든 규칙만 쓴다(지금 표기 ⊂ 옛 표기) — 그 밖의
    옛 표기는 번역 캐시 판정이 재번역으로 다룬다. 원문을 모르면 교체하지 않는다.
    """
    if source_text is None or not retired:
        return text, []
    fixed: list[str] = []
    for rule in sorted(retired, key=lambda r: (-len(r.retired_ko), r.retired_ko)):
        current = rule.current_ko
        if not current or not rule.retired_ko or current == rule.retired_ko:
            continue
        if current not in rule.retired_ko or rule.retired_ko not in text:
            continue
        if not present_surfaces(source_text, [rule.surface_en], strict=False):
            continue
        if calls_name(source_text, rule.legit_en):
            continue
        pattern = _surface_leak_pattern(rule.retired_ko)
        if pattern is not None and pattern.search(text):
            text = _substitute_surface(text, pattern, current)
            fixed.append(rule.retired_ko)
    return text, fixed

def apply_gate2(
    payload: Mapping[str, Any],
    *,
    masked_surfaces: MaskedSurfaces | Sequence[str],
    glossary_rows: Sequence[GlossaryRow] = (),
    term_variants: Mapping[str, str] | None = None,
    gate1_masked_surfaces: Sequence[str] = (),
    source_text: str | None = None,
    retired: Sequence[RetiredNotation] = (),
    skip_paths: frozenset[str] = frozenset(),
) -> Gate2Result:
    """gate② — 번역물 재검사(gate① 적용분 잔존 → 마스킹 폴백) + 등재 용어 표기 일관성.

    표기 일관성은 등재 표기로 결정적 교체. 마스킹은 gate①과 같은 2축으로 재적용한다.

    **폴백 판별식(재정의)**: `gate1_masked_surfaces ∩ 이번에 마스킹된 표면 ≠ ∅`. 즉 「gate①이
    이미 적용했던 표면이 번역을 지나 되살아났다」만 폴백이다. 직전 정의(「gate②에서 치환이 한 번이라도
    발생 = 참」)는 판별력이 0이었다 — 로스터 표면은 한국어라 gate①(EN payload)에서 원리적으로
    불매칭이고 localize 이후에야 잡히므로 **ko 뷰 정상 경로가 곧 상시 폴백**(실측 19/19 참)이었고
    en 뷰는 상시 거짓(0/15)이었다. 신호 6종이 전부 켜져도 검수 큐가 오폭을 골라낼 축이 없던 원인이다.

    새 정의에서 참이 되는 경로는 실제 이상뿐이다: 번역 캐시가 마스킹 전 원문을 되돌려주거나, 번역기가
    마스킹 토큰을 무시하고 원어를 재생산한 경우. ko 정상 경로(KO 표면이 gate②에서 처음 잡힘)는 거짓이고,
    그 마스킹 사실 자체는 `masked_surfaces`·뷰 행 관측 스탬프가 남긴다(신호와 관측의 분리).
    """
    axes = _as_masked_surfaces(masked_surfaces)
    gate1_applied = frozenset(s for s in gate1_masked_surfaces if s)
    masked_all: list[str] = []
    fixed_all: list[str] = []

    def _transform(text: str, context: str | None) -> tuple[str, bool]:
        text, masked, fixed = _gate2_leaf(
            text, axes, glossary_rows, term_variants, source_text, retired, context=context
        )
        masked_all.extend(masked)
        fixed_all.extend(fixed)
        return text, bool(masked or fixed)

    gated, _ = _walk_gate(payload, axes, _transform, skip_paths)
    return Gate2Result(
        payload=gated,
        passed=True,
        masking_fallback=bool(gate1_applied.intersection(masked_all)),
        masked_surfaces=tuple(dict.fromkeys(masked_all)),
        consistency_fixed=tuple(dict.fromkeys(fixed_all)),
    )


def _gate2_leaf(
    text: str,
    axes: MaskedSurfaces,
    glossary_rows: Sequence[GlossaryRow],
    term_variants: Mapping[str, str] | None,
    source_text: str | None = None,
    retired: Sequence[RetiredNotation] = (),
    *,
    context: str | None = None,
) -> tuple[str, list[str], list[str]]:
    """문자열 1개에 gate②의 변환을 적용 — (산출, 마스킹된 표면, 교체된 용어).

    순서가 계약이다: 표기 일관성 교체가 **먼저**고 마스킹이 나중이다. 뒤집으면 마스킹 토큰이 든
    문자열에 용어 교체가 걸려 토큰 주변이 흔들린다. 긴 옛 표기 줄이기는 그 사이다 — 용어 교체가 옛
    표기를 만들어 낸 자리까지 줄이고, 줄인 뒤의 표기가 마스킹을 받는다.
    """
    text, fixed = enforce_term_consistency(
        text, glossary_rows, variants=term_variants, source_text=source_text
    )
    text, shortened = shorten_retired(text, retired, source_text)
    text, masked = _mask_leaf(text, axes, context)
    return text, list(masked), [*fixed, *shortened]


def gate2_text(
    text: str,
    *,
    masked_surfaces: MaskedSurfaces | Sequence[str],
    glossary_rows: Sequence[GlossaryRow] = (),
    term_variants: Mapping[str, str] | None = None,
    source_text: str | None = None,
    retired: Sequence[RetiredNotation] = (),
) -> str:
    """문자열 1개가 gate②를 지나면 무엇이 되는가 — 집계 없이 산출만(`apply_gate2`와 같은 변환).

    쓰임은 **수리의 좌표 맞추기**다. 심판은 게이트를 지난 게시본을 인용하는데 번역 산출 대응표는
    gate② 이전 값이라, 그 표로는 심판의 인용을 원문으로 되돌리지 못한다(마스킹된 이름·교체된 용어가
    든 문장이 전부 어긋난다). 대응표의 값을 이 함수로 한 칸 더 밀면 두 좌표가 같아진다.

    payload 전체를 다시 태우지 않고 문자열 단위로 여는 이유는 `apply_gate2`가 리프 단위 변환이기
    때문이다 — 같은 함수를 쓴다. 한 가지만 다르다: 정체 별칭 가드의 범위가 여기서는 그 문자열 자신이다
    (`apply_gate2`는 리프를 담은 객체 전체). 가면 이름이 형제 필드에만 있는 문자열은 `apply_gate2`가
    [???]로 두고 여기서는 짧은 이름으로 밀린다 — 그 문자열의 인용만 원문으로 못 되돌린다(좌표 어긋남,
    노출 아님).
    """
    return _gate2_leaf(
        text,
        _as_masked_surfaces(masked_surfaces),
        glossary_rows,
        term_variants,
        source_text,
        retired,
    )[0]


def clear_masked_name_fields(payload: Mapping[str, Any]) -> tuple[dict[str, Any], bool]:
    """인물관계도 노드의 별칭(`alias`)이 마스킹 토큰만 남았으면 빈 문자열로 — (payload, 변경 여부).

    별칭은 계약상 필수 문자열이라 필드는 남기고 값만 비운다(검수 화면은 빈 별칭을 그리지 않는다).
    노드 이름(`name`)·관계 대상 이름(`characterName`)이 토큰뿐인 경우는 건드리지 않는다 — 노드를 빼면
    노드가 하나뿐인 뷰가 계약(노드 최소 1개) 위반으로 격리되고, 간선만 빼면 노드와 간선이 어긋난다.
    문장 안에 섞인 토큰(「[???] 목사」)도 그대로다.
    """
    characters = payload.get("characters")
    if not isinstance(characters, list):
        return dict(payload), False
    changed = False
    kept: list[Any] = []
    for node in characters:
        if isinstance(node, dict) and _only_mask(node.get("alias")):
            kept.append({**node, "alias": ""})
            changed = True
        else:
            kept.append(node)
    if not changed:
        return dict(payload), False
    out = dict(payload)
    out["characters"] = kept
    return out, True


def _only_mask(value: Any) -> bool:
    return isinstance(value, str) and value.strip() == MASK_TOKEN
