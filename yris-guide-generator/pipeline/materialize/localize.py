"""localize — gate① 통과 프로즈를 대상 언어(ko)로 LLM 번역.

**채널은 구조화 출력**(`llm.prose_channel` — `{reasoning, text}`)이다. 뷰의 모든 프로즈 문자열이
이 콜을 한 번씩 지나므로 산문 채널로 두면 모델이 본문에 덧붙이는 무엇이든 그대로 게시된다 —
실측에서 제목 한 줄을 옮기며 후보를 나열하고 택1을 선언한 숙고가 통째로 회차 요약 본문에 실렸다.
번역본으로 쓰는 것은 `text`뿐이고 `reasoning`은 여기서 폐기된다.

**문자열 단위 캐시**(신규 문자열만 LLM — 신규 경계에서 새로 등장한 문자열만 비용) + **용어 글로서리
강제 주입**(등재 용어는 반드시 등재 표기). 모델은 **생성 경량 티어**(잡 설정
주입, 코드 기본값 금지). gate① 통과 원문만 번역기 입력(스포일러 원문 유입 차단).

**코드 소유 필드는 번역기 입력에 실리지 않는다**: 어떤 필드가 코드 소유인지의 원천은 FE 뷰 계약
(`schema_registry.non_translatable_paths`)이고, 그 필드 경로의 문자열은 번역기를 아예 거치지
않는다. 열거값이 한국어로 옮겨지면 FE 뷰 계약(열거 문면)을 위반해 그 뷰가 통째로 격리된다.

**번역 실패**: 해당 뷰 draft 유지(관측 마커 + 재시도) — **폴백 정상 게시·캐시 경로 부재**. 실패
문자열은 캐시에 넣지 않는다(실패 폴백 영구 캐시 클래스 차단).

**정본 규율은 번역 산출 위에 결정적으로 얹는다**(`localize_canon`): 프롬프트로 등재 표기를 주입해도
호출마다 표기가 갈리므로(실측: 같은 행 안 '헬메포'/'헤르메포'), 번역본을 받은 자리에서 글로서리
정본으로 강제 치환하고 수렴하지 못한 표면을 신호로 남긴다. **캐시에는 치환 전 번역본을 넣는다** —
캐시 키는 원문뿐이고 등재 표기 교정은 무효화 축이 아니라는 확정 문면이 여기서 성립한다: 치환본을
캐싱하면 옛 표기가 캐시에 굳어 교정이 그 문자열에 영영 닿지 못한다.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from gates.name_exposure import detect_spans
from gates.sourced_names import is_latin_surface
from llm.prompts_materialize import (
    LOCALIZE_PROMPT_VERSION,
    LOCALIZE_SYSTEM,
    PARAGRAPH_STRUCTURE_NOTE,
    localize_user_prompt,
)
from llm.prose_channel import PROSE_TEXT_SCHEMA, ProseChannelViolation, prose_text

from pipeline.cast import match_slug
from pipeline.materialize.gates import (
    MASK_TOKEN,
    calls_name,
    notation_stands_as_name,
    possible_surfaces,
    present_surfaces,
    promoted_name_owners,
    walk_strings,
)
from pipeline.materialize.localize_canon import (
    build_canon_index,
    canonicalize_text,
    derived_canon_conflicts,
    foreign_script_runs,
    style_violations,
    term_canon_misses,
)
from pipeline.materialize.models import GLOSSARY_EXACT_MATCH, GlossaryRow
from pipeline.materialize.recipe import AXIS_TRANSLATION, GENERATIONS, V120
from pipeline.materialize.schema_registry import non_translatable_paths
from pipeline.process.glossary import is_title_token

if TYPE_CHECKING:
    from collections.abc import Collection, Iterable, Mapping, Sequence

    from llm.client_extract import StructuredExtractionClient

    from pipeline.cast import CastGate
    from pipeline.materialize.models import NamePolicyRow, RetiredNotation

# 번역 대상이 아닌 구조 문자열 접두(색상·삽입곡 링크 URL). 이 접두는 렌더 구조값이라 번역하지 않는다.
_STRUCTURAL_PREFIXES = ("#", "https://", "http://")

# 값 모양으로는 프로즈와 구분되지 않는 구조 문자열이 있다 — 이미지 참조(S3 객체 키
# `character/21/21:character:frieren.3f9a1c2b7d8e4f60.img`)와 렌더 모드 마커(`image`|`text`)가
# 그렇다. 둘 다 접두 규칙에 걸리지 않고, 번역기를 타면 키가 변조되거나 열거값이 계약 밖
# 문자열이 돼 뷰가 통째로 격리된다.
#
# 판별의 정본은 이제 계약에서 유도한 **필드 경로**(`non_translatable_paths`)이고, 아래 필드명 집합은
# 그 값을 보호 집합으로도 한 번 더 실어 보내는 두 번째 층이다 — 같은 문자열이 계약 밖 필드에
# 실려 들어와도(진단 필드·중간 산출) 번역되지 않는다. 어느 층도 값 모양을 추정하지 않는다:
# 슬래시 포함 같은 모양으로 걸렀다간 「전투/추격」 같은 실제 프로즈가 무번역으로 남는다.
_NON_PROSE_FIELDS = frozenset({"image", "imageMode"})


# 문단 경계 = 빈 줄 하나(공백만 있는 줄 포함). fold의 회차 경계 문단·LLM 산출 문단이 같은 표기를 쓴다.
_PARAGRAPH_BREAK = re.compile(r"\n[ \t]*\n+")


def split_paragraphs(text: str) -> list[str]:
    """빈 줄로 나뉜 문단 목록(앞뒤 공백 정리, 빈 문단 제외)."""
    return [part.strip() for part in _PARAGRAPH_BREAK.split(text or "") if part.strip()]


def paragraph_count(text: str) -> int:
    return len(split_paragraphs(text))


def _is_translatable(text: str, protected: frozenset[str]) -> bool:
    """번역 대상 문자열인지 — 마스킹 토큰·구조값·보호 집합(이미 언어별 resolve된 이름·enum)은 제외."""
    if not text or text == MASK_TOKEN or text in protected:
        return False
    return not any(text.startswith(p) for p in _STRUCTURAL_PREFIXES)


def _non_prose_values(value: Any) -> set[str]:
    """구조 필드에 실린 문자열 전수(중첩 포함) — 번역 보호 집합에 합류한다."""
    found: set[str] = set()
    if isinstance(value, dict):
        for key, sub in value.items():
            if key in _NON_PROSE_FIELDS and isinstance(sub, str):
                found.add(sub)
            else:
                found |= _non_prose_values(sub)
    elif isinstance(value, list):
        for item in value:
            found |= _non_prose_values(item)
    return found


@dataclass
class TranslationCache:
    """문자열 단위 번역 캐시(신규 문자열만 LLM). 실패 문자열은 넣지 않는다(폴백 캐시 차단).

    `recipe` = 이 캐시에 새로 넣는 번역의 출처(「모델|프롬프트 버전」 — 캐시를 내준 저장소가 정한다).
    `origins` = 행마다 기억하는 출처. 네임스페이스가 번역 세대라 같은 세대 안에서는 제조법이 다른 번역이
    섞이므로, 뷰의 제조 기록이 「어느 제조법의 문자열인가」를 여기서 읽는다. 출처를 모르는 행은 빈 값이다.
    """

    entries: dict[str, str] = field(default_factory=dict)
    recipe: str = ""
    origins: dict[str, str] = field(default_factory=dict)

    def get(self, source: str) -> str | None:
        return self.entries.get(source)

    def put(self, source: str, translated: str) -> None:
        self.entries[source] = translated
        if self.recipe:
            self.origins[source] = self.recipe
        else:
            self.origins.pop(source, None)

    def origin_of(self, source: str) -> str:
        """그 원문의 번역을 만든 제조법 — 모르면 빈 값."""
        return self.origins.get(source, "")

    def evict(self, sources: Iterable[str]) -> int:
        """지정한 원문의 캐시 항목 제거 — 제거 건수 반환(어드민 재번역 명령의 무효화 반경).

        네임스페이스 통째 무효화가 아니라 **문자열 단위**인 것이 요점이다: 무효화 축(언어·번역 세대)은
        뷰 축이 없어서, 어드민이 뷰 하나를 지목한 재번역을 네임스페이스로 처리하면 그 언어의 전 문자열이
        재번역된다.

        같은 원문을 쓰는 다른 뷰도 다음 물질화에서 함께 새 번역을 받는다 — 같은 원문에 두 벌의
        번역이 서는 것이 표기 일관성 규율 위반이라 그쪽이 맞는 방향이다.
        """
        removed = 0
        for source in sources:
            if self.entries.pop(source, None) is not None:
                removed += 1
            self.origins.pop(source, None)
        return removed


def glossary_injection_terms(glossary_rows: Sequence[GlossaryRow]) -> dict[str, str]:
    """번역 콜에 강제 주입되는 등재 표기 맵(원어 → 확정 한국어 표기).

    **심판도 같은 함수를 쓴다.** 심판은 「확정 표기와 다른 표기를 쓰면 지적하라」는 역할을 받는데
    확정 표기 목록을 못 받으면 그 판정을 퓨샷과 자기 사전지식으로 하게 된다 — 실측: 글로서리가
    `Marine → 해병`인 실행에서 심판이 「확정 표기는 해군」이라고 지적했고(퓨샷에 그 작품 표기가
    박혀 있었다), 번역기는 주입받은 대로 해병을 다시 써서 수리가 영원히 수렴하지 못했다.

    두 쪽이 같은 맵을 봐야 그 어긋남이 구조적으로 불가능해진다 — 맵을 두 번 만들면 다시 갈린다.
    """
    return {
        row.surface_en: row.display_ko
        for row in glossary_rows
        if row.display_ko and row.surface_en
    }


_HANGUL_SYLLABLE = re.compile(r"[가-힣]")


def _fold_long_vowels(surface: str) -> str:
    """로마자 장음 표기를 접은 꼴(「Ryuu Tadera」→「Ryu Tadera」·「Shouyou」→「Shoyo」) — 대소문자 보존.

    본문(위키·자막 줄거리·추출 산출)은 장음을 접은 철자로 그 이름을 부르는 일이 많다. 등재 원어가 출연 목록
    철자뿐이면 번역 입력 선별·캐시 재번역 판정·표기 치환 해시가 접은 철자를 그 이름으로 보지 못해, 이미 「류
    데라」로 옮겨진 「Ryu Tadera」가 캐시에서 그대로 돌아온다.
    """
    return re.sub(r"([OoUu])u", r"\1", surface)


def promoted_real_name_rows(
    glossary_rows: Sequence[GlossaryRow],
    policy_rows: Sequence[NamePolicyRow],
    cast_gate: CastGate | None,
    *,
    anime_id: int,
    lang: str,
) -> tuple[GlossaryRow, ...]:
    """애칭에서 본명 일치로 올라온 인물의 **본명 표기 행** — 번역 입력 전용(저장하지 않는다).

    출연 대조 게이트가 애칭 별칭 「Dera」를 「Ryuu Tadera」의 본명 일치로 올리면, 글로서리 단계는 그 인물을
    로스터와 잇지 않는다(연결하면 로스터 전체 이름 행이 애칭의 1화를 물려받아 본명이 일찍 풀린다). 그래서
    글로서리에는 「Dera → 데라」만 있고 본명 행이 없어, 번역기가 본문의 「Ryu Tadera」 안 「Tadera」에
    「데라」를 대어 「류 데라」로 옮겼다(츠가이 3화 관계도 별칭). 여기서 그 인물의 출연 목록 본명과 라틴
    표면이 같은 **명단 이름 행 하나**(`promoted_name_owners` — 공개된 짧은 이름 대체와 같은 연결)를 찾아 그
    행의 라틴 표면마다 「원어 → 그 행의 한국어 표시명」 행을
    만든다(장음을 접은 철자도 함께 — `_fold_long_vowels`). 행의 엔티티 키는 그 정책 행의 키이고 한국어
    표시명이 그 행의 표면이라, 가림(`masked_name_surfaces`)과 주입 필터(`injectable_glossary`)가 그 행
    자신의 공개 회차로 판정한다 — 공개 전 회차에는 주입되지 않는다.

    맞는 명단 행이 없거나 둘 이상이면 만들지 않는다. 같은 원어를 이미 가진 글로서리 행이 있으면 그 행이
    권위라 더하지 않는다.
    """
    taken = {match_slug(row.surface_en) for row in glossary_rows if row.surface_en}
    out: list[GlossaryRow] = []
    for _, _, row in promoted_name_owners(policy_rows, cast_gate):
        display = next((s for s in (row.surface, *row.all_surfaces()) if _HANGUL_SYLLABLE.search(s)), "")
        if not display:
            continue
        latin = [s for s in row.all_surfaces() if is_latin_surface(s)]
        for surface in dict.fromkeys([*latin, *(_fold_long_vowels(s) for s in latin)]):
            if match_slug(surface) in taken:
                continue
            taken.add(match_slug(surface))
            out.append(
                GlossaryRow(
                    entity_id=row.name_key,
                    anime_id=anime_id,
                    lang=lang,
                    surface_en=surface,
                    display_ko=display,
                    provenance=GLOSSARY_EXACT_MATCH,
                    is_person=True,
                    match_stage="exact-key",
                    is_promoted_real_name=True,
                )
            )
    return tuple(out)


def name_form_surfaces(glossary_rows: Sequence[GlossaryRow]) -> frozenset[str]:
    """**이름 꼴 조건을 거는** 등재 원어 — 인물 행과 엔티티 종류가 인물(`character`)인 행.

    주입 선별·재번역 판정·심판 목록·수리 입력은 대소문자를 접어 대조한다. 그래서 인물 이름 「Power →
    파워」가 보통 낱말 power에도 걸렸다 — 원문 「humans who crave power」에 그 행이 실려 「파워를 갈망하는
    인간」이 나왔고, 「힘」으로 맞게 옮긴 캐시 번역은 표기가 없다며 볼 때마다 다시 번역돼 틀린 번역만
    캐시에 굳었다(체인소 맨 반영 잡: 소문자 power 때문에 Power가 실린 번역 콜 96건, 한 문장이 한 잡에서
    18번). 이름 행은 원문이 이름 꼴(대문자 시작·기계 키 슬러그)로 부를 때만 그 이름을 부른 것으로 본다.

    표기를 정한 단계(음차 계열)로 가르지 않는다 — 그러면 음차한 용어·능력 행까지 들어가, 원어가 보통
    명사인 용어(「Hunter → 헌터」)가 소문자 등장(「an E-rank hunter」)에서 주입을 잃고 표기가 흔들린다.
    교정 명령이 표기를 바꿔도 인물 여부·엔티티 키는 그대로라 교정한 행에도 그대로 걸린다.
    """
    return frozenset(
        row.surface_en
        for row in glossary_rows
        if row.surface_en and row.display_ko and (row.is_person or _entity_kind(row.entity_id) == "character")
    )


def _entity_kind(entity_id: str) -> str:
    """엔티티 키의 종류 성분(`{작품}:{종류}:{슬러그}`) — 규약 밖 키는 빈 문자열."""
    parts = (entity_id or "").split(":", 2)
    return parts[1] if len(parts) == 3 else ""


def _present_terms(text: str, surfaces: Sequence[str], names: Collection[str]) -> set[str]:
    """원문에 등장하는 등재 원어 — 이름 행은 이름 꼴 등장만, 나머지는 대소문자를 접어 본다.

    번역 입력 선별(`glossary_terms_for`)과 캐시 재번역 판정(`_stale_against_glossary`)이 이 하나를 같이
    쓴다 — 둘이 갈리면 실리지 않은 표기를 요구하는 무한 재번역이 생긴다.
    """
    loose = [surface for surface in surfaces if surface and surface not in names]
    named = [surface for surface in surfaces if surface and surface in names]
    found = set(present_surfaces(text, loose, strict=False)) if loose else set()
    if named:
        found.update(present_surfaces(_name_form_text(text), named, strict=False, cased=True))
    return found


# 엔티티·주제 키(`8:character:megumi-fushiguro`, 이미지 키는 뒤에 `.<해시>.img`) — 프로즈가 아니라 식별자다.
_ENTITY_KEY = re.compile(r"(?<![\w:])\d+:[a-z_]+:[A-Za-z0-9][A-Za-z0-9_.:-]*")
_KEY_WORD_HEAD = re.compile(r"(?<![A-Za-z0-9])[a-z]")


def _name_form_text(text: str) -> str:
    """이름 꼴 판정용 원문 — 키 안의 슬러그 낱말을 대문자로 시작하게 바꾼 같은 길이의 문자열.

    가림 게이트의 이름 꼴 검사는 바로 앞 글자가 `:`·`/`인 낱말만 기계 키로 면제한다. 그래서 여러 낱말
    슬러그의 둘째 낱말부터(「megumi-fushiguro」의 fushiguro, 「aki-hayakawa」의 hayakawa)는 소문자 보통
    낱말로 읽혀, 성 행 「Fushiguro」가 키만 부르는 원문(심판 원문·능력표·관계도 이미지 리프)에서 첫 번역·
    심판 목록·수리 반려 보호를 모두 잃었다(주술회전 심판 콜 원문 382개 중 47개에서 목록이 바뀐 실측).
    키 안의 낱말은 이름의 기계 표기라 대소문자가 정보를 갖지 않는다 — 전부 이름 꼴로 친다. 길이와 글자
    위치가 그대로라 같은 문자열에서 얻은 등장 구간을 그대로 비교할 수 있다.
    """
    if ":" not in text:
        return text
    return _ENTITY_KEY.sub(
        lambda key: _KEY_WORD_HEAD.sub(lambda ch: ch.group().upper(), key.group()), text
    )


def lowercase_only_mention(text: str, surface: str) -> bool:
    """이름 원어의 낱말이 원문에 **보통 낱말 꼴로만** 나오는가 — 대문자로 시작하는 등장은 하나도 없다.

    수리 입력과 수리 반려 판정(확정 표기 보호)이 이름 행을 빼는 **유일한** 조건이다. 「원문이 이름 꼴로
    부를 때만 싣는다」로 쓰면 그 경로가 있는 이유인 별칭 구제가 깨진다 — 원문이 그 이름을 아예 안
    부르거나 다른 말로 부른 자리(「Uri was murdered.」의 「Uri Reiss」, 「Wall Church」의 「Order of the
    Walls」)에 지적문이 그 표기를 적으면 실려야 수리가 수렴한다. 그래서 반대 방향으로 좁힌다: 원문이
    그 낱말을 소문자로 쓰고(「crave power」·「his katana」) 대문자로는 한 번도 안 쓸 때만 그 이름이 아니라고
    본다. 대소문자 판정은 가림 게이트와 같은 이름 꼴 검사다(소유격·전부 대문자·기계 키는 이름 꼴 — 키 안의
    슬러그 낱말은 둘째 낱말부터도 이름 꼴이다, `_name_form_text`).

    첫 번역이 싣는 행(`glossary_terms_for` — 이름 행은 이름 꼴 기준)은 낱말 꼴과 상관없이 빼지 않는다. 여러
    낱말 이름이 소문자로 통째 나온 자리(「a grasshopper curse」 = 「Grasshopper curse」)는 첫 번역이 싣고 캐시
    재번역 판정도 그 표기를 요구한다. 여기서 빼면 수리·지침으로 나온 번역이 다음 재조립 때 그 판정에
    걸려 지침 없는 첫 번역으로 되돌아가고, 심판·수리 반려도 그 표기의 근거와 보호를 잃는다.
    """
    words = [word.strip(".,'’()") for word in surface.split()]
    tokens = [
        word[:1].upper() + word[1:]
        for word in words
        if len(word) >= 3 and _LATIN.search(word) and not is_title_token(word.lower())
    ]
    # 값싼 선별기로 먼저 좁힌다 — 수리 반려 판정은 뷰 원문 하나에 이름 행 전부를 대 본다. 선별기는 매칭될
    # 수 있는 낱말을 빼지 않으므로 아래 판정의 답은 같다.
    tokens = possible_surfaces(text, tokens) if tokens else []
    if not tokens or not present_surfaces(text, tokens, strict=False):
        return False
    if present_surfaces(_name_form_text(text), tokens, strict=False, cased=True):
        return False
    return not glossary_terms_for(text, {surface: surface}, {surface})


def drop_lowercase_only_names(
    text: str, terms: Mapping[str, str], names: Collection[str]
) -> dict[str, str]:
    """원문이 보통 낱말로만 쓴 이름 행을 뺀 맵(`lowercase_only_mention`) — 나머지 행은 그대로."""
    if not names:
        return dict(terms)
    return {
        surface: ko
        for surface, ko in terms.items()
        if surface not in names or not lowercase_only_mention(text, surface)
    }


def glossary_terms_for(
    text: str, terms: Mapping[str, str], names: Collection[str] = frozenset()
) -> dict[str, str]:
    """첫 번역 콜에 싣는 등재 용어 — **이 원문이 부르는 행만**.

    등재 맵 전체를 매 콜 싣던 것이 번역 입력의 약 80%였다(실측 진격거 84화: 입력 3,425토큰 중 용어
    블록 8,171자, 'Eldian' 한 단어 콜에도 약 2.5K토큰). 번역은 문자열 단위라 그 원문에 없는 행은 그
    콜의 산출을 도울 자리가 없다.

    남기는 행은 셋이다.
      ① 원어 표면이 원문에 있는 행 — 캐시 재번역 판정(`_stale_against_glossary`)과 같은 매처·같은
         축이라, 그 판정이 요구하는 표기는 항상 실린다(어긋나면 실리지 않은 표기를 요구하는 무한
         재번역이 생긴다).
      ② 이름 조각이 원문에 있는 행 — 「Dr. Jaeger」가 「Grisha Jaeger」를, 「Marleyan」이 「Marley」를,
         「Long-Distance Scouting Formation」이 「Long-Distance Enemy Scouting Formation」을 부르는 경우다.
      ③ 원어 칸이 한국어인 교정 행(「에르빈 스미스 → 엘빈 스미스」) — 원문이 아니라 번역본 쪽 표기를
         바로잡는 행이라 원문 대조로는 고를 수 없다. 수가 적어 항상 싣는다.
    넘치게 넣으면 토큰만 조금 늘고 빠뜨리면 표기 안내를 잃으므로, ②는 넉넉하게 둔다.

    원어가 전혀 다른 이름으로 불린 자리(「Wall Church」 = 등재 「Order of the Walls」)는 안내를 잃는다.
    그 표기는 심판이 지적하고, 수리 재번역은 지적문이 부른 행을 함께 받는다(`repair_glossary_terms`).

    `names`(이름 행 원어 — `name_form_surfaces`)는 ①을 이름 꼴 등장으로만 본다: 「crave power」는 인물
    「Power」를 부르지 않는다. ②는 원래 짧은 이름의 대문자 등장만 보므로 그대로다.
    """
    if not terms:
        return {}
    surfaces = [surface for surface in terms if surface]
    present = _present_terms(text, possible_surfaces(text, surfaces), names)
    return {
        surface: ko
        for surface, ko in terms.items()
        if surface in present or not _LATIN.search(surface) or _calls_name_fragment(text, surface)
    }


def repair_glossary_terms(
    text: str, notes: Sequence[str], terms: Mapping[str, str], names: Collection[str] = frozenset()
) -> dict[str, str]:
    """수리 재번역 콜에 싣는 등재 용어 — 원문이 부르는 행 ∪ **지적문이 부르는 행**.

    전체 맵을 싣던 때 용어 블록이 수리 콜 입력의 약 78%였고, 그 맵이 오역도 불렀다(진격거 v1.1.9·
    9/26 잡 실측: 「Lord Reiss」→「발트 공」, 「the Founder's back」→「시조 유미르의 등」, 「Theo Magath uses
    the Cart Titan」→「피크 핑어를 미끼로」). 지적문이 요구하는 표기는 남겨야 수리가 수렴하므로 셋을 합친다.
      ① 첫 번역과 같은 행(`glossary_terms_for(text)`).
      ② 지적문을 원문처럼 대조한 행 — 지적은 원어 이름을 부르기도 한다(「Marleyans」·「Shiganshina」).
      ③ 확정 표기가 지적문에 **그대로** 나온 행 — 지적은 고칠 표기를 한국어로 적는다(「'월교' 표기를
         사용해야 한다」). 조사가 붙어 오므로 낱말 경계 없이 공백을 뺀 부분 문자열로 본다.
    두 잡의 수리 지적 794건이 요구한 등재 표기 가운데 이 규칙이 빠뜨린 것은 0건이었다.

    이름 행(`names`)은 원문이 그 낱말을 보통 낱말로만 쓴 자리에서 ②③으로도 싣지 않는다
    (`lowercase_only_mention`). 심판이 확정 표기 목록을 근거로 소문자 서술구에 등재 표기를 쓰라고 지적하면,
    ③이 그 행을 다시 실어 수리가 표기를 문장에 끼워 넣었다. 원문이 그 이름을 아예 안 부르거나 대문자로
    부르는 행은 지금처럼 싣는다(별칭 구제).
    """
    selected = glossary_terms_for(text, terms, names)
    note_text = "\n".join(note for note in notes if note)
    if not note_text:
        return selected
    selected.update(glossary_terms_for(note_text, terms, names))
    compact = re.sub(r"\s+", "", note_text)
    quoted = {
        chunk for chunk in (re.sub(r"[^가-힣]", "", q) for q in _QUOTED.findall(note_text)) if len(chunk) >= 2
    }
    text_words = {word.lower() for word in re.findall(r"[A-Za-z]{3,}", text)} - _NOTE_STOPWORDS
    for surface, ko in terms.items():
        if not surface or not ko:
            continue
        # 확정 표기가 지적문에 그대로 나온 행, 또는 지적이 표기 일부만 인용한 행(「두 곳의 ‘유리’를
        # ‘우리’로」 — 행은 「Uri Reiss → 우리 라이스」, 「‘벽외 조사’를 사용」 — 행은 「… → 조사병단 벽외
        # 조사」): 인용문의 한글이 그 행 표기 안에 들어 있고, 그 행의 원어 낱말이 원문에 있다.
        ko_compact = re.sub(r"[^가-힣]", "", ko)
        whole = re.sub(r"\s+", "", ko) in compact
        partial = any(chunk in ko_compact for chunk in quoted) and bool(
            text_words & {word.lower() for word in surface.split()}
        )
        if whole or partial:
            selected[surface] = ko
    return drop_lowercase_only_names(text, selected, names)


# 지적문에 따옴표로 인용된 **가장 안쪽** 조각 — 한글만 추려 대조한다(「키스 샤디스 — 단장」의 줄표 등).
# 바깥 인용이 안쪽 인용을 삼키면(「… ‘사령관’으로 …」) 정작 요구된 표기를 놓친다.
_QUOTED = re.compile(r"[‘'「\"“]([^‘'「\"“’'」\"”]{2,40})[’'」\"”]")
_NOTE_STOPWORDS = frozenset({"the", "and", "for", "with", "from"})


def judge_glossary_terms(
    source_text: str, view_text: str, terms: Mapping[str, str], names: Collection[str] = frozenset()
) -> dict[str, str]:
    """번역 뷰 심판에게 주는 확정 표기 — 이 뷰의 원문·번역본이 부르는 행만.

    전체 맵이 심판 입력의 약 32~44%였고, 원문에 없는 행을 끌어다 틀린 지적을 냈다(진격거 v1.1.9 실측:
    「Lord Reiss」를 「확정 표기는 발트 공」이라며 5건, 원문에 없는 「Mysterious syringe」를 요구 1건).
    뷰 단위로 고른다 — 심판은 뷰 전체를 한 번에 본다.
      ① 원문 전체에 `glossary_terms_for`(첫 번역과 같은 규칙).
      ② 번역본에 `glossary_terms_for` — 번역되지 않고 남은 원어를 잡는 행.
      ③ 확정 표기가 번역본에 그대로 나온 행, 또는 그 첫 어절(세 글자 이상)이 나온 행(「경질화」 →
         「Hardening ability → 경질화 능력」) — 심판이 표기 일관성을 보는 자리다.
      ④ 두 낱말 이상 원어가 대소문자 무시로 통째 나온 행(마지막 낱말은 뒤가 이어져도 된다 —
         「Split Persona」 ↔ 「split personality」).
    두 잡의 한국어 심판 지적 863건을 대조해 근거 행을 잃는 지적은 1건이었다 — 원문이 등재 원어와 다른
    말로 부른 「Wall Church」(= Order of the Walls)이고, 그 자리는 별칭 행 등재로 푼다.

    이름 행(`names`)은 ①②가 이름 꼴 등장만 보고(첫 번역과 같은 규칙), 원문이 그 낱말을 보통 낱말로만 쓴
    뷰에서는 ③④로도 싣지 않는다 — 번역본에 남은 「파워」(소문자 power의 오역)가 ③으로 목록에 오르면 심판이
    오역을 확정 표기로 읽는다. 원문이 첫 번역 기준으로 부르는 행(키 슬러그만 있는 성 행, 소문자로 통째 나온
    여러 낱말 이름 포함)은 이 제외에 걸리지 않는다(`lowercase_only_mention`). 그래서 이 제외로 빠지는 행은
    원문이 부르지 않는데 번역본·지적 쪽 규칙(②③④)으로만 올라온 행뿐이다 — 번역본이 보통 낱말 「trauma」를
    「트라우마」로 옮겨 ③의 첫 어절 규칙으로 올라온 「Trauma Team」 같은 행이다.
    """
    if not terms:
        return {}
    selected = glossary_terms_for(source_text, terms, names)
    selected.update(glossary_terms_for(view_text, terms, names))
    for surface, ko in terms.items():
        if not surface or not ko or surface in selected:
            continue
        words = ko.split()
        head = words[0] if words else ""
        if (
            ko in view_text
            or (len(head) >= 3 and head in view_text)
            or _runs_on(source_text, surface)
            or _calls_short_given_name(source_text, surface)
        ):
            selected[surface] = ko
    return drop_lowercase_only_names(source_text, selected, names)


def _calls_short_given_name(text: str, surface: str) -> bool:
    """두 낱말 이상 이름의 **세 글자** 낱말이 원문에 대문자 그대로 나오는가(「Eld」→「Eld Gin」·「Uri」).

    심판 목록 전용이다. 첫 번역에 이 행을 실으면 원문이 이름만 부른 자리에 성까지 옮기라는 안내가 되지만,
    심판에게는 「에르드」·「유리」 같은 오기를 확정 표기 「엘드」·「우리」에 대 볼 근거다.
    """
    words = [word.strip(".,'’()") for word in surface.split()]
    if len(words) < 2 or not all(word[:1].isupper() for word in words):
        return False
    return any(
        len(word) == 3 and not is_title_token(word.lower()) and _word_in(text, word, ignore_case=False)
        for word in words
    )


def _runs_on(text: str, surface: str) -> bool:
    """두 낱말 이상 원어가 대소문자 무시로 통째 나오는가 — 마지막 낱말은 뒤가 이어져도 된다."""
    words = surface.split()
    if len(words) < 2:
        return False
    body = r"\s+".join(re.escape(word) for word in words)
    return re.search(rf"(?<![\w-]){body}\w*", text, re.IGNORECASE) is not None


_LATIN = re.compile(r"[A-Za-z]")

# 이름 조각 규칙에서 빼는 일반어 — 대문자로 흔히 쓰여 등재 행 여럿을 한꺼번에 끌어오는 낱말만 둔다.
# 넓히면 부분 이름(「Interior Squad」→「First Interior Squad」)을 놓치므로 최소로 둔다.
_FRAGMENT_COMMON_WORDS: frozenset[str] = frozenset(
    {"wall", "walls", "titan", "titans", "district", "squad", "battle", "corps", "regiment"}
)

# 조각 뒤에 붙어도 같은 이름으로 보는 꼬리 — 소유격·복수·민족 형용사(「Marley」→「Marleyan」).
_FRAGMENT_TAIL = r"(?:'s|’s|s|es|n|an|ns|ans)?"


def _calls_name_fragment(text: str, surface: str) -> bool:
    """등재 원어의 이름 낱말이 원문에 나오는가 — 짧은 이름은 하나, 긴 이름은 둘 이상.

    1~3낱말이고 전부 대문자로 시작하는 이름은 낱말 하나가 대문자 그대로 나오면 부른 것으로 본다.
    네 낱말 이상인 용어(작전·진형 이름)는 대소문자를 가리지 않고 낱말 둘 이상이 함께 나올 때만 본다 —
    긴 용어를 원문이 줄여 부르는 경우가 많고, 낱말 하나로는 일반 표현과 갈리지 않는다.
    """
    words = [word.strip(".,'’()") for word in surface.split()]
    tokens = [
        word
        for word in words
        if len(word) >= 4
        and word.lower() not in _FRAGMENT_COMMON_WORDS
        and not is_title_token(word.lower())
    ]
    if not tokens:
        return False
    if len(words) <= 3 and all(word[:1].isupper() for word in words):
        return any(_word_in(text, token, ignore_case=False) for token in tokens)
    return sum(_word_in(text, token, ignore_case=True) for token in tokens) >= 2


def _word_in(text: str, token: str, *, ignore_case: bool) -> bool:
    stem = token[:-1] if len(token) > 4 and token.endswith("s") and not token.endswith("ss") else token
    pattern = rf"(?<![\w-]){re.escape(stem)}{_FRAGMENT_TAIL}(?![\w-])"
    return re.search(pattern, text, re.IGNORECASE if ignore_case else 0) is not None


def translation_namespace(*, lang: str, generation: int | None = None) -> str:
    """번역 캐시 무효화 축 — **캐시 키는 원문 문자열, 무효화는 이 네임스페이스**.

    - 캐시 **키 = 원문 문자열만**이다(확정 문면). 등재 표기 교정은 캐시를 무효화하지
      않는다 — 표기 일관성의 반영 권위는 gate②의 결정적 교체이고, 글로서리를 무효화 축에 넣으면 용어
      1건 교정에 그 언어의 전 문자열이 재번역된다(비용 폭발 + 확정 문면 위반).
    - 무효화 축은 **대상 언어와 번역 산출 세대**뿐이다. 번역 모델·프롬프트 버전은 축이 아니다 — 비용을
      줄이려고 프롬프트를 손보거나 모델을 바꿔도 이미 옮긴 문자열은 그대로 쓰고, 새 문자열부터 새
      제조법으로 옮긴다. 어느 제조법의 번역인지는 행이 기억한다(`TranslationCache.origins`). 산출을
      바꾸려는 변경이면 번역 세대를 올리고, 그러면 새 네임스페이스라 전 문자열이 다시 옮겨진다.

    1세대는 정의 교체 이전의 네임스페이스 문자열(v1.2.0 운영 번역 모델·프롬프트 버전)을 그대로 쓴다 —
    행을 옮기지 않고 그 시절 번역을 이어 쓰기 위해서다.

    실패 문자열은 애초에 캐시에 들어가지 않으므로 실패 폴백이 네임스페이스를 넘어 전파되는
    경로는 없다.
    """
    generation = GENERATIONS[AXIS_TRANSLATION] if generation is None else generation
    if generation == 1:
        return V120.translation_namespace(lang)
    return f"{lang}|gen={generation}"


@runtime_checkable
class TranslationCacheStore(Protocol):
    """번역 캐시 저장 경계 — **잡·레인·뷰를 가로질러 재사용**되는 파이프라인 자산.

    조립 호출마다 새 캐시를 만들면 "신규 문자열만 LLM" 문면이 성립하지 않는다 — 같은 문자열이
    뷰 수만큼 재번역된다. 구현은 인메모리(현행 — 프로세스 수명)·PG(범위 밖).
    """

    def cache_for(self, namespace: str, *, recipe: str = "") -> TranslationCache:
        """네임스페이스의 캐시를 돌려준다. **같은 네임스페이스면 같은 캐시**(쓰기가 공유된다).

        `recipe` = 새로 넣는 번역에 찍을 출처(「모델|프롬프트 버전」).
        """
        ...


@dataclass
class InMemoryTranslationCacheStore:
    """프로세스 수명 번역 캐시 저장소 — 한 런의 전 뷰·전 레인이 같은 캐시를 공유한다.

    수명이 프로세스인 것은 현행 파이프라인 스토어 전체와 같은 층위다(PG 어댑터는 범위 밖). 런을 넘는
    재사용이 없으므로 잡 간 amortize는 아직 성립하지 않는다 — 그 승격은 PG 어댑터 몫이다.
    """

    namespaces: dict[str, TranslationCache] = field(default_factory=dict)

    def cache_for(self, namespace: str, *, recipe: str = "") -> TranslationCache:
        cache = self.namespaces.setdefault(namespace, TranslationCache())
        if recipe:
            cache.recipe = recipe
        return cache

    @property
    def cached_strings(self) -> int:
        """진단 축 — 전 네임스페이스 누적 문자열 수(캐시 적중 관측의 모수)."""
        return sum(len(cache.entries) for cache in self.namespaces.values())


# 사유 문자열에 실을 예외 메시지 머리말 길이(사유 행이 한 줄로 읽히게).
_FAILURE_DETAIL_CHARS = 120

_LOCALIZE_PURPOSE = "materialize:localize"
_REPAIR_PURPOSE = "materialize:repair-localize"
# 원문에 없는 외국 문자가 섞인 번역을 경량 티어로 다시 옮기는 횟수. 경량 티어는 운영 첫 번역 약 2,500콜에서
# 한 번도 섞지 않았다 — 한 번이면 우연한 섞임은 걸러지고, 그래도 섞이면 그대로 두고 사람에게 넘긴다.
_SCRIPT_RETRIES = 1


class ForeignScriptError(ValueError):
    """다시 옮기던 콜이 예외로 끝났을 때 「왜 다시 옮겼는가」를 사유에 남기는 표지 — 섞인 덩어리만 싣는다."""


def script_allowed(glossary_terms: Mapping[str, str], instruction: str = "") -> str:
    """원문 밖이어도 번역본에 나와도 되는 글자 — 주입한 등재 표기와 검수자 지침(원제 병기 요청 등).

    심판 지적은 넣지 않는다: 「말(馬)」은 지적이 적은 한자를 수리가 그대로 베낀 것이었다. 번역기·수리
    판정·보존분 거름·검수 지적이 이 하나를 같이 쓴다 — 기준이 갈리면 한쪽이 받아들인 번역을 다른 쪽이
    버려 같은 수리가 되풀이된다.
    """
    return "".join(glossary_terms.values()) + (instruction or "")


def _stale_against_glossary(
    text: str,
    cached: str,
    terms: Mapping[str, str],
    withdrawn: Iterable[tuple[str, str]] = (),
    retired: Sequence[RetiredNotation] = (),
    names: Collection[str] = frozenset(),
) -> bool:
    """캐시된 번역이 **지금 등재 표기를 안 싣고 있는가** — 그러면 그 번역은 등재 이전 것이다.

    캐시 키는 원문 문자열뿐이고 무효화 축은 언어·번역 세대라 글로서리가 없다. 그래서
    어드민이 표기를 등재해도 같은 원문은 캐시 적중으로 **등재 이전 번역**을 그대로 다시 실었다 —
    뷰를 다시 만들어도 본문이 안 바뀌는 자리가 이것이다.

    판정은 원문 쪽과 번역 쪽을 함께 본다: 원문에 등재 원어가 있는데 번역본에 그 확정 표기가 없으면
    등재가 그 문장에 아직 안 닿은 것이다. 단 그 원어가 표기가 이미 실린 다른 등재 원어의 등장 안에서만
    불렸으면(「Wall Maria」 안의 「Wall」) 그 자리는 긴 쪽 표기가 맡는다. 호출부가 **결정적 치환을 먼저
    태운 값**을 넘기므로, 음차 골격이 같아 그 치환이 이미 고치는 자리는 여기까지 오지 않는다 — 남는
    것은 골격이 갈려(「학장」과 「교장」) 결정적으로 이을 수 없는 자리뿐이고, 그것이 재번역이 값을 하는
    유일한 갈래다.

    반대 방향도 함께 본다: 어드민이 무른 표기가 번역본에 남아 있으면 그것도 등재 시절 번역이다.
    물린 행은 주입 맵에 오지 않아 위 비교로는 영영 안 걸리므로 목록을 (원어, 표기) 쌍으로 따로 받는다 —
    등재를 무르는 뜻이 「그 표면을 일반 번역으로 돌려보내라」인데, 이미 옮겨진 문장이 안 바뀌면 그 판정이
    앞으로 만들어질 문장에만 걸린다. 다만 그 표기가 **이 원문이 부른 원어의 번역 자리**일 때만이다:
    원문이 물린 행의 원어를 부르고(등재 판정과 같은 매처·같은 축), 번역본에 그 표기가 이름 꼴로 실렸을
    때(`notation_stands_as_name`). 문자열 포함만 보던 동안 「Division → 과」 철회 하나가 조사 「과」가
    든 캐시 문장을 전부 다시 옮겼고(실측 체인소 맨 반영 잡 번역 714콜), 다시 옮긴 번역에도 조사는 또
    있으니 그 뷰가 다시 만들어질 때마다 같은 재번역이 되풀이됐다.

    ⚠️ 원문 쪽 판정은 **해시 성분과 같은 매처**를 쓴다. 부분 문자열로 보면 양쪽으로 새고, 그러면
    같은 글로서리를 보는 두 소비처가 어긋난다 — 실측: 어드민이 「Cursed Corpse」 표기를 고치면
    해시는 9건을 갈아야 한다고 보는데 부분 문자열 캐시 판정은 4건만 비운다(뷰는 새로 만들어지고
    문장은 교정 전 그대로). 반대로 「Jujutsu Tech」는 「Jujutsu Technical School」 안쪽에 걸려
    11건이 헛돈다.

    ⚠️ 등재 쪽 원문 판정은 **번역 입력 선별과 같은 기준**이다(`_present_terms` — 이름 행 `names`는 이름 꼴
    등장만). 「crave power」에서 인물 「Power」의 표기 「파워」를 요구하면, 그 행을 싣지 않는 선별과 어긋나
    맞게 옮긴 「힘」을 볼 때마다 다시 번역하고 틀린 「파워」만 캐시에 굳는다. 물린 행 쪽은 대소문자를 접은
    채 둔다 — 옛 선별(대소문자 무시)로 그 표기가 실려 굳은 문장을 찾아야 하기 때문이다.
    """
    if any(_retired_in(text, cached, rule) for rule in retired):
        return True
    # 물린 표기 쪽은 번역본 판정(문자열 연산)으로 먼저 좁히고, 원문 판정은 등재 쪽과 한 번에 돈다 —
    # 매처가 표면마다 독립이라 합쳐 불러도 판정은 같고 원문 접힘은 한 번이다.
    recalled = list(
        dict.fromkeys(
            surface
            for surface, ko in withdrawn
            if surface and ko and notation_stands_as_name(ko, cached)
        )
    )
    candidates = [
        surface for surface, ko in terms.items() if surface and ko and not _notation_in(ko, cached)
    ]
    if not recalled and not candidates:
        return False
    present = set(present_surfaces(text, recalled, strict=False)) if recalled else set()
    # 물린 행이 이 원문에 걸렸는지는 **등재 시절 번역 콜의 주입 선별**(`glossary_terms_for`)과 같은 기준으로
    # 본다 — 원어 전체 등장 ∪ 이름 조각 ∪ 라틴 글자 없는 원어. 원문이 「Yuji」만 불러도 그 시절 콜은
    # 「Yuji Itadori → 이타도리 유지」를 실었으니, 원어 전체만 보면 그렇게 굳은 문장이 철회 뒤에도 남는다.
    if any(
        surface in present or not _LATIN.search(surface) or _calls_name_fragment(text, surface)
        for surface in recalled
    ):
        return True
    called = _present_terms(text, candidates, names) if candidates else set()
    demanded = [surface for surface in candidates if surface in called]
    if not demanded:
        return False
    # 표기가 번역에 실린 등재 표면의 등장 안쪽(또는 겹친 자리)에서만 불린 표면은 제 표기를 요구하지
    # 않는다 — 「Wall Maria」 안의 「Wall」, 「Commander Erwin Smith」의 두 이름. 올바른 번역에는 짧은
    # 쪽 표기(「벽」)가 없으니, 이것을 요구하면 캐시가 영원히 스테일이라 같은 문장이 뷰마다 다시 번역된다.
    satisfied = [surface for surface, ko in terms.items() if surface and ko and _notation_in(ko, cached)]
    # 구간은 이름 꼴 판정용 원문에서 받는다 — 같은 길이라 구간이 원문과 같고, 이름 행 판정이
    # `_present_terms`와 같은 기준(키 안 슬러그 낱말은 이름 꼴)으로 선다.
    keyed = _name_form_text(text)
    covered = [
        (start, end)
        for _, start, end in detect_spans(keyed, possible_surfaces(text, satisfied), cased=names)
    ]
    return any(
        not any(
            # 요구된 등장 **안쪽**에 든 짧은 표면은 가림막이 아니다 — 새로 등재된 「Wall Maria」가 요구되는데
            # 캐시에 「벽」만 있으면(「마리아 장벽」) 그것이 바로 등재 이전 번역이다.
            start < c_end and c_start < end and not (start <= c_start and c_end <= end)
            for c_start, c_end in covered
        )
        for _, start, end in detect_spans(keyed, demanded, cased=names)
    )


# 민족·출신 표기의 꼬리 — 「Eldian → 에르디아인」은 형용사로 쓰이면 「에르디아 역사」가 맞는 번역이다.
_DEMONYM_TAIL = "인"


def _notation_in(ko: str, cached: str) -> bool:
    """확정 표기가 번역본에 실렸는가 — 「~인」 민족 표기는 몸통만 실려도 실린 것이다.

    원어 「Eldian」은 사람(「에르디아인」)도 수식어(「에르디아 역사」·「에르디아 왕가」)도 된다. 표기를
    통째로 요구하면 수식어로 옳게 옮긴 문장이 늘 등재 이전 번역으로 판정돼 같은 문장이 뷰마다 다시
    번역됐다(진격거 v1.1.9 36콜).
    """
    if ko in cached:
        return True
    if len(ko) < 3 or not ko.endswith(_DEMONYM_TAIL):
        return False
    # 몸통이 **낱말 끝**에 설 때만(「에르디아 역사」·「에르디아의」) — 뒤에 한글이 이어지면 다른 낱말이다
    # (「지옥의 처형인」의 몸통 「지옥의 처형」이 「처형자」에 걸리면 교정이 캐시에 안 닿는다).
    stem = re.escape(ko[: -len(_DEMONYM_TAIL)])
    return re.search(stem + r"(?:의)?(?![가-힣])", cached) is not None


def _retired_in(text: str, cached: str, rule: RetiredNotation) -> bool:
    """캐시 번역이 은퇴한 표기를 **이 원문이 부른 이름 자리에** 싣고 있는가.

    새 표기가 옛 표기의 부분 문자열이면(「리바이」⊂「리바이 아커만」) 위의 등재 표기 판정이 못 잡는다 —
    옛 번역에도 새 표기가 들어 있다. 그래서 옛 표기 쪽을 본다. 원문이 그 이름을 성까지 부른 자리(정당한
    표면)가 있으면 옛 표기가 맞는 번역일 수 있어 건드리지 않는다. 원문이 그 이름을 안 부르면 옛 표기가
    어디서 왔는지 알 수 없어 판정하지 않는다.
    """
    # 지금 표기를 지우는 것은 **표기가 늘어난 경우**(옛 표기 ⊂ 지금 표기)뿐이다 — 지금 표기 자리를 옛 표기로
    # 오인하지 않게. 줄어든 경우(지금 표기 ⊂ 옛 표기, 「리바이」⊂「리바이 아커만」)에 지우면 옛 표기까지
    # 깨져 판정이 늘 거짓이 된다(실측: 캐시 번역의 「리바이 아커만」이 9화부터 한국어 뷰 209장에 남았다).
    if rule.current_ko and rule.current_ko != rule.retired_ko and rule.retired_ko in rule.current_ko:
        cached = cached.replace(rule.current_ko, "")
    if not rule.retired_ko or rule.retired_ko not in cached:
        return False
    if not present_surfaces(text, [rule.surface_en], strict=False):
        return False
    return not calls_name(text, rule.legit_en)


def _notes_for(text: str, repair_notes: Sequence[tuple[str, str]]) -> tuple[str, ...]:
    """이 문자열에 걸린 지적만 — 전 문자열에 싣던 동안 멀쩡한 콜까지 길어져 타임아웃이 났다.

    심판은 본문을 그대로 옮겨 적지 않는다(앞뒤를 자르거나 줄바꿈을 공백으로 바꾼다). 공백을
    접어 비교하고 포함도 허용한다 — 정확 일치만 보면 거의 못 맞혀 지적이 어디에도 안 실린다.

    지적 목록을 인자로 받는다: 번역기 객체는 노드당 하나이고 유닛은 병렬로 도는데, 이 값을
    객체에 얹으면 옆 패스가 끝나며 지워 간다.
    """
    folded = " ".join(text.split())
    return tuple(
        note
        for quoted, note in repair_notes
        if quoted and (q := " ".join(quoted.split())) and (q in folded or folded in q)
    )


def _note_failure(exc: BaseException, failures: list[str]) -> None:
    """번역 실패 사유를 이 패스의 기록에 남긴다 — 예외 종류 + 메시지 머리말.

    원문은 담지 않는다(사유 행은 어드민 표면까지 가고 원문 비저장 규율이 거기에도 걸린다).
    같은 사유가 반복되면 한 번만 센다 — 뷰 하나에 문자열이 여럿이라 그대로 쌓으면 사유 행이
    같은 문장으로 뒤덮인다.

    기록 그릇도 패스 지역값을 받는다(`_notes_for`와 같은 이유).
    """
    head = " ".join(str(exc).split())[:_FAILURE_DETAIL_CHARS]
    reason = f"{type(exc).__name__}: {head}" if head else type(exc).__name__
    if reason not in failures:
        failures.append(reason)


@dataclass(frozen=True)
class LocalizeResult:
    """localize 산출 — 번역된 payload + 성패. ok=False면 뷰 draft 유지(폴백 미게시).

    정본·문체 5종은 **검수 신호 표면**이고 `ok`에 들어가지 않는다: 표기 흔들림도 존댓말 종결도
    스포일러가 아니라 편집 품질이라, 그걸로 뷰를 draft에 묶으면 게시가 번역 문체에 인질이 된다.
    안전 권위는 그대로 게이트에 있다.
    """

    payload: Mapping[str, Any]
    ok: bool
    new_translations: int = 0
    failed_sources: tuple[str, ...] = ()
    # 문단 수가 어긋나 재호출·문단별 번역으로 떨어진 문자열 수 — 조용한 폴백 금지(관측 표면).
    paragraph_repairs: int = 0
    # 실패의 **사유**(예외 종류·머리말). 종전에는 `except Exception: return None`이 사유를 통째로
    # 삼켜, 실측에서 뷰 500개 중 168개가 번역 실패로 격리됐는데 그게 한도 초과인지 스키마 거부인지
    # 파싱 실패인지 어디에도 남지 않았다 — 원인을 시간 분포로 역추론해야 했다. 실패가 정상 경로로
    # 흡수되는 자리일수록 왜 실패했는지는 남아야 한다.
    failure_reasons: tuple[str, ...] = ()
    canon_fixed: tuple[str, ...] = ()  # 정본으로 되돌린 변형 표기
    canon_misses: tuple[tuple[str, str], ...] = ()  # (등재 원어, 정본) — 정본 없으면 정본 자리가 빈다
    canon_ambiguous: tuple[str, ...] = ()  # 골격이 겹쳐 치환 자격을 잃은 정본(복수 후보)
    style_violations: tuple[str, ...] = ()  # 존댓말 종결 어미 조각
    # 등재끼리의 모순 (정본, 수렴본) — 파생 등재가 자기 안에 다른 정본의 변형을 품은 경우.
    # 프로즈가 아니라 **글로서리 행**을 고쳐야 하는 축이라 미수렴과 따로 낸다: 여기 실린 쌍은
    # 그 작품의 등재 집합만 보고 나오므로 뷰마다 같은 값이고, 고칠 자리는 등재 검수 큐다.
    canon_conflicts: tuple[tuple[str, str], ...] = ()
    # (원문, **최종 렌더 문자열**) 대응. 번역 캐시로 대신할 수 없다 — 캐시에 든 값은 정본 치환
    # **전** 번역본인데(치환이 캐시에 굳지 않게 한 규약), 심판이 채점하는 뷰는 치환을 **거친 뒤**의
    # 텍스트다. 그 차이 때문에 수리가 심판의 인용을 캐시 값과 대조하다 못 맞혀 섹션을 통째로 다시
    # 번역했다(실측 9차: 수리 번역 27콜 중 26콜이 통상 패스와 바이트 단위로 동일). 좌표의 언어만
    # 맞추고 단계를 안 맞추면 같은 자리에서 다시 어긋난다.
    rendered: tuple[tuple[str, str], ...] = ()


class Localizer:
    """localize 서비스 — 문자열 캐시 + 글로서리 강제 주입 + 산출 위 정본 규율. 실패 = 뷰 draft 유지."""

    def __init__(
        self, llm: StructuredExtractionClient, *, model: str, repair_model: str = ""
    ) -> None:
        # 경계를 **생성 시점에** 확인한다: 번역 실패는 뷰 draft 유지로 흡수되는 정상 경로라,
        # 산문 클라이언트가 물린 조립은 "전 문자열 번역 실패"라는 모델 산출 문제로 위장된다.
        # 조립 결손과 채널 사망이 같은 모양으로 보이면 어느 쪽인지 아무도 모른다.
        if not hasattr(llm, "complete_structured"):
            msg = (
                "localize 번역 경계에 구조화 채널이 없다 — 산문 클라이언트가 물렸다"
                "(게시 본문과 모델 숙고를 가르는 강제가 통째로 사라지는 배선)"
            )
            raise TypeError(msg)
        self._llm = llm  # **구조화 채널**(산문 폴백 없음 — 게시 본문은 `text` 필드에서만 온다).
        self._model = model  # 잡 설정 주입값(생성 경량 티어 — 코드 기본값 금지).
        # 수리 재번역 티어 — 지적 노트가 실리는 콜만 이 모델로 태운다(빈 값 = 승급 없음, 종전 거동).
        # 근거: 경량 티어 재번역이 같은 오역·새 비문을 반복해 1라운드 정체가 확정되던 실측 —
        # 「만드는 일은 경량, 맞다·틀리다를 가르는 좁은 구간만 상위 티어」 원칙의 그 좁은 구간이다.
        self._repair_model = repair_model
        # 패스마다 달라지는 값(지적 노트·실패 사유)은 **인스턴스에 두지 않는다**. 이 객체는 노드당
        # 하나인데 유닛은 스레드로 병렬 제출되므로, 여기 얹으면 다른 뷰의 패스가 끝나면서 진행
        # 중인 패스의 값을 지운다(실측: 수리 라운드 번역 15콜 중 2콜이 지적 없이 경량 모델로
        # 나갔고, 그 결과 같은 오역이 그대로 돌아와 정체가 확정됐다). 패스 지역값으로 관통한다.

    @property
    def model(self) -> str:
        """번역 모델 — 제조법(캐시 행의 출처 · 뷰 제조 기록). 캐시 네임스페이스 축은 아니다."""
        return self._model

    @property
    def repair_model(self) -> str:
        """지적·지침이 실린 재번역의 모델(빈 값 = 승급 없음) — 제조 기록의 수리 번역 출처."""
        return self._repair_model

    @property
    def prompt_version(self) -> str:
        return LOCALIZE_PROMPT_VERSION

    def localize_payload(
        self,
        payload: Mapping[str, Any],
        *,
        block: str,
        glossary_rows: Sequence[GlossaryRow] = (),
        cache: TranslationCache | None = None,
        protected: frozenset[str] = frozenset(),
        repair_notes: Sequence[tuple[str, str]] = (),
        withdrawn_notations: frozenset[tuple[str, str]] = frozenset(),
        instruction: str = "",
        retired_notations: Sequence[RetiredNotation] = (),
    ) -> LocalizeResult:
        """payload 프로즈 문자열 전수 번역(코드 소유 필드·보호 집합·구조값 제외).

        `block`은 필수다 — 코드 소유 필드 경로는 블록마다 다르고, 생략을 허용하면 그 호출만 조용히
        무방비가 된다(과소보호 = 열거값 번역 = 계약 위반 격리). 블록 enum 밖 값이면
        `UnknownBlockError`로 즉시 멈춘다. 실패 시 ok=False(draft 유지).

        번역본을 받은 자리에서 글로서리 정본 치환을 걸고(캐시 적중분도 같은 자리를 지난다 — 안
        그러면 같은 원문이 뷰마다 다른 표기로 나간다), 수렴하지 못한 표기와 존댓말 종결을 신호로
        낸다. 문체 검사만은 **번역 대상 밖 문자열까지** 훑는다(한국어로 직접 입력된 원문 슬롯).
        """
        cache = cache if cache is not None else TranslationCache()
        # 이 패스에만 유효한 값 — 지역 변수로 든다(병렬 패스가 서로의 값을 지우지 않게).
        notes_index = tuple(repair_notes)
        failures: list[str] = []
        protected = protected | _non_prose_values(payload)
        glossary_terms = glossary_injection_terms(glossary_rows)
        names = name_form_surfaces(glossary_rows)
        allowed = script_allowed(glossary_terms, instruction)
        canon = build_canon_index(glossary_rows)
        new_count = 0
        paragraph_repairs = 0
        failed: list[str] = []
        fixed: list[str] = []
        missed: list[tuple[str, str]] = []
        rendered: dict[str, str] = {}

        def _transform(text: str) -> tuple[str, bool]:
            nonlocal new_count, paragraph_repairs
            if not _is_translatable(text, protected):
                return text, False
            cached = cache.get(text)
            if cached is not None and _stale_against_glossary(
                # **결정적 치환을 먼저 태운 값**으로 판정한다 — 음차 골격이 같은 표기는 그 치환이
                # 이미 고치므로 재번역이 순수 낭비다(캐시 적중이 값을 하는 자리를 지운다).
                text,
                canonicalize_text(cached, canon, protected=protected)[0],
                glossary_terms,
                withdrawn_notations,
                retired_notations,
                names,
            ):
                cached = None  # 치환으로도 안 닿는다 — 등재 이전 번역이라 다시 옮긴다.
            if cached is None:
                translated = self._translate(
                    text,
                    glossary_terms,
                    notes=_notes_for(text, notes_index),
                    failures=failures,
                    instruction=instruction,
                    names=names,
                )
                if translated is None:
                    failed.append(text)
                    return text, False
                preserved, repaired = self._preserve_paragraphs(
                    text,
                    translated,
                    glossary_terms,
                    notes_index=notes_index,
                    failures=failures,
                    instruction=instruction,
                    names=names,
                )
                if preserved is None:
                    failed.append(text)
                    return text, False
                translated = preserved
                paragraph_repairs += repaired
                # 캐시에 들어가는 것은 **치환 전** 번역본이다(정본 교정이 캐시에 굳지 않게). 다시 옮겨도
                # 외국 문자가 남은 번역은 그대로 쓰되 캐시에는 안 넣는다 — 같은 원문을 쓰는 다른 뷰로
                # 번지지 않고, 이 뷰가 다음에 조립될 때 다시 옮긴다(검수 지적은 조립이 올린다).
                if not foreign_script_runs(translated, text, allowed=allowed):
                    cache.put(text, translated)
                new_count += 1
            else:
                translated = cached
            canonical, hits = canonicalize_text(translated, canon, protected=protected)
            fixed.extend(hits)
            missed.extend(term_canon_misses(text, canonical, canon))
            # 수리가 심판의 인용을 원문으로 되돌리는 축 — 심판은 **이 값**을 보고 인용한다.
            rendered[text] = canonical
            return canonical, canonical != text

        translated_payload, _ = walk_strings(
            dict(payload), _transform, skip_paths=non_translatable_paths(block)
        )
        return LocalizeResult(
            payload=translated_payload,
            ok=not failed,
            new_translations=new_count,
            paragraph_repairs=paragraph_repairs,
            failed_sources=tuple(failed),
            failure_reasons=tuple(failures),
            canon_fixed=tuple(dict.fromkeys(fixed)),
            canon_misses=tuple(sorted(set(missed))),
            canon_ambiguous=canon.ambiguous,
            style_violations=style_violations(translated_payload),
            canon_conflicts=derived_canon_conflicts(canon),
            rendered=tuple(rendered.items()),
        )

    def _preserve_paragraphs(
        self,
        source: str,
        translated: str,
        glossary_terms: dict[str, str],
        *,
        notes_index: tuple[tuple[str, str], ...],
        failures: list[str],
        instruction: str,
        names: Collection[str] = frozenset(),
    ) -> tuple[str | None, int]:
        """원문의 문단 수를 번역이 지키게 한다 — (번역본, 수리 횟수). 수리 불능이면 (None, 1).

        원어 뷰는 회차 경계(fold)와 생각 단위(요약·카드 프롬프트)로 문단을 나누는데, 번역기가 그것을
        한 문단으로 합치던 것이 실측 6건 중 3건이었다. 순서는 ① system 규칙(첫 콜) ② 문단 수를 명시한
        재호출 ③ 문단별 번역 후 잇기다. ③은 문단 사이 표기 일관성이 흔들릴 수 있어 마지막이다(같은
        글에서 「에르빈 단장」과 「엘빈 스미스」가 갈린 실측). 한 문단짜리 원문은 검증 대상이 아니다.
        """
        want = paragraph_count(source)
        if want <= 1 or paragraph_count(translated) == want:
            return translated, 0
        retried = self._translate(
            source,
            glossary_terms,
            notes=_notes_for(source, notes_index),
            failures=failures,
            instruction=instruction,
            structure_note=PARAGRAPH_STRUCTURE_NOTE.format(count=want),
            names=names,
        )
        if retried is not None and paragraph_count(retried) == want:
            return retried, 1
        parts: list[str] = []
        for paragraph in split_paragraphs(source):
            piece = self._translate(
                paragraph,
                glossary_terms,
                notes=_notes_for(paragraph, notes_index),
                failures=failures,
                instruction=instruction,
                names=names,
            )
            if piece is None:
                return None, 1
            parts.append(piece.strip())
        return "\n\n".join(parts), 1

    def _translate(
        self,
        text: str,
        glossary_terms: dict[str, str],
        *,
        notes: tuple[str, ...],
        failures: list[str],
        instruction: str = "",
        structure_note: str = "",
        names: Collection[str] = frozenset(),
    ) -> str | None:
        """단일 문자열 번역 — 실패(예외·계약 위반·빈 산출)면 None(폴백 미캐시).

        **구조화 채널**(`{reasoning, text}`)이라 모델의 숙고·선택지 논의는 `reasoning`에 남고 여기
        반환되는 것은 `text`뿐이다. 짧은 제목 하나를 옮기며 후보를 나열하고 택1을 선언한 산출이
        그대로 게시 본문이 됐던 자리가 이 콜이다(실측).

        형태 위반을 원문 문자열로 되돌리지 않는다: 그 폴백이 곧 산문 채널의 복원이고, 게다가
        실패분은 캐시에 들어가지 않으므로 다음 물질화가 그 문자열을 다시 집는다. 대신 빈 본문·형태
        위반은 사유를 남기고 시도 목록의 다음 시도로 한 번 더 옮긴다(아래 섞임 재시도와 같은 목록).

        원문에 없는 외국 문자(`foreign_script_runs`)가 섞이면 경량 티어로 `_SCRIPT_RETRIES`번 다시 옮긴다.
        끝내 섞이면 **마지막 산출을 그대로** 돌려준다 — 실패로 치면 뷰가 통째로 격리되거나 가림으로
        떨어지는데, 낱말 하나 때문에 그럴 일은 아니다. 캐시 제외·수리 반려·검수 지적은 부르는 쪽이 한다.
        """
        # 지적 노트가 실린 콜 = 수리 재번역 — 티어 승급 모델이 주입돼 있으면 그쪽으로 태운다.
        # 사고 강도 표의 용도도 갈라 싣는다(OpenAI 경로는 표에 없는 용도가 정수 기본값을 받아
        # 호출이 거부된다 — 표 명시가 계약이다).
        # 검수자 수리 지침이 실린 콜도 수리 재번역이다 — 같은 티어 승급을 받는다.
        escalate = bool(notes or instruction) and bool(self._repair_model)
        # 첫 번역은 이 원문이 부르는 등재 행만, 수리 재번역은 거기에 지적문이 부르는 행을 더해 싣는다.
        # 검수자 지침 콜은 전체를 싣는다 — 사람이 적은 지침은 어떤 표기를 부를지 대조로 다 알 수 없다.
        # 다만 원문이 보통 낱말로만 쓴 이름 행은 뺀다: 「반드시 등재 표기대로」 지시와 함께
        # 「Power => 파워」가 실리면 「crave power」를 다시 「파워」로 옮길 수 있다(수리 입력과 같은 조건).
        if instruction:
            terms = drop_lowercase_only_names(text, glossary_terms, names)
        elif notes:
            terms = repair_glossary_terms(text, notes, glossary_terms, names)
        else:
            terms = glossary_terms_for(text, glossary_terms, names)
        # 직전 지적을 함께 싣는다 — 다시 시키기만 하고 무엇이 틀렸는지 말하지 않으면 같은 오역이 그대로
        # 다시 나온다(실측: 같은 지적이 재판정에서 반복).
        def _prompt(*, empty_retry: bool = False) -> str:
            return localize_user_prompt(
                text,
                terms,
                repair_notes=notes,
                instruction=instruction,
                structure_note=structure_note,
                empty_retry=empty_retry,
            )

        user = _prompt()
        # 원문에 없는 외국 문자가 섞이면 **생성 경량 티어로** 다시 옮긴다. 섞는 쪽은 수리 티어였다(운영
        # 수리 재번역 836콜 중 7콜, 경량 티어 첫 번역 약 2,500콜 중 0콜). 같은 문장은 수리 티어로 다시
        # 시켜도 같은 단어를 섞었다(「upcoming」 → 힌디어 「आगामी」 3콜 중 3콜) — 같은 모델 재추첨은 답이
        # 아니다. 프롬프트는 그대로다(문구를 늘리면 번역 축 제조법이 바뀐다).
        allowed = script_allowed(glossary_terms, instruction)
        leaked: tuple[str, ...] = ()
        translated: str | None = None
        held: str | None = None  # 섞임 때문에 다시 옮기기 전에 손에 든 번역
        first = (self._repair_model, _REPAIR_PURPOSE) if escalate else (self._model, _LOCALIZE_PURPOSE)
        attempts = (first, *((self._model, _LOCALIZE_PURPOSE),) * _SCRIPT_RETRIES)
        for model, purpose in attempts:
            try:
                out = self._llm.complete_structured(
                    model=model,
                    system=LOCALIZE_SYSTEM,
                    user=user,
                    schema=PROSE_TEXT_SCHEMA,
                    purpose=purpose,
                )
            except Exception as exc:  # 실패는 draft 유지로 흡수되는 정상 경로다.
                if getattr(exc, "aborts_run", False):
                    # 런 전체가 멈춰야 하는 사유(콜 예산 소진)는 번역 실패로 흡수하지 않는다 —
                    # 흡수하면 예산이 바닥났다는 사실이 「이 뷰의 번역이 안 됐다」로 위장된다.
                    raise
                if leaked:
                    # 섞임 때문에 다시 옮기던 콜이 실패했다(시간 초과 등) — 손에 든 번역을 버리면 낱말 하나
                    # 때문에 뷰가 번역 실패로 격리된다. 섞인 번역을 그대로 쓰고, 왜 다시 옮겼는지를 남긴다.
                    _note_failure(ForeignScriptError("·".join(leaked)), failures)
                    _note_failure(exc, failures)
                    return translated
                _note_failure(exc, failures)
                return None
            try:
                translated = prose_text(out)
            except Exception as exc:  # 계약 위반 산출도 같은 자리에서 흡수된다.
                _note_failure(exc, failures)
                return None
            if translated is None:
                # 형태 위반·빈 본문 — 사유를 남기고 다음 시도로 넘긴다. 바로 끊으면 문자열 하나의 빈
                # 응답이 뷰 전체를 번역 실패로 비운다(사카모토 한국어 관계도가 잡마다 무작위로 비던 자리).
                # 시도 목록은 그대로라 콜은 많아야 한 번 는다. 끝내 못 받으면 아래에서 None이 나간다.
                _note_failure(ProseChannelViolation(purpose), failures)
                # 섞임 재시도 중이었다면 손에 든 번역을 지킨다(예외 갈래와 같은 거동) — 버리면 낱말
                # 하나 때문에 다시 옮기던 문자열이 빈 응답 하나로 번역 실패가 된다.
                translated = held
                # 다음 시도는 원문이 번역 대상이라고 밝힌 안내를 싣는다. 같은 프롬프트를 다시 보내면 같은
                # 오독이 되풀이된다 — 원문이 「Current target」 두 낱말인 관계도 소제목을 경량·수리 티어가
                # 모두 「라벨만 있고 본문이 없다」며 비웠고, 재시도도 같은 이유로 비었다(사카모토 운영 잡).
                # 이 안내는 빈 응답 뒤에만 실린다: 첫 시도와 섞임 재시도의 문면은 그대로이고, 번역 출처
                # (`prompt_version` — system 해시)·캐시 네임스페이스(번역 세대)도 그대로다. 이번 콜에서
                # 번역본을 못 받은 문자열에만 실리므로 이미 받아 둔 번역이 이 문면으로 다시 만들어지지 않는다.
                user = _prompt(empty_retry=True)
                continue
            leaked = foreign_script_runs(translated, text, allowed=allowed)
            if not leaked:
                return translated
            held = translated
        return translated
