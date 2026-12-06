"""자막 대사에서 **알려진 이름 표기**를 결정적으로 훑는다 — 이름 노출 근거의 비LLM 축.

이름이 몇 화에 공개됐는가의 근거는 여기까지 LLM 파생 사실 하나뿐이었다. 그 축은 같은 자막·같은
범위인데도 실행마다 답이 달라진다(실측: 이름 노출 사실 33건 → 20건, 한 인물의 이름 공개가 1화 →
3화). 흔들리는 근거는 이미 공개된 인물을 다음 실행에서 다시 가리고, 그 마스킹이 심판 지적 → 재번역
→ 재마스킹의 정체 루프로 번진다. 저장분과의 병합(`pipeline.process.name_policy.merge_with_stored`)이
그 흔들림을 한 방향으로 묶어 두지만, 방향을 묶는 것과 근거를 결정적으로 만드는 것은 다른 일이다.

**자막 원문을 손에 든 단계는 여기뿐이다** — 원문은 비저장이라 이후 단계에서는 같은 검출을 재현할
길이 없다. 그래서 이 축을 derive에 둔다.

LLM 산출을 **대체하지 않고 더한다**: 이 스캔이 아는 것은 수집된 로스터 표기뿐이라 별칭·호칭·아직
로스터에 없는 인물은 여전히 모델만 잡는다. 근거가 늘기만 하므로 저장분 병합의 단조 규약과도
어긋나지 않는다(더 이른 근거가 이긴다).

매칭 좌표는 **게이트 매처의 치환 축**이다(`gates.name_exposure.present_surfaces(strict=True)`).
물음이 "원문이 이 이름을 이미 썼는가"이고 그 답이 참이면 마스킹이 풀리므로, 넓은 검출 반경으로
오탐하면 아직 안 밝혀진 이름이 노출된다 — 게이트가 그 자리에서 실제로 가릴 등장만 등장으로 센다
(회차 줄거리 원문을 훑는 `pipeline.reconcile.source_scan`과 같은 규율). 가타카나 한 낱말 표기는 그 위에 한
번 더 거른다 — 엄격 매처는 가타카나 경계만 보므로, 더 긴 말의 일부로만 쓰인 줄(뒤에 숫자·단위가 붙은 분량,
흔한 가타카나 낱말인 이름 앞에 한자가 붙은 합성어)은 세지 않는다(`name_boundary.compound_only`).

**순수 함수**(DB 무접근) — 자막 줄은 전이 값이고 산출은 표면·줄 번호뿐이다(원문 비저장 무저촉).
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass
from typing import TYPE_CHECKING

from gates.name_exposure import present_surfaces, surface_match_core

from pipeline.subtitle.name_boundary import compound_only, fold_name_link

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

# 2음절 이하 CJK 표면은 스캔 대상에서 뺀다. 매처의 CJK 경로는 어절 경계가 없어 순수 부분문자열이고
# (한국어 형태 경계는 한글에만 걸린다), 공백이 없는 일본어 자막에서 짧은 표기는 무관한 낱말 안에서
# 그대로 걸린다. 프로즈 치환이 같은 이유로 짧은 CJK 표면을 제외하는 것과 한 뿌리인데, 실패 방향은
# 이쪽이 더 나쁘다 — 저쪽의 오탐은 본문이 갉히는 것이고 여기서는 **아직 안 밝혀진 이름이 열린다**.
# 셈 단위는 매처와 같은 좌표(`surface_match_core`)다: 원표면 길이로 세면 '지·니'·'지니.'처럼 접힘이
# 지우는 문자 하나로 판정이 뒤집혀 필터가 무력화된다.
_SHORT_CJK_MAX_CHARS = 2


@dataclass(frozen=True)
class NameSighting:
    """이름 표기 1건의 **최초 등장** — 표기 그대로와 그 줄 번호(1-기반).

    최초 등장만 낸다. 이름이 공개된 시점은 처음 불린 자리이고, 뒤 등장은 노출 판정을 아무것도 바꾸지
    못한다(더 늦은 근거는 병합에서 떨어진다).
    """

    surface: str
    line: int


def scan_name_sightings(
    lines: Sequence[str], surfaces: Iterable[str]
) -> tuple[NameSighting, ...]:
    """자막 줄들에서 표기별 최초 등장을 낸다(결정적·순서 안정 — 줄 번호 오름차순).

    같은 표기가 여러 번 들어와도 한 번만 센다(수집 로스터는 어순 이형·중복 표기를 함께 싣는다).
    산출 순서는 (줄 번호, 표기)로 고정한다 — 사실 배치의 버전 해시가 이 순서를 타므로, 입력이 같은데
    순서만 달라지면 같은 내용이 다른 버전으로 갈려 하류가 헛돈다.

    표기와 줄은 「ヶ」를 「ケ」로 접은 꼴끼리 견준다(`fold_name_link` — 출연 목록 「桐ケ谷紗都子」, 자막
    「桐ヶ谷紗都子」). 산출 표기는 넘겨받은 표기 그대로다.
    """
    targets = _scannable(surfaces)
    if not targets or not lines:
        return ()

    # 접은 꼴 → 그 꼴로 접히는 원래 표기들(넘겨받은 순서).
    by_probe: dict[str, list[str]] = {}
    for surface in targets:
        by_probe.setdefault(fold_name_link(surface), []).append(surface)
    remaining = list(by_probe)
    found: list[NameSighting] = []
    for number, line in enumerate(lines, start=1):
        if not remaining:
            break
        if not line:
            continue
        folded = fold_name_link(line)
        # 가타카나 한 낱말 표기는 더 긴 말의 일부로만 쓰인 줄을 세지 않는다(「リン800グラム」·
        # 「上腕二頭キング」) — 그 표기는 뒤 줄에서 다시 찾는다.
        hits = [
            probe
            for probe in present_surfaces(folded, remaining, strict=True)
            if not compound_only(folded, probe)
        ]
        if not hits:
            continue
        found.extend(
            NameSighting(surface=surface, line=number) for probe in hits for surface in by_probe[probe]
        )
        # 잡힌 표기는 이후 줄에서 뺀다 — 최초 등장만 세므로 결과가 안 바뀌고, 표면 우주가 큰 축에서
        # 회차가 진행될수록 훑을 대상이 줄어든다.
        hit_set = set(hits)
        remaining = [probe for probe in remaining if probe not in hit_set]
    return tuple(sorted(found, key=lambda sighting: (sighting.line, sighting.surface)))


def _scannable(surfaces: Iterable[str]) -> tuple[str, ...]:
    """스캔 적격 표기만 — 공백 정리·중복 제거·짧은 CJK 배제(순서 보존)."""
    out: dict[str, None] = {}
    for surface in surfaces:
        text = (surface or "").strip()
        if not text or _is_short_cjk(text):
            continue
        out.setdefault(text, None)
    return tuple(out)


def _is_short_cjk(surface: str) -> bool:
    """2음절 이하 CJK 표기인지 — 판정 좌표는 매처와 동일(접힘 후 분리자 제거 코어)."""
    folded, core = surface_match_core(surface)
    return bool(core) and not folded.isascii() and len(core) <= _SHORT_CJK_MAX_CHARS


def is_short_cjk_surface(surface: str) -> bool:
    """짧은 CJK 표기인지(스캔 부적격) — 등장 근거 토큰 판정이 같은 규칙을 쓴다."""
    return _is_short_cjk(surface)


# 자막 화자 표기 — 일본어 CC 트랙은 대사 앞이나 단독 줄에 「（エレン）」처럼 전각 괄호로 화자를 적는다
# (실측 진격거 37화: 82줄·화자 24종). 괄호 안이 화자라는 것은 트랙 관례이지 코드의 추정이 아니다.
# plain 트랙에는 이 표기가 없어 스캔 결과가 비고, 그 회차의 등장 근거는 언급 축만 남는다.
#
# 같은 관례가 여러 변형으로도 온다. ① SRT 경로는 ASS 위치 지정 잔재(「{\an8}」)를 지우지 않아 줄 머리에
# 남는다 — 그 뒤의 화자 표기를 못 읽으면 표기가 대사로 남아 이름 스캔이 표기를 대사로 센다(실측 선택
# 트랙 진격거 251줄·슈타인즈 게이트 67줄). ② 첫 등장 소개는 이름에 읽기를 달아 「（夏油傑(げとうすぐる)）」로
# 적는다 — 괄호가 겹쳐 종전 정규식은 표기 자체를 못 읽었다(주술회전·최애의 아이에서 수십 명). 읽기는
# 가나와 공백만 받고 표기 문자열은 이름 부분만 쓴다: 읽기가 이름 표기로 남으면 같은 인물이 두 표기로 갈린다.
# ③ 읽기를 성에만, 또는 성과 이름에 따로 다는 꼴(「（星野(ほしの)ルビー）」)이 19작품 선택 트랙에 477줄 있다.
# ④ 츠가이·사카모토 트랙은 반각 괄호를 겹치거나 겹화살괄호를 열고 콜론으로 화자를 끝낸다(「((ﾕﾙ:」 57줄).
# ⑤ 줄바꿈이 표기 한가운데를 끊어 「（クルシュ･」 다음 줄이 「カルステン）」으로 시작한다(58줄).
# 셋 다 못 읽으면 표기가 대사로 남아 표기 속 이름이 대사 스캔에 걸린다 — 표기 한 줄이 대사보다 먼저 이름을
# 여는 경로와 같은 길이다. 그래서 셋 다 표기로 읽고 대사에서 뗀다.
_ASS_RESIDUE = r"(?:\{[^}]*\}\s*)*"
# 한 큐에 두 화자를 담는 줄은 줄 머리에 대시를 붙여 화자를 바꾼다(「-(ハナコ)うん」).
_SPEAKER_DASH = r"(?:[-‐―－–]\s*)?"
_FURIGANA_READING = r"[ぁ-ゟ゠-ヿー\s　・]{1,30}"
_SPEAKER_TAG = re.compile(
    r"^\s*" + _ASS_RESIDUE + _SPEAKER_DASH + r"[（(]\s*([^（）()\n]{1,24}?)\s*"
    r"(?:[（(](" + _FURIGANA_READING + r")[）)]\s*)?[）)]"
)
_READING_GROUP = r"[（(]" + _FURIGANA_READING + r"[）)]"
_READING = re.compile(_READING_GROUP)
# 읽기 괄호가 여러 군데 낀 표기 — 이름은 읽기를 모두 뺀 나머지다. 읽기가 하나도 없으면 이 꼴로 보지 않는다.
_MULTI_FURIGANA_TAG = re.compile(
    r"^\s*" + _ASS_RESIDUE + _SPEAKER_DASH + r"[（(]((?:[^（）()\n]|" + _READING_GROUP + r"){1,60}?)[）)]"
)
# 그 나머지가 표기 꼴인가 — 괄호 독백(「（巨人(きょじん)が来る前に逃げよう）」)도 읽기를 달 수 있다. 독백을
# 표기로 읽으면 그 줄이 대사에서 빠지고 그 안의 이름도 스캔되지 않는다. 표기는 이름(「桜井ハナコ」·
# 「桜井あかり」)이거나 명사로 끝나는 묘사(「桜井ハナコの声」·「扉が閉まる音」)다. 그래서 종전 꼴과 같은 길이
# 상한(24자) 안에서, 문장부호가 없고, 히라가나로 끝나면 문자 덩어리가 둘 이하(성 + 히라가나 이름)일 때만
# 표기로 본다 — 19작품 두 트랙에서 이 꼴로 읽히던 표기는 전부 이 조건을 지난다.
_LABEL_MAX_CHARS = 24
_LABEL_MAX_KANA_ENDING_RUNS = 2
_SENTENCE_MARKS = frozenset("、。!?！？…")
_SCRIPT_RUNS = re.compile(r"[ァ-ヺー]+|[ぁ-ゖ]+|[一-鿿々〆ヶ]+|[A-Za-zＡ-Ｚａ-ｚ0-9０-９]+")
# 「〜の」 뒤 묘사(「荒い息遣い」·「叫び」)에 오면 절이 된다 — 조사·계사.
_CLAUSE_KANA = frozenset("がをにではへとてもだ")
# 콜론으로 끝나는 표기 — 대사에서는 콜론까지만 뗀다(닫는 괄호가 대사 끝에 오거나 아예 없다).
_COLON_TAG = re.compile(
    r"^\s*" + _ASS_RESIDUE + _SPEAKER_DASH
    + r"(?:[（(]{1,2}|《|＜|<)\s*([^（）()《》＜<>:：\n]{1,20}?)\s*[:：]"
)
# 두 줄로 끊긴 표기 — 앞 줄은 여는 괄호로 시작해 닫지 않고 끝나고, 다음 줄은 닫는 괄호로 표기를 끝낸다.
_OPEN_ONLY_TAG = re.compile(r"^\s*" + _ASS_RESIDUE + _SPEAKER_DASH + r"[（(]([^（）()\n]{1,24})$")
_CLOSING_PART = re.compile(r"^([^（）()\n]{0,24})[）)]")


@dataclass(frozen=True)
class SpeakerLabel:
    """줄 머리 화자 표기 1건 — 표기 문자열(후리가나면 이름 부분만)과 후리가나 표기 여부."""

    name: str
    furigana: bool = False


def _read_label(line: str) -> tuple[SpeakerLabel | None, int]:
    """한 줄 안의 화자 표기 — (표기, 표기가 끝나는 위치). 표기가 없으면 (None, 0).

    종전 꼴이 먼저다: 그 꼴로 읽히는 줄(「(電話:タロウ)」처럼 괄호 안에 콜론이 낀 것도)은 그대로 읽는다.
    """
    match = _SPEAKER_TAG.match(line)
    if match is not None:
        name = match.group(1).strip()
        return (SpeakerLabel(name=name, furigana=match.group(2) is not None) if name else None), match.end()
    match = _MULTI_FURIGANA_TAG.match(line)
    if match is not None and _READING.search(match.group(1)):
        name = _READING.sub("", match.group(1)).strip()
        if label_shaped(name):
            return SpeakerLabel(name=name, furigana=True), match.end()
    match = _COLON_TAG.match(line)
    if match is not None:
        # 반각 가나(「ﾕﾙ」)를 전각으로 — 출연 목록 표기와 같은 꼴이어야 대조된다.
        name = unicodedata.normalize("NFKC", match.group(1)).strip()
        if name:
            return SpeakerLabel(name=name), match.end()
    return None, 0


def label_shaped(name: str) -> bool:
    """읽기를 뺀 괄호 안이 표기 꼴인가(이름이나 명사로 끝나는 묘사) — 문장(괄호 독백)이면 아니다.

    한자·가타카나·라틴으로 끝나면 표기다(이름이거나 「〜を開ける音」 같은 명사 묘사). 히라가나로 끝나면, 명사
    뒤 「の」(앞 글자가 히라가나가 아닌 것)가 있을 때 그 뒤가 조사·계사 없는 묘사여야 하고(「〜の叫び」는 되고
    「〜のせいだ」는 안 된다), 없을 때 성 + 히라가나 이름(문자 덩어리 둘 이하)이어야 한다. 끝의 복수
    접미(「たち」)는 떼고 보고, 「이름:모습」 꼴이면 콜론 앞만 본다(모습 묘사는 종전 꼴에서도 표기의 일부다).
    한자 + 히라가나 두 덩어리 짧은 독백은 성 + 히라가나 이름과 갈리지 않아 표기로 남는다(종전 꼴과 같다).
    인용 검증이 대사 부분에 남은 괄호를 소리 묘사로 볼지도 이 꼴로 가른다(`pipeline.subtitle.citations`).
    """
    if not name or len(name) > _LABEL_MAX_CHARS or any(ch in _SENTENCE_MARKS for ch in name):
        return False
    core = re.split(r"[:：]", name, maxsplit=1)[0].strip() or name
    core = core.removesuffix("たち") or core
    if not _is_hiragana(core[-1]):
        return True
    possessive = max(
        (i for i, ch in enumerate(core) if ch == "の" and i > 0 and not _is_hiragana(core[i - 1])),
        default=None,
    )
    if possessive is not None:
        return not any(ch in _CLAUSE_KANA for ch in core[possessive + 1 :])
    return len(_SCRIPT_RUNS.findall(core)) <= _LABEL_MAX_KANA_ENDING_RUNS


def _is_hiragana(ch: str) -> bool:
    return "ぁ" <= ch <= "ゖ"


def parse_speaker_label(line: str) -> SpeakerLabel | None:
    """줄 머리 화자 표기를 읽는다(ASS 잔재·후리가나·콜론형 포함). 표기가 없으면 None.

    두 줄로 끊긴 표기는 한 줄만 보고는 알 수 없다 — 줄 목록을 받는 `speaker_labels`가 읽는다.
    """
    return _read_label(line or "")[0]


def strip_speaker_tag(line: str) -> str:
    """줄 머리 화자 표기를 뗀 대사 — 언급 스캔이 화자 표기를 언급으로 세지 않게(한 줄 꼴만)."""
    text = line or ""
    return text[_read_label(text)[1] :]


def _broken_label(lines: Sequence[str], index: int) -> tuple[str, int] | None:
    """`index` 줄(0-기반)이 두 줄로 끊긴 표기의 앞 줄이면 (이은 이름, 다음 줄에서 표기가 끝나는 위치)."""
    if index + 1 >= len(lines):
        return None
    text = lines[index] or ""
    if _read_label(text)[1]:
        return None
    opener = _OPEN_ONLY_TAG.match(text)
    if opener is None:
        return None
    closer = _CLOSING_PART.match(lines[index + 1] or "")
    if closer is None:
        return None
    return (opener.group(1) + closer.group(1)).strip(), closer.end()


def _label_pass(lines: Sequence[str]) -> tuple[list[tuple[int, SpeakerLabel]], list[str]]:
    """줄 목록의 화자 표기(줄 번호 1-기반)와 표기를 뗀 대사 — 두 줄로 끊긴 표기까지.

    끊긴 표기는 앞 줄 번호로 한 번만 세고, 두 줄 모두에서 표기 부분을 뗀다. 줄 수는 그대로다.
    """
    labels: list[tuple[int, SpeakerLabel]] = []
    dialogue: list[str] = []
    carry: int | None = None
    for index, line in enumerate(lines):
        text = line or ""
        if carry is not None:
            dialogue.append(text[carry:])
            carry = None
            continue
        broken = _broken_label(lines, index)
        if broken is not None:
            name, carry = broken
            dialogue.append("")
            if name:
                labels.append((index + 1, SpeakerLabel(name=name)))
            continue
        label, end = _read_label(text)
        dialogue.append(text[end:])
        if label is not None:
            labels.append((index + 1, label))
    return labels, dialogue


def speaker_labels(lines: Sequence[str]) -> tuple[tuple[int, SpeakerLabel], ...]:
    """줄 목록의 화자 표기 전량 — (줄 번호 1-기반, 표기), 줄 순. 두 줄로 끊긴 표기는 앞 줄 번호로 센다."""
    return tuple(_label_pass(lines)[0])


def strip_speaker_tags(lines: Sequence[str]) -> list[str]:
    """줄 목록에서 화자 표기를 뗀 대사 — 줄 번호는 1:1로 보존된다(두 줄로 끊긴 표기까지 뗀다)."""
    return _label_pass(lines)[1]


def dialogue_line(lines: Sequence[str], number: int) -> str:
    """`number` 줄(1-기반)의 대사 부분 — `strip_speaker_tags(lines)[number - 1]`과 같다.

    인용 줄 몇 개만 볼 때 줄 목록 전체를 훑지 않으려고 둔다. 끊긴 표기의 앞 줄은 닫는 괄호를 품지
    않으므로 그 자신이 다른 표기의 뒷줄일 수 없다 — 바로 앞 줄 하나만 보면 결과가 같다.
    """
    index = number - 1
    text = lines[index] or ""
    if index >= 1:
        previous = _broken_label(lines, index - 1)
        if previous is not None:
            return text[previous[1] :]
    if _broken_label(lines, index) is not None:
        return ""
    return strip_speaker_tag(text)


def scan_speaker_tags(lines: Sequence[str]) -> tuple[NameSighting, ...]:
    """줄 머리 괄호 화자 표기의 **최초 등장**(표기 그대로·줄 번호) — 결정적·순서 안정."""
    found: dict[str, int] = {}
    for number, label in speaker_labels(lines):
        if label.name not in found:
            found[label.name] = number
    return tuple(
        sorted(
            (NameSighting(surface=surface, line=line) for surface, line in found.items()),
            key=lambda sighting: (sighting.line, sighting.surface),
        )
    )
