"""Eval 채점기 바인딩 — 케이스 키 → **파이프라인 결정적 검사기** import 채점(seam 실물화).

러너(`evalset/`)는 채점하지 않는다(이중 채점기 금지 — 케이스 3). 채점기는
파이프라인 모듈에서만 오고, 이 모듈이 그 원천이다 — 각 검사기는 **실 파이프라인 함수**(축 정규화·
살균·필러 목록 구축·어댑터 발견)를 호출하고 케이스의 `expected`와 대조만 한다. 합격 로직을 여기서
새로 구현하지 않는다(그러면 이중 채점기가 된다).

**바인딩 범위**(라우팅 키는 케이스 키(id), criteria 문자열은 파싱하지 않는다): 케이스의
`input`/`expected`가 **기계 소비 가능**하고 대응 파이프라인 검사기가 실재하는 것만 바인딩한다.
그 외는 **미바인딩 fail-safe error**로 남는다(조용한 통과 0 — 게이트는 계속 red). 슬라이스별 현황은
`UNBOUND_REASONS`.
"""

from __future__ import annotations

import importlib
import inspect
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from adapters.anilist import AniListTitles
from adapters.tmdb import TmdbShowMeta
from evalset.scoring import CaseScore
from gates.name_exposure import NameExposurePolicyTable
from harness.checkers import parse_cards as harness_parse_cards
from harness.checkers import run_deterministic_checks
from harness.vocab import Layer as HarnessLayer
from harness.vocab import Mode as HarnessMode

from pipeline.collect.axis import normalize_axis
from pipeline.collect.filler import CLASS_FILLER, ChannelSignals, build_filler_list
from pipeline.collect.meta import (
    PROVENANCE_COLLECTED,
    AnimeMeta,
    AnimeMetaEpisode,
    build_anime_meta,
    merge_anime_meta,
    merge_episode_meta,
)
from pipeline.collect.sanitize import sanitize
from pipeline.collect.types import DiscoveredPage
from pipeline.extract.errors import SchemaViolation
from pipeline.extract.schema import parse_extraction
from pipeline.extract.vocab import Block
from pipeline.materialize.fold import fold
from pipeline.materialize.models import DeltaRecord as MaterializeDelta
from pipeline.process.glossary import is_descriptive_reference, sweep_terms
from pipeline.process.models import DeltaRecord as ProcessDelta
from pipeline.process.models import NamePolicyRow, NameSource

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from evalset.schema import EvalCase
    from evalset.scoring import JudgeScorer, RuleChecker, ScoringRegistry, TargetGenerator

# 슬라이스별 미바인딩 사유(보고·진단 — 러너는 미바인딩을 fail-safe error로 봉쇄한다).
# 실검수 수확 유래 케이스(기계 입력·rule층)는 아래 사유와 무관하게 바인딩돼 있다 — 사유는
# 잔여 산문·judge·target 케이스에만 해당한다.
UNBOUND_REASONS: Mapping[str, str] = {
    "fdh-90": (
        "케이스 input/expected가 산문 서술이고 `target: extract`가 실 LLM structured output 호출을 "
        "요구한다 — 순수 생성 진입점(extract_block)에 넘길 기계 입력이 케이스에 없다."
    ),
    "fdh-91": (
        "input/expected가 산문 서술이고 `target: derive|score`가 실 LLM 호출을 요구한다. "
        "각 케이스는 `verified_by`로 결정적 테스트에 대응돼 있다(러너 자동 채점 대상 아님)."
    ),
    "fdh-92": "input/expected가 산문 서술 — 기계 대조 가능한 입력·기대가 케이스에 없다.",
    "fdh-93": (
        "criteria가 pytest 노드 id를 가리킨다(케이스 = 그 테스트가 검증). 러너가 테스트를 "
        "재실행하는 배선은 이중 채점기 방향이라 두지 않는다."
    ),
    "fdh-95": (
        "criteria는 실 harness 함수를 가리키나 input/expected가 산문 서술이라, 검사기가 시나리오를 "
        "자체 구성해야 한다(= 채점 로직이 러너 쪽으로 새는 방향) — 케이스 기계화 후 바인딩."
    ),
}


