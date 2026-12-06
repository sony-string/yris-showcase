"""ko.wikipedia 인물 로스터 파서 — 결정적 파싱(로스터 파서, 「확정 2026-07-09·강화 2026-07-12」).

파싱 규칙:
  - **세 마크업**: 불릿 위키링크(`* [[이름]]`)·정의목록 용어(`; 이름(원어) / 별칭`)·**굵은 위키링크**
    (`'''[[이름]]'''(EN, 역할)` — ko.wikipedia 주요 인물의 실제 최다 형식). 표시명만 추출하고
    **`:` 설명 줄은 읽지 않는다**(스포일러 산문); 괄호 원어 제거·`/` 별칭 분리.
  - **표면 위생**: 위키 마크업(`<ref>`·`{{틀}}`·`'''`·HTML 태그·잔존 `[…]`)을
    결정적으로 제거하고, 위키링크 앞 역할 접두(「서장 …」·「故 …」)는 링크 표시명을 이름으로 삼아
    자연히 떨어뜨린다. 같은 줄 뒤에 붙은 `: 설명` 꼬리는 괄호 밖 `:`에서 자른다.
  - **괄호 병기 스크립트 필터**: 괄호 토큰이 라틴·가나·한자일 때만 원어 병기로 채택한다.
    한국어 역할 라벨(「법무무신」·「2년 후 부서장」)·동음이의 접미(「(원피스)」)는 원어가 아니다 —
    이걸 병기로 실으면 정확 키 매칭이 오염되고 이름 정책이 잡음을 마스킹 표면으로 승격시킨다(실측).
  - **위임 union**: 제목에 '등장인물/인물'이 든 `{{본문|X}}`만 1-hop 추적(fetch·union은 어댑터
    소관, 여기선 대상 추출). 위임 문서는 그룹 헤딩만 두므로 전체 스캔(단 '같이 보기/각주' 부록 제외).
  - **작품 정체 확인(결정적 2검사)**: ⓐ 제목 접미 배제(`(…드라마)/(…영화)/(…게임)` 제외, 만화/애니
    접미 허용) ⓑ 분류 확인(`[[분류:…]]` 존재하는데 만화·애니·라노벨·웹툰 계열 하나도 없으면 기각;
    분류 부재 = 판단 불가로 통과, 추가 API 호출 0).

fetch·429 백오프·union 오케스트레이션은 어댑터(`adapters.ko_wikipedia`) 소관 — 이 모듈은 순수 파싱.
"""

from __future__ import annotations

import re
from typing import TYPE_CHECKING

from pipeline.process.ports import RosterEntry

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

# '등장인물/인물'이 든 섹션 헤딩(로스터 섹션). 위임 문서는 헤딩 없을 수 있어 전체 스캔으로 폴백.
_CHARACTER_HEADING = re.compile(r"인물")
# 부록 섹션(로스터 아님) — 전체 스캔 시 제외.
_APPENDIX_HEADINGS = ("같이 보기", "각주", "외부 링크", "참고 문헌", "참고문헌", "출처")
# 비인물 섹션(사물 — 인물 로스터가 아니다). 부록과 같은 층에서 배제한다: 「역대 해적선」 절의 배
# 2건이 sentinel 마스킹 표면·퍼지 후보 풀·승급률 분모에 그대로 들어갔다(실측). 실측된 사물 축만
# 넣는다 — 「조직」·「세력」류로 넓히면 인물 그룹 헤딩까지 통째로 사라진다.
_NON_PERSON_HEADINGS = ("해적선", "함선", "선박")
# 헤딩 라인(`== 제목 ==`, `=== 제목 ===` …).
_HEADING = re.compile(r"^\s*(=+)\s*(.+?)\s*=+\s*$")
# `{{본문|X}}`·`{{main|X}}` 위임 틀.
_DELEGATION = re.compile(r"\{\{\s*(?:본문|main)\s*\|\s*([^}|]+?)\s*\}\}", re.IGNORECASE)
# 괄호(전각·반각) 문자 — 균형 스캔(`_paren_spans`)이 판별하고 정규식은 잔여 제거에만 쓴다.
_PAREN_OPEN = "(（"
_PAREN_CLOSE = ")）"
# 짝을 못 찾은 괄호 잔여(불균형 위키텍스트 실측 — `;프랑키(Franky))`).
_LOOSE_PAREN = re.compile(r"[(（)）]")
# 위키링크 `[[대상]]` 또는 `[[대상|표시]]`.
_WIKILINK = re.compile(r"\[\[\s*([^\]|]+?)\s*(?:\|\s*([^\]]+?)\s*)?\]\]")
# 분류 틀.
_CATEGORY = re.compile(r"\[\[\s*분류\s*:\s*([^\]]+?)\s*\]\]")
# 작품 계열 분류(만화·애니·라이트 노벨·웹툰).
_WORK_CATEGORY_TOKENS = ("만화", "애니메이션", "애니", "라이트 노벨", "라이트노벨", "웹툰", "만화가")
# 배제 제목 접미(드라마·영화·게임 등 — 만화/애니 명시 접미는 허용).
_EXCLUDED_SUFFIX_TOKENS = ("드라마", "영화", "게임", "뮤지컬", "특촬")
_ALLOWED_SUFFIX_TOKENS = ("만화", "애니메이션", "애니", "라이트 노벨", "라이트노벨", "웹툰", "소설")

