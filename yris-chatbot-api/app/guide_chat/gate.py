"""출력 게이트(FR-6 · FM-1 · FM-6 · FM-8) — 데이터 층 뒤의 마지막 그물. 코드이고 문장 단위다(PoC `gate.py`).

문장을 걷어내는 사유 셋(MON-1의 사유 이름):
  - `episode`  기준 회차 N보다 큰 회차 번호. 시즌이 붙은 표기(「시즌 2 3화」 · `S2E3`)는 코퍼스의 회차 축으로
               통산 번호로 바꿔 비교하고, 시즌이 없는 「n화」 · `episode n`은 통산 번호로 본다.
  - `name`     N 뒤에야 알려지는 이름 표면(별칭 · 용어집 표기 · 한국어 구어명). 사용자가 직접 쓴 이름과 작품
               제목 · 불용어는 면제다.
  - `verbatim` 이 턴에 도구가 모델에 준 위키 원문 줄을 80자 이상 그대로 옮긴 문장(C-2 인용 수준).
걸린 문장은 스트림에 나가지 않는다. 인용 표지 `[n]`은 떼고 내보내고 번호만 모은다 — 근거 계산에 쓴다.
"""

from __future__ import annotations

import re
from collections.abc import Iterable, Mapping

from app.guide_chat.agent.character_graph import load_events
from app.guide_chat.agent.corpus import Work

QUOTE_MAX = 80  # 원문 한 줄에서 이만큼 이어 옮기면 인용이 아니라 재현이다
MIN_KO, MIN_ASCII = 3, 3
MASK = "[???]"  # 도구 결과에서 가린 이름 — 가이드 파이프라인의 가림 표지(`MASK_TOKEN`)와 같다
# 이름 토큰으로 치지 않는 흔한 말 — 뒤에 공개되는 인물 표면에 들어 있어도 금지하지 않는다.
STOP = frozenset(
    {
        *("the", "and", "for", "from", "with", "his", "her", "their", "who", "man", "woman", "boy", "girl"),
        *("old", "young", "little", "father", "mother", "brother", "sister", "son", "daughter", "officer"),
        *("soldier", "soldiers", "commander", "captain", "squad", "leader", "member", "members", "unknown"),
        *("unnamed", "titan", "titans", "wall", "walls", "district", "guard", "garrison", "police"),
        *("military", "corps", "regiment", "cadet", "cadets", "doctor", "dr"),
        *(
            "아버지",
            "어머니",
            "단장",
            "병장",
            "분대장",
            "병사",
            "거인",
            "대장",
            "소년",
            "소녀",
            "남자",
            "여자",
        ),
        *("목사", "의사"),
    }
)

_SENT_END = re.compile(r"(?<=[.!?。])\s+|\n+")  # 문장 경계 = 종결 부호 + 공백, 또는 줄바꿈
_CITATION = re.compile(r"[ \t]*\[(\d+(?:\s*,\s*\d+)*)\]")
# 모델이 표지를 문장 성분으로 쓴 구 — 표지만 떼면 조사(「에 따르면」)나 `According to ,`만 남아 문장이 깨진다
_CITATION_PHRASE = re.compile(
    r"[ \t]*\[\d+(?:\s*,\s*\d+)*\](?:에 따르면|에 의하면|에서는|에서도|에서),?[ \t]*"
    r"|[ \t]*\b(?:according to|as stated in|per)\s*\[\d+(?:\s*,\s*\d+)*\],?[ \t]*",
    re.I,
)
# 대괄호에 적은 출처 메모(인용 번호가 아닌 것) — 소괄호로 바꿔 평문으로 둔다
_NOTE = re.compile(r"\[([^\]\d][^\]]*)\]")
_BOLD = re.compile(
    r"\*\*|__"
)  # 마크다운 굵게 — 화면은 글자 그대로 그린다. 지시문이 막고, 새어 나온 것만 뗀다
# 시즌이 붙은 회차 표기 — (시즌, 회차) 쌍 넷 중 하나가 잡힌다
_SEASON_EP = re.compile(
    r"(?:시즌\s*(\d{1,2})|(?<!\d)(\d{1,2})\s*기)\s*[·,]?\s*(\d{1,4})\s*화"
    r"|(?<![a-z])season\s+(\d{1,2})\s*[,·]?\s*(?:episode|ep\.?)\s*(\d{1,4})(?!\d)"
    r"|(?<![a-z0-9])s(\d{1,2})\s*e(\d{1,4})(?!\d)",
    re.I,
)
_EP_KO = re.compile(r"(?<!\d)(\d{1,4})\s*화")
_EP_EN = re.compile(r"(?<![a-z])(?:episodes?|eps?\.?)\s*(\d{1,4})(?!\d)", re.I)

