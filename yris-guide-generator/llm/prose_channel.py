"""산문 산출 채널의 구조 분리 — **게시 본문과 모델의 말이 다른 필드에 앉는다**.

산문 채널(자유 서식 `complete`)은 모델이 낸 문자열 전부가 곧 게시 본문이다. 그래서 모델이 본문
앞뒤에 무엇을 덧붙이든 그것이 그대로 사용자 화면에 실린다 — 실검수에서 두 번 새어 나갔다:
시즌 요약 본문 선두의 편집 라벨(`[갱신된 요약]`)과, 회차 요약 안에 통째로 실린 제목 번역 숙고
과정(후보 나열 → 택1 선언 → 자평)이다. 둘 다 모델 입장에서는 정상 산출이다. 담을 자리가 없으면
본문에 담긴다.

**금지 문구를 열거하는 방식으로는 막히지 않는다.** 라벨·머리말·숙고·자평은 형태가 무한하고,
새 표현이 나올 때마다 프롬프트에 한 줄씩 붙이는 것은 사고를 사후에 뒤쫓는 일이다. 여기서 쓰는
차단은 형태가 아니라 **자리**를 다룬다: 응답을 `{reasoning, text}` 두 필드로 못박고 소비자는
`text`만 읽는다. 모델의 숙고·라벨·선택지 논의에는 담길 곳(`reasoning`)이 생기고, 그 자리에 담긴
것은 무엇이든 게시 경로에 닿지 않는다. 새 표현이 나와도 차단 반경이 그대로인 것이 요점이다.

`reasoning`을 **먼저** 요구하는 것(`propertyOrdering`)은 추출·자막 계열이 이미 쓰는 추론-후-답변과
같은 축이다: 본문을 먼저 쓰게 하면 숙고가 본문 뒤에 붙고, 그 순간 `text` 안에서 본문과 숙고가
다시 섞인다.

**파싱 실패는 미확보다.** 응답이 이 형태가 아니면 원문 문자열로 되돌리지 않는다 — 그 폴백이 곧
차단하려던 경로(모델이 낸 문자열 전부가 본문이 되는 상태)의 복원이다. 소비자는 실패를 각자의
규율대로 접는다(번역·음차는 미확보, 요약은 예외).
"""

from __future__ import annotations

import json
from typing import Any

# 산문 채널 공통 응답 스키마. `additionalProperties`는 provider 방언 변환에서 떨어지지만
# (`llm.gemini._to_response_schema`) 닫힌 필드 집합의 선언으로 남긴다 — 잉여 키는 파서가 읽지 않아
# 자연히 버려진다. 두 필드 모두 required인 것은 `reasoning`을 선택으로 두면 모델이 대개 생략하고,
# 생략된 숙고가 갈 곳은 다시 `text`뿐이기 때문이다.
PROSE_TEXT_SCHEMA: dict[str, Any] = {
    "type": "object",
    "additionalProperties": False,
    "required": ["reasoning", "text"],
    "propertyOrdering": ["reasoning", "text"],
    "properties": {
        "reasoning": {"type": "string"},
        "text": {"type": "string"},
    },
}

# 게시 본문 필드의 기본 이름. 산문 채널은 전부 `text`지만, 이미 구조화돼 있던 채널은 게시 필드
# 이름이 각자 다르다(용어 표기·카드 본문) — 규율 문면은 그 이름만 갈아 끼운다.
PROSE_TEXT_FIELD = "text"


def prose_hygiene_rule(field: str = PROSE_TEXT_FIELD) -> str:
    """산문 위생 규율 1문(정본) — 게시 필드 이름만 인자로 받는다.

    **금지 문구를 열거하지 않는다**: 특정 표현을 적으면 그 표현만 피해 가고, 목록은 사고를 뒤쫓아
    영원히 자란다. 규율이 말하는 것은 「무엇을 쓰지 말라」가 아니라 「어느 필드에 담으라」다.

    문면을 한 곳에서만 만드는 이유는 프롬프트 자산 규약과 같다(호출 지점별 복사·변형 금지) —
    채널마다 손으로 옮겨 적으면 규율이 채널별로 갈라지고, 갈라진 순간 어느 쪽이 정본인지 사라진다.
    """
    return f"""[비공개] 게시 본문 필드({field})와 reasoning 필드를 가르는 산문 위생 규율. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


# 영문 프롬프트용 같은 규율. localize system은 전문이 영어인데(번역기 지시), 거기에 한국어 문장을
# 섞으면 산출 언어를 흔드는 지시가 된다 — 번역 대상 언어가 프롬프트 언어로 오인되는 자리다.
PROSE_HYGIENE_RULE_EN = """[비공개] 게시 본문 필드와 reasoning 필드를 가르는 산문 위생 규율(영문판). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


class ProseChannelViolation(RuntimeError):
    """산문 채널 응답이 `{reasoning, text}` 계약을 벗어남 — **본문 미확보**.

    메시지에 응답 본문을 싣지 않는다(원문 비저장 — 예외 메시지는 로그로 새는 표면이다).
    """

    def __init__(self, purpose: str = "") -> None:
        detail = f" purpose={purpose}" if purpose else ""
        super().__init__(f"산문 채널 응답 계약 위반(게시 본문 미확보){detail}")


def prose_text(raw: str) -> str | None:
    """구조화 산문 응답에서 **게시 본문만** 꺼낸다 — `reasoning`은 여기서 폐기된다.

    이 함수가 채널의 단일 소비 지점이다: 소비처가 각자 파싱하면 어느 한 곳이 `reasoning`까지
    이어 붙이거나 파싱 실패 시 원문으로 되돌리는 폴백을 두게 되고, 그 한 곳이 곧 유출 통로다.
    형태 위반·빈 본문은 None(미확보를 빈 문자열로 위장하지 않는다).
    """
    try:
        parsed = json.loads(raw)
    except (TypeError, ValueError):
        return None
    if not isinstance(parsed, dict):
        return None
    text = parsed.get(PROSE_TEXT_FIELD)
    if not isinstance(text, str):
        return None
    return text.strip() or None
