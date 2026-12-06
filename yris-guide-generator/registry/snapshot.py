"""레지스트리 스냅샷(모든 fold 키는 레지스트리 경유 주입) + 레인 스코프 — 추출 시점 직전 상태 주입.

**원칙**: 모든 fold 키는 이 스냅샷을 경유해 민팅한다 — 무상태 LLM 민팅 금지(전투 카드 분열의 기전).
스냅샷은 직전 추출 상태(collect의 `episode_axis` 레인 스탬프로 시드되나 소유·쓰기는 extract).

**레인 스코프**(확정): 추출 스냅샷은 회차 레인에 따라 좁힌다 —
  - **캐논 회차 추출 = 캐논 기원 엔티티만**(필러 기원 제외).
  - **필러 회차 추출 = 캐논 전체 + 현재 필러 구간(그룹) 기원 필러 엔티티**(오버레이 스코프와 동일).
캐논 회차에 필러 표면과 같은 인물이 나타나면 격리 ID 민팅 → 정합의 보수 병합 + '필러 분류
오류 의심' 신호. 실패를 복구 가능한 방향으로 정렬(포함의 편익이 빈 집합).

⚠️ 픽스처 주입(상류 실행 결합 금지). 순수(DB 무접근).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from functools import cached_property
from typing import TYPE_CHECKING

from pipeline.extract.vocab import Lane

from registry.entity import display_name_key, folded_name_key, hyphen_marks, hyphen_marks_agree
from registry.identity import EMPTY_IDENTITY, IdentityMap

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from registry.entity import EntityRecord, HyphenMarks


@dataclass(frozen=True)
class RegistrySnapshot:
    """직전 추출 상태의 레지스트리 스냅샷 — entity_id → record(민팅 재료)."""

    anime_id: int
    entities: Mapping[str, EntityRecord] = field(default_factory=dict)
    # entity_id → 그 회차 시점에 **부를 수 있는 이름**. 프롬프트 렌더 전용이고 민팅 재료가 아니다.
    #
    # 이 축이 없던 동안 스냅샷은 키만 보여 줬는데, 모델이 인물을 지목할 수 있는 채널은 자유 문자열
    # 이름 하나뿐이다. 그래서 「기존 키 재사용」 지시를 따르려 해도 할 수 있는 일이 **키를 이름 자리에
    # 적는 것**뿐이었고, 실측에서 그대로 일어났다(2화 루피가 `character:luffy`라는 이름으로 들어와
    # 1화 루피와 다른 엔티티가 됐다). 알아볼 수 없는 문자열을 주고 알아보라고 한 셈이다.
    #
    # ⚠️ **노출 게이팅을 지난 이름만 담는다**(reveal ≤ 그 회차). 스냅샷은 프롬프트로 나가므로 아직
    #    안 밝혀진 본명을 실으면 추출 컨텍스트에 미래 정보가 새고, 그 산출이 뷰까지 간다.
    display_names: Mapping[str, str] = field(default_factory=dict)
    # entity_id → 그 회차 시점에 부를 수 있는 **모든** 이름(reveal ≤ N, 이른 순). 한 엔티티가 이름을
    # 둘 이상 가지면(수기로 더한 이름 행) 프롬프트에 이름마다 한 줄씩 싣고, 민팅은 어느 이름으로 불려도
    # 그 엔티티로 접는다(`name_owners`). 같은 노출 게이팅을 지난 이름만 담는다.
    visible_names: Mapping[str, tuple[str, ...]] = field(default_factory=dict)
    # 이미 쓰인 **주제 키 클래스**(비인물 7블록 fold 키). 엔티티가 아니라서 종류·기원 레인·
    # reveal 같은 엔티티 의미론이 없다(가면↔본명·하향 비적용) — 키 집합만 갖는다. 민팅이 이 집합을
    # 경유해야 무상태 민팅 0(모든 fold 키는 레지스트리 경유)이 주제 키에도 성립한다.
    topic_keys: frozenset[str] = frozenset()
    # 병합 간선을 푼 지도. 병합된 원천 엔티티도 `entities`에 남지만(행을 지우지 않는다) 프롬프트와 이름
    # 조회는 대표 id만 본다 — 원천의 이름은 대표 밑으로 모인다(`visible_names`를 짓는 쪽의 몫).
    identity: IdentityMap = EMPTY_IDENTITY
    # 이 회차에 걸린 회차 기준 나누기 규칙 {나눌 엔티티 → 새 인물}(FDH-355) — 기준 회차 이상인 회차의 스냅샷만
    # 싣는다. 민팅은 나눌 엔티티의 슬러그 키를 새 인물로 바꾸고, 나눌 엔티티의 이름은 `visible_names`에서
    # 빠진다(새 인물이 그 이름의 복사본을 가진다).
    splits: Mapping[str, str] = field(default_factory=dict)

    def has(self, entity_id: str) -> bool:
        return entity_id in self.entities

    def get(self, entity_id: str) -> EntityRecord | None:
        return self.entities.get(entity_id)

    def name_owners(self, name: str, *, folded: bool = False) -> tuple[str, ...]:
        """이 이름을 **지금 부를 수 있는 이름**으로 가진 엔티티들 — 민팅 전 조회의 재료.

        기본은 정확 표시명 키, `folded`면 분음 부호와 낱말 안 하이픈을 접은 키다(「Sung Jin-Woo」 ≡
        「Sung Jinwoo」). 접은 키는 두 토큰 이상의 이름에만 답한다(한 토큰은 부호 하나로 다른 사람이
        흔하다 — 「Yūki」와 「Yuki」). 어느 쪽을 먼저 볼지와 주인 자격(종류·확신·레인)은 호출자가 정한다.

        접은 키가 같아도 하이픈이 음절 경계를 다르게 긋는 엔티티는 주인이 아니다(「Kim Jung-Ang」으로
        부를 때 「Kim Jun-Gang」). 그 엔티티의 다른 표기 하나가 하이픈 없이 맞아도 마찬가지다 — 경계를
        적은 표기가 있으면 그것이 그 이름의 음절이다. 다른 사람을 한 엔티티로 합치면 사실과 이름 공개
        회차가 섞여 갈라낼 길이 없고, 잘못 갈린 엔티티는 인물이면 출연 목록 병합이 다시 합칠 수 있다
        (능력·전투는 갈린 채 남는다).
        """
        if not folded:
            return self._name_index[0].get(display_name_key(name), ())
        if len(name.split()) < 2:
            return ()
        spellings = self._name_index[1].get(folded_name_key(name), ())
        marks = hyphen_marks(name)
        clashing = {eid for eid, theirs in spellings if not hyphen_marks_agree(marks, theirs)}
        return tuple(dict.fromkeys(eid for eid, _ in spellings if eid not in clashing))

    @cached_property
    def _name_index(
        self,
    ) -> tuple[dict[str, tuple[str, ...]], dict[str, tuple[tuple[str, HyphenMarks], ...]]]:
        # 접은 키 쪽은 주인마다 표기별 하이픈 자리를 함께 둔다 — 키가 지운 음절 경계를 조회가 다시 본다.
        exact: dict[str, list[str]] = {}
        folded: dict[str, list[tuple[str, HyphenMarks]]] = {}
        for entity_id, names in self.visible_names.items():
            for name in names:
                owners = exact.setdefault(display_name_key(name), [])
                if entity_id not in owners:
                    owners.append(entity_id)
                spelling = (entity_id, hyphen_marks(name))
                spellings = folded.setdefault(folded_name_key(name), [])
                if spelling not in spellings:
                    spellings.append(spelling)
        return (
            {k: tuple(v) for k, v in exact.items()},
            {k: tuple(v) for k, v in folded.items()},
        )

    def has_topic_key(self, key: str) -> bool:
        """이 작품에서 이미 쓰인 주제 키인가(스냅샷 매치 재사용 — 슬러그 드리프트 관측)."""
        return key in self.topic_keys

    def lane_scoped(self, lane: Lane, filler_arc_id: str | None = None) -> RegistrySnapshot:
        """회차 레인에 맞춰 스냅샷을 좁힌다(레인 스코프).

        캐논 회차 = 캐논 기원만. 필러 회차 = 캐논 전체 + 현재 필러 구간 기원 필러(그룹 확장은 온보딩
        설정 몫 — 여기선 같은 `filler_arc_id`만). 기원 레인은 EntityRecord.origin_lane에서 파생.
        """
        scoped = {
            eid: rec
            for eid, rec in self.entities.items()
            if in_lane_scope(rec, lane, filler_arc_id)
        }
        # 주제 키는 기원 레인이 없다(엔티티 의미론 비적용) — 레인 스코프로 좁히지 않고 그대로 얹는다.
        return RegistrySnapshot(
            anime_id=self.anime_id,
            entities=scoped,
            topic_keys=self.topic_keys,
            # 표시명은 스코프 밖 엔티티 몫이 남아도 무해하다(렌더가 스코프 안만 돈다). 그대로 이월하지
            # 않으면 레인 스코프를 지난 스냅샷이 이름을 통째로 잃어 프롬프트가 다시 빈 목록이 된다.
            display_names=self.display_names,
            visible_names=self.visible_names,
            identity=self.identity,
            splits=self.splits,
        )

    def render_context(self, entity_ids: Sequence[str] | None = None) -> str:
        """프롬프트용 스냅샷 렌더(기존 대상 재사용 유도 — 실제 민팅은 코드가 결정적으로).

        **이름을 함께 보여 준다.** 모델이 기존 대상을 지목하는 채널은 이름 하나뿐이라, 키만 보여
        주면 그 키를 이름 자리에 적는 것 말고 할 수 있는 일이 없다(실측 사고의 기전). 이름이
        보이면 「이미 있는 이 인물이다」를 이름으로 말할 수 있고, 그 이름이 같은 키로 민팅된다.

        원문 유입 없음(식별자·종류·게이팅 통과 표시명만 — 원문 비저장 무저촉). None이면 전 엔티티.
        """
        items = self.entities.values() if entity_ids is None else (
            self.entities[e] for e in entity_ids if e in self.entities
        )
        # 식별자는 싣지 않는다 — 보이면 모델이 이름 자리에 그것을 적는다(실측). 민팅은 이름에서
        # 결정적으로 나오므로 모델이 키를 알 필요가 없고, 알면 해가 된다.
        # 이름을 아직 못 얻은 엔티티는 뺀다: `- (character)`는 지목할 대상이 없는 줄이다.
        # 이름이 여럿이면 한 줄에 하나씩 싣는다 — 「A / B」로 묶으면 모델이 묶인 문자열을 이름으로
        # 옮겨 적어 새 키가 생긴다. 어느 줄의 이름으로 불러도 민팅 조회가 같은 엔티티로 접는다.
        lines: list[str] = []
        for rec in items:
            if self.identity.is_redirected(rec.entity_id):
                continue  # 병합된 원천 — 이름은 대표 줄에 실린다(같은 사람이 두 줄로 보이지 않게).
            names = self.visible_names.get(rec.entity_id) or tuple(
                name for name in (self.display_names.get(rec.entity_id),) if name
            )
            lines.extend(f"- {name} ({rec.kind.value})" for name in names)
        return "\n".join(lines)


def in_lane_scope(rec: EntityRecord, lane: Lane, filler_arc_id: str | None) -> bool:
    """엔티티가 이 회차 레인의 추출 스코프 안인가. 민팅의 교차-레인 충돌 판정도 소비."""
    if rec.origin_lane is Lane.CANON:
        return True  # 캐논 기원은 두 레인 모두에서 스코프 안.
    # 필러 기원: 캐논 회차 추출에는 제외, 필러 회차 추출에는 같은 구간만.
    if lane is Lane.CANON:
        return False
    return rec.origin_filler_arc_id == filler_arc_id