Forbidden = list[tuple[str, re.Pattern[str], frozenset[str]]]  # (표면, 정규식, 그 표면의 엔티티들)


def _norm(s: str | None) -> str:
    return (s or "").strip().lower()


def _tokens(s: str) -> list[str]:
    return [t for t in re.split(r"[\s'·・]+", s) if t]


def forbidden(work: Work, n: int) -> Forbidden:
    """N 뒤에야 알려지는 표면. 규칙 둘이고 제목의 말은 세지 않는다. 작품 캐시에 N마다 둔다.

    - 표면 전체(어느 엔티티든): 그 표면을 가진 엔티티가 모두 N 뒤에 그것을 공개한다. 가이드가 N까지
      보여 준 캐릭터 별칭(델타)의 한 단어와 같은 표면은 뺀다 — 82화의 `leonhart`가 4화부터 화면에 있는
      「Annie Leonhart」를 막지 않게. N까지의 위키 원문 줄에 그대로 나온 표면도 뺀다 — 30화 검귀의 별칭
      「the priest」가 1화부터 원문에 있는 「Heiter the priest」를 막지 않게. 정책이 빠져 0화로 읽힌 용어집
      행은 여기에 쓰지 않는다.
    - 이름 노출 정책표가 정한 공개 회차가 먼저다: 그 표면은 다른 원천(델타 별칭 · 한국어 짝)이 더 이르게
      알려도 정책표의 회차까지 금지이고, 별칭 · 원문 줄 면제도 받지 않는다 — 정책표는 스포일러 방지로 일부러
      늦게 연 이름을 담는다(델타가 32화에 실은 「Historia Reiss」를 38화까지).
    - 이름 토큰(캐릭터만): 「히스토리아 레이스」의 「히스토리아」 — 그 토큰이 든 캐릭터 표면이 N 뒤에
      공개되고, 그 토큰이 든 캐릭터 표면 중 N까지 알려진 것이 하나도 없을 때. 가면 ↔ 본명 표가 비어 있고
      이름 용어집 행에 노출 정책이 빠져 있을 수 있어서 둔다. N까지의 위키 원문 줄에 나온 낱말은 세지 않는다 —
      코퍼스가 지명 · 서술형 별칭(「northern lands」 · 「the warrior of the hero party」)을 캐릭터 표면으로
      두면 `lands` · `party` 같은 보통 낱말이 금지돼 기준 안 사실의 문장까지 걸린다.
    """
    return work.memo(("forbidden", n), lambda: _forbidden(work, n))


