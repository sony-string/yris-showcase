"""수집 경계의 문자열 정규화 — 원천이 실어 보낸 보이지 않는 서식 문자를 이름·제목 값에서 뗀다.

파이썬 `str.strip()`은 폭 없는 공백(U+200B)·BOM(U+FEFF)·소프트 하이픈(U+00AD)·방향 표식 같은 서식
문자를 공백으로 보지 않는다. 그래서 위키 문서명 끝에 붙은 U+200B가 곡명에 그대로 실려 저장됐고
(체인소 맨 「Rendezvous」), 그 곡의 링크 검색 질의에도 섞였다. 이름 가림 게이트의 접힘은 같은 범주를
이미 지우므로, 수집 입구에서 같은 범주를 떼어 두 축이 같은 문자열을 보게 한다.

대상은 곡명·회차 제목·인물 이름처럼 **이름 구실을 하는 짧은 값**뿐이다. 줄거리 본문은 원천 해시와
인용 대조의 축이라 여기서 손대지 않는다.
"""

from __future__ import annotations

import unicodedata


def strip_invisible(text: str) -> str:
    """유니코드 서식 문자(Cf 범주 — 폭 없는 공백·결합 제어·BOM·소프트 하이픈·방향 표식)를 지운다.

    곡명·제목·이름은 라틴·가나·한자 표기라 폭 없는 결합자(이모지 결합용 ZWJ)를 지워도 잃는 글자가 없다.
    """
    if text.isascii():
        return text
    return "".join(ch for ch in text if unicodedata.category(ch) != "Cf")
