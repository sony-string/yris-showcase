"""fold 키 결정적 민팅 — 레지스트리 스냅샷 경유(~8·13).

**민팅 규칙**(결정적):
  1. 이름을 결정적 정규화(slug) → 작품 네임스페이스 후보 키(1).
  2. **확신 없으면 격리 ID**(재사용 압력 억지 재사용 0). 스냅샷 매치보다 우선한다:
     억지 재사용이 소유자 오귀속의 기전이라, 확신 없는 delta를 기존 키에 끼워 맞추지 않는다.
  3. 확신 있으면: 후보 키가 **이 회차 레인 스코프 안** 기존 엔티티와 일치하면 재사용(레지스트리 경유 — 분열 0,
). **스코프 밖 동명 엔티티와 충돌**하면(캐논 회차에 필러 표면 동명 등) 그 엔티티를
     덮어쓰지 않고 **격리 ID 민팅 + 교차-레인 충돌 표식**(line 437 — '격리 ID 민팅 → 정합 보수
     병합 + 필러 분류 오류 의심'). 충돌 없으면 신규 안정 키.

**전체 스냅샷을 받는다**(레인-스코프 전) — 스코프 밖 충돌을 봐야 필러 엔티티의 origin_lane을 덮어쓰는
파손을 막는다(상태 오염 차단). 순수(DB 무접근) — 러너 소비 순수 경로의 일부.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from registry.entity import EntityRecord, entity_id, isolation_id, normalize_slug, topic_key
from registry.snapshot import in_lane_scope

if TYPE_CHECKING:
    from pipeline.extract.vocab import Block, EntityKind, Lane

    from registry.snapshot import RegistrySnapshot


@dataclass(frozen=True)
class MintResult:
    """민팅 결과 — 키·재사용 여부·격리 여부·교차-레인 충돌 여부(진단·정합 신호)."""

    fold_key: str
    reused: bool  # 스냅샷 기존 키 재사용(무상태 민팅 0의 증거)
    isolated: bool  # 격리 ID 발급(정합 병합 후보)
    cross_lane_collision: bool = False  # 스코프 밖 동명 충돌로 격리(필러 분류 오류 의심)


def _merged_root(snapshot: RegistrySnapshot, key: str) -> EntityRecord | None:
    """이 키가 병합된 원천이면 대표 엔티티 — 새 사실은 대표 키로 적는다(원천 행을 다시 등록하지 않는다)."""
    root = snapshot.identity.canonical(key)
    return snapshot.get(root) if root != key else None


def _isolate(name: str, kind: EntityKind, anime_id: int, lane: Lane, arc: str | None,
             snapshot: RegistrySnapshot, *, cross_lane: bool) -> tuple[MintResult, EntityRecord]:
    key = isolation_id(anime_id, kind, name)
    root = _merged_root(snapshot, key)
    if root is not None:
        # 정합이 이미 이 격리 id를 확신 엔티티로 접었다 — 같은 모호 표면이 또 나오면 그 대표로 적는다.
        # 종전에는 병합이 격리 행을 지워 같은 격리 id가 매 추출 다시 생기고 매 정합 다시 병합됐다.
        return MintResult(
            fold_key=root.entity_id, reused=True, isolated=root.isolated, cross_lane_collision=cross_lane
        ), root
    record = snapshot.get(key) or EntityRecord(
        entity_id=key,
        kind=kind,
        anime_id=anime_id,
        origin_lane=lane,
        origin_filler_arc_id=arc,
        isolated=True,
    )
    return MintResult(
        fold_key=key, reused=snapshot.has(key), isolated=True, cross_lane_collision=cross_lane
    ), record


def mint_topic_key(
    *, topic: str, block: Block, anime_id: int, snapshot: RegistrySnapshot
) -> MintResult:
    """주제어를 **블록 스코프 주제 키**로 민팅한다(규약 — 비인물 7블록, 스냅샷 경유).

    엔티티 민팅과 다른 점 셋: ① 가운데 성분이 **블록**(실행 문맥 결정값 — LLM의 `entity_kind`가
    키에 관여하지 않는다) ② **격리 ID 없음**(확신 축은 엔티티 소유자 오귀속을 막는 장치고, 주제 키는
    가리킬 소유자가 없다) ③ 레인 스코프·교차-레인 충돌 없음(기원 레인이라는 축 자체가 없다).
    슬러그 정규화는 엔티티 키와 **같은 유틸**을 쓴다(신규 정규화 발명 금지 — 재추출 안정).

    스냅샷 매치는 재사용 관측이다: 키가 주제어에서 결정적으로 나오므로 같은 주제어면 스냅샷 없이도
    같은 키가 나온다(분열 0). 스냅샷은 "이미 쓰인 키인가"를 알려 정합의 근접 중복 판단에 재료를 준다.
    """
    key = topic_key(anime_id, block, normalize_slug(_strip_key_prefix(topic, block.value, anime_id)))
    return MintResult(fold_key=key, reused=snapshot.has_topic_key(key), isolated=False)


def _strip_key_prefix(name: str, segment: str, anime_id: int) -> str:
    """이름·주제어에 섞여 들어온 fold 키 접두를 벗긴다 — 민팅을 멱등으로 만드는 결정적 백스톱.

    컨텍스트(레지스트리 스냅샷·진행 중 사건 목록)를 본 모델이 「기존 키 재사용」 지시를 이름
    필드에 오적용해 키 문자열을 되돌려주는 일이 실측됐다(`21:battle:confrontation-…`이
    전투 이름으로 와서 `21:battle:21-battle-confrontation-…`으로 갈라짐 — 종료 delta가 별개
    카드가 된다).

    **작품 번호가 빠진 형태도 벗긴다**. 종전엔 전체 키만 봤는데, 모델이 키를 통째로가 아니라
    뒷부분만 옮겨 적는 변형이 그대로 통과했다(실측: 이름 `character:luffy` → 엔티티
    `21:character:character-luffy`가 신설돼 같은 인물이 회차마다 갈렸다). 접두를 어디까지
    적어 주느냐는 모델의 변덕이고, 그 변덕이 엔티티 정체성을 가르면 안 된다.

    벗기는 대상은 **정확히 이 작품·이 성분**(엔티티 종류 또는 블록)의 키 형태뿐이다 — 이름에
    우연히 콜론이 있는 정상 표기는 건드리지 않는다.
    """
    for prefix in (f"{anime_id}:{segment}:", f"{segment}:"):
        if name.startswith(prefix):
            return name[len(prefix):]
    return name


def _visible_owner(
    name: str, kind: EntityKind, snapshot: RegistrySnapshot, lane: Lane, arc: str | None
) -> EntityRecord | None:
    """이 이름을 지금 부를 수 있는 이름으로 가진 **유일한** 확신 엔티티(같은 종류·레인 스코프 안).

    정확 표기의 주인부터 보고, 자격 있는 주인이 없을 때만 분음 부호·낱말 안 하이픈을 접은 표기의 주인을
    본다. 자격을 거른 **뒤에** 넘어가야 한다 — 같은 철자의 격리 엔티티(확신 없는 앞선 언급의 잔여)가
    정확 표기를 차지하고 있으면 접은 표기의 확신 주인을 못 보고 새 키가 생긴다.
    """
    for folded in (False, True):
        owners = [snapshot.get(eid) for eid in snapshot.name_owners(name, folded=folded)]
        fitting = [
            rec
            for rec in owners
            if rec is not None
            and rec.kind is kind
            and not rec.isolated
            and in_lane_scope(rec, lane, arc)
        ]
        if fitting:
            return fitting[0] if len(fitting) == 1 else None
    return None


def mint_fold_key(
    *,
    name: str,
    kind: EntityKind,
    anime_id: int,
    snapshot: RegistrySnapshot,
    confident: bool,
    lane: Lane,
    filler_arc_id: str | None = None,
    target: bool = False,
) -> tuple[MintResult, EntityRecord]:
    """이름을 fold 키로 민팅한다(**레인-스코프 전 전체 스냅샷** 경유). 신규분은 EntityRecord도 반환.

    `lane`/`filler_arc_id`는 신규 엔티티의 기원 레인 스탬프(첫 등장 회차 스탬프에서 파생).
    호출자는 **전체** 스냅샷을 넘긴다(레인 스코프는 이 함수가 충돌 판정에 쓴다 — 스코프 밖 충돌을
    봐야 파손을 막는다). 프롬프트 컨텍스트용 스코프 스냅샷과는 별개다.

    병합된 원천 키(`entity.merged_into`)에 떨어지면 대표 키를 낸다 — 병합 뒤 새 사실은 대표에 쌓인다
    (간선을 지워 되돌려도 그 뒤 사실은 대표에 남는다: 되돌림은 그 전까지만 가른다).

    **슬러그보다 이름 조회가 먼저다.** 모델은 프롬프트에 보인 이름을 옮겨 적는데, 그 이름이 키를
    만든 문자열과 다르면(수기로 바꾼 표시명·더한 이름 행) 슬러그가 빗나가 같은 인물이 새 키로
    갈린다. 실측: 「Dr. Jaeger」 엔티티의 표시명을 「Grisha Yeager」로 바꾸자 뒤 회차들이 그 이름을
    옮겨 적어 `grisha-yeager`가 새로 생겼고, 그 키의 이름 공개 회차(48)가 앞 회차의 그리샤를
    「[???]」로 가렸다. 조회는 지금 부를 수 있는 이름(reveal ≤ N)만 보고, 주인이 유일할 때만 잇는다 —
    주인이 둘이면 종전 슬러그 경로다.

    `target`은 payload가 가리키는 대상(관계 대상·능력 사용자)이다. 확신 플래그는 주체의 것이라 대상에
    대해서는 아무것도 말하지 않으므로, 대상은 확신이 없어도 이름 조회로 기존 엔티티에 잇는다(못 이으면
    종전대로 격리 ID). 주체는 확신이 없으면 조회하지 않는다 — 억지 재사용이 소유자 오귀속의 기전이다.
    """
    stripped = _strip_key_prefix(name, kind.value, anime_id)
    if confident or target:
        owner = _visible_owner(stripped, kind, snapshot, lane, filler_arc_id)
        if owner is not None:
            return MintResult(fold_key=owner.entity_id, reused=True, isolated=False), owner
    if not confident:
        # 확신 없음 → 격리 ID(재사용 압력 억지 재사용 0). 스냅샷 매치보다 우선.
        return _isolate(name, kind, anime_id, lane, filler_arc_id, snapshot, cross_lane=False)

    slug = normalize_slug(stripped)
    # 회차 기준 나누기(FDH-355) — 기준 회차 이상이면 나눌 엔티티의 슬러그 키는 새 인물의 키다. 새 인물이 다른
    # 인물로 묶였으면 아래 `_merged_root`가 그 대표를 푼다.
    key = snapshot.splits.get(entity_id(anime_id, kind, slug), entity_id(anime_id, kind, slug))
    existing = _merged_root(snapshot, key) or snapshot.get(key)
    if existing is not None:
        if in_lane_scope(existing, lane, filler_arc_id):
            return MintResult(
                fold_key=existing.entity_id, reused=True, isolated=existing.isolated
            ), existing
        # 스코프 밖 동명 충돌(예: 캐논 회차에 필러 기원 동명) — 덮어쓰지 않고 격리 ID + 충돌 표식.
        return _isolate(name, kind, anime_id, lane, filler_arc_id, snapshot, cross_lane=True)

    record = EntityRecord(
        entity_id=key,
        kind=kind,
        anime_id=anime_id,
        origin_lane=lane,
        origin_filler_arc_id=filler_arc_id,
        isolated=False,
    )
    return MintResult(fold_key=key, reused=False, isolated=False), record
