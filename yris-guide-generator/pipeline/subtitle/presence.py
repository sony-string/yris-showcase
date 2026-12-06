"""회차 등장 인물 근거 — 자막 화자 표기·이름 언급을 수집 캐릭터 참조에 결정적으로 잇는다.

능력표가 「이번 회차에 나온 인물」을 알아야 하는데(사용 기록은 능력만 남긴다), 그 근거는 자막에 있다:
일본어 CC 트랙은 줄 머리에 화자를 「（エレン）」로 적고(실측 37화: 화자 24종), 대사는 이름을
첫 이름으로 부른다(「エレン」·「ミカサ」). 전체 이름만 훑는 이름 노출 스캔은 이 자리에서 4명만 잡았고
첫 이름까지 넓히면 14명이다 — 그래서 표기 우주를 **전체 이름 2표기 + 이름 토큰**으로 넓히되 이 축에만
쓴다(이름 노출 정책의 스캔 우주는 그대로 — 노출 시점 판정을 바꾸지 않는다).

결정성: 매칭은 NFKC·대소문자 접힘 후 정확 일치(화자 표기)와 게이트 매처(언급)뿐이고 LLM은 없다.
두 인물이 같은 토큰을 가지면(형제·같은 이름) 원칙은 잇지 않는 것이다 — 잘못 잇는 것이 못 잇는 것보다
나쁘다(무관 인물의 능력이 그 회차 표에 오른다). 예외는 하나, 그중 **주연(MAIN)이 정확히 하나**면
주연에게 잇는다: 「エレン」은 주인공 에렌과 조연 에렌 크루거가 나눠 갖는데 원칙대로면 주인공이 전
회차에서 사라진다(실측 진격거 35~37화). 조연끼리 나눠 가진 토큰(「伏黒」 형제·「虎杖」 조손)은 여전히
잇지 않는다. 짧은 CJK 토큰은 스캔과 같은 규칙으로 뺀다(「アニ」).
"""

from __future__ import annotations

import unicodedata
from typing import TYPE_CHECKING

from pipeline.subtitle.name_scan import (
    is_short_cjk_surface,
    scan_name_sightings,
    scan_speaker_tags,
    strip_speaker_tags,
)
from pipeline.subtitle.records import EpisodePresence

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from pipeline.collect.assets import CharacterCast

EVIDENCE_SPEAKER = "speaker"
EVIDENCE_MENTION = "mention"

# 원어 이름의 성·명 구분자(가운뎃점·등호·전각 공백). 라틴 이름은 공백.
_NATIVE_SEPARATORS = ("・", "･", "＝", "=", "　")
# 이름 토큰에서 빼는 호칭류 — 「Dr. Jaeger」의 Dr는 이름이 아니다.
_LATIN_TITLES = frozenset({"dr", "mr", "mrs", "ms", "sir", "lord", "lady", "captain", "commander"})
_MIN_LATIN_TOKEN = 3


def surface_key(surface: str) -> str:
    """대조 키 — NFKC·대소문자 접힘·공백 제거(「（エレン ）」와 「エレン」이 같은 키)."""
    return "".join(unicodedata.normalize("NFKC", surface or "").casefold().split())


def _name_tokens(name_full: str, name_native: str | None) -> list[str]:
    tokens: list[str] = []
    for raw in (name_full or "").replace("-", " ").split():
        token = raw.strip(".,'\"")
        if len(token) >= _MIN_LATIN_TOKEN and token.isalpha() and token.lower() not in _LATIN_TITLES:
            tokens.append(token)
    native = name_native or ""
    for separator in _NATIVE_SEPARATORS:
        native = native.replace(separator, " ")
    for token in native.split():
        if unicodedata.normalize("NFKC", token).isascii():
            # 원어 표기 안의 라틴 조각(「リンド・Ｌ・テイラー」의 전각 Ｌ 포함)도 라틴 토큰 규칙을 따른다.
            if _latin_name_token(unicodedata.normalize("NFKC", token)):
                tokens.append(token)
        elif not is_short_cjk_surface(token):
            tokens.append(token)
    return tokens


