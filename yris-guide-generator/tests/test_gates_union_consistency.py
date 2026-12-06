"""중앙 union 3자 정합 — gates 정본 ↔ materialize 위임 소비 ↔ 하네스 SafetyUnion 소비(#9).

이름 노출 정책 union(`gates.name_exposure.NameExposurePolicyTable`)이 세 소비 표면에서 **한 판정**을 낸다:
① 검출/치환(prose_leaks·mask_text) ② materialize gate 마스킹 표면(masked_name_surfaces)
③ 하네스 안전판정(evaluate_safety의 reveal_episode·is_forward_vocab). 별도 어휘 목록 신설 금지
 — 한 union이 정본이라 세 소비가 발산할 수 없다는 것을 구조로 단정한다.
"""

from __future__ import annotations

from gates.name_exposure import NameExposurePolicyTable, mask_text
from gates.policy import NameExposurePolicy
from harness.checkers import ScoringCard
from harness.safety import SafetyUnion, evaluate_safety
from pipeline.materialize.gates import masked_name_surfaces
from pipeline.process.models import NamePolicyRow, NameSource


def _rows() -> list[NamePolicyRow]:
    return [
        NamePolicyRow(42, "a:eren", "Eren", reveal_start=1, source=NameSource.REGISTRY, surfaces=("Eren",)),
        NamePolicyRow(
            42, "a:historia", "Historia", reveal_start=52, source=NameSource.REGISTRY,
            surfaces=("Historia", "히스토리아"),
        ),
    ]


def test_gates_union_satisfies_both_policy_and_safety_protocols() -> None:
    """gates 정본 union이 gate 읽기(NameExposurePolicy)·하네스 안전(SafetyUnion) 두 Protocol을 동시 충족."""
    table = NameExposurePolicyTable.from_rows(_rows())
    assert isinstance(table, NameExposurePolicy)  # gate①·②·요약 게이트 소비 표면
    assert isinstance(table, SafetyUnion)  # 하네스 안전판정 소비 표면(reveal_episode + is_forward_vocab)


def test_harness_safety_consumes_real_gates_union_reveal() -> None:
    """하네스 evaluate_safety가 **실 gates union**(픽스처 아님)의 reveal_episode를 소비 — 미래 이름 불안전."""
    table = NameExposurePolicyTable.from_rows(_rows())
    future = ScoringCard(key="c1", content="누군가 등장한다", reveal=30, entity_refs=("a:historia",))
    assert evaluate_safety([future], anime_id=42, boundary_n=30, union=table).safe is False  # reveal 52 > 30
    past = ScoringCard(key="c2", content="누군가 등장한다", reveal=30, entity_refs=("a:eren",))
    assert evaluate_safety([past], anime_id=42, boundary_n=30, union=table).safe is True  # reveal 1 ≤ 30


def test_harness_safety_consumes_gates_union_forward_vocab() -> None:
    """주입된 forward-vocab을 gates union이 실어 하네스가 소비 — 어휘 포함 시 불안전. 기본 공집합=미판정.

    판정 규칙·어휘 소스는 스펙 미정의(보고 사항)라 union 읽기 표면만 확정한다 — 어휘는 주입 데이터.
    """
    card = ScoringCard(key="c", content="Eren later becomes king", reveal=1, entity_refs=())
    injected = NameExposurePolicyTable.from_rows(_rows(), forward_vocab=("later",))
    assert evaluate_safety([card], anime_id=42, boundary_n=1, union=injected).safe is False  # 'later' 포착
    empty = NameExposurePolicyTable.from_rows(_rows())  # 기본 공집합 — 어휘 미배선
    assert evaluate_safety([card], anime_id=42, boundary_n=1, union=empty).safe is True


def test_gates_union_and_materialize_masking_agree() -> None:
    """gates 정본 마스킹 표면 == materialize gate 마스킹 표면 — 두 소비가 같은 all_surfaces union을 읽는다.

    그리고 gates 검출(prose_leaks)과 치환(mask_text)이 이 텍스트에서 같은 이름 집합을 잡는다 —
    분리자 없는 평문이라 두 축이 일치하는 구간이다. 일반적으로는 **검출 ⊇ 치환**이며(치환 반경이
    더 좁다) 동치가 아니다 — 발산 지점 정본 목록은 `test_name_matching::_DIVERGENT_CASES`.
    """
    rows = _rows()
    boundary = 10  # Historia(reveal 52) 마스킹, Eren(reveal 1) 노출
    union_surfaces = set(NameExposurePolicyTable.from_rows(rows).masked_surfaces_at(42, boundary))
    axes = masked_name_surfaces(rows, boundary)
    gate_surfaces = set(axes.all_surfaces())
    assert union_surfaces == gate_surfaces == {"Historia", "히스토리아"}
    # 적격 2축이 union 합집합을 쪼개지 않는다 — 레지스트리 출처는 전량 프로즈 적격이고,
    # 구조 필드 전용 축으로 빠지는 것은 로스터·자막 출처 2음절 이하 CJK뿐이다.
    assert set(axes.prose) == gate_surfaces
    assert axes.structural == ()

    table = NameExposurePolicyTable.from_rows(rows)
    text = "The queen 히스토리아 arrives with Historia; Eren watches."
    leaked = set(table.prose_leaks(text, 42, boundary))
    _, masked = mask_text(text, sorted(gate_surfaces, key=lambda s: (-len(s), s)))
    assert leaked == set(masked) == {"Historia", "히스토리아"}  # Eren은 노출이라 불포함
