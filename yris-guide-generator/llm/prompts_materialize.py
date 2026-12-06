"""물질화 프롬프트 스토어 — localize·semantic(버전 = 콘텐츠 해시).

파일명은 **슬라이스 스코프**(`prompts_materialize`) — 공용 `llm/prompts.py` 금지(병렬 세션 충돌
방지). 프롬프트 버전은 수동 상수가 아니라 **콘텐츠 해시**라 "몰래 바뀐" 프롬프트가 존재할 수 없다.
모델 정체성과 함께 물질화 입력 해시 성분 — 교체 시 재물질화·Eval 회귀
구조적 트리거.

원문 초안 출발점은 PRD-b. 실제 프롬프트 문안 확정·튜닝은 ai/ 레포(범위 밖) — 여기선 게이트 통과
원문만 번역기 입력이라는 계약을 지키는 최소 스캐폴드.
"""

from __future__ import annotations

import hashlib
from collections.abc import Sequence

# 의미 누수 자문 프롬프트는 **구조화 출력 계약**(스키마·파서)을 함께 들고 다녀 파일이 갈렸다
# (`llm/prompts_semantic.py`). 종전 소비처가 이 모듈에서 import하므로 이름만 재노출한다.
from llm.prompts_semantic import (  # noqa: F401  (재노출 — import 경로 보존)
    SEMANTIC_PROMPT_VERSION,
    SEMANTIC_SCHEMA,
    SEMANTIC_SYSTEM,
    semantic_user_prompt,
)
from llm.prose_channel import PROSE_HYGIENE_RULE_EN


def _version(text: str) -> str:
    """프롬프트 콘텐츠 해시(수동 버전 상수 금지). 짧은 hex."""
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:16]


# localize(번역) — 등재 용어 글로서리 강제 주입 지시 포함(gate① 통과 원문만 입력).
#
# 게시 문체는 **평서체 '-다'**로 고정한다(계약 샘플과 같은 문면). 문체를 적지 않았더니 같은 뷰
# 안에서도 호출마다 존댓말('-습니다')이 섞였다 — 문장마다 다른 호칭 층위가 서면 읽는 사람에게는
# 편집자가 여럿인 문서로 보인다. 프롬프트는 문체를 요청하는 층이고, 어긴 문장을 잡는 결정적
# 검사는 코드에 따로 있다(`localize_canon.style_violations` — 검수 신호, 게시 차단 아님).
# 번역 콜은 **산문 채널이 가장 크게 노출된 자리**였다: 뷰의 모든 문자열이 한 번씩 지나가고,
# 짧은 제목 하나를 옮길 때 모델이 후보를 나열하고 택1을 선언한 산출이 그대로 게시 본문이 됐다
# (실측). 이제 `{reasoning, text}` 구조화 채널을 타며, 규율 문면은 **영문**이다 — 이 프롬프트에
# 한국어 문장을 섞으면 번역기에 대상 언어를 지시하는 신호로 읽힐 수 있다.
LOCALIZE_SYSTEM = """[비공개] 가이드 산문을 등재 용어 표기에 맞춰 대상 언어로 옮기는 번역 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

LOCALIZE_PROMPT_VERSION = _version(LOCALIZE_SYSTEM)

# 프로즈 재작성 수리 — 심판 지적(사유·수리 노트)을 그 절에만 반영해 고쳐 쓴다. 압축 복원 재료가
# 없는 블록(회차 요약 등)의 충실성 지적이 종전에는 반영할 도구가 없어 미배선으로 떨어졌다.
REPAIR_REWRITE_SYSTEM = """[비공개] 심판 지적을 반영해 가이드 절 하나를 고쳐 쓰는 수리 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


def repair_rewrite_user(section: str, text: str, notes: str) -> str:
    """재작성 수리 콜의 user 문면 — 지적 노트(사유·수리 방향)와 대상 절 본문."""
    return f"[section] {section}\n[findings]\n{notes}\n[text]\n{text}"


