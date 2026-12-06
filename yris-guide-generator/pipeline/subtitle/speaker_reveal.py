"""자막 화자 표기를 이름 공개 근거로 세는 규칙 — 정확 일치·유일한 인물·같은 회차 2줄.

화자 표기(「（ジーク）」)는 대사가 아니라 자막 제작자가 붙인 이름이다. 제작자는 뒷이야기를 알고 표기를
붙이므로 표기 한 줄이 대사보다 먼저 이름을 연다 — 실측 진격거: 37화 엔딩 직전의 화자 표기 1줄이
「ジーク」를 열었는데, 대사에서 그 이름이 처음 불리는 것은 52화이고 공식 캐스트 표와 팬 위키 화별
캐스트도 52화부터 그 이름을 쓴다. 그렇다고 표기를 통째로 버리면 대사에서 이름이 불리지 않는 인물(성이나
별명으로만 불리는 조연)의 근거가 사라져 이름이 끝내 안 열린다.

그래서 표기는 대사 스캔과 갈라 **따로** 센다. 근거가 되는 조건:
  - 표기 문자열이 그 인물의 원어 전체명·라틴 전체명·구분자로 나눈 원어 조각(2자 이상) 중 하나와 정확히
    같다(NFKC·대소문자·공백 접힘). 부분 일치·호칭 떼기·합성 표기 나누기는 하지 않는다 — 「ミカサの父」·
    「兵士」·「エレン･ミカサ」 같은 서술·합성 표기는 근거가 아니다. 등장 근거(`presence`)의 연결 규칙은
    잘못 잇는 것을 막을 뿐 공개 시점을 다루지 않아 이보다 넓으므로 재사용하지 않는다.
  - 그 표기가 로스터에서 정확히 한 인물에게만 걸린다(형제·동명이인이 나눠 가진 조각은 버린다).
  - 표기가 어느 인물의 정체 별칭과도 같지 않다 — 정체 별칭은 그 자체가 숨겨 둔 이름이다.
  - **같은 회차에서 2줄 이상** 붙는다. 이전 회차에서 이월하지 않는다 — 뒷이야기를 아는 제작자의 표기는
    대개 한 줄로 새고(지크는 37·47화에 각 1줄), 말하는 인물로 화면에 서 있으면 여러 줄이 붙는다.
  - 예외: 후리가나 표기(「（夏油傑(げとうすぐる)）」)의 이름 부분이 그 인물의 원어 전체명과 정확히 같고
    3자 이상이면 1줄로도 센다. 첫 등장 소개 관례라 대개 한 줄뿐이고, 이 예외가 없으면 주술회전·최애의
    아이 등에서 35명이 종전보다 늦게 열린다(9명은 끝내 안 열린다).
  - 예외: 표기가 그 회차 본편에 1줄뿐이어도, 같은 회차 본편 **대사**(화자 표기를 뗀 줄)에 그 표기가 낱말
    경계를 지키며 나오면 센다(2자 이상). 그 회차에 이름이 실제로 불린 것이라 표기가 대사보다 앞서지 않는다
    — 「（ピクシス）」 1줄에 같은 회차 대사가 「ピクシス司令」을 부르는 경우다. 19작품 선택 트랙 재생에서
    이 예외 하나로 대사보다 늦게 여는 인물이 29명 준다. 지크는 37·47화에 표기 1줄씩이고 그 회차 대사에는
    그 이름이 없어 여전히 세지 않는다. 경계 검사는 이름 조각 스캔과 같은 매처다
    (`pipeline.subtitle.name_boundary`) — 느슨한 부분 문자열로 보면 1줄 표기가 무관한 낱말과 우연히 겹친
    자리에서 열려 지크형 누출 경로가 된다.
  - 역할명이 아니다. AniList는 「看護師Ａ」·「男」·「ミカサの父」 같은 단역을 인물로 싣기 때문에 그 표기가
    정확 일치로 걸린다 — 등장 근거가 일반명사로 보는 화자 표기, 조사 「の」로 이은 서술 이름, 끝이 A·B·C나
    숫자인 배역 번호는 근거로 받지 않는다. 숨긴 이름을 여는 경로는 아니지만 이름 공개 사실 목록과 검수
    화면을 역할명으로 채운다.
  - 차회 예고처럼 그 회차 본편 밖으로 잘라낸 구간(`cutoff` 이후)의 표기는 세지 않고, 다음 화로 넘겨
    세지도 않는다 — 그 구간의 표기 2줄로 이 회차의 2줄 조건이 채워지면 미래 이름이 열린다.

산출 표기는 **화자 표기 문자열 그대로**다(후리가나면 이름 부분). 전체 원어명으로 바꿔 쓰면 「ジーク」
표기 하나가 성까지 붙은 전체 이름 행을 연다 — 공개 판정은 인물이 아니라 표기 단위로 일어난다.

순수 함수(DB 무접근·LLM 0) — 입력 줄은 전이 값이고 산출은 표기와 줄 번호뿐이다(원문 비저장 무저촉).
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.subtitle.name_boundary import boundary_hit
from pipeline.subtitle.name_scan import SpeakerLabel, speaker_labels, strip_speaker_tags
from pipeline.subtitle.name_surface import normalize_surface
from pipeline.subtitle.presence import _GENERIC_SPEAKER_NOUNS, surface_key

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from pipeline.collect.assets import CharacterCast

# 원어 이름의 성·명 구분자 — 등장 근거와 같은 집합에 ASCII 공백을 더한다(수집 원어명에 반각 공백으로
# 성명을 띄운 표기가 섞여 온다).
_NAME_SEPARATORS = ("・", "･", "＝", "=", "　", " ")
_MIN_FRAGMENT_CHARS = 2  # 한 글자 조각은 다른 인물·낱말과 겹칠 몫이 커서 조각으로 받지 않는다
_MIN_LABEL_LINES = 2
_MIN_FURIGANA_FULL_NAME_CHARS = 3
_MIN_SPOKEN_LABEL_CHARS = 2
# 정체 별칭에 괄호로 원어를 병기한 꼴(「Historia Reiss (ヒストリア・レイス)」) — 괄호 앞·안을 각각 키로 본다.
_PAREN_BLOCK = re.compile(r"\s*[（(][^（）()]*[）)]\s*")
_PAREN_INNER = re.compile(r"[（(]([^（）()]*)[）)]")
# 배역 번호 — 라틴 대문자 A·B·C 한 글자가 낱말 끝에 홀로 붙거나(「看護師Ａ」·「Soldier B」) 숫자로 끝난다.
# 앞 글자가 라틴 문자면 이름의 일부다(「Mikasa」는 소문자라 애초에 안 걸리고, 「KC」 같은 이니셜도 남는다).
_ROLE_NUMBER = re.compile(r"(?:^|[^A-Za-z])[A-C]$|[0-9]$")
# 조사 「の」 — 앞이나 뒤가 히라가나가 아닐 때만 조사다(「ミカサの父」·「あかねの母」·「呪いの悪魔」).
# 히라가나 이름 안의 の는 이름 글자다(「このみ」·「しのぶ」·「のりお」 — 실측 로스터에 셋 다 있다).
_POSSESSIVE_NO = re.compile(r"(?<=[^ぁ-ゖ])の|の(?=[^ぁ-ゖ])")
_GENERIC_KEYS = frozenset(surface_key(noun) for noun in _GENERIC_SPEAKER_NOUNS)


@dataclass(frozen=True)
class SpeakerReveal:
    """화자 표기 규칙을 통과한 이름 1건 — 표기 그대로와 규칙을 채운 표기 줄(1-기반).

    줄은 규칙을 채운 최소 표기 줄만 싣는다(2줄 규칙이면 처음 두 줄, 후리가나·대사 확인 예외면 그 한 줄 —
    대사 줄은 싣지 않는다: 대사에서 불린 표기는 대사 스캔이 따로 근거로 남긴다). 앵커는 누출
    근거 화면이 줄 번호로 사실을 찾는 좌표라, 그 인물이 말한 줄 전부를 실으면 무관한 줄마다 이 사실이 근거로
    붙는다.
    """

    surface: str
    lines: tuple[int, ...]


@dataclass(frozen=True)
class _LabelIndex:
    accepted: frozenset[str]  # 근거로 받을 수 있는 표기 키(유일한 인물·정체 별칭 아님)
    furigana_full_names: frozenset[str]  # 후리가나 1줄 예외를 받는 키(원어 전체명·3자 이상)


def speaker_reveals(
    lines: Sequence[str], cast: Iterable[CharacterCast], *, cutoff: int | None = None
) -> tuple[SpeakerReveal, ...]:
    """한 회차 자막에서 화자 표기 규칙을 통과한 이름들(결정적·순서 안정 — 첫 줄, 표기 순).

    `cutoff`는 본편 밖 구간의 첫 줄 번호다(1-기반, 그 줄부터 끝까지 세지 않는다). 없으면 전 줄을 본다.
    """
    index = _label_index(list(cast))
    if not index.accepted or not lines:
        return ()
    last = len(lines) if cutoff is None else min(len(lines), cutoff - 1)
    seen: dict[str, list[tuple[int, SpeakerLabel]]] = {}
    for number, label in speaker_labels(lines):
        if number > last:
            break
        key = surface_key(label.name)
        if key in index.accepted:
            seen.setdefault(key, []).append((number, label))
    body: list[str] | None = None
    reveals: list[SpeakerReveal] = []
    for key, hits in seen.items():
        if len(hits) >= _MIN_LABEL_LINES:
            picked = hits[:_MIN_LABEL_LINES]
        elif hits[0][1].furigana and key in index.furigana_full_names:
            picked = hits[:1]
        elif len(key) >= _MIN_SPOKEN_LABEL_CHARS:
            if body is None:
                body = [unicodedata.normalize("NFKC", line) for line in strip_speaker_tags(lines)[:last]]
            if not _spoken(hits[0][1].name, body):
                continue
            picked = hits[:1]
        else:
            continue
        reveals.append(
            SpeakerReveal(
                surface=normalize_surface(picked[0][1].name),
                lines=tuple(number for number, _ in picked),
            )
        )
    return tuple(sorted(reveals, key=lambda reveal: (reveal.lines[0], reveal.surface)))


def _spoken(name: str, body: Sequence[str]) -> bool:
    """표기 문자열이 본편 대사(NFKC·화자 표기를 뗀 줄) 어딘가에 낱말 경계를 지키며 나오는가."""
    surface = unicodedata.normalize("NFKC", "".join(name.split()))
    return any(surface in line and boundary_hit(line, surface) for line in body)


def _label_index(roster: Sequence[CharacterCast]) -> _LabelIndex:
    owners: dict[str, set[str]] = {}
    native_full_of: dict[str, set[str]] = {}
    spoiler: set[str] = set()
    for row in roster:
        for key, is_native_full in _label_keys(row):
            owners.setdefault(key, set()).add(row.entity_ref)
            if is_native_full:
                native_full_of.setdefault(key, set()).add(row.entity_ref)
        spoiler |= _alias_keys(getattr(row, "alt_spoiler_names", ()))
    accepted = {key for key, refs in owners.items() if len(refs) == 1 and key not in spoiler}
    furigana = {
        key
        for key in accepted
        if native_full_of.get(key) == owners[key] and len(key) >= _MIN_FURIGANA_FULL_NAME_CHARS
    }
    # 역할명 표기는 소유 집계에는 남기고(나눠 가진 조각 판정은 그대로) 근거로만 받지 않는다.
    roles = _role_keys(roster)
    return _LabelIndex(
        accepted=frozenset(accepted - roles), furigana_full_names=frozenset(furigana - roles)
    )


def _label_keys(row: CharacterCast) -> list[tuple[str, bool]]:
    """그 인물의 표기 키 — (키, 원어 전체명인가). 원어 전체명·라틴 전체명·원어 조각."""
    keys: list[tuple[str, bool]] = []
    native = (row.name_native or "").strip()
    if native:
        keys.append((surface_key(native), True))
    full = (row.name_full or "").strip()
    if full:
        keys.append((surface_key(full), False))
    for fragment in _native_fragments(native):
        key = surface_key(fragment)
        if len(key) >= _MIN_FRAGMENT_CHARS:
            keys.append((key, False))
    return [(key, is_native) for key, is_native in keys if key]


def _native_fragments(native: str) -> list[str]:
    """구분자로 나뉜 원어 이름의 조각 — 구분자가 없으면 조각이 없다(한자 성명을 임의로 자르지 않는다)."""
    text = native
    for separator in _NAME_SEPARATORS:
        text = text.replace(separator, " ")
    parts = [part for part in text.split() if part]
    return parts if len(parts) > 1 else []


def _role_keys(roster: Sequence[CharacterCast]) -> set[str]:
    """역할명 표기 키 — 원어 전체명·라틴 전체명·원어 조각 가운데 역할명인 것."""
    keys: set[str] = set()
    for row in roster:
        native = (row.name_native or "").strip()
        full = (row.name_full or "").strip()
        for raw in (native, full, *_native_fragments(native)):
            key = surface_key(raw)
            if key and _is_role_name(key, raw):
                keys.add(key)
    return keys


def _is_role_name(key: str, raw: str) -> bool:
    """역할명 표기인가 — 일반명사 화자 표기·조사 「の」 서술 이름·배역 번호(대소문자는 원표기에서 본다)."""
    if key in _GENERIC_KEYS or _POSSESSIVE_NO.search(key):
        return True
    return bool(_ROLE_NUMBER.search(unicodedata.normalize("NFKC", raw).strip()))


def first_native_calls(
    cast: Iterable[CharacterCast], calls: Iterable[tuple[str, int]]
) -> dict[str, int]:
    """출연 인물 → 자막이 그 인물의 **원어 이름**을 처음 부른 회차. `calls` = (자막이 부른 표기, 회차).

    키는 원어 전체명과 구분자로 나눈 원어 조각(2자 이상)이다. 라틴 전체명은 보지 않는다 — 묻는 것이
    「원천이 출연 목록의 그 인물을 제 이름으로 불렀는가」라서 일본어 자막과 만나는 축은 원어뿐이다. 두 인물
    이상에게 걸리는 키(형제가 나눠 가진 성)와 어느 인물의 정체 별칭과 같은 키는 받지 않는다 — 누구를 부른
    것인지 알 수 없거나, 숨겨 둔 이름이 불린 것이다. 역할명 거름은 하지 않는다: 「コウモリの悪魔」처럼 조사
    「の」로 이은 이름이 그 인물의 본명인 작품이 있고, 화자 표기 축과 달리 여기서는 이름 공개 사실 목록을
    채우지 않는다. 근거의 종류(대사 스캔·화자 표기·모델 파생)는 호출측이 고른다.
    """
    roster = list(cast)
    owners: dict[str, set[str]] = {}
    spoiler: set[str] = set()
    for row in roster:
        native = (row.name_native or "").strip()
        keys = {surface_key(native)} if native else set()
        keys |= {
            key
            for key in (surface_key(fragment) for fragment in _native_fragments(native))
            if len(key) >= _MIN_FRAGMENT_CHARS
        }
        for key in keys - {""}:
            owners.setdefault(key, set()).add(row.entity_ref)
        spoiler |= _alias_keys(getattr(row, "alt_spoiler_names", ()))
    owner_of = {
        key: next(iter(refs)) for key, refs in owners.items() if len(refs) == 1 and key not in spoiler
    }
    first: dict[str, int] = {}
    for surface, episode in calls:
        ref = owner_of.get(surface_key(surface))
        if ref is not None and (ref not in first or episode < first[ref]):
            first[ref] = episode
    return first


def _alias_keys(aliases: Iterable[str]) -> set[str]:
    """별칭의 대조 키 — 통째·괄호를 뗀 앞부분·괄호 안 병기를 각각."""
    keys: set[str] = set()
    for alias in aliases:
        text = (alias or "").strip()
        for candidate in (text, _PAREN_BLOCK.sub(" ", text), *_PAREN_INNER.findall(text)):
            key = surface_key(candidate)
            if key:
                keys.add(key)
    return keys