def _latin_name_token(token: str) -> bool:
    text = token.strip(".,'\"")
    return (
        sum(1 for ch in text if ch.isalpha()) >= _MIN_LATIN_TOKEN
        and text.lower() not in _LATIN_TITLES
    )


def _usable_alias(alias: str) -> bool:
    """별칭은 통째로만 대조하되 이름 토큰과 같은 최소 길이를 지킨다 — 한 글자 별칭(「L」)은 대사의
    같은 글자마다 걸린다(실측 데스노트: 「L」이 별칭 보유자 린드 L 테일러에게 붙음)."""
    text = unicodedata.normalize("NFKC", (alias or "").strip())
    if not text:
        return False
    if text.isascii():
        return sum(1 for ch in text if ch.isalpha()) >= _MIN_LATIN_TOKEN
    return not is_short_cjk_surface(text)


def surface_index(names: Iterable[CharacterCast], *, main_tiebreak: bool = True) -> dict[str, str]:
    """표기(원문 그대로) → 캐릭터 참조. 전체 이름 2표기 + 별칭 + 이름 토큰, 두 인물이 공유하는 표기는 뺀다.

    `main_tiebreak`는 공유 표기를 주연 하나에게 잇는 규칙이다 — **화자 표기 전용**이다. 화자 표기의
    「エレン」은 말하는 사람이 하나라 주연으로 기울여도 되지만, 대사 안의 성만 부른 언급(「Einzbern」·
    「Matou」)은 가문·집안을 가리키는 말이라 주연에게 붙이면 안 나온 인물이 등장으로 잡힌다(실측 페이트
    제로 일영 병기 자막). 언급 스캔은 이 규칙을 끄고 유일한 표기만 잇는다.
    """
    roster = list(names)
    owners: dict[str, set[str]] = {}
    raw_of: dict[str, str] = {}
    for row in roster:
        surfaces = [s.strip() for s in (row.name_full, row.name_native) if s and s.strip()]
        surfaces.extend(s.strip() for s in getattr(row, "alt_names", ()) if _usable_alias(s))
        surfaces.extend(_name_tokens(row.name_full, row.name_native))
        for surface in surfaces:
            key = surface_key(surface)
            if not key:
                continue
            owners.setdefault(key, set()).add(row.entity_ref)
            raw_of.setdefault(key, surface)
    roles = {row.entity_ref: getattr(row, "role", "") for row in roster}
    out: dict[str, str] = {}
    for key, refs in owners.items():
        owner = _sole_owner(refs, roles) if main_tiebreak else _unique_owner(refs)
        if owner:
            out[raw_of[key]] = owner
    return out


def _unique_owner(refs: set[str]) -> str:
    return next(iter(refs)) if len(refs) == 1 else ""


_ROLE_MAIN = "MAIN"


def _sole_owner(refs: set[str], roles: Mapping[str, str]) -> str:
    """표기를 나눠 가진 인물 중 잇을 하나 — 유일하면 그것, 아니면 주연이 정확히 하나일 때만 주연."""
    if len(refs) == 1:
        return next(iter(refs))
    mains = [ref for ref in refs if roles.get(ref, "") == _ROLE_MAIN]
    return mains[0] if len(mains) == 1 else ""