# ── 표면 위생 ────────────────────────────────────────────────
# `<ref>…</ref>`·자기닫힘 `<ref …/>`(각주 본문이 통째로 표면에 실렸다 — 실측 마크업 표면 56행의 주범).
_REF_TAG = re.compile(r"<ref[^>]*/>|<ref[^>]*>.*?</ref>", re.IGNORECASE | re.DOTALL)
_HTML_COMMENT = re.compile(r"<!--.*?-->", re.DOTALL)
# 중첩 없는 `{{틀}}` — **안정화까지** 반복 적용해 중첩 틀을 흡수한다(`{{일명|…}}`·`{{llang|ja|…}}`).
# 고정 3패스는 깊이 4 이상에서 `{{a| }}` 잔여를 남겼고, 그 잔여가 괄호 안에 있으면 스크립트 필터가
# 라틴 문자를 보고 **정상 병기로 채택**해 정확 키를 오염시켰다(실측). 상한은 폭주 방어일 뿐이다.
_TEMPLATE = re.compile(r"\{\{[^{}]*\}\}")
_TEMPLATE_PASS_CAP = 20
# 언어·루비 틀은 지우지 않고 **언랩**한다(원어 병기 추출) — `{{llang|ja|{{ruby|鎧|よろい}}の…}}`를
# 통째로 지우면 일본어 병기가 소실돼, 자막(원어)이 낸 표면과 이 이름을 이을 축이 사라진다(실측:
# 갑주의 거인 — 병기가 영어 평문만 남아 sentinel 영구화). ruby는 본문 자리만 남기고(후리가나 제거),
# llang/lang은 프로젝트 언어(en·ja·ko)만 내용을 살린다 — 그 외 언어는 병기 축이 아니라 종전대로
# 지운다(독일어 병기가 라틴 스크립트 필터를 통과해 잡음 병기로 승격하는 것 방지). 언랩 내용 양끝에
# 분리자(`,`)를 두르는 이유: 이웃한 틀 둘(`{{llang|en|A}} {{llang|ja|B}}`)이 공백 연결로 한 토큰
# (`A B`)이 되면 실존하지 않는 혼합 표면이 병기로 승격한다.
_RUBY_TEMPLATE = re.compile(r"\{\{(?:ruby|루비)\|([^{}|]*)\|[^{}]*\}\}", re.IGNORECASE)
_KEPT_LANG_TEMPLATE = re.compile(r"\{\{l?lang\|(?:en|ja|ko)\|([^{}]*)\}\}", re.IGNORECASE)
# 잔여 HTML 태그(`<br />`·`<del>`·`<small>` 등 — 위키텍스트는 임의 HTML을 허용한다).
_HTML_TAG = re.compile(r"<[^>]*>")
# 굵게·기울임 어깨점(`'''`·`''`, 중첩되면 4~5연속으로도 나온다).
_EMPHASIS = re.compile(r"'{2,5}")
# 위키링크 언랩 후 남는 단일 대괄호(외부 링크 잔해·`[MARINE]` 류).
_BRACKET_RESIDUE = re.compile(r"\[[^\[\]]*\]")
# 굵은 위키링크 라인(3형식) — 줄머리가 (선택적 어깨점 +) 위키링크. 산문 리드(`'''작품명'''(…)은 …`)는
# 링크로 시작하지 않아 여기 걸리지 않는다(판별을 「링크가 줄머리」로 고정한 이유).
_LEADING_LINK = re.compile(r"^(?:'{2,5}\s*)?\[\[")
# 네임스페이스·인터위키 링크(`[[분류:…]]`·`[[파일:…]]`·`[[ja:…]]`) — 사람이 아니다. 대상에 `:`이
# 있으면 네임스페이스로 본다(한국어 인물명에 콜론이 들어가는 경우는 없다).
_NAMESPACE_LINK_HEAD = re.compile(r"^(?:'{2,5}\s*)?\[\[[^\[\]|]*:")