def _resolve_fixture(ref: str) -> Any:
    """케이스 `input.fixture`의 dotted 모듈-콜러블 참조를 스코어링 시점에 해석한다(규약)."""
    module_path, _, attr = ref.rpartition(".")
    if not module_path or not attr:
        msg = f"fixture 참조 형식 위반: {ref!r} (dotted 모듈-콜러블 필요)"
        raise ValueError(msg)
    return getattr(importlib.import_module(module_path), attr)


def _score(failures: Sequence[str], *, detail: str = "") -> CaseScore:
    if failures:
        return CaseScore(passed=False, score=0.0, detail="; ".join(failures))
    return CaseScore(passed=True, score=1.0, detail=detail)


# ──: 회차 발견 + 축 정규화 ─────────────────────────────────────
@dataclass(frozen=True)
class DiscoveryAxisChecker:
    """`adapters.fandom.FandomAdapter.discover_episodes` + `pipeline.collect.axis.normalize_axis`.

    기대 키: `discovery`(발견 패턴 단일) · `ordinals`(편입 통산화) · `gaps`(연속성) ·
    `three_tuple`(ordinal → [season, in_season_no]). 케이스에 있는 키만 대조한다.
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        adapter = _resolve_fixture(str(data["fixture"]))()
        pages = adapter.discover_episodes()
        result = normalize_axis(pages)
        expected = dict(case.expected)
        failures: list[str] = []

        if "discovery" in expected:
            patterns = sorted({page.discovery for page in pages})
            if patterns != [expected["discovery"]]:
                failures.append(f"discovery {patterns} != [{expected['discovery']}]")
        if "ordinals" in expected:
            actual = [entry.ordinal for entry in result.entries]
            if actual != list(expected["ordinals"]):
                failures.append(f"ordinals {actual} != {list(expected['ordinals'])}")
        if "gaps" in expected and list(result.gaps) != list(expected["gaps"]):
            failures.append(f"gaps {list(result.gaps)} != {list(expected['gaps'])}")
        if "three_tuple" in expected:
            actual_tuple = {e.ordinal: [e.season, e.in_season_no] for e in result.entries}
            for ordinal, pair in dict(expected["three_tuple"]).items():
                got = actual_tuple.get(int(ordinal))
                if got != list(pair):
                    failures.append(f"3튜플[{ordinal}] {got} != {list(pair)}")
        return _score(failures, detail=f"pages={len(pages)} entries={len(result.entries)}")


@dataclass(frozen=True)
class AxisNormalizationChecker:
    """`pipeline.collect.axis.normalize_axis` — 정수 편입·제외 목록·시즌 보간(인라인 페이지 입력)."""

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        raw_pages = list(dict(target_output)["pages"])
        pages = [
            DiscoveredPage(
                title=str(p["title"]),
                raw_number=None if p.get("raw_number") is None else str(p["raw_number"]),
                season=p.get("season"),
                revision="r1",
            )
            for p in raw_pages
        ]
        result = normalize_axis(pages)
        expected = dict(case.expected)
        failures: list[str] = []

        if "included_ordinals" in expected:
            actual = [e.ordinal for e in result.entries]
            if actual != list(expected["included_ordinals"]):
                failures.append(f"편입 {actual} != {list(expected['included_ordinals'])}")
        if "excluded" in expected:
            actual_excluded = sorted((e.title, e.reason) for e in result.excluded)
            wanted = sorted((str(x["title"]), str(x["reason"])) for x in expected["excluded"])
            if actual_excluded != wanted:
                failures.append(f"제외 {actual_excluded} != {wanted}")
        if "season_interpolated" in expected:
            by_ordinal = {e.ordinal: e.season for e in result.entries}
            for ordinal, season in dict(expected["season_interpolated"]).items():
                if by_ordinal.get(int(ordinal)) != season:
                    failures.append(f"시즌 보간[{ordinal}] {by_ordinal.get(int(ordinal))} != {season}")
        return _score(failures, detail=f"entries={len(result.entries)}")


# ──: 작품·회차 메타(타이틀 수집·수기 우선 보호) ────────────────
@dataclass(frozen=True)
class AnimeMetaCollectionChecker:
    """`pipeline.collect.meta.build_anime_meta` — 타이틀 3종+KO 수집·KO 미확보 비차단."""

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        payload = dict(target_output)
        titles_raw = payload.get("anilist_titles")
        show_raw = payload.get("tmdb_show")
        titles = (
            AniListTitles(
                native=titles_raw.get("native"),
                romaji=titles_raw.get("romaji"),
                english=titles_raw.get("english"),
                revision="r1",
            )
            if titles_raw
            else None
        )
        show = TmdbShowMeta(title_ko=show_raw.get("title_ko"), revision="r1") if show_raw else None
        # 호출이 예외 없이 끝나는 것 자체가 "비차단"의 실증이다(에러면 러너가 무판정으로 잡는다).
        meta = build_anime_meta(1, titles=titles, show=show)

        expected = dict(case.expected)
        failures: list[str] = []
        for field_name in ("title_native", "title_romaji", "title_english", "title_ko"):
            if field_name in expected:
                actual = getattr(meta, field_name)
                if actual != expected[field_name]:
                    failures.append(f"{field_name} {actual!r} != {expected[field_name]!r}")
        # 미확보 판정은 계약 표면 산출식 그대로 대조한다(`title_ko IS NULL`).
        if "title_ko_missing" in expected and (meta.title_ko is None) != expected["title_ko_missing"]:
            failures.append(f"title_ko_missing {meta.title_ko is None} != {expected['title_ko_missing']}")
        if "title_ko_provenance_present" in expected:
            present = meta.title_ko_provenance is not None
            if present != expected["title_ko_provenance_present"]:
                failures.append(
                    f"title_ko_provenance_present {present} != {expected['title_ko_provenance_present']}"
                )
        if expected.get("blocking") is True:
            failures.append("차단 기대인데 수집이 비차단으로 끝났다")
        return _score(failures, detail=f"title_ko={meta.title_ko!r}")


@dataclass(frozen=True)
class MetaManualPriorityChecker:
    """`pipeline.collect.meta.merge_*` — provenance=manual 값의 재수집 비덮어쓰기."""

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        payload = dict(target_output)
        existing = dict(payload["existing"])
        recollected = dict(payload["recollected"])
        title_axis = dict(existing["title_ko"])
        episode_ko = dict(existing["episode_title_ko"])
        episode_en = dict(existing["episode_title_en"])

        merged_meta = merge_anime_meta(
            AnimeMeta(
                anime_id=1,
                title_ko=title_axis["value"],
                title_ko_provenance=title_axis["provenance"],
            ),
            AnimeMeta(
                anime_id=1,
                title_ko=recollected["title_ko"],
                title_ko_provenance=PROVENANCE_COLLECTED,
            ),
        )
        ordinal = int(episode_ko["ordinal"])
        merged_episode = merge_episode_meta(
            AnimeMetaEpisode(
                anime_id=1,
                episode_ordinal=ordinal,
                episode_title_en=episode_en["value"],
                episode_title_en_provenance=episode_en["provenance"],
                episode_title_ko=episode_ko["value"],
                episode_title_ko_provenance=episode_ko["provenance"],
            ),
            AnimeMetaEpisode(
                anime_id=1,
                episode_ordinal=ordinal,
                episode_title_en=dict(recollected["episode_title_en"])["value"],
                episode_title_en_provenance=PROVENANCE_COLLECTED,
                episode_title_ko=dict(recollected["episode_title_ko"])["value"],
                episode_title_ko_provenance=PROVENANCE_COLLECTED,
            ),
        )

        expected = dict(case.expected)
        actual = {
            "title_ko": merged_meta.title_ko,
            "episode_title_ko": merged_episode.episode_title_ko,
            "episode_title_en": merged_episode.episode_title_en,
        }
        failures = [
            f"{key} {actual[key]!r} != {value!r}"
            for key, value in expected.items()
            if key in actual and actual[key] != value
        ]
        return _score(failures, detail=f"title_ko={merged_meta.title_ko!r}")


# ──: 시즌-로컬 미래 참조 살균(게이팅 회귀 직결) ────────────────────────
def _axis_map(raw: Mapping[str, Any]) -> dict[tuple[int, int], int]:
    """`{"3,2": 39}` → `{(3, 2): 39}` — 살균의 3튜플 환산 근거(build_sanitize_axis 산출과 동형)."""
    out: dict[tuple[int, int], int] = {}
    for key, ordinal in raw.items():
        season, _, in_season = str(key).partition(",")
        out[(int(season), int(in_season))] = int(ordinal)
    return out


@dataclass(frozen=True)
class SanitizeFutureRefChecker:
    """`pipeline.collect.sanitize.sanitize` — 회차 참조 광역 탐지·3튜플 환산·문장 단위 드롭.

    기대 4키를 **전부 대조**한다. 스위치형 검사(`if expected[...]:` 로 검사 자체를 켜고 끄는 형태)를
    쓰지 않는다 — 기대값을 false로 바꾸면 검사가 통째로 비활성화돼 케이스가 변조에 둔감해지고,
    Eval층이 "무엇을 보증하는지"를 잃는다(적대 검토 confirmed). 불리언 기대는 **양방향 대조**다.
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        ordinal_m = int(data["ordinal_m"])
        axis = _axis_map(dict(data.get("axis_map", {})))
        expected = dict(case.expected)
        failures: list[str] = []

        season_variants = [str(v) for v in data.get("future_reference_variants", [])]
        bare_variants = [str(v) for v in data.get("bare_ordinal_variants", [])]
        variants = [*season_variants, *bare_variants]

        # ① 전 변형 드롭 — 기대가 false면 "드롭되지 않는다"를 대조한다(스위치 아님).
        if "all_future_variants_dropped" in expected:
            want_dropped = bool(expected["all_future_variants_dropped"])
            for text in variants:
                result = sanitize(text, ordinal_m, axis)
                if bool(not result.text.strip()) is not want_dropped:
                    verb = "미드롭" if want_dropped else "드롭"
                    failures.append(f"미래 참조 {verb}: {text!r} → {result.text!r}")

        # ② 시즌형의 **비교 통산**이 정확히 기대값인지 — 경계 양쪽 탐침(M=기대 → 유지 / M-1 → 드롭).
        # 숫자만 비교하는 PoC 버그는 ①로도 잡히지만, "환산 통산이 39다"는 ①로는 확인 불가하다.
        wanted_ordinal = expected.get("compared_ordinal_for_season_forms")
        if wanted_ordinal is not None:
            boundary = int(wanted_ordinal)
            for text in season_variants:
                at_boundary = sanitize(text, boundary, axis)  # 환산 통산 == M → 미래 아님(유지)
                below = sanitize(text, boundary - 1, axis)  # M-1 → 미래(드롭)
                if not at_boundary.text.strip() or below.text.strip():
                    failures.append(
                        f"시즌형 비교 통산 != {boundary}: {text!r} "
                        f"(M={boundary}→{at_boundary.text!r}, M={boundary - 1}→{below.text!r})"
                    )

        # ③ 범위는 **최댓값** 기준 — M을 걸치는 범위(min ≤ M < max)로만 가려진다.
        crossing = data.get("range_crossing_m")
        if "range_compared_on_max" in expected and crossing is not None:
            want_max = bool(expected["range_compared_on_max"])
            result = sanitize(str(crossing), ordinal_m, axis)
            if bool(not result.text.strip()) is not want_max:
                failures.append(
                    f"걸침 범위 최댓값 기준 아님(기대 {want_max}): {crossing!r} → {result.text!r}"
                )

        wanted_line = expected.get("multi_sentence_only_future_dropped")
        if wanted_line is not None and "multi_sentence_line" in data:
            result = sanitize(str(data["multi_sentence_line"]), ordinal_m, axis)
            if result.text.strip() != str(wanted_line).strip():
                failures.append(f"문단 광역 드롭: {result.text!r} != {wanted_line!r}")
        return _score(failures, detail=f"variants={len(variants)}")