REPAIR_REWRITE_PROMPT_VERSION = _version(REPAIR_REWRITE_SYSTEM)

# 능력표 설명 압축 — 강화 병합으로 이어 붙어 임계를 넘은 설명을 핵심 위주로 줄인다(사실 불추가).
ABILITY_COMPRESS_SYSTEM = """[비공개] 길어진 능력 설명을 핵심 위주로 압축하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

ABILITY_COMPRESS_PROMPT_VERSION = _version(ABILITY_COMPRESS_SYSTEM)


# 문단 수 재호출 노트 — 첫 콜은 system 규칙만으로 가고, 문단 수가 어긋난 산출에만 이 줄이 실린다.
# 영문인 이유는 system과 같다(한국어 문장이 섞이면 대상 언어 신호로 읽힌다).
PARAGRAPH_STRUCTURE_NOTE = """[비공개] 번역 재호출 때 원문 문단 수({count})를 지키게 하는 안내. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


# user 메시지의 고정 문구 — 제조법 장부(`pipeline.materialize.recipe.RECIPE_LEDGER`)가 system과 함께 이
# 문구의 해시를 번역 축 프롬프트 버전으로 본다. 문구를 고치면 장부에 재생성 의도를 적어야 한다.
LOCALIZE_GLOSSARY_RULE = """[비공개] 등재 용어 목록의 적용 범위 규칙. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
LOCALIZE_INSTRUCTION_SLOT = """[비공개] 검수자 수리 지침 슬롯 머리말. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
LOCALIZE_REPAIR_NOTES_SLOT = """[비공개] 직전 번역 지적 슬롯 머리말. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 빈 본문·형태 위반 뒤의 다시 옮기기에만 싣는 안내 — 첫 콜은 이 줄 없이 나간다(문단 노트와 같은 자리).
# 실측(사카모토 데이즈 관계도 소제목, 원문이 「Current target」 두 낱말): 프롬프트 끝이 그 한 줄이 되자 경량
# 티어도 수리 티어도 「[text] 칸에 'Current target'이라는 라벨만 있고 옮길 본문이 없다」며 text를 비웠고,
# 같은 프롬프트로 다시 보낸 시도도 같은 이유로 비어 한국어 관계도가 통째로 비었다(8·12·13·14화). 원문이 번역
# 대상이라고 밝힌 지침을 실은 재번역은 「현재 표적」으로 옮겼다. 원문을 경계 표시로 감싸지 않는다 — 표시가
# 번역본에 옮겨 적히면 벗겨 낼 자리가 또 생긴다. 안내 안에 `[text]` 바로 뒤 공백을 쓰지 않는 것은 user에서
# 원문을 그 표지로 잘라 읽는 쪽(픽스처 번역기)이 안내를 원문으로 오인하지 않게 하려는 것이다.
LOCALIZE_EMPTY_RETRY_NOTE = """[비공개] 빈 번역 뒤 다시 옮기기 안내. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
LOCALIZE_USER_PROMPT_VERSION = _version(
    "\n".join(
        (
            "[glossary] {en} => {ko}",
            LOCALIZE_GLOSSARY_RULE,
            LOCALIZE_INSTRUCTION_SLOT,
            LOCALIZE_REPAIR_NOTES_SLOT,
            PARAGRAPH_STRUCTURE_NOTE,
            LOCALIZE_EMPTY_RETRY_NOTE,
            "[text] {text}",
        )
    )
)