# 스크립트 판별(괄호 병기 채택 필터 — 라틴·가나·한자만 원어).
_HANGUL = re.compile(r"[가-힣ᄀ-ᇿ㄰-㆏]")
_LATIN = re.compile(r"[A-Za-z]")
_KANA = re.compile(r"[぀-ヿ]")
_HAN = re.compile(r"[㐀-䶿一-鿿豈-﫿]")

# 병기 토큰 안의 위키 마크업 잔여(깊은 중첩 틀 찌꺼기) — 라틴 문자를 갖고 있어도 원어가 아니다.
_MARKUP_IN_TOKEN = re.compile(r"[\[\]{}<>|]")
# 괄호 안 병기 분리자 — `・`(가나 이름 구분자)는 넣지 않는다(`ロイド・フォージャー`는 병기 하나다).
_READING_SPLIT = re.compile(r"[·,;/／]")

# 산문 판정 하한 — 잔여에 한글이 이만큼도 없으면 판정 자체를 하지 않는다(라틴 꼬리 무판정).
_PROSE_HANGUL_LIMIT = 2
# 산문 신호 ⓐ 문장 종결 — 마침표류 또는 한국어 종결 어미(「…이다」·「붙였다」). 이름·역할 꼬리
# (「조사병단 병장」·「옥지기 군대 화이트 울프」)는 어느 쪽에도 걸리지 않는다. `…`는 발췌 절단 표시.
_SENTENCE_TAIL = re.compile(r"(?:[.。!?…]|[가-힣]{2}다)\s*$")
# 산문 신호 ⓑ 위키링크 다수 — 부고 줄의 날짜 링크(`[[2018년]] [[11월 18일]]`)가 실측 근거다.
_PROSE_LINK_LIMIT = 2
# 링크 뒤 역할 꼬리 구분자 — 괄호 밖 이 문자 뒤는 이름이 아니다(`:` 절단과 동급, 아래 `_cut_role_tail`).
_ROLE_TAIL_SEPARATORS = "-—–·"
# 배역 줄 라벨(줄머리) — 「(언어 표기) 성우|배우|… (괄호 보충) 구분자」. 인물 줄이 아니다.
_CAST_CREDIT = re.compile(
    r"^(?:[日韓美英中]|일본|한국|미국|영어|일어|한어|북미)?\s*"
    r"(?:성우|배우|목소리|더빙|출연|연기|声優|CV|cv)\s*(?:\([^)]*\))?\s*[-—–:：]"
)
# 표시명 앞 사망 표기(정본 문서가 「고(故)를 붙였다」로 명시한 관례 — 이름의 일부가 아니다).
_DECEASED_PREFIX = re.compile(r"^故\s*")


def extract_roster(wikitext: str) -> list[RosterEntry]:
    """위키텍스트에서 인물 표시명을 결정적으로 추출한다(섹션 인지 — 부록 제외).

    '등장인물/인물' 헤딩 섹션이 있으면 그 섹션들만, 없으면(위임 문서) 부록을 뺀 전체를 스캔한다.
    표시명·원어 병기·별칭만 — `:` 설명 줄(스포일러 산문)은 읽지 않는다.
    """
    sections = _split_sections(wikitext)
    character_blocks = [
        body
        for title, body in _character_scoped_sections(sections)
        if not any(tok in title for tok in _NON_PERSON_HEADINGS)
    ]
    if character_blocks:
        blocks = character_blocks
    else:
        blocks = [
            body
            for title, body, _level in sections
            if not any(tok in title for tok in _NON_PERSON_HEADINGS)
            and not any(app in title for app in _APPENDIX_HEADINGS)
        ]
    return merge_roster_entries(entry for block in blocks for entry in _parse_person_lines(block))