def _forbidden(work: Work, n: int) -> Forbidden:
    events, names, _ = load_events(work)
    policy = work.exposure_policy()
    late = {s for s, ep in policy.items() if ep > n}  # 정책표가 N 뒤로 정한 표면 — 별칭 · 원문 줄 면제가 없다
    shown = {
        t
        for e in events
        if e.kind == "alias" and e.ep <= n and _norm(e.payload["name"]) not in late
        for t in _tokens(_norm(e.payload["name"]))
    }
    first: dict[str, int] = {}
    owners: dict[str, set[str]] = {}
    tok_after: set[str] = set()
    tok_known: set[str] = set()
    tok_owner: dict[str, set[str]] = {}
    for eid, surfaces in names.items():
        for s, ep in surfaces.items():
            whole = max(
                ep, policy.get(s, 0)
            )  # 표면 전체는 정책표 회차보다 이르지 않다 — 낱말은 원래 회차로 센다
            first[s] = min(whole, first.get(s, whole))
            owners.setdefault(s, set()).add(eid)
            if ":character:" in eid:
                for t in _tokens(s):
                    (tok_known if ep <= n else tok_after).add(t)
                    tok_owner.setdefault(t, set()).add(eid)
    titles = {_norm(t) for t in work.titles() if t}
    title_tokens = {t for title in titles for t in _tokens(title)}
    lines = "\n".join(line.lower() for ep in range(1, n + 1) for line in work.source_lines(ep))
    said = set(re.findall(r"\w+", lines))  # N까지의 원문 줄에 나온 낱말
    cands = {
        s: owners[s]
        for s, ep in first.items()
        if ep > n and s not in shown and (s in late or not re.search(rf"(?<!\w){re.escape(s)}(?!\w)", lines))
    }
    for t in tok_after - tok_known - title_tokens - STOP - said:
        cands[t] = cands.get(t, set()) | tok_owner[t]
    for s in late - cands.keys():  # 정책표에만 있는 표면 — 일본어 표면은 한국어 · 영어 답에 나오지 않는다
        if not re.search(r"[\u3040-\u30ff\u4e00-\u9fff\uff00-\uffef]", s):  # 가나 · 한자 · 전각 · 반각
            cands[s] = {f"policy:{s}"}
    out: Forbidden = []
    for s, own in cands.items():
        if s in titles or any(s in t or t in s for t in titles):
            continue
        if re.search(r"[가-힣]", s):
            if len(s) >= MIN_KO:
                out.append((s, re.compile(re.escape(s)), frozenset(own)))
        elif re.fullmatch(r"[a-z0-9' .\-]+", s):
            if len(s) >= MIN_ASCII:
                pattern = r"(?<![a-z0-9])" + re.escape(s) + r"(?![a-z0-9])"
                out.append((s, re.compile(pattern, re.I), frozenset(own)))
        else:  # 그 밖의 문자(일본어 등) — 부분 문자열 그대로
            out.append((s, re.compile(re.escape(s)), frozenset(own)))
    return out


def exempt(table: Forbidden, user_texts: Iterable[str]) -> set[str]:
    """사용자가 이미 직접 쓴 금지 표면 — 그대로 되돌려 말해도 새로 알려 주는 것이 없다.

    사용자가 이름을 댄 엔티티의 표면 전부(어느 언어든)를 면제한다. 그래야 「기준까지의 이야기에는
    나오지 않는다」는 답이 성립한다(FR-6).
    """
    text = " ".join(user_texts).lower()
    if not text:
        return set()
    named = set().union(*(own for _, rx, own in table if rx.search(text)))
    return {s for s, _, own in table if own & named}


def mentioned_episodes(text: str, ordinal: dict[tuple[int, int], int]) -> list[int | None]:
    """글에 적힌 회차 → 통산 번호들. `ordinal` = (시즌, 회차) → 통산 번호.

    시즌이 붙은 표기는 표로 바꾸고(표에 없으면 None), 시즌이 없는 「n화」 · `episode n`은 통산 번호로 본다.
    """
    found: list[int | None] = []
    rest = text
    for m in _SEASON_EP.finditer(text):
        pair = next(
            (int(m.group(a)), int(m.group(b)))
            for a, b in ((1, 3), (2, 3), (4, 5), (6, 7))
            if m.group(a) and m.group(b)
        )
        found.append(ordinal.get(pair))
        rest = rest.replace(m.group(0), " ")
    found += [int(m.group(1)) for rx in (_EP_KO, _EP_EN) for m in rx.finditer(rest)]
    return found


def _drop_citation_phrases(sentence: str) -> str:
    """표지를 문장 성분으로 쓴 구(`[2]에 따르면` · `According to [2],`)를 구째로 뗀다."""
    head = _CITATION_PHRASE.match(sentence)
    if head:  # 문장 머리 — 남은 첫 글자를 대문자로(영어)
        rest = sentence[head.end() :]
        sentence = rest[:1].upper() + rest[1:]
    return _CITATION_PHRASE.sub(" ", sentence)


def citations(text: str) -> set[int]:
    """글에 든 인용 표지의 번호 — `[3]` · `[3, 5]`."""
    return {int(n) for group in _CITATION.findall(text) for n in group.split(",")}