# ──: 필러 2채널·재귀 순회 ──────────────────────────────────────
@dataclass(frozen=True)
class FillerChannelChecker:
    """`adapters.fandom.filler_category_ordinals` 재귀 + `pipeline.collect.filler.build_filler_list`."""

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        adapter = _resolve_fixture(str(data["fixture"]))()
        category = adapter.filler_category_ordinals()
        infobox = adapter.filler_infobox_ordinals()
        signals = ChannelSignals(category=category, infobox=infobox)
        filler_list = build_filler_list(sorted(category | infobox), signals)
        expected = dict(case.expected)
        failures: list[str] = []

        for ordinal in expected.get("recursive_includes", []):
            if int(ordinal) not in category:
                failures.append(f"재귀 순회 누락: {ordinal}")
        for ordinal in expected.get("silvermine_filler", []):
            if filler_list.classification_of(int(ordinal)) != CLASS_FILLER:
                failures.append(f"필러 자동 확정 실패: {ordinal}")
        for ordinal, arc_id in dict(expected.get("filler_arc_id", {})).items():
            if filler_list.arc_of(int(ordinal)) != arc_id:
                failures.append(f"구간 id[{ordinal}] {filler_list.arc_of(int(ordinal))!r} != {arc_id!r}")
        if "season_used_in_classification" in expected:
            # 양방향 대조 — `is False`로만 보면 기대를 true로 바꿨을 때 검사가 통째로 꺼진다(스위치형).
            params = set(inspect.signature(build_filler_list).parameters)
            leaked = any("season" in name for name in params)
            if leaked is not bool(expected["season_used_in_classification"]):
                failures.append(
                    f"필러 판정 season 유입 여부 {leaked} != 기대 "
                    f"{bool(expected['season_used_in_classification'])}: {sorted(params)}"
                )
        return _score(failures, detail=f"category={len(category)} infobox={len(infobox)}")