def _character_scoped_sections(
    sections: Sequence[tuple[str, str, int]],
) -> list[tuple[str, str]]:
    """'인물' 헤딩 절 + 그 **하위 절 전부**(헤딩 레벨이 더 깊은 연속 구간).

    인물 절이 「학교별·세력별」 하위 절로 나뉜 문서(실측: 주술회전 — `== 등장인물 ==` 아래
    `=== 도쿄 도립 주술 고등전문학교 ===`)에서는 인물 줄이 전부 하위 절 본문에 있다. 헤딩 제목만
    보면 하위 절이 「인물」을 안 담아 통째로 버려지고, 로스터가 실재하는데 0건으로 끝난다 —
    같은 레벨(또는 더 얕은) 헤딩이 나올 때까지를 그 인물 절의 범위로 흡수한다.
    """
    scoped: list[tuple[str, str]] = []
    i = 0
    while i < len(sections):
        title, body, level = sections[i]
        if not _CHARACTER_HEADING.search(title):
            i += 1
            continue
        scoped.append((title, body))
        i += 1
        while i < len(sections) and sections[i][2] > level:
            scoped.append((sections[i][0], sections[i][1]))
            i += 1
    return scoped


def merge_roster_entries(entries: Iterable[RosterEntry]) -> list[RosterEntry]:
    """표시명 기준 중복 제거 — **병기·별칭은 합집합**(「병기 보유 우선」).

    첫 등장 순서를 보존하되 뒤에 온 동명 엔트리의 원어 병기·별칭을 흡수한다. 단순 first-wins는 실측
    고장 경로였다: 작품 본문의 인물 줄에는 한국어 이명만 붙고 위임 문서(「밀짚모자 일당」)에만 영문
    병기가 붙는데, 본문이 먼저 파싱돼 병기 없는 엔트리가 이겼다 → 3단 매칭 1순위(정확 원어 키)가
    입력을 잃고 2순위 퍼지로 강등(Roronoa Zoro 0.87 실측). 합집합은 그 강등을 원천 차단한다.
    """
    merged: dict[str, RosterEntry] = {}
    for entry in entries:
        current = merged.get(entry.display_ko)
        if current is None:
            merged[entry.display_ko] = entry
            continue
        merged[entry.display_ko] = RosterEntry(
            display_ko=current.display_ko,
            original_readings=_dedup(current.original_readings, entry.original_readings),
            aliases=_dedup(current.aliases, entry.aliases),
        )
    return list(merged.values())


def _dedup(*groups: tuple[str, ...]) -> tuple[str, ...]:
    """순서 보존 합집합(빈 값 제외) — 병기·별칭 병합 공통."""
    return tuple(dict.fromkeys(item for group in groups for item in group if item))


def find_delegations(wikitext: str) -> list[str]:
    """'등장인물/인물' 섹션(하위 절 포함)의 `{{본문|X}}` 위임 대상(1-hop). 그 외 섹션은 무시."""
    targets: list[str] = []
    for _title, body in _character_scoped_sections(_split_sections(wikitext)):
        for match in _DELEGATION.finditer(body):
            target = match.group(1).strip()
            if target and target not in targets:
                targets.append(target)
    return targets


def passes_work_identity(title: str, wikitext: str) -> bool:
    """작품 정체 결정적 2검사 — 제목 접미 배제 + 분류 확인(동명 드라마 오채택 차단)."""
    return _title_suffix_ok(title) and _category_ok(wikitext)


def _title_suffix_ok(title: str) -> bool:
    spans = _paren_spans(title)
    if not spans:
        return True  # 모호성 접미 없음 = 통과
    start, end = spans[0]
    suffix = title[start + 1 : end]
    if any(tok in suffix for tok in _ALLOWED_SUFFIX_TOKENS):
        return True  # 만화/애니 명시 접미 허용
    return not any(tok in suffix for tok in _EXCLUDED_SUFFIX_TOKENS)


