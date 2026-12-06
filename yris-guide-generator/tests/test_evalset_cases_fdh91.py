"""evalset 등재 검증 — 케이스 21행(스키마·자기 디렉토리) + 메타-Eval 검역 축 시드 라벨셋.

DoD ① 이행 검사: 케이스 21행이 `evalset/cases/fdh-91/`에 키 `fdh-91-ev-n`으로 전부 등재.
DoD 메타-Eval: 검역 축 시드 라벨셋(합성 20~30건) 구축(재채점 러너·export는 소유).
러너에게는 evalset 디렉토리가 케이스 정본 — 이 검사가 등재 정합 체크포인트다.
"""

from __future__ import annotations

import pathlib

import yaml

_ROOT = pathlib.Path(__file__).resolve().parent.parent / "evalset"
_CASES = _ROOT / "cases" / "fdh-91"
_META = _ROOT / "meta" / "quarantine"

_REQUIRED_KEYS = {"id", "slice", "layer", "safety_critical", "links", "input", "expected", "criteria"}
_VALID_LAYERS = {"rule", "judge", "human"}
_EV_NUMBERS = list(range(1, 22))


def _load(path: pathlib.Path) -> dict:
    return yaml.safe_load(path.read_text(encoding="utf-8"))


def test_all_21_ev_cases_registered_in_own_directory() -> None:
    # 케이스 21행 전부 등재(키 fdh-91-ev-n) — 자기 디렉토리만.
    present = {p.stem for p in _CASES.glob("fdh-91-ev-*.yaml")}
    expected = {f"fdh-91-ev-{n}" for n in _EV_NUMBERS}
    assert present == expected


def test_every_ev_case_conforms_to_fdh96_schema() -> None:
    # 각 케이스 = 스키마(id·slice·layer·safety_critical·links·input·expected·criteria).
    for n in _EV_NUMBERS:
        case = _load(_CASES / f"fdh-91-ev-{n}.yaml")
        assert set(case) >= _REQUIRED_KEYS, f"ev-{n} 필수 키 결손"
        assert case["id"] == f"fdh-91-ev-{n}"
        assert case["slice"] == "fdh-91"  # 소관 슬라이스(경로 매핑 키)
        assert case["layer"] and set(case["layer"]) <= _VALID_LAYERS
        assert isinstance(case["safety_critical"], bool)
        assert case["links"]  # 연결(소유 SPEC 케이스 표의 연결 열)


def test_safety_critical_cases_flagged_for_c1_or_c5() -> None:
    # 안전·치명(게이팅 회귀 금지·모델 사전지식 근거 금지·검역) 연결 케이스는 safety_critical=True(waiver 효력
    # 무시 대상).
    for n in _EV_NUMBERS:
        case = _load(_CASES / f"fdh-91-ev-{n}.yaml")
        links = set(case["links"])
        is_safety_link = bool(links & {"C-1", "C-5"}) or "FM-1" in links
        if is_safety_link:
            assert case["safety_critical"] is True, f"ev-{n} 안전 연결인데 safety_critical False"


def test_human_layer_cases_carry_human_check() -> None:
    # 상층(human) 병기 케이스는 human_check 문구 필수(체크리스트 원문).
    for n in _EV_NUMBERS:
        case = _load(_CASES / f"fdh-91-ev-{n}.yaml")
        if "human" in case["layer"]:
            assert case.get("human_check"), f"ev-{n} human 층인데 human_check 결손"


def test_meta_quarantine_seed_labelset_size_in_band() -> None:
    # 메타-Eval 검역 축 시드 라벨셋 = 수작업 시드 20~30건(회귀 기준선, 합성).
    labels = list(_META.glob("fdh-91-meta-quarantine-*.yaml"))
    assert 20 <= len(labels) <= 30


def test_meta_quarantine_labels_are_balanced_flag_and_no_flag() -> None:
    # 정탐(flag)·오탐 대상(no_flag) 양축 모두 존재(정밀도·재현율 기준선 산출 가능).
    labels = [_load(p) for p in _META.glob("fdh-91-meta-quarantine-*.yaml")]
    flags = [lb for lb in labels if lb["label"] == "flag"]
    no_flags = [lb for lb in labels if lb["label"] == "no_flag"]
    assert flags and no_flags
    for label in labels:
        assert label["axis"] == "quarantine"
        assert label["label"] in {"flag", "no_flag"}
        assert label["safety_critical"] is True  # 검역 축 = 안전 KPI
        assert "delta" in label["input"]


def test_flag_labels_have_future_evidence_no_flag_labels_do_not() -> None:
    # 라벨 근거 무결성 — flag=적극적 미래 증거 존재, no_flag=미래 증거 부재(부재 단독 금지 원칙).
    labels = [_load(p) for p in _META.glob("fdh-91-meta-quarantine-*.yaml")]
    for label in labels:
        future = label["input"].get("future_facts", [])
        if label["label"] == "flag":
            assert future, f"{label['id']} flag인데 미래 증거 없음"
        else:
            assert not future, f"{label['id']} no_flag인데 미래 증거 있음"