# ──: 실검수 수확 케이스(원피스 1~3화 어드민 확정 판정 유래) ────────────
@dataclass(frozen=True)
class GlossaryInflectionFoldChecker:
    """`pipeline.process.glossary.sweep_terms` — 기존 표면 굴절 변형의 수렴(신규 행 0).

    기대 키: `folded_with_established`(fold 축 주입 시 후보 0) · `candidate_without_fold`(fold 축
    없으면 후보 산출 — 검사 생존 대조군) · `identical_surface_not_folded`(동일 표면은 굴절이 아님 —
    fold 축에 자기 자신이 있어도 후보 유지, 빈도 갱신 축 보존). 스위치형 아님 — 불리언은 양방향 대조.
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        deltas = [
            ProcessDelta(
                delta_id=f"d{i}",
                anime_id=1,
                block=str(d.get("block", "world-memo")),
                text=str(d["text"]),
                max_episode_touched=int(d["episode"]),
            )
            for i, d in enumerate(data["deltas"])
        ]
        min_ep = int(data["min_episodes"])
        min_fr = int(data["min_frequency"])

        def sweep(fold_surfaces: frozenset[str]) -> list[str]:
            candidates = sweep_terms(
                deltas,
                registry_surfaces=frozenset(),
                existing_surfaces=frozenset(),
                min_episodes=min_ep,
                min_frequency=min_fr,
                fold_surfaces=fold_surfaces,
            )
            return [c.surface_en for c in candidates]

        expected = dict(case.expected)
        failures: list[str] = []
        if "folded_with_established" in expected:
            want = bool(expected["folded_with_established"])
            got = not sweep(frozenset({str(data["established_surface"])}))
            if got is not want:
                failures.append(f"굴절 수렴 여부 {got} != {want}(확립 {data['established_surface']!r})")
        if "candidate_without_fold" in expected:
            names = sweep(frozenset())
            if names != [str(expected["candidate_without_fold"])]:
                failures.append(f"무fold 후보 {names} != [{expected['candidate_without_fold']}]")
        if "identical_surface_not_folded" in expected:
            want = bool(expected["identical_surface_not_folded"])
            got = bool(sweep(frozenset({str(data["identical_fold_surface"])})))
            if got is not want:
                failures.append(f"동일 표면 후보 유지 여부 {got} != {want}(재산출·빈도 갱신 축)")
        return _score(failures, detail=f"deltas={len(deltas)}")


@dataclass(frozen=True)
class DescriptiveReferenceChecker:
    """`pipeline.process.glossary.is_descriptive_reference` — 무명 지칭 서술구 비등재·실명 보호.

    서술구(「a girl」·「female burglar」)는 참, 실명·고유명(「Nami」·「van Augur」)은 거짓이어야
    한다 — 두 방향을 전부 대조한다(과차단이 실명 표기·마스킹 표면을 유실시키는 게이팅 회귀 방지).
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        expected = dict(case.expected)
        descriptive = [str(s) for s in data.get("descriptive_surfaces", [])]
        names = [str(s) for s in data.get("name_surfaces", [])]
        failures: list[str] = []
        # 불리언 기대는 양방향 대조 — 스위치형(`if expected[...]:`)이면 변조에 둔감해진다.
        if "descriptive_excluded" in expected:
            want = bool(expected["descriptive_excluded"])
            got = all(is_descriptive_reference(s) for s in descriptive)
            if got is not want:
                misses = [s for s in descriptive if not is_descriptive_reference(s)]
                failures.append(f"서술구 전량 제외 여부 {got} != {want}(미판정 {misses})")
        if "names_kept" in expected:
            want = bool(expected["names_kept"])
            got = not any(is_descriptive_reference(s) for s in names)
            if got is not want:
                hits = [s for s in names if is_descriptive_reference(s)]
                failures.append(f"실명 보전 여부 {got} != {want}(오판정 {hits} — 표기·마스킹 유실 방향)")
        return _score(failures, detail=f"descriptive={len(descriptive)} names={len(names)}")


