"""블록 선택 전제 — **수집 축이 없는 블록**을 고른 온보딩은 명시 거부한다.

가이드 10블록 중 일부는 회차 줄거리에서 추출되지 않고 **수집 데이터**를 원천으로 삼는다. 그 원천이
배선·설정되지 않은 작품에서 그 블록을 고르면 잡은 정상 완주하면서 그 블록만 빈 채로 남거나(조용한 0)
전량 격리돼 격리율 지표를 오염시킨다 — 실측: 회차 페이지에 음악 정보는 원리적으로 없고(인포박스
`Ed`·`Ad`는 엔딩이 아니라 감독·작화감독이다) 삽입곡 블록이 줄거리 추출 경로로 흘러 0건이 됐다.

거부는 **온보딩 config 검증 계층**에서 한다(`orchestration.lifecycle`): 블록 선택 집합이 정해지는
지점이 거기고, 결손 거부는 이 계층의 기존 관용구(`JobRejected`)다.

원천 선언은 **등록 설정의 자기 축**이다(소스 토글이 아니다). 둘은 다른 것을 말한다 — 소스 토글은
「이 수집 채널을 끌 수 있다」는 정지 스위치고, 여기 값은 「이 작품에 그 블록의 원천이 실재한다」는
등록 선언이다. 한 자리에 겹쳐 두면 어휘를 좁힐 때 선언까지 함께 사라진다.

**값이 참·거짓이 아니라 어휘인 이유**: 원천은 갈아 끼운다. 곡 목록 원천이 전용 API로 바뀌면 어휘에
값 하나를 더하는 것으로 끝나지만, 참·거짓이면 그때 컬럼 자체를 다시 갈아야 한다. 판정 둘도 어휘가
자연스럽다 — 블록 선택 가능 여부는 「값이 `none`이 아님」이고, 결정론 라우팅 여부는 「값의 종류」다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Sequence

# 삽입곡 원천 어휘. 위키별 편차가 커서(귀멸 위키엔 OP/ED 표 자체가 없다) 카탈로그 단독 전제는
# 성립하지 않는다 — 표가 없는 작품은 곡 목록이 수기 등록으로만 들어온다.
#   `none`         = 이 작품엔 곡 목록 원천이 없다(삽입곡 블록 선택 불가)
#   `wiki_catalog` = 위키 작품 음악 카탈로그 수집 축(작품 프로파일의 음악 페이지·섹션 설정이 짝이다 —
#                    선언만 하고 프로파일이 없으면 수집이 스킵된다)
#   `manual`       = 곡 수기 등록 채널(등록 계약으로 들어온 곡)
#   `episode_infobox` = 회차 문서 인포박스의 오프닝·엔딩 칸(**선행 설정 없음** — 회차 문서를 이미
#                    읽고 있으므로 그 렌더 결과에서 곡 칸만 더 본다. 칸이 없는 위키는 빈 산출이
#                    정상이고 그 작품은 수기 채널이 받는다)
MUSIC_SOURCE_NONE = "none"
MUSIC_SOURCE_WIKI_CATALOG = "wiki_catalog"
MUSIC_SOURCE_MANUAL = "manual"
MUSIC_SOURCE_EPISODE_INFOBOX = "episode_infobox"
MUSIC_SOURCES: tuple[str, ...] = (
    MUSIC_SOURCE_NONE,
    MUSIC_SOURCE_WIKI_CATALOG,
    MUSIC_SOURCE_MANUAL,
    MUSIC_SOURCE_EPISODE_INFOBOX,
)

# 원천이 **LLM 비경유 결정론 경로**로 delta를 직접 만드는 값들(수집 데이터가 곧 delta다). 이 값이 선
# 작품에서는 그 블록을 LLM 추출 대상에서 뺀다: 같은 체인(작품·회차·블록)에 추출 버전이 뒤에
# append되면 활성 포인터가 그쪽으로 넘어가 결정론 delta가 뷰에서 통째로 사라진다.
DETERMINISTIC_MUSIC_SOURCES: frozenset[str] = frozenset(
    {MUSIC_SOURCE_WIKI_CATALOG, MUSIC_SOURCE_MANUAL, MUSIC_SOURCE_EPISODE_INFOBOX}
)

# 원천 선언을 요구하는 블록. 표 밖 블록은 줄거리 추출로 완결되므로 전제가 없다.
MUSIC_BLOCK = "music-releases"


def normalize_music_source(value: object) -> str:
    """어휘 밖·미지정 값을 `none`으로 접는다 — 모르는 값을 「원천 있음」으로 읽지 않는다(fail-safe)."""
    text = str(value or "").strip()
    return text if text in MUSIC_SOURCES else MUSIC_SOURCE_NONE


def block_is_wired(block: str, music_source: str) -> bool:
    """이 블록의 원천이 이 작품에 선언돼 있는가(전제 없는 블록은 항상 True)."""
    if block != MUSIC_BLOCK:
        return True  # 줄거리 추출로 완결되는 블록 — 별도 원천 전제가 없다.
    return normalize_music_source(music_source) != MUSIC_SOURCE_NONE


def block_is_deterministic(block: str, music_source: str) -> bool:
    """이 작품에서 그 블록 delta가 결정론 원천 산출인가(= LLM 추출 대상에서 제외)."""
    if block != MUSIC_BLOCK:
        return False
    return normalize_music_source(music_source) in DETERMINISTIC_MUSIC_SOURCES


def unwired_blocks(block_selection: Sequence[str], music_source: str) -> tuple[str, ...]:
    """선택 집합 중 **원천 미배선** 블록(결정적·선택 순서 보존). 빈 튜플 = 전제 충족."""
    return tuple(b for b in block_selection if not block_is_wired(b, music_source))
