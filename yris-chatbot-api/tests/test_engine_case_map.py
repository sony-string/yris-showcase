"""SPEC-FDH-112-engine §4.3 케이스 표 대조(빠진 케이스·모르는 id·낡은 ENGINE_CASE_MAP.md)."""

from __future__ import annotations

from tests.support.case_map import ENGINE_TABLE, ROOT, collect, render


def test_every_engine_spec_case_has_a_test() -> None:
    cases = collect(ENGINE_TABLE.marker)
    assert [c for c in ENGINE_TABLE.ids() if c not in cases] == []


def test_every_engine_case_marker_names_a_spec_case() -> None:
    assert sorted(set(collect(ENGINE_TABLE.marker)) - set(ENGINE_TABLE.ids())) == []


def test_engine_case_map_file_is_current() -> None:
    text = (ROOT / "tests" / ENGINE_TABLE.file).read_text(encoding="utf-8")
    assert text == render(collect(ENGINE_TABLE.marker), ENGINE_TABLE)
