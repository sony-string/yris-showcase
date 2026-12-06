"""회차 줄거리 원문의 이름 등장 스캔 — 도입 회차 하향 근거 산출.

대상: `pipeline.reconcile.source_scan`. 실검수 재현: 1화 줄거리 마지막 문장이 어떤 인물의 이름을
직접 쓰는데 그 인물의 도입 회차가 2로 잡혀 1화 뷰 전 블록이 가려졌다(민팅 회차 = 도입 회차라는 산정
때문). 대조군은 같은 회차에 이름이 없는 인물로, 그쪽은 계속 가려져야 한다. 결정적(LLM 무관여).
"""

from __future__ import annotations

from pipeline.reconcile.reconcile import SurfaceLink
from pipeline.reconcile.source_scan import EpisodeProse, scan_prose_reveals

from tests.support.extract_builders import entity_name


def test_partial_word_match_is_not_a_mention() -> None:
    """게이트 치환 축을 그대로 쓴다 — 단어 내부 부분일치로 도입 회차가 내려가면 조기 노출이다."""
    evidence = scan_prose_reveals(
        names=[entity_name("21:character:ken", "Ken", 5)],
        prose=[EpisodeProse(1, "The crew was broken and taken to the base.")],
    )
    assert evidence == ()


def test_linked_ko_surface_is_scanned_alongside_the_display_name() -> None:
    """줄거리가 한국어로 적재된 작품에서는 영어 표시명이 본문에 한 번도 나타나지 않는다."""
    link = SurfaceLink(
        surface="롤로노아 조로",
        entity_id="21:character:roronoa-zoro",
        display_name="Roronoa Zoro",
    )
    evidence = scan_prose_reveals(
        names=[entity_name("21:character:roronoa-zoro", "Roronoa Zoro", 3)],
        prose=[EpisodeProse(1, "루피는 해적 사냥꾼 롤로노아 조로를 영입하려 한다.")],
        surface_links=[link],
    )
    assert [(e.token, e.reveal_episode) for e in evidence] == [("롤로노아 조로", 1)]