class Gate:
    """문장 버퍼 — `feed(조각)`은 지금 내보내도 되는 문장들을, `flush()`는 남은 것을 돌려준다."""

    def __init__(
        self,
        work: Work,
        n: int,
        user_texts: Iterable[str] = (),
        sources: list[str] | None = None,
        display_offset: Mapping[int, int] | None = None,
    ) -> None:
        self.n = n
        self._forbidden = forbidden(work, n)
        self._skip = exempt(self._forbidden, user_texts)
        # 긴 표면부터 — 「historia reiss」를 「reiss」보다 먼저 가려야 표지 하나로 남는다
        self._masks = sorted(
            ((s, rx) for s, rx, _ in self._forbidden if s not in self._skip), key=lambda p: -len(p[0])
        )
        # (시즌, 답에 적힌 번호) → 통산 번호 — 답은 시즌 안 번호 + 시즌 차이로 적는다(SPEC-FDH-371-chatbot)
        offset = display_offset or {}
        self._ordinal = {(s, no + offset.get(s, 0)): ordinal for ordinal, (s, no) in work.axis().items()}
        self.sources = sources if sources is not None else []  # 도구가 준 원문 줄 — 도구가 계속 더한다
        self._buf = ""
        self.kept: list[str] = []  # 내보낸 문장(인용 표지를 뗀 것)
        self.cited: set[int] = set()  # 내보낸 문장에 있던 인용 번호
        self.dropped: list[tuple[str, str]] = []  # (사유, 문장) — 사유별 개수만 로그에 남긴다

    def reason(self, sentence: str) -> str | None:
        """통과면 None, 아니면 사유(`episode` · `name` · `verbatim`)."""
        # 회차 축에 없는 (시즌, 회차)는 통산 번호로 바꿀 수 없다 — 기준 안이라고 볼 근거가 없어 걷어낸다
        if any(ep is None or ep > self.n for ep in mentioned_episodes(sentence, self._ordinal)):
            return "episode"
        low = sentence.lower()
        if MASK in sentence or any(s not in self._skip and rx.search(low) for s, rx, _ in self._forbidden):
            return "name"
        if len(sentence) >= QUOTE_MAX:
            # 10자씩 건너 본다 — QUOTE_MAX + 10자 이상 이어 옮긴 문장은 반드시 걸린다
            windows = [sentence[i : i + QUOTE_MAX] for i in range(0, len(sentence) - QUOTE_MAX + 1, 10)]
            if any(w in src for src in self.sources for w in windows):
                return "verbatim"
        return None

    def mask(self, text: str) -> str:
        """도구 결과의 미공개 이름을 표지로 바꾼다 — 모델 입력에서 그 이름을 뺀다(사용자가 쓴 이름은 둔다)."""
        for _, rx in self._masks:
            text = rx.sub(MASK, text)
        return text

    def _pass(self, sentence: str) -> str:
        if not sentence.strip():
            return sentence
        why = self.reason(sentence)
        if why:
            self.dropped.append((why, sentence.strip()))
            return ""
        self.cited |= citations(sentence)
        out = _BOLD.sub("", _CITATION.sub("", _drop_citation_phrases(sentence)))
        out = _NOTE.sub(r"(\1)", out)
        if sentence.lstrip().startswith("["):  # 표지가 문장 머리에 있었다 — 뒤따르던 공백도 뗀다
            out = out.lstrip(" \t")
        return out if out.strip() else ""

    def _emit(self, pieces: Iterable[str]) -> list[str]:
        out = [self._pass(p) for p in pieces]
        out = [p for p in out if p]
        self.kept += out
        return out

    def feed(self, delta: str) -> list[str]:
        self._buf += delta
        pieces = []
        while m := _SENT_END.search(self._buf):
            pieces.append(self._buf[: m.end()])
            self._buf = self._buf[m.end() :]
        return self._emit(pieces)

    def flush(self) -> list[str]:
        rest, self._buf = self._buf, ""
        return self._emit([rest]) if rest else []

    def filter(self, text: str) -> str:
        """글 하나를 통째로 거른다(요약문) — 통과한 문장만 이은 것."""
        return "".join(self.feed(text) + self.flush())
