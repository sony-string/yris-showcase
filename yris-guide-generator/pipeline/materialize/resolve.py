"""resolve — `entity_id → reveal ≤ N` 최신 표시명·이미지(언어별, boundary-versioned).

같은 인물도 회차별로 다른 표시명(가면↔본명). resolve = 그 엔티티의 이름 행 중 `reveal_episode ≤ N`
최신 surface. **미래 본명은 그 자신의 reveal_episode > N 행이라 ≤N 필터로 자동 배제**(미래 본명
미노출). 이름 확정 행이 하나도 ≤N에 없으면 **미해소(미노출)** — 보수적 fail-safe(이름·이미지는 회차 경계
버전드).

이미지: `reveal ≤ N` asset만 노출(일반=first_seen / 정체 노출형=본명 reveal 상속).
미확보·N<reveal·토글 비활성 = **필드 부재**(fail-safe, FE view README). 이미지 실제 노출은
저작권 토글 종속.

자산 행에 노출 회차가 없으면(수집 소스가 첫 등장 회차를 주지 않는다 — 실측 전량 NULL) **이름
reveal 축에서 유도한다**: 일반 자산은 그 엔티티 이름 행 reveal의 최솟값(이름을 부를 수 있는
순간부터 얼굴도 보인다), 정체 노출형은 가면→본명 링크(`alias_of`) 너머 본명 엔티티 이름 reveal의
최솟값(정체가 공개되는 순간부터). 유도조차 불가한 자산은 미노출을 유지하되 `reveal_gaps`에 남는다
— 조용한 미노출 금지.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.cast import MATCH_PATH_ADMIN, MATCH_REAL, name_affinity

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from pipeline.cast import CastGate, CastMember
    from pipeline.materialize.models import AssetRow, EntityNameRow


@dataclass(frozen=True)
class ResolvedEntity:
    """resolve 산출 — 한 엔티티의 경계 N·언어 표시명(+ 이미지, reveal ≤ N 통과분만)."""

    entity_id: str
    display_name: str
    # S3 객체 키(URL 아님 — 변환은 서빙 백엔드). None = 미노출(미확보·N<reveal·토글 비활성 fail-safe).
    image_key: str | None = None


class Resolver:
    """언어별 이름·이미지 resolve — reveal ≤ N 최신(이름·이미지는 회차 경계 버전드). 미래 본명·미래 이미지
    미노출(fail-safe)."""

    def __init__(
        self,
        *,
        boundary_n: int,
        lang: str,
        names: Sequence[EntityNameRow],
        assets: Sequence[AssetRow] = (),
        cast_gate: CastGate | None = None,
        cast_drops: Iterable[str] = (),
    ) -> None:
        self._boundary_n = boundary_n
        self._lang = lang
        self._names = names
        self._assets = {a.entity_id: a for a in assets}
        # reveal을 행에서도 이름 축에서도 못 얻은 **활성** 자산 — 조용한 미노출 금지(관측 채널로 올린다).
        self._reveal_gaps: set[str] = set()
        # 출연 표출 게이트(None = 게이트 없음 — 종전 동작). 판정은 언어 무관(EN 축 대조)이라
        # 레인마다 같은 게이트가 와야 두 게시본 내용이 갈리지 않는다.
        self._cast_gate = cast_gate
        # 다른 자리가 같은 게이트로 떨어뜨린 엔티티(능력표 사용자 게이트 — 행 선별 단계라 resolve가
        # 볼 수 없다)도 이 채널에 합친다 — 「왜 화면에 없나」의 답은 한 곳에 모여야 한다.
        self._cast_drops: set[str] = set(cast_drops)
        # 레지스트리 엔티티 → 출연 목록 자산 키. 이미지 자산은 수집이 출연 목록 id로 저장하고 뷰는
        # 레지스트리 id로 찾는데, 두 id는 각자 만든 슬러그라 철자 체계가 갈리면 만나지 못한다(실측:
        # 「eren-jaeger」 vs 「eren-yeager」 — 슬러그가 우연히 같은 인물만 이미지가 붙었다). 출연
        # 게이트의 본명 매칭이 그 두 id를 이미 이어 두었으므로 그 다리로 자산을 되찾는다. 별칭 매칭은
        # 다리가 아니다 — 가면 엔티티에 본명 얼굴을 붙이는 것이 정체 노출이다.
        self._asset_bridge: dict[str, str] = {}
        # 예외는 단독 별칭이다 — 출연 목록이 그 인물을 일본어 로마자(「Koumori no Akuma」)로만 싣고 원천은
        # 번역 이름(「Bat Devil」)만 써서, 별칭 엔티티가 그 인물의 유일한 노드인 경우(실측 체인소 맨: 박쥐·
        # 영원·미래·천사의 악마는 노드만 서고 초상이 비었다). 다만 원천 자막이 그 인물의 원어 이름을 부른
        # 회차부터만 싣는다(엔티티 → 그 회차, 호출이 없으면 None = 초상 없음). 출연 목록의 초상은 원어
        # 이름 쪽 모습이라, 그 이름이 나중에 생기는 인물(나 혼자만 레벨업 「Ant King」 ↔ 「ベル」 — 초상이
        # 그림자 병사 모습)은 이름이 불리기 전에 붙이면 미래를 그린다.
        # 같은 출연 인물에 본명으로 맞은 엔티티가 여럿이면 가장 강한 근거의 쪽만 다리를 받는다
        # (`CastGate.outranked`) — 성 한 토큰 엔티티(「Fukuga」 아버지)가 「Kurumi」의 초상을 함께 받지 않게.
        self._alias_floor: dict[str, int | None] = {}
        # 사람이 출연 목록 짝을 정한 엔티티(FDH-355 — 「해당 없음」·끊긴 지정 포함)는 지정한 행의 초상만
        # 받는다. 엔티티 id와 철자가 같은 다른 출연 행의 초상을 직접 키로 붙이지 않는다(실측: 묶기 전 리제로
        # 「Satella」 노드에 같은 철자의 질투의 마녀 초상이 붙어 있었다).
        self._designated: frozenset[str] = cast_gate.designated if cast_gate is not None else frozenset()
        if cast_gate is not None:
            for entity_id, match in cast_gate.matched.items():
                ref = match.member.entity_ref
                if match.path == MATCH_PATH_ADMIN and ref in self._assets:
                    self._asset_bridge[entity_id] = ref
                    continue
                if entity_id in self._assets or ref not in self._assets:
                    continue
                if match.kind == MATCH_REAL:
                    if entity_id in cast_gate.outranked:
                        continue
                    self._asset_bridge[entity_id] = ref
                elif entity_id in cast_gate.sole_aliases:
                    self._asset_bridge[entity_id] = ref
                    self._alias_floor[entity_id] = cast_gate.native_calls.get(ref)

    def resolve(self, entity_id: str) -> ResolvedEntity | None:
        """엔티티의 reveal ≤ N 최신 표시명 + 이미지. ≤N 이름이 없으면 None(미노출 fail-safe)."""
        display = self._latest_name(entity_id)
        if display is None:
            return None  # ≤N 확정 이름 없음 — 보수적 미노출.
        return ResolvedEntity(
            entity_id=entity_id,
            display_name=display,
            image_key=self._image_key(entity_id),
        )

    def _latest_name(self, entity_id: str) -> str | None:
        """reveal_episode ≤ N 이름 중 대표 한 개의 surface(언어 일치). 미래 이름·미확정(None reveal) 배제.

        고르는 순서: 출연 목록 본명에 가까운 이름 → 늦게 공개된 이름 → 원어 표면. 본명 근접도가
        먼저인 이유는 병합 무리다 — 같은 사람이 철자만 다른 이름(「Grisha Yeager」·「Grisha Jaeger」)
        으로 갈려 있으면 「늦게 공개된 쪽」 규칙은 회차마다 철자를 뒤집는다. 본명 대조가 없으면(게이트
        없음·무매칭) 종전 규칙(최신 공개) 그대로다. 비교는 **원어 표면**으로 한다 — KO 행도 같은 이름을
        골라야 두 언어 노드가 다른 사람 이름을 달지 않는다.
        """
        member = self._real_member(entity_id)
        best: EntityNameRow | None = None
        best_rank: tuple = ()
        for row in self._names:
            if row.entity_id != entity_id or row.lang != self._lang:
                continue
            if row.reveal_episode is None or row.reveal_episode > self._boundary_n:
                continue  # 미확정·미래 이름 → 미노출.
            affinity = name_affinity(row.source_surface, member) if member is not None else (0, 0)
            rank = (affinity, row.reveal_episode, row.source_surface, row.surface)
            if best is None or rank > best_rank:
                best, best_rank = row, rank
        return best.surface if best is not None else None

    def _real_member(self, entity_id: str) -> CastMember | None:
        """출연 게이트가 이 엔티티를 본명으로 이은 출연 인물(없으면 None)."""
        if self._cast_gate is None:
            return None
        match = self._cast_gate.matched.get(entity_id)
        return match.member if match is not None and match.kind == MATCH_REAL else None

    def _image_key(self, entity_id: str) -> str | None:
        """reveal ≤ N asset URL. 미확보·N<reveal·토글 비활성 = None(fail-safe)."""
        asset = self._asset_of(entity_id)
        if asset is None or not asset.enabled or asset.hidden:
            return None  # 미확보·토글 비활성·사람이 「안 보임」으로 정함.
        real_name_node = self._is_real_name_node(entity_id, asset)
        reveal = self._asset_reveal(asset, entity_id, real_name_node=real_name_node)
        if reveal is None or reveal > self._boundary_n:
            return None  # 미확보·미래 이미지(정체 노출 위험) 미노출.
        return asset.s3_key

    def _asset_of(self, entity_id: str) -> AssetRow | None:
        """이 엔티티에 붙을 초상 행 — 직접 키(같은 철자 id) 또는 출연 대조가 이은 다리. 사람이 짝을 정한
        엔티티는 다리(지정한 행)만 본다."""
        bridged = self._assets.get(self._asset_bridge.get(entity_id, ""))
        if entity_id in self._designated:
            return bridged
        return self._assets.get(entity_id) or bridged

    def portrait_of(self, entity_id: str) -> tuple[AssetRow, int | None] | None:
        """이 엔티티에 연결된 활성 초상과 그 공개 회차(경계와 무관 — 인물별 신호 기록 재료).

        초상이 없으면(미확보·토글 비활성) None. 회차 자리가 None이면 어느 경계에도 안 붙는다 — 사람이
        「안 보임」으로 정했거나(`asset.hidden`), 공개 회차를 정할 수 없다(초상 못 붙임 — `reveal_gaps`에도
        남는다).
        """
        asset = self._asset_of(entity_id)
        if asset is None or not asset.enabled:
            return None
        if asset.hidden:
            return asset, None
        return asset, self._asset_reveal(
            asset, entity_id, real_name_node=self._is_real_name_node(entity_id, asset)
        )

    def _is_real_name_node(self, entity_id: str, asset: AssetRow) -> bool:
        """이 엔티티가 그 자산 인물의 **본명 노드**라고 출연 대조가 증언하는가.

        증언은 게이트의 본명 매칭 하나뿐이다(다리로 왔든 직접 키가 같든). 증언이 없으면 이 노드가
        가면인지 본명인지 알 수 없으므로 정체 노출형 자산은 종전 규칙(가면→본명 링크 상속, 없으면
        미노출)을 그대로 탄다 — 새 축이 fail-safe를 느슨하게 만들지 않는다.
        """
        if self._cast_gate is None:
            return False
        match = self._cast_gate.matched.get(entity_id)
        return match is not None and match.kind == MATCH_REAL and match.member.entity_ref == asset.entity_id

    def _asset_reveal(
        self, asset: AssetRow, entity_id: str, *, real_name_node: bool = False
    ) -> int | None:
        """자산 노출 회차 — 행 값이 있으면 그 값, 없으면 이름 reveal 축에서 유도.

        행 값이 이기는 이유는 그것이 수집이 실제로 확보한 사실이기 때문이다(유도는 결측의 보충이지
        덮어쓰기가 아니다). 유도 실패는 미노출 유지 + `reveal_gaps` 기록 — fail-safe 방향은 그대로
        두되, 이미지 비용이 나가는데 영영 안 나가는 자산이 조용히 늘지 않게 한다.

        유도의 축은 **뷰가 물은 엔티티**다(자산 행의 키가 아니다) — 출연 목록 id로 저장된 자산을
        레지스트리 엔티티가 다리로 되찾은 경우 이름 행은 그 엔티티에만 있다.

        정체 노출형 자산도 **본명 노드**(`real_name_node`)에서는 일반 자산과 같이 그 노드의 이름 공개
        시점을 따른다 — 본명 노드는 그 이름이 본문에 공개된 뒤에만 서므로 초상이 정체를 앞서 드러낼
        수 없다. 정체 노출 위험은 가면 노드에 본명의 얼굴이 붙는 경로이고, 그쪽은 여전히 가면→본명
        링크 너머 본명 공개를 기다린다(링크가 없으면 미노출).
        """
        if asset.reveal_override is not None:
            return asset.reveal_override  # 사람이 정한 공개 회차(FDH-355) — 수집값·유도·별칭 하한보다 먼저다.
        if entity_id in self._alias_floor:
            return self._sole_alias_reveal(asset, entity_id)
        if asset.reveal_episode is not None:
            return asset.reveal_episode
        derived = (
            self._inherited_realname_reveal(entity_id)
            if asset.identity_reveal_suspect and not real_name_node
            else self._earliest_name_reveal(entity_id)
        )
        if derived is None:
            self._reveal_gaps.add(entity_id)
        return derived

    def _sole_alias_reveal(self, asset: AssetRow, entity_id: str) -> int | None:
        """단독 별칭 노드의 초상 노출 회차 — 평소 규칙의 회차와 원어 이름 첫 호출 회차 중 늦은 쪽.

        평소 규칙은 그대로 탄다(행 값 → 일반 자산은 이 노드 이름 공개 → 정체 노출형은 가면→본명 링크).
        별칭 노드는 본명 노드가 아니므로 정체 노출형 자산은 링크가 없으면 여전히 미노출이다. 둘 중 하나라도
        없으면 미노출이고 `reveal_gaps`에 남는다.
        """
        floor = self._alias_floor[entity_id]
        if asset.reveal_episode is not None:
            base = asset.reveal_episode
        elif asset.identity_reveal_suspect:
            base = self._inherited_realname_reveal(entity_id)
        else:
            base = self._earliest_name_reveal(entity_id)
        if base is None or floor is None:
            self._reveal_gaps.add(entity_id)
            return None
        return max(base, floor)

    def _earliest_name_reveal(self, entity_id: str) -> int | None:
        """이 엔티티 이름이 처음 노출 허용되는 회차 — 이름을 부를 수 있으면 얼굴도 보인다.

        정체 노출 위험은 이 자리로 오지 않는다: 그 유형은 수집이 `identity_reveal_suspect`로
        갈라 본명 상속 경로를 태운다.
        """
        rows = [
            row
            for row in self._names
            if row.entity_id == entity_id and row.reveal_episode is not None
        ]
        # 본명으로 이어진 노드는 **본명 토큰을 가진 이름**의 공개부터 얼굴을 보인다 — 병합 무리에
        # 이름 토큰을 공유하지 않는 지칭(「Beast Titan」류)이 섞여 있으면 그 이른 회차에 본인 얼굴이
        # 붙어 정체가 앞서 드러난다. 그런 이름만 있으면 종전대로 전체의 최솟값이다.
        member = self._real_member(entity_id)
        if member is not None:
            named = [row for row in rows if name_affinity(row.source_surface, member)[0] > 0]
            rows = named or rows
        reveals = [row.reveal_episode for row in rows if row.reveal_episode is not None]
        return min(reveals) if reveals else None

    def _inherited_realname_reveal(self, entity_id: str) -> int | None:
        """정체 노출형 — 가면→본명 링크(`alias_of`) 너머 본명 엔티티의 이름 reveal 상속.

        링크가 없으면 유도하지 않는다(None) — 정체가 언제 공개되는지 모르는 채 얼굴을 내보내는
        것이 이 유형이 막는 사고 그 자체다.
        """
        target = next(
            (
                row.alias_of
                for row in self._names
                if row.entity_id == entity_id and row.alias_of
            ),
            None,
        )
        if target is None:
            return None
        return self._earliest_name_reveal(target)

    def cast_allows(self, entity_id: str) -> bool:
        """출연 표출 게이트 판정 — 떨어뜨린 엔티티는 기록한다(조용한 드롭 금지).

        게이트 미주입·비활성이면 전부 참(종전 동작). 거짓은 「출연 목록 밖 인물」 — 정체 별칭·
        무명 서술구·단역이 관계도 노드로 서는 경로가 여기서 닫힌다.
        """
        if self._cast_gate is None or self._cast_gate.allows(entity_id):
            return True
        self._cast_drops.add(entity_id)
        return False

    @property
    def cast_gate(self) -> CastGate | None:
        """주입된 출연 게이트(관측 재료 — 발동 여부·대조율을 노드가 detail로 올린다)."""
        return self._cast_gate

    @property
    def cast_drops(self) -> tuple[str, ...]:
        """게이트가 떨어뜨린 엔티티(관측 채널 재료 — 조용한 드롭 금지)."""
        return tuple(sorted(self._cast_drops))

    @property
    def reveal_gaps(self) -> tuple[str, ...]:
        """reveal을 행에서도 유도로도 못 얻은 활성 자산의 엔티티(관측 채널 재료 — 조용한 미노출 금지)."""
        return tuple(sorted(self._reveal_gaps))

    @property
    def has_any_image(self) -> bool:
        """뷰에 노출된 이미지가 하나라도 있는지(imageMode 결정 — image vs text).

        다리로 이어진 자산은 레지스트리 엔티티 쪽으로만 묻는다 — 출연 목록 id로 물으면 이름 행이
        없어 유도가 실패하고, 이어진 자산이 결손 관측에 잘못 오른다.
        """
        bridged = set(self._asset_bridge.values())
        askable = (set(self._assets) - bridged) | set(self._asset_bridge)
        return any(self._image_key(entity_id) is not None for entity_id in askable)
