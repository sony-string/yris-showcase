"""로스터 진입점 후보 체인 — 작품 타이틀에서 ko.wikipedia 진입점을 자동 유도한다.

ko.wikipedia 로스터 진입점은 **운영자 입력 항목이 아니다**. 수집된 작품 타이틀(`anime_meta`)로
유도하며, 순서는 **KO 작품명 → romaji → english** 고정이다:

  - **native(일어 원제) 제외**: ko.wikipedia 리다이렉트 실효가 낮아 API 호출만 늘린다.
  - **KO 우선**: ko.wikipedia 문서명은 한국어 표제어라 KO 작품명이 1순위다. romaji/english는 KO
    미확보 작품에서도 로스터를 잡아 보는 폴백이다(로마자·영문 제목 리다이렉트 관행 활용).
  - **수기 우선**: `title_ko`의 provenance가 `manual`이면 그 값이 그대로 1순위다 — 수기값이 수집값을
    이기는 판정은 저장 계층(collect upsert)이 이미 끝냈으므로 여기서 다시 가르지 않는다.
  - 각 후보는 **기구현 체인 그대로** 탄다(접미 변형 `(만화)/(애니메이션)`·작품 정체 2검사·위임
    union·우아한 강등 — `adapters.ko_wikipedia`). 전 후보 실패 = 기존대로 음차 + 수기 사전 강등.

빈 문자열·공백만·중복 값은 후보에서 뺀다 — 같은 문자열을 두 번 조회하면 결과가 같은데 외부 API
호출만 배로 든다(429 유발).
"""

from __future__ import annotations

from dataclasses import dataclass

from pipeline.process.ports import AnimeTitles

# 후보 필드 순서(고정) — native는 이 튜플에 없다(제외 근거는 모듈 docstring).
CANDIDATE_ORDER = ("title_ko", "title_romaji", "title_english")


@dataclass(frozen=True)
class EntrypointCandidate:
    """진입점 후보 1건 — 어느 타이틀 축에서 나온 문자열인가(해소 기록의 `candidate_field`)."""

    field: str
    value: str


def entrypoint_candidates(titles: AnimeTitles | None) -> tuple[EntrypointCandidate, ...]:
    """작품 타이틀 → 진입점 후보 체인(KO→romaji→english). 타이틀 미수집·전 축 결측이면 빈 튜플."""
    if titles is None:
        return ()
    candidates: list[EntrypointCandidate] = []
    seen: set[str] = set()
    for field in CANDIDATE_ORDER:
        raw = getattr(titles, field, None)
        value = raw.strip() if isinstance(raw, str) else ""
        if not value or value in seen:
            continue
        seen.add(value)
        candidates.append(EntrypointCandidate(field=field, value=value))
    return tuple(candidates)