# 구분자 없는 원어 이름(한자 성명 「五条悟」·「竈門炭治郎」)은 토큰이 없어 자막이 성이나 이름만 부를 때
# (「五条」·「炭治郎」) 못 잇는다(실측 주술회전 1화: 화자 29종 중 3명만 연결). 성명의 **앞 또는 뒤**를
# 그대로 딴 표기가 정확히 한 인물의 이름에만 걸리면 잇는다 — 두 글자 이상만, 가운데 조각은 안 본다.
_MIN_PARTIAL_CHARS = 2
# 부분 일치가 잘못 잇던 실측 3건은 전부 **일반명사 화자 표기**가 역할명 캐릭터의 앞·뒤에 걸린 경우다
# (「巨人」→見つめてくる巨人, 「呪い」→蜘蛛の呪い, 「衛兵たち」→衛兵隊長). 부분 일치는 사람 이름 조각에만
# 허용한다: 표기와 성명이 모두 한자·가타카나로만 이루어져야 하고(히라가나·の가 섞인 것은 서술구),
# 자막이 역할로 부르는 일반명사는 잇지 않는다.
_GENERIC_SPEAKER_NOUNS = frozenset(
    {
        "兵士", "兵", "巨人", "衛兵", "騎士", "隊長", "隊員", "班員", "団長", "教官", "店員",
        "看護師", "医者", "先生", "生徒", "少年", "少女", "女性", "男性", "男", "女", "母", "父",
        "祖父", "祖母", "子供", "住民", "村人", "老人", "客", "一同", "全員", "人々", "王", "王様",
        "魔物", "魔族", "勇者", "声", "少女達",
    }
)
# 이름 뒤에 붙는 호칭 — 「ニック司祭」는 ニック의 발화다. 이름이 붙는 쪽만 뗀다(역할 단독은 위 목록).
_TITLE_SUFFIXES = (
    "司祭", "伯爵", "先生", "隊長", "班長", "団長", "教官", "兵長", "さん", "様", "君", "ちゃん", "殿",
)


_MAX_NATIVE_NAME_CHARS = 7  # 성명은 길어야 예닐곱 자 — 「見つめてくる巨人」 같은 서술구 이름을 거른다


def _is_name_script(text: str, *, allow_hiragana: bool = False) -> bool:
    """한자·가타카나(장음·々 포함)로만 이루어졌는가 — の·기호가 섞이면 서술구다.

    성명 쪽은 히라가나 이름(「たけし」)이 있어 허용하되, 화자 표기 조각은 한자·가타카나만 본다.
    """
    if not text:
        return False
    for ch in text:
        if _is_kanji(ch) or _is_katakana(ch) or ch in "ー々":
            continue
        if allow_hiragana and _is_hiragana(ch) and ch != "の":
            continue
        return False
    return True


def _is_kanji(ch: str) -> bool:
    return "一" <= ch <= "鿿"  # CJK 통합 한자 블록


def _is_katakana(ch: str) -> bool:
    return "゠" <= ch <= "ヿ"  # 가타카나 블록(가운뎃점·장음 포함)


def _is_hiragana(ch: str) -> bool:
    return "ぁ" <= ch <= "ゖ"


def _partial_owner(surface: str, names: Sequence[CharacterCast]) -> str:
    """성명의 앞·뒤 부분 일치로 잇는 캐릭터 참조 — 유일하거나 주연이 하나일 때만, 아니면 빈 문자열."""
    key = surface_key(surface)
    if len(key) < _MIN_PARTIAL_CHARS or key in _GENERIC_SPEAKER_NOUNS:
        return ""
    # 히라가나 이름 조각(「まゆり」)은 성명의 **뒤**(이름 자리)와 같을 때만 — 히라가나 성은 드물고,
    # 앞 조각까지 열면 「お」·「ご」로 시작하는 서술구가 걸린다(실측 슈타인즈 게이트: 「まゆり」 미연결).
    hiragana_given = all(_is_hiragana(ch) for ch in key) and "の" not in key
    if not hiragana_given and not _is_name_script(key):
        return ""
    found: set[str] = set()
    for row in names:
        raw = row.name_native or ""
        for separator in _NATIVE_SEPARATORS:
            raw = raw.replace(separator, " ")
        parts = [surface_key(part) for part in raw.split() if part]
        if len(parts) > 1:
            # 구분자 있는 이름(가타카나 성명) — 조각과 정확히 같을 때만(「リコ」·「アニ」처럼 언급 스캔이
            # 짧다고 뺀 조각도 화자 표기는 괄호로 닫혀 있어 안전하다).
            if key in parts:
                found.add(row.entity_ref)
            continue
        native = parts[0] if parts else ""
        if len(native) <= len(key) or len(native) > _MAX_NATIVE_NAME_CHARS:
            continue
        if not _is_name_script(native, allow_hiragana=True):
            continue
        # 부분 일치는 한자 성명(성+이름이 붙어 쓰인 「五条悟」)에만 — 가타카나만으로 적힌 이름은
        # 자막이 통째로 부르므로 조각은 다른 사람이다(실측 진격거 16~18화: 조사병 「ネス」가
        # 「ハンネス」의 뒤 두 글자와 같아 한네스에게 붙었다).
        if not any(_is_kanji(ch) for ch in native):
            continue
        if native.endswith(key) or (not hiragana_given and native.startswith(key)):
            found.add(row.entity_ref)
    return _sole_owner(found, {row.entity_ref: getattr(row, "role", "") for row in names})