def _category_ok(wikitext: str) -> bool:
    categories = _CATEGORY.findall(wikitext)
    if not categories:
        return True  # 분류 부재 = 판단 불가로 통과(추가 API 호출 0)
    return any(
        any(tok in cat for tok in _WORK_CATEGORY_TOKENS) for cat in categories
    )


def _split_sections(wikitext: str) -> list[tuple[str, str, int]]:
    """위키텍스트를 (헤딩 제목, 본문, 헤딩 레벨) 리스트로. 첫 헤딩 이전 서두는 제목 ''·레벨 0."""
    sections: list[tuple[str, str, int]] = []
    title = ""
    level = 0
    buffer: list[str] = []
    for line in wikitext.splitlines():
        heading = _HEADING.match(line)
        if heading:
            sections.append((title, "\n".join(buffer), level))
            title = heading.group(2)
            level = len(heading.group(1))
            buffer = []
        else:
            buffer.append(line)
    sections.append((title, "\n".join(buffer), level))
    return sections


def _parse_person_lines(block: str) -> list[RosterEntry]:
    """줄 단위 3형식 판별 — `;` 정의목록 · `*` 불릿 · 줄머리 위키링크(굵은 위키링크 포함).

    배역 줄(`** 성우 - [[이름]]`·`** 배우 - [[이름]]`)은 인물 줄이 아니다. 형식은 불릿과 같고 링크
    앞의 「성우 - 」는 역할 접두처럼 떨어지므로, 라벨을 보지 않으면 성우·실사 배우가 인물로 들어온다
    (실측: 진격의 거인 로스터 97엔트리 중 45가 성우·배우였고 전부 이름 정책의 전 회차 마스킹 행이
    됐다 — 본문에 나올 리 없어 가리는 일은 없지만 표의 절반이 잡음이고 퍼지 후보 풀에 섞인다).
    """
    entries: list[RosterEntry] = []
    for raw in block.splitlines():
        line = raw.strip()
        if not line or line.startswith(":"):
            continue  # `:` 설명 줄(스포일러 산문) 미독
        if line.startswith(";"):
            content = line[1:]
            entry = None if _is_cast_credit(content) else _parse_entry(content, split_aliases=True)
        elif line.startswith("*"):
            content = line.lstrip("*")
            entry = None if _is_cast_credit(content) else _parse_entry(content, split_aliases=False)
        elif _LEADING_LINK.match(line) and not _NAMESPACE_LINK_HEAD.match(line):
            entry = _parse_entry(line, split_aliases=False)
        else:
            continue
        if entry is not None and entry.display_ko:
            entries.append(entry)
    return entries


def _is_cast_credit(content: str) -> bool:
    """이 줄이 배역 표기(성우·배우)인가 — 라벨이 줄머리에 있고 그 뒤에 구분자가 오는 형식만.

    라벨은 언어 표기(「日 성우」·「韓 성우」·「한국 성우」)를 앞에 달 수 있고 구분자는 대시·콜론이다.
    구분자를 요구하는 이유는 「성우」로 시작하는 인물 표시명(있다면)을 배역 줄로 오인하지 않기
    위해서다 — 배역 줄은 라벨 바로 뒤에 반드시 구분자가 온다(실측 형식 2종: `성우 - [[…]]`·
    `성우 : [[…]]`). 위키 마크업(어깨점·틀)은 판정 전에 걷어낸다.
    """
    return bool(_CAST_CREDIT.match(_sanitize(content).strip()))


def _parse_entry(content: str, *, split_aliases: bool) -> RosterEntry | None:
    """한 줄 → 엔트리. 정제 → `:` 꼬리 절단 → (정의목록만) `/` 별칭 분리 → 표시명·병기 추출.

    `/` 분리와 `:` 절단은 **괄호·대괄호 밖에서만** 한다 — 병기 안의 구분자(`(이명 'A' / 'B')`·
    `(일명: '밀짚모자')`)에서 잘리면 표시명이 반쪽 괄호를 물고 나온다(실측 오폭).
    """
    text = _cut_description_tail(_sanitize(content))
    parts = _split_top_level(text, "/") if split_aliases else [text]
    parts = [part for part in (p.strip() for p in parts) if part]
    if not parts:
        return None
    head = _parse_surface(parts[0])
    if head is None or not head[0]:
        return None
    name, readings, link_alias = head
    aliases = [link_alias] if link_alias and link_alias != name else []
    for part in parts[1:]:
        extra = _parse_surface(part)
        if extra is not None and extra[0]:
            aliases.append(extra[0])
    return RosterEntry(
        display_ko=name, original_readings=readings, aliases=_dedup(tuple(aliases))
    )