def localize_user_prompt(
    text: str,
    glossary_terms: dict[str, str],
    *,
    repair_notes: Sequence[str] = (),
    instruction: str = "",
    structure_note: str = "",
    empty_retry: bool = False,
) -> str:
    """localize user 메시지 조립 — 등재 용어(원어→등재 표기) 강제 주입 + **직전 지적**.

    `empty_retry` = 직전 시도가 빈 본문·형태 위반이었던 다시 옮기기 — 원문이 번역 대상임을 밝힌 안내
    (`LOCALIZE_EMPTY_RETRY_NOTE`)를 원문 줄 바로 앞에 싣는다. 거짓이면 문면은 종전과 바이트까지 같다.

    지적을 싣는 이유가 실측이다: 재수리가 캐시만 비우고 **같은 프롬프트로 다시 번역**해서 같은
    오역이 그대로 나왔다("bounty hunter"를 「현금 사냥꾼」으로 옮긴 건이 재판정에서 두 번 다시
    지적됐다). 심판은 고칠 방향(`repair_note`)까지 주는데 아무도 그 값을 쓰지 않았다.

    추출은 이미 이 방식이다(직전 산출 + 직전 지적을 프롬프트에 싣는 재생성). 번역만 그 채널이
    없었다 — 다시 시키기만 하고 무엇이 틀렸는지 말하지 않으면 다시 시키는 의미가 없다.
    """
    parts = []
    if glossary_terms:
        # 긴 원어부터 싣는다 — 짧은 별칭이 먼저 읽히면 번역기가 그 표기를 긴 이름 안에도 댄다(츠가이:
        # 「Dera => 데라」가 「Ryu Tadera」의 「Tadera」에 붙어 「류 데라」). 같은 길이는 사전순(결정적).
        ordered = sorted(glossary_terms.items(), key=lambda kv: (-len(kv[0]), kv[0]))
        terms = "; ".join(f"{en} => {ko}" for en, ko in ordered)
        parts.append(f"[glossary] {terms}")
        # 등재 용어의 **적용 범위**를 목록 옆에 붙인다 — 목록이 실리는 자리에 「이 목록을 어떻게 쓰라」가
        # 같이 실리는 것이 자리로 맞다. 실측 사고: 등재 「Walls of Paradis」가 주입된 상태에서 원문
        # 「the Walls」가 「파라디 섬의 방벽」으로 옮겨졌다 — 그 회차에는 나오지 않은 지명이 등재 표기를
        # 타고 들어왔다.
        # 규칙은 **이름**에만 걸린다(금지문 하나). 「일반 표현을 등재 용어로 옮기는 것은 괜찮다」는
        # 허용문은 넣지 않는다 — 실측(gemini-3.5-flash, 6회 표집): 허용문이 있으면 「the island」가
        # 「파라디 섬」으로(3/6), 「the capital」이 「미트라스」로(1/6) 이름이 새어 들어왔고, 금지문만
        # 두면 둘 다 0/6이면서 「the gear」→「입체기동장치」 같은 좋은 확장은 규칙 없을 때와 같은
        # 빈도로 나왔다. 작품 고유 예시도 싣지 않는다 — 프롬프트는 전 작품 공용이라 한 작품의 용어를
        # 예시로 박으면 다른 작품에서 그 낱말이 그 표기로 끌려갈 수 있다.
        parts.append(LOCALIZE_GLOSSARY_RULE)
    # 검수자 수리 지침 — 재생성형 명령이 실어 온 사람의 지시. 심판 지적과 슬롯을 가른다(SD-81의
    # 「지정 슬롯」): 지적은 문자열 하나에 걸린 지목이고 지침은 그 뷰의 문자열 전부에 걸린 방향이다.
    if instruction and instruction.strip():
        parts.append(f"{LOCALIZE_INSTRUCTION_SLOT} {instruction.strip()}")
    notes = [n.strip() for n in repair_notes if n and n.strip()]
    if notes:
        parts.append(f"{LOCALIZE_REPAIR_NOTES_SLOT} " + " / ".join(dict.fromkeys(notes)))
    if structure_note:
        parts.append(structure_note)
    if empty_retry:
        parts.append(LOCALIZE_EMPTY_RETRY_NOTE)
    parts.append(f"[text] {text}")
    return "\n".join(parts)
