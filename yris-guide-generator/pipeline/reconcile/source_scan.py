"""회차별 줄거리 원문의 **이름 등장 결정적 스캔** — reveal 산정의 두 번째 축.

레지스트리의 `reveal_episode`는 「그 인물을 처음 민팅한 회차」다. 민팅은 인물 블록 계열에서만 일어나
므로, 줄거리 원문이 그 이름을 이미 쓴 회차에 인물 블록이 없으면 도입 회차가 뒤로 밀린다 — 실측:
1화 줄거리 마지막 문장이 어떤 인물의 이름을 직접 쓰는데 그 회차 뷰에서 그 이름이 전 블록 마스킹됐다.
원문이 스스로 쓴 호칭은 스포일러가 아니므로 이것은 과차단이다.

그래서 이미 적재된 회차별 줄거리(살균 프로즈)를 표면 집합으로 훑어 **최초 등장 회차**를 낸다.
산출은 정합의 기존 하향 규율에 그대로 실린다(lower-only·가면↔본명 제외·유일 매칭) — 이 모듈은
근거만 만들고 판정은 하지 않는다. 상향은 없다: 원문에 없다는 사실은 아무것도 증명하지 않는다
(줄거리가 짧아 안 쓰였을 뿐일 수 있다).

매칭 좌표는 **게이트 매처의 치환 축**이다(`gates.name_exposure.contains_surface_strict`). 게이트가
그 문장에서 실제로 가릴 등장만 등장으로 세므로, 판정 좌표가 마스킹 집행부와 어긋나지 않고 오탐
방향도 노출이 아니라 과차단으로 남는다.

**순수 함수**(DB 무접근) — 프로즈는 전이 값이고 산출은 표면·회차뿐이다(원문 비저장 무저촉).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from gates.name_exposure import contains_surface_strict

from pipeline.reconcile.reconcile import RevealEvidence

if TYPE_CHECKING:
    from collections.abc import Sequence

    from registry.entity import EntityName

    from pipeline.reconcile.reconcile import SurfaceLink


@dataclass(frozen=True)
class EpisodeProse:
    """회차 하나의 살균 줄거리 산문(전이 — 저장 금지)."""

    episode_ordinal: int
    text: str


def scan_prose_reveals(
    *,
    names: Sequence[EntityName],
    prose: Sequence[EpisodeProse],
    surface_links: Sequence[SurfaceLink] = (),
) -> tuple[RevealEvidence, ...]:
    """줄거리 산문에서 표면별 **최초 등장 회차**를 낸다(결정적·순서 안정).

    스캔 대상 표면은 두 갈래다 — 레지스트리 표시명 자체와, 교차 스크립트 연결이 그 표시명에 붙여 준
    다른 표기(KO 등). 후자를 함께 훑는 이유는 회차 줄거리가 한국어로 적재되는 작품에서 영어 표시명이
    본문에 한 번도 나타나지 않기 때문이다. 산출 토큰은 **그 표면 그대로** 두고 엔티티 지목은 정합의
    연결 판정에 맡긴다(연결 규율을 두 곳에 복제하지 않는다).

    이미 하향된 회차보다 늦은 등장은 근거로 내지 않는다 — 정합이 어차피 lower-only로 떨구지만, 여기서
    걸러야 근거 목록이 「지금 무엇을 바꾸는가」와 같은 크기로 유지된다.
    """
    if not names or not prose:
        return ()
    ordered = sorted(prose, key=lambda chunk: chunk.episode_ordinal)
    current_reveal: dict[str, int] = {}
    surfaces: list[str] = []
    for name in names:
        for surface in (name.display_name, *_linked_surfaces(name, surface_links)):
            text = surface.strip()
            if not text:
                continue
            previous = current_reveal.get(text)
            # 같은 표면을 여러 엔티티가 쓰면 가장 이른 현행 회차를 기준으로 둔다 — 그보다 이른 등장만
            # 실제로 무언가를 바꾼다(더 늦은 쪽은 정합이 lower-only로 떨군다).
            if previous is None:
                surfaces.append(text)
                current_reveal[text] = name.reveal_episode
            else:
                current_reveal[text] = min(previous, name.reveal_episode)

    found: dict[str, int] = {}
    for chunk in ordered:
        if not chunk.text:
            continue
        for surface in surfaces:
            if surface in found:
                continue  # 최초 등장만(뒤 회차는 하향에 아무 영향이 없다)
            if contains_surface_strict(chunk.text, surface):
                found[surface] = chunk.episode_ordinal
    return tuple(
        RevealEvidence(token=surface, reveal_episode=found[surface])
        for surface in surfaces
        if surface in found and found[surface] < current_reveal[surface]
    )


def _linked_surfaces(name: EntityName, surface_links: Sequence[SurfaceLink]) -> tuple[str, ...]:
    """그 표시명에 연결된 다른 스크립트 표기(교차 스크립트 스캔 축)."""
    return tuple(
        link.surface
        for link in surface_links
        if link.entity_id == name.entity_id and link.display_name == name.display_name
    )