def _parse_surface(text: str) -> tuple[str, tuple[str, ...], str] | None:
    """한 표면 조각 → (표시명, 원어 병기, 링크 별칭). 인물 줄이 아니면 None.

    위키링크가 있으면 **링크 표시명이 이름**이고 그 앞은 버린다 — 역할 접두(「서장 」·「옥졸수 」의
    링크형)·사망 표기(「故 」)가 이름에 섞이는 경로가 이것 하나다. 링크 대상이 표시명과 다르면
    (`[[나미 (원피스)|나미]]`·`[[미카사 아커만|미카사]]`) 대상 쪽을 별칭 보조 키로 남긴다. 예외는 링크 앞이
    「~의」로 끝나는 수식 구다(「터널의 [[지박령]]」) — 이때 이름은 구 전체다.

    꼬리 처리 원칙: **의심스러운 꼬리는 꼬리만 버리고 엔트리는 살린다**. 이름 원천은 링크 표시명이라
    꼬리를 버려도 손실이 없는 반면, 줄을 통째로 버리면 마스킹 sentinel과 정확 키를 동시에 잃는다.
    줄 자체를 버리는 것은 꼬리가 **산문 신호**를 갖출 때뿐이다(부고 줄).
    """
    link = _first_person_link(text)
    if link is None:
        if _WIKILINK.search(text):
            return None  # 네임스페이스·인터위키 링크만 있는 줄은 형식 무관 기각(사람이 아니다)
        if _is_prose(text):
            return None  # 산문 판정은 링크 유무와 무관하다(링크 없는 설명 줄이 표시명이 됐다)
        name, readings = _strip_readings(text)
        return (name, readings, "") if name else None
    target = link.group(1).strip()
    display = (link.group(2) or target).strip()
    head = _clean_name(_unlink(text[: link.start()]))
    if head.endswith("의") and _HANGUL.search(head) and _concept_link(link):
        # 「X의 [[Y]]」 — 링크는 수식 구의 머리 명사(일반 개념 문서)다: 「터널의 [[지박령]]」의 이름은
        # 「지박령」(보통 낱말)이 아니라 구 전체다. 링크 대상도 구로 바꿔 보통 낱말이 별칭 행으로 새지
        # 않게 한다.
        display = f"{head} {display}"
        target = display
    tail = _cut_role_tail(text[link.end():])
    if _is_prose(tail):
        return None  # 링크 뒤에 산문이 이어지는 줄은 인물 항목이 아니다(부고·설명문)
    name, name_readings = _strip_readings(display)
    _, tail_readings = _strip_readings(_unlink(tail))
    alias, _ = _strip_readings(target)
    return name, _dedup(name_readings, tail_readings), alias


def _concept_link(link: re.Match[str]) -> bool:
    """일반 개념 문서로 가는 링크 꼴인가 — 표시명 없이(`[[Y]]`) 한 낱말이고 동음이의 괄호가 없다.

    인물 문서 링크는 전체 이름(「[[지크 예거]]」)이거나 작품 괄호(「[[아우라 (장송의 프리렌)|아우라]]」)
    이거나 표시명을 따로 단다(「[[지크 예거|이복형]]」). 그런 링크 앞의 「마레의 」는 이름을 꾸미는 말일
    뿐이라 종전대로 링크 표시명을 이름으로 삼는다 — 구 전체로 바꾸면 인물 이름이 명단에서 사라진다.
    """
    target = link.group(1).strip()
    return link.group(2) is None and not re.search(r"[\s(（]", target)


def _first_person_link(text: str) -> re.Match[str] | None:
    """인물 후보가 될 수 있는 첫 위키링크 — 네임스페이스·인터위키 링크는 건너뛴다."""
    for match in _WIKILINK.finditer(text):
        if ":" not in match.group(1):
            return match
    return None