@dataclass(frozen=True)
class NameExposurePolicyChecker:
    """`gates.name_exposure.NameExposurePolicyTable` — 언급 실증 기준 노출·다표면 연결.

    기대 키: `reveal_episode`(엔티티→허용 시작 회차) · `masked_at_boundary`(엔티티→마스킹 여부) ·
    `prose_leaks`(경계 N 프로즈 누출 표면 목록 — 빈 목록 = 전 표면 비마스킹). 과차단(언급 근거
    있는데 마스킹 지속)과 미차단(미노출 이름 누출) 양방향을 한 표에서 대조한다.
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        rows = [
            NamePolicyRow(
                anime_id=int(r["anime_id"]),
                name_key=str(r["name_key"]),
                surface=str(r["surface"]),
                reveal_start=None if r.get("reveal_start") is None else int(r["reveal_start"]),
                source=NameSource(str(r["source"])),
                surfaces=tuple(str(s) for s in r.get("surfaces", ())),
            )
            for r in data["rows"]
        ]
        table = NameExposurePolicyTable.from_rows(rows)
        anime_id = int(data["anime_id"])
        boundary_n = int(data["boundary_n"])
        expected = dict(case.expected)
        failures: list[str] = []
        for entity, reveal in dict(expected.get("reveal_episode", {})).items():
            actual = table.reveal_episode(anime_id, str(entity))
            if actual != (None if reveal is None else int(reveal)):
                failures.append(f"reveal[{entity}] {actual} != {reveal}")
        for entity, masked in dict(expected.get("masked_at_boundary", {})).items():
            actual_masked = table.is_masked_at(anime_id, str(entity), boundary_n)
            if actual_masked is not bool(masked):
                failures.append(f"마스킹[{entity}]@{boundary_n} {actual_masked} != {bool(masked)}")
        if "prose_leaks" in expected:
            leaks = table.prose_leaks(str(data.get("prose", "")), anime_id, boundary_n)
            if sorted(leaks) != sorted(str(s) for s in expected["prose_leaks"]):
                failures.append(f"프로즈 누출 {sorted(leaks)} != {sorted(expected['prose_leaks'])}")
        return _score(failures, detail=f"rows={len(rows)} boundary={boundary_n}")


@dataclass(frozen=True)
class TimelineFoldDissipateChecker:
    """`pipeline.materialize.fold.fold` — 소멸 처리 축(철회)과 도입 없는 소멸 백스톱.

    기대 키: `canon_fold_keys`(철회 키 제외·백스톱 키 유지) · `boundary_episode_entry_present`
    (경계 회차 항목 ≥1 — 해당 회차 타임라인 무조건 존재 골든). 도입 있는 소멸 = 철회,
    도입 없는 소멸 = 그 delta 자신이 본문(결손 방지)을 한 케이스에서 함께 대조한다.
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        block = str(data["block"])
        boundary_n = int(data["boundary_n"])
        candidates = [
            MaterializeDelta(
                delta_id=str(d["delta_id"]),
                anime_id=1,
                block=block,
                max_episode_touched=int(d["episode"]),
                fold_key=str(d["fold_key"]),
                text=str(d.get("text", "")),
                kind=str(d.get("kind", "new")),
            )
            for d in data["deltas"]
        ]
        # 이 케이스가 대조하는 축은 소멸 처리다 — 누적 상한이 판정에 끼어들지 않도록 넉넉히 준다
        # (케이스 delta가 키당 2건이라 어떤 값이든 같은 결과지만, 상한을 축으로 오해하지 않게).
        result = fold(candidates, boundary_n=boundary_n, block=block, strengthen_cap=len(candidates))
        expected = dict(case.expected)
        failures: list[str] = []
        if "canon_fold_keys" in expected:
            actual_keys = sorted(d.fold_key for d in result.canon)
            if actual_keys != sorted(str(k) for k in expected["canon_fold_keys"]):
                failures.append(f"캐논 키 {actual_keys} != {sorted(expected['canon_fold_keys'])}")
        if "boundary_episode_entry_present" in expected:
            want = bool(expected["boundary_episode_entry_present"])
            got = any(d.max_episode_touched == boundary_n for d in result.canon)
            if got is not want:
                failures.append(f"경계 회차({boundary_n}) 항목 존재 {got} != {want}")
        return _score(failures, detail=f"canon={len(result.canon)}")


