"""SPEC §4 케이스 표가 시험과 어긋나지 않는지(빠진 케이스·모르는 id·낡은 CASE_MAP.md)."""

from __future__ import annotations

from tests.support.case_map import ROOT, case_ids, collect, render


def test_every_spec_case_has_a_test() -> None:
    cases = collect()
    assert [c for c in case_ids() if c not in cases] == []


def test_every_case_marker_names_a_spec_case() -> None:
    assert sorted(set(collect()) - set(case_ids())) == []


def test_case_ids_put_lettered_case_right_after_its_number() -> None:
    ids = case_ids()
    assert ids[ids.index("92") : ids.index("92") + 3] == ["92", "92b", "93"]


def test_case_map_file_is_current() -> None:
    assert (ROOT / "tests" / "CASE_MAP.md").read_text(encoding="utf-8") == render(collect())
