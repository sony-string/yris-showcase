"""케이스 1·2 — 스키마 위반 로드 fail·케이스 키 중복 fail.

스키마 위반·픽스처 참조 깨짐·케이스 키 중복은 러너를 fail시킨다 — 위반 케이스의 침묵 제외 금지
(케이스 소실은 게이트 약화, 정합).
"""

from __future__ import annotations

from pathlib import Path

import pytest
from evalset.errors import CaseLoadError
from evalset.loader import load_cases

from tests.support.eval_builders import valid_case_doc, write_case_file


def _cases_dir(tmp_path: Path) -> Path:
    directory = tmp_path / "cases" / "fdh-90"
    directory.mkdir(parents=True)
    return directory


def test_load_cases_accepts_valid_case_with_all_five_elements(tmp_path: Path) -> None:
    """정상 5요소+메타 케이스는 로드된다(음성 대조 — 위반이 아닌데 fail하지 않음)."""
    write_case_file(_cases_dir(tmp_path), valid_case_doc("fdh-90-ev-1"))
    loaded = load_cases(tmp_path / "cases")
    assert [case.id for case in loaded.cases] == ["fdh-90-ev-1"]


def test_load_cases_rejects_case_missing_required_element(tmp_path: Path) -> None:
    """5요소 결손(expected 누락) YAML은 로드 fail(침묵 제외 0 — 케이스 1)."""
    doc = valid_case_doc("fdh-90-ev-2")
    del doc["expected"]
    write_case_file(_cases_dir(tmp_path), doc)
    with pytest.raises(CaseLoadError, match="필수 필드 결손"):
        load_cases(tmp_path / "cases")


def test_load_cases_rejects_broken_fixture_reference(tmp_path: Path) -> None:
    """픽스처 상대 경로 참조가 깨지면 로드 fail(케이스 1)."""
    doc = valid_case_doc("fdh-90-ev-3", input={"fixture": "missing/synthetic.yaml"})
    write_case_file(_cases_dir(tmp_path), doc)
    (tmp_path / "fixtures").mkdir()
    with pytest.raises(CaseLoadError, match="픽스처 참조 깨짐"):
        load_cases(tmp_path / "cases")


def test_load_cases_rejects_duplicate_case_key_across_files(tmp_path: Path) -> None:
    """두 파일이 동일 id면 로드 fail(전 슬라이스 네임스페이스 유일성 — 케이스 2)."""
    directory = _cases_dir(tmp_path)
    write_case_file(directory, valid_case_doc("fdh-90-ev-4"), name="a.yaml")
    write_case_file(directory, valid_case_doc("fdh-90-ev-4"), name="b.yaml")
    with pytest.raises(CaseLoadError, match="케이스 키 중복"):
        load_cases(tmp_path / "cases")


def test_load_cases_rejects_missing_safety_critical_flag(tmp_path: Path) -> None:
    """safety_critical 결손은 fail — 침묵 False 강등이 waiver 불가 안전망을 우회하는 것 차단(케이스 1)."""
    doc = valid_case_doc("fdh-90-ev-6")
    del doc["safety_critical"]
    write_case_file(_cases_dir(tmp_path), doc)
    with pytest.raises(CaseLoadError, match="필수 필드 결손"):
        load_cases(tmp_path / "cases")


def test_load_cases_rejects_key_slice_prefix_mismatch(tmp_path: Path) -> None:
    """케이스 키 접두 슬라이스와 slice 필드가 어긋나면 fail(키 형식 강제 — 케이스 1·2 계열)."""
    doc = valid_case_doc("fdh-90-ev-5", slice="fdh-91")
    write_case_file(_cases_dir(tmp_path), doc)
    with pytest.raises(CaseLoadError, match="불일치"):
        load_cases(tmp_path / "cases")