def _strip_title(surface: str) -> str:
    """이름 뒤 호칭을 뗀다 — 남는 것이 이름 조각일 때만(호칭 단독은 그대로)."""
    for suffix in _TITLE_SUFFIXES:
        if surface.endswith(suffix) and len(surface) > len(suffix):
            return surface[: -len(suffix)]
    return surface


# 한 표기에 여러 화자가 붙는 관례(「エレン･ミカサ」) — 가운뎃점으로 나눠 각각 잇는다. 「ユミルたち」의
# 복수 접미도 화자 본인은 말하고 있으니 뗀다.
_COMPOSITE_SEPARATORS = ("･", "・", "／", "/")
_PLURAL_SUFFIX = "たち"


def _speaker_parts(surface: str) -> list[str]:
    text = surface.strip()
    for separator in _COMPOSITE_SEPARATORS:
        text = text.replace(separator, " ")
    parts = [part for part in text.split() if part]
    return [part[: -len(_PLURAL_SUFFIX)] if part.endswith(_PLURAL_SUFFIX) else part for part in parts]


def resolve_presence(
    anime_id: int,
    episode_ordinal: int,
    track: str,
    lines: Sequence[str],
    names: Iterable[CharacterCast],
) -> list[EpisodePresence]:
    """그 회차 자막의 등장 근거 — 화자 표기(전량, 못 이은 것도 진단으로) + 이름 언급(이은 것만)."""
    roster = list(names)
    index = surface_index(roster)
    by_key = {surface_key(surface): ref for surface, ref in index.items()}

    def link(surface: str) -> str:
        exact = by_key.get(surface_key(surface), "")
        if exact:
            return exact
        bare = _strip_title(surface)
        if bare != surface:
            return by_key.get(surface_key(bare), "") or _partial_owner(bare, roster)
        return _partial_owner(surface, roster)

    rows: list[EpisodePresence] = []
    seen: set[tuple[str, str]] = set()
    for sighting in scan_speaker_tags(lines):
        parts = _speaker_parts(sighting.surface)
        refs = [link(part) for part in parts]
        # 합성 표기는 전부 이어졌을 때만 각각 싣고, 아니면 원 표기 하나를 잇지 못한 채로 남긴다.
        targets = list(zip(parts, refs, strict=True)) if refs and all(refs) else [(sighting.surface, "")]
        if len(parts) == 1:
            targets = [(sighting.surface, refs[0] if refs else "")]
        for surface, ref in targets:
            identity = (EVIDENCE_SPEAKER, ref or surface)
            if identity in seen:
                continue
            seen.add(identity)
            rows.append(
                EpisodePresence(
                    anime_id=anime_id,
                    episode_ordinal=episode_ordinal,
                    track=track,
                    surface=surface,
                    evidence=EVIDENCE_SPEAKER,
                    entity_ref=ref,
                    line=sighting.line,
                )
            )
    # 언급은 대사에서만 — 화자 표기 줄의 이름은 이미 speaker로 셌다.
    dialogue = strip_speaker_tags(lines)
    mention_index = surface_index(roster, main_tiebreak=False)
    for sighting in scan_name_sightings(dialogue, list(mention_index)):
        ref = mention_index.get(sighting.surface, "")
        if not ref or (EVIDENCE_MENTION, ref) in seen:
            continue
        seen.add((EVIDENCE_MENTION, ref))
        rows.append(
            EpisodePresence(
                anime_id=anime_id,
                episode_ordinal=episode_ordinal,
                track=track,
                surface=sighting.surface,
                evidence=EVIDENCE_MENTION,
                entity_ref=ref,
                line=sighting.line,
            )
        )
    return rows
