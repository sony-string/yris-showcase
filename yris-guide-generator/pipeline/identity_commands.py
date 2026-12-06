"""등장인물 결정 8종 소화기(FDH-355) — 어드민 등장인물 탭의 결정을 사람 값 자리에 적는다.

결정은 검수 명령으로 온다(PRD-FDH-355 SD-10). 소화기는 사람 값 한 자리를 쓰고 전체 재검사를 요청할
뿐이다 — 출연 게이트·초상이 그 값을 읽는 것은 같은 잡의 물질화다(명령 소화가 정합·물질화보다 먼저 돈다).
8종 모두 파급(재물질화)이 걸려 있어 즉시 완료가 아니라 물질화 통과 뒤 완료로 닫힌다
(`IMMEDIATE_FULFILLMENT_TYPES` 밖).
잡이 그 전에 끊기면 명령은 남고 다음 잡이 다시 소화한다 — 같은 명령을 두 번 소화해도 결과가 같다.

사람 값 자리:
  - 묶기·풀기 → `entity.merged_into`·`merge_origin`·`merge_locked`(어드민 쓰기 — 정합의 `set_redirect`는
    「간선 없음·잠금 없음」에서만 써서 이 용도에 못 쓴다). 잠금은 그 무리를 출연 목록 자동 병합에서 뺀다.
  - 출연 목록 지정 → `entity.cast_designation`
  - 초상 공개 회차 → `portrait_reveal_override`(초상 행은 수집이 덮어써서 다른 표다)
  - 회차 기준 나누기 → `entity_split` 규칙 + 새 인물(이름 복사·잠금). 규칙은 추출의 민팅이 읽는다 — 기준
    회차 이상에서 나눌 엔티티의 이름·슬러그 키가 새 인물로 간다. 해제는 규칙을 지우고 새 인물을 원래
    엔티티로 묶는다.

승계 원인은 사람 명령(`command:<유형>`)이 아니라 기계 분류 원인(`identity-decision`)으로 남긴다. 결정 하나가
그 인물이 실린 관계도 전부의 노드·관계선·초상을 바꾸므로, 다시 만든 뷰는 지금 게시 흐름대로 다시 검수·승인을
거친다(PRD-FDH-355 §8 가정) — 사람 원인으로 남기면 새 신호가 없는 뷰가 승인을 잇는다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

from pipeline.collect.assets import PortraitRevealOverride

if TYPE_CHECKING:
    from orchestration.increment import CommandDigester
    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand
    from registry.store import RegistryStore

    from pipeline.assembly import RematerializeLedger
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.collect.store_pg import PostgresCollectStore

ENTITY_MERGE = "entity_merge"
ENTITY_UNMERGE = "entity_unmerge"
CAST_DESIGNATE = "cast_designate"
CAST_DESIGNATE_CLEAR = "cast_designate_clear"
PORTRAIT_REVEAL = "portrait_reveal"
PORTRAIT_REVEAL_CLEAR = "portrait_reveal_clear"
ENTITY_SPLIT = "entity_split"
ENTITY_SPLIT_CLEAR = "entity_split_clear"

# 전체 재검사 사유(장부 키) — 묶음·출연 짝·초상은 관계도 노드 집합·카드·초상을 바꾸는데 그 반경을 세울
# 축이 없다(어느 뷰에 그 인물이 실렸는지는 다시 조립해 봐야 안다). 이미 만든 뷰 전부를 후보로 넣고 입력 지문
# 비교가 거른다.
IDENTITY_DECISION = "identity_decision"
# 승계 판정의 변경 원인 — 사람 해소 어휘(`contracts.succession.HUMAN_RESOLVED_KINDS`) 밖이라 승계가 닫힌다.
IDENTITY_DECISION_CAUSE = "identity-decision"


def build_identity_digesters(
    *,
    registry: RegistryStore,
    collect: InMemoryCollectStore | PostgresCollectStore,
    ledger: RematerializeLedger,
) -> dict[str, CommandDigester]:
    """8종 소화기 — 사람 값을 쓰면 전체 재검사와 기계 원인을 장부에 남긴다. 쓸 수 없으면 거짓(미소화 잔존)."""

    def applied(ok: bool) -> bool:
        if ok:
            ledger.request_full_sweep(IDENTITY_DECISION)
            ledger.record_cause(IDENTITY_DECISION_CAUSE)
        return ok

    def merge(command: ReviewCommand, _ctx: NodeContext) -> bool:
        into = (command.correction or {}).get("into")
        if not isinstance(into, str):
            return False
        # 적재 뒤 무리 구성이 바뀌어 순환·가면↔본명이 됐으면 저장소가 거절한다 — 그 명령만 소화 실패로 남는다.
        return applied(registry.admin_merge(_entity(command), into))

    def unmerge(command: ReviewCommand, _ctx: NodeContext) -> bool:
        return applied(registry.admin_unmerge(_entity(command)))

    def designate(command: ReviewCommand, _ctx: NodeContext) -> bool:
        cast_id = (command.correction or {}).get("cast_id")
        if not isinstance(cast_id, str):
            return False
        return applied(registry.set_cast_designation(_entity(command), cast_id))

    def designate_clear(command: ReviewCommand, _ctx: NodeContext) -> bool:
        return applied(registry.set_cast_designation(_entity(command), None))

    def reveal(command: ReviewCommand, _ctx: NodeContext) -> bool:
        correction = command.correction or {}
        hidden = correction.get("hidden") is True
        reveal_from = correction.get("reveal_from")
        # bool은 int의 하위형이라 따로 막는다 — 적재 검사(0215)를 거친 값만 오지만 소화기도 입력을 다시 본다.
        valid_from = isinstance(reveal_from, int) and not isinstance(reveal_from, bool) and reveal_from >= 1
        if not hidden and not valid_from:
            return False
        override = PortraitRevealOverride(
            cast_id=_cast(command), reveal_from=None if hidden else reveal_from, hidden=hidden
        )
        collect.put_portrait_override(command.anime_id, override)
        return applied(True)

    def reveal_clear(command: ReviewCommand, _ctx: NodeContext) -> bool:
        # 다시 소화할 때는 이미 지워져 있다 — 결과가 같으니 성공이다.
        collect.delete_portrait_override(command.anime_id, _cast(command))
        return applied(True)

    def split(command: ReviewCommand, _ctx: NodeContext) -> bool:
        from_episode = (command.correction or {}).get("from_episode")
        valid = isinstance(from_episode, int) and not isinstance(from_episode, bool) and from_episode >= 2
        if not valid:
            return False
        # 같은 규칙을 다시 소화하면 같은 새 인물이 돌아온다 — 다른 기준 회차의 규칙이 이미 있으면 None.
        return applied(registry.split_entity(_entity(command), from_episode) is not None)

    def split_clear(command: ReviewCommand, _ctx: NodeContext) -> bool:
        return applied(registry.unsplit(_entity(command)))

    return {
        ENTITY_MERGE: merge,
        ENTITY_UNMERGE: unmerge,
        CAST_DESIGNATE: designate,
        CAST_DESIGNATE_CLEAR: designate_clear,
        PORTRAIT_REVEAL: reveal,
        PORTRAIT_REVEAL_CLEAR: reveal_clear,
        ENTITY_SPLIT: split,
        ENTITY_SPLIT_CLEAR: split_clear,
    }


def _entity(command: ReviewCommand) -> str:
    return str((command.target_key or {}).get("entity_id", ""))


def _cast(command: ReviewCommand) -> str:
    return str((command.target_key or {}).get("cast_id", ""))