def _sanitize(text: str) -> str:
    """위키 마크업 결정적 제거(표면 위생) — 위키링크는 남긴다(표시명 추출이 소비)."""
    text = _HTML_COMMENT.sub(" ", text)
    text = _REF_TAG.sub(" ", text)
    for _ in range(_TEMPLATE_PASS_CAP):
        unwrapped = _RUBY_TEMPLATE.sub(lambda m: m.group(1), text)
        unwrapped = _KEPT_LANG_TEMPLATE.sub(lambda m: "," + m.group(1) + ",", unwrapped)
        if unwrapped == text:
            break  # 안정화 — 더 언랩할 언어·루비 틀이 없다
        text = unwrapped
    for _ in range(_TEMPLATE_PASS_CAP):
        collapsed = _TEMPLATE.sub(" ", text)
        if collapsed == text:
            break  # 안정화 — 더 지울 틀이 없다
        text = collapsed
    text = _HTML_TAG.sub(" ", text)
    return _EMPHASIS.sub("", text)


def _unlink(text: str) -> str:
    """위키링크를 표시명으로 언랩(`[[A|B]]`→B, `[[A]]`→A) — 잔여 산문 판정·꼬리 병기용."""
    return _WIKILINK.sub(lambda m: (m.group(2) or m.group(1)).strip(), text)


def _scan_top_level(text: str) -> list[int]:
    """괄호(``·`（）`)·대괄호 밖 문자 인덱스 — 구분자 절단 위치 판정 공통."""
    depth = 0
    positions: list[int] = []
    for index, char in enumerate(text):
        if char in "(（[":
            depth += 1
        elif char in ")）]":
            depth = max(0, depth - 1)
        elif depth == 0:
            positions.append(index)
    return positions


def _paren_spans(text: str) -> list[tuple[int, int]]:
    """top-level 괄호 쌍 (여는 index, 닫는 index) — **중첩은 바깥 쌍 하나로**, 열린 채 끝나면 줄 끝까지.

    `[^)）]*` 정규식은 중첩을 몰라 안쪽 닫힘까지만 물었다: `(Nico Robin (고고학자), 악마의 아이)`에서
    병기가 한글을 물어 탈락하고 `, 악마의 아이)` 꼬리가 표시명에 그대로 남았다(실측). 불균형 괄호도
    실 위키텍스트에 있어(`;프랑키(Franky, 조선공`) 열린 채 끝나는 경우를 별도로 받는다.
    """
    spans: list[tuple[int, int]] = []
    depth = 0
    start = -1
    for index, char in enumerate(text):
        if char in _PAREN_OPEN:
            if depth == 0:
                start = index
            depth += 1
        elif char in _PAREN_CLOSE and depth > 0:
            depth -= 1
            if depth == 0:
                spans.append((start, index))
    if depth > 0:
        spans.append((start, len(text)))
    return spans


def _remove_paren_groups(text: str) -> str:
    """top-level 괄호 그룹(중첩 포함)을 통째로 제거 — 산문 판정·중첩 병기 정제 공통."""
    kept: list[str] = []
    last = 0
    for start, end in _paren_spans(text):
        kept.append(text[last:start])
        last = min(end + 1, len(text))
    kept.append(text[last:])
    return "".join(kept)


def _cut_description_tail(text: str) -> str:
    """같은 줄에 붙은 `: 설명` 꼬리 절단(괄호 밖 첫 `:` 기준) — `;오로성(…): 오로성은 …` 실측."""
    for index in _scan_top_level(text):
        if text[index] == ":":
            return text[:index]
    return text


def _cut_role_tail(text: str) -> str:
    """링크 뒤 꼬리에서 역할 설명을 절단 — 괄호 밖 `-`·`—`·`–`·`·` 뒤(`: 설명` 절단과 동급).

    같은 체인이 `:` 꼬리는 살리면서 대시 꼬리는 줄 전체를 버리는 비대칭이 있었다(「이름(원어) - 역할」
    형식의 인물이 통째로 유실 — 부고 줄과 같은 처리). 이름은 링크 표시명에서 이미 확보돼 있으므로
    꼬리는 잘라 버리면 그만이다.
    """
    for index in _scan_top_level(text):
        if text[index] in _ROLE_TAIL_SEPARATORS:
            return text[:index]
    return text


