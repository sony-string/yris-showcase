"""위키 프로파일 병합 보호 — 사람 검수분을 재수집이 파괴하지 못한다.

본문 표본으로 plot 섹션 헤딩을 학습·저장. **사람이 검수한 프로파일은 병합 전용**으로 처리하고,
재학습(덮어쓰기)은 **명시 옵션 뒤에서만** 수행한다(재수집이 파괴 금지). `wiki_profile` 소유 테이블.

프로파일 루프는 이 모듈이 양끝을 정의한다: **학습** = 표본 헤딩 중 전역 힌트에 걸리는 것만
(`learnable_plot_headings`) · **소비** = 줄거리 선택 후보에 프로파일 헤딩 합류(선택 규칙 자체는
전송 어댑터 `_plot_prose` — 정확 일치·최장 살균 본문 유지).
"""

from __future__ import annotations

from collections.abc import Iterable, Sequence
from dataclasses import dataclass

# 줄거리 계열 헤딩의 **전역 힌트**(어휘 정본 — 전송 어댑터 선택 후보의 기저이자 학습 필터의 기준).
# 정확 일치 후보이면서 학습의 부분 문자열 기준이다: 선택은 정확 일치를 유지해 "Plot Differences"류
# 오폭을 막고, 학습은 부분 일치로 관대하게 잡아 위키별 변형("Long Summary"·"Story Summary")을
# 프로파일에 싣는다 — 실측: 원피스(Short/Long Summary)가 정확 일치만으로는 수집 0이 된다.
PLOT_HEADING_HINTS: tuple[str, ...] = (
    "plot", "plot details", "plot summary", "synopsis", "summary", "story",
)


def learnable_plot_headings(headings: Sequence[str]) -> tuple[str, ...]:
    """표본 헤딩 → 프로파일에 실을 줄거리 계열 헤딩(전역 힌트 부분 일치·순서 안정 dedup).

    무필터 저장은 `plot_headings`의 데이터 의미를 깨뜨린다 — 등장인물·내비게이션 헤딩까지 실리면
    프로파일을 선택 후보로 소비하는 순간 줄거리가 아닌 섹션이 후보가 된다. 원 표기(대소문자)를
    보존해 사람 검수 화면에서 실제 헤딩으로 읽히게 한다(선택 매칭이 소문자화한다).
    """
    learned: list[str] = []
    for heading in headings:
        lowered = heading.strip().lower()
        if not lowered or heading in learned:
            continue
        if any(hint in lowered for hint in PLOT_HEADING_HINTS):
            learned.append(heading)
    return tuple(learned)


def normalize_music_sections(
    sections: Iterable[tuple[str, str]],
) -> tuple[tuple[str, str], ...]:
    """곡 종류 → 절 헤딩 맵을 **정규 형태**로 접는다(공백 제거·빈 항목 탈락·종류별 1개·종류 정렬).

    저장 매체가 이 값의 형태를 갈라놓기 때문에 한 곳에서 접는다: PG는 JSONB 객체라 키 순서가 없고
    중복 종류가 하나로 붕괴하는데, 인메모리는 튜플 쌍을 그대로 들고 있다. 프로파일은 비교·해시
    대상이라(재수집 판정) 두 어댑터가 다른 값을 내면 같은 설정이 달라 보인다.
    """
    folded: dict[str, str] = {}
    for kind, heading in sections:
        key, value = kind.strip(), heading.strip()
        if not key or not value:
            continue  # 빈 절 이름은 설정이 아니라 미완 입력이다(부분 설정 = 미설정).
        folded.setdefault(key, value)  # 종류당 하나 — 먼저 온 값이 이긴다(결정적).
    return tuple(sorted(folded.items()))


@dataclass(frozen=True)
class WikiProfile:
    """작품 위키 프로파일 — plot 헤딩 + 음악 카탈로그 설정 + 사람 검수 보호 플래그.

    음악 카탈로그 설정(`music_page`·`music_sections`)이 plot 헤딩과 같은 표에 앉는 이유는
    둘 다 **"이 작품 위키를 어떻게 읽는가"**라서다(위키별 편차 흡수 축 — 동형 패턴). 다만 학습
    축은 다르다: plot 헤딩은 표본에서 기계가 배우고, 음악 설정은 **사람이 등록**한다(페이지 이름·절
    이름은 표본에서 유도할 근거가 없다). 그래서 병합에서 음악 설정은 학습분에 덮이지 않는다.
    """

    anime_id: int
    plot_headings: tuple[str, ...]
    human_reviewed: bool = False
    # 작품 음악 페이지 이름(예: "One Piece Music"). 빈 문자열 = 음악 카탈로그 축 미설정(수집 스킵).
    music_page: str = ""
    # 곡 종류 → 절 헤딩(예: {"OP": "Openings", "ED": "Endings"}). 절 안의 표 선택은 "첫 위키테이블".
    music_sections: tuple[tuple[str, str], ...] = ()

    @property
    def has_music_catalog(self) -> bool:
        """음악 카탈로그 수집 축이 이 작품에 **설정**됐는가(페이지·쓸 만한 절 둘 다 있어야 성립).

        빈 절 이름(`{"OP": ""}`)은 설정이 아니라 미완 입력이다 — 통과시키면 어느 절도 못 찾고 곡
        0건이 되면서 마커만 남는다("부분 설정 = 미설정" 규율).
        """
        return bool(self.music_page.strip()) and bool(normalize_music_sections(self.music_sections))


def merge_profile(
    existing: WikiProfile | None,
    learned_headings: tuple[str, ...],
    *,
    anime_id: int,
    relearn: bool = False,
) -> WikiProfile:
    """재수집 학습분을 기존 프로파일에 병합한다. 사람 검수분은 병합 전용(파괴 금지).

    - 기존 없음 → 학습분으로 신규 생성(human_reviewed=False).
    - 기존이 사람 검수분(human_reviewed) AND relearn=False → **병합 전용**: 기존 헤딩 보존 + 신규
      헤딩 추가(순서 안정), `human_reviewed` 유지(사람 검수분 미파괴 — 케이스 20).
    - relearn=True(명시 옵션) → 학습분으로 재학습(덮어쓰기), human_reviewed는 재검수 전 False로 강등.
    - 기존이 비검수분 → 기계 학습분끼리 병합(union, human_reviewed=False).
    """
    if existing is None:
        return WikiProfile(anime_id=anime_id, plot_headings=learned_headings, human_reviewed=False)

    if relearn:  # 명시 재학습 — 덮어쓰기(사람 재검수 필요 → human_reviewed 강등)
        # ⚠️ 음악 설정은 재학습 대상이 **아니다**: 학습 입력(표본 헤딩)에 음악 페이지·절이 없으므로
        #    같이 비우면 재학습 옵션 한 번에 그 작품의 음악 축이 조용히 꺼진다(0건 회귀).
        return WikiProfile(
            anime_id=anime_id,
            plot_headings=learned_headings,
            human_reviewed=False,
            music_page=existing.music_page,
            music_sections=existing.music_sections,
        )

    # 병합 전용 — 기존 헤딩 우선 보존 + 신규 헤딩만 뒤에 추가(중복 제거·순서 안정).
    merged = list(existing.plot_headings)
    for heading in learned_headings:
        if heading not in merged:
            merged.append(heading)
    return WikiProfile(
        anime_id=anime_id,
        plot_headings=tuple(merged),
        human_reviewed=existing.human_reviewed,  # 사람 검수분 보존(파괴 금지)
        music_page=existing.music_page,
        music_sections=existing.music_sections,
    )