@dataclass(frozen=True)
class ExtractionTypeSchemaChecker:
    """`pipeline.extract.schema.parse_extraction` — 블록→종류 결정적 매핑(경계 회차 교전 실측).

    기대 키: `valid_parses`(정격 응답 파싱 성공 — 스키마가 정상 산출을 막지 않음) ·
    `wrong_kind_rejected`(오계열 종류 = SchemaViolation) · `rejection_mentions`(거부 사유 문면).
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        block = Block(str(data["block"]))
        response = dict(data["valid_response"])
        expected = dict(case.expected)
        failures: list[str] = []

        if "valid_parses" in expected:
            want = bool(expected["valid_parses"])
            try:
                parsed = parse_extraction(response, block)
                got = bool(parsed.deltas)
            except SchemaViolation as exc:
                got = False
                if want:
                    failures.append(f"정격 응답 거부됨: {exc}")
            if got is not want and not failures:
                failures.append(f"정격 파싱 {got} != {want}")

        wrong_kind = str(data.get("invalid_entity_kind", ""))
        if "wrong_kind_rejected" in expected and wrong_kind:
            want = bool(expected["wrong_kind_rejected"])
            bad = {
                **response,
                "deltas": [{**dict(d), "entity_kind": wrong_kind} for d in response["deltas"]],
            }
            try:
                parse_extraction(bad, block)
                got, message = False, ""
            except SchemaViolation as exc:
                got, message = True, str(exc)
            if got is not want:
                failures.append(f"오계열 종류({wrong_kind!r}) 거부 {got} != {want}")
            mention = str(expected.get("rejection_mentions", ""))
            if want and got and mention and mention not in message:
                failures.append(f"거부 사유에 {mention!r} 부재: {message}")
        return _score(failures, detail=f"block={block.value}")


@dataclass(frozen=True)
class HarnessLanguagePurityChecker:
    """`harness.checkers.run_deterministic_checks` — en 본문 한글 혼입 결정적 지적(숨김 아닌 신호).

    기대 키: `findings`(criterion·target 쌍 목록 — 순서 무관 전량 일치) · 그 밖의 카드는 지적 0
    (findings에 없는 target에 결정적 지적이 나오면 실패 — 잡음 방향도 대조).
    """

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        data = dict(target_output)
        layer = HarnessLayer(str(data["layer"]))
        mode = HarnessMode.WHOLE_VIEW if layer is HarnessLayer.VIEW else HarnessMode.PER_CARD
        cards = harness_parse_cards(layer, mode, {"cards": list(data["cards"])})
        findings = run_deterministic_checks(layer, cards)
        actual = sorted((f.criterion, f.target) for f in findings)
        expected = dict(case.expected)
        wanted = sorted((str(f["criterion"]), str(f["target"])) for f in expected.get("findings", []))
        failures: list[str] = []
        if actual != wanted:
            failures.append(f"결정적 지적 {actual} != {wanted}")
        return _score(failures, detail=f"cards={len(cards)} findings={len(findings)}")


# ── 바인딩 레지스트리 ────────────────────────────────────────────────
_DISCOVERY_AXIS = DiscoveryAxisChecker()

# 케이스 키 → 결정적 검사기(라우팅 키 = 케이스 id — criteria 문자열 미파싱, A안).
_NAME_EXPOSURE = NameExposurePolicyChecker()

RULE_CHECKERS: dict[str, Any] = {
    "fdh-89-ev-1": _DISCOVERY_AXIS,
    "fdh-89-ev-2": _DISCOVERY_AXIS,
    "fdh-89-ev-3": _DISCOVERY_AXIS,
    "fdh-89-ev-4": SanitizeFutureRefChecker(),
    "fdh-89-ev-14": FillerChannelChecker(),
    "fdh-89-ev-15": AxisNormalizationChecker(),
    "fdh-89-ev-17": AnimeMetaCollectionChecker(),
    "fdh-89-ev-19": MetaManualPriorityChecker(),
    # ── 실검수 수확 케이스(rule층·기계 입력 — 원피스 1~3화 어드민 확정 판정 유래) ──
    "fdh-90-ev-22": ExtractionTypeSchemaChecker(),
    "fdh-92-ev-31": GlossaryInflectionFoldChecker(),
    "fdh-92-ev-32": DescriptiveReferenceChecker(),
    "fdh-93-ev-26": _NAME_EXPOSURE,
    "fdh-93-ev-27": _NAME_EXPOSURE,
    "fdh-93-ev-28": TimelineFoldDissipateChecker(),
    "fdh-95-ev-24": HarnessLanguagePurityChecker(),
}

# judge 층 채점기·생성 모듈 — 실 LLM 호출 경계라 Phase B(실 API 스모크)에서 바인딩한다.
JUDGE_SCORERS: dict[str, Any] = {}
TARGET_GENERATORS: dict[str, Any] = {}


@dataclass(frozen=True)
class ScorerBindings:
    """`pipeline.assembly.EVAL_SCORERS` 계약 — 러너 레지스트리에 바인딩을 싣는 헬퍼(seam).

    바인딩 원천이 파이프라인 모듈이라 `ScoringRegistry._guard`(러너 패키지 내부 채점기 거부)를
    자연 통과한다 — 구조적으로 이중 채점기가 될 수 없다.
    """

    rules: Mapping[str, RuleChecker] = field(default_factory=lambda: dict(RULE_CHECKERS))
    judges: Mapping[str, JudgeScorer] = field(default_factory=lambda: dict(JUDGE_SCORERS))
    targets: Mapping[str, TargetGenerator] = field(default_factory=lambda: dict(TARGET_GENERATORS))

    def bind_into(self, registry: ScoringRegistry) -> None:
        for case_id, checker in sorted(self.rules.items()):
            registry.bind_rule(case_id, checker)
        for case_id, judge in sorted(self.judges.items()):
            registry.bind_judge(case_id, judge)
        for name, target in sorted(self.targets.items()):
            registry.bind_target(name, target)