def _split_top_level(text: str, separator: str) -> list[str]:
    """괄호 밖 구분자로만 분리(정의목록 `/` 별칭)."""
    cuts = [i for i in _scan_top_level(text) if text[i] == separator]
    parts: list[str] = []
    start = 0
    for cut in cuts:
        parts.append(text[start:cut])
        start = cut + 1
    parts.append(text[start:])
    return parts


def _is_prose(text: str) -> bool:
    """이 조각이 인물 항목이 아니라 산문인가 — **산문 신호**로 판정한다.

    「괄호 밖 한글 2자 이상」은 부고 줄과 함께 정상 형식(「이름(원어) - 역할」·「이름(원어) 역할어」)을
    전부 기각했다: 역할 꼬리와 문장을 길이로 구분할 수 없기 때문이다. 판별을 산문에만 있는 신호로
    좁힌다 — ⓐ 문장 종결(마침표류·한국어 종결 어미) ⓑ 위키링크 2개 이상(부고 줄의 날짜 링크).
    한글 하한은 유지한다(라틴만 남은 꼬리는 판정 대상이 아니다).
    """
    if len(_WIKILINK.findall(text)) >= _PROSE_LINK_LIMIT:
        return True
    residue = " ".join(_remove_paren_groups(_unlink(text)).split())
    if len(_HANGUL.findall(residue)) < _PROSE_HANGUL_LIMIT:
        return False
    return bool(_SENTENCE_TAIL.search(residue))


def _is_original_reading(token: str) -> bool:
    """괄호 토큰이 원어 병기인가(스크립트 필터) — 라틴·가나·한자만, 한글 섞이면 탈락.

    한국어 역할 라벨(「법무무신」·「2년 후 부서장」)·동음이의 접미(「원피스」)·이명 설명이 원어 자리에
    실려 정확 키를 오염시킨 실측(라벨 91건)이 근거다. 한글이 한 글자라도 있으면 원어가 아니다.
    마크업 잔여(`{{a| }}`)도 원어가 아니다 — 라틴 문자를 갖고 있어 스크립트 필터만으로는 통과한다.
    """
    if _HANGUL.search(token) or _MARKUP_IN_TOKEN.search(token):
        return False
    return bool(_LATIN.search(token) or _KANA.search(token) or _HAN.search(token))


def _strip_readings(text: str) -> tuple[str, tuple[str, ...]]:
    """괄호 원어 병기를 떼어내 (표시명, 원어 튜플)로. 병기가 여럿이면 `·`/`,`/`/`로 분리.

    `/`를 분리자에 넣는 이유: 괄호 **밖** `/`는 이미 별칭 분리자인데(`_split_top_level`) 괄호 안에서만
    합성 문자열로 남아 `('Gol D. Roger/Gold Roger',)` 한 건이 됐다 — 정확 키가 어느 표면과도 안 맞고
    병기 보유로 퍼지에서도 빠져 LLM 심판까지 강등된다. 같은 문자를 위치에 따라 반대로 다루지 않는다.
    중첩 괄호는 토큰에서 먼저 걷어낸다(`Nico Robin (고고학자)` → `Nico Robin`).
    """
    readings: list[str] = []
    kept: list[str] = []
    last = 0
    for start, end in _paren_spans(text):
        kept.append(text[last:start])
        inner = _remove_paren_groups(text[start + 1 : end])
        for raw_token in _READING_SPLIT.split(inner):
            token = raw_token.strip().strip("'\"")
            if token and _is_original_reading(token):
                readings.append(token)
        last = min(end + 1, len(text))
    kept.append(text[last:])
    return _clean_name("".join(kept)), tuple(dict.fromkeys(readings))


def _clean_name(text: str) -> str:
    """표시명 최종 정제 — 잔존 대괄호·짝 없는 괄호·사망 표기·따옴표·구두점 꼬리 제거.

    괄호 그룹은 `_strip_readings`가 이미 떼어냈으므로 여기 남은 괄호 문자는 전부 짝 없는 잔여다
    (`;프랑키(Franky))` → `프랑키)`). 위생·승격 두 층 다 괄호를 안 보던 탓에 문장 조각이 마스킹
    표면으로 승격했다(실측).
    """
    name = _BRACKET_RESIDUE.sub(" ", text)
    name = _LOOSE_PAREN.sub(" ", name)
    name = _DECEASED_PREFIX.sub("", " ".join(name.split()))
    return name.strip("'\"·,;:-–— ")
