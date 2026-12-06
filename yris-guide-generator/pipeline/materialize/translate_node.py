"""⑤′ translate 노드 — 번역 뷰 물질화(EN-first: 원어 확정본의 번역 + 언어별 데이터 부착).

materialize(원어 확정) **뒤에** 서는 노드다 — 번역 뷰의 유일한 입력이 원어 판의 원천 스냅샷이라,
노드 경계가 곧 「번역은 항상 이 잡이 확정한 원어를 읽는다」는 실행 순서 계약이다. 이 노드는
델타·fold·선별·압축을 0회 접촉한다(내용 판단은 원어 조립이 확정했다).

계획은 **요청 구간 ∪ 기존 번역 뷰 중 판별 통과분**이다. 원어 재생성의 번역 동반에 별도 트리거
배선이 없다 — 번역 해시가 원천 스냅샷 지문을 성분으로 담으므로, 이 노드의 plan(원어 노드 완료 후)이
기존 번역 뷰 전량을 해시로 스윕하면 원어가 바뀐 좌표가 그대로 걸린다(①은 놓치지 않는 것만 책임,
정밀도는 ② 해시 비교가 진다 — 번역 판별은 fold가 없어 스윕 비용이 원어보다 훨씬 싸다).

격리-진행형: 원천 부재(source_unavailable)·번역 실패·계약 위반은 그 뷰의 격리로 남고 나머지는
진행한다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

from orchestration.dag import TRANSLATE
from orchestration.hashing import unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.materialize.localize import TranslationCache, translation_namespace
from pipeline.materialize.models import ViewKey
from pipeline.materialize.node import (
    SOURCE_LANG,
    BaselinePolicyRepo,
    _key_from_coords,
    assemble_translated_view,
    baseline_repo,
    best_effort_card_sources,
    generation_behind,
    k_view_raised,
    published_mask_added,
    published_mask_lifted,
    resolve_name_reveal_pending,
    resolve_rebuild_pending,
    reveal_rows_by_view,
    translated_pass1,
    translated_prefix_hashes,
)
from pipeline.materialize.recipe import RECIPE_RERUN, recipe_origin

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec

    from pipeline.materialize.config import MaterializeConfig
    from pipeline.materialize.localize import Localizer, TranslationCacheStore
    from pipeline.materialize.models import NameRevealPendingRow
    from pipeline.materialize.node import RenderPrompts
    from pipeline.materialize.ports import (
        MaterializeRepository,
        QualityReviewSink,
        ViewJudge,
        ViewRepairBinder,
        ViewReviewReasonSink,
    )

NODE_ID = TRANSLATE


def translated_view_unit(key: ViewKey) -> Unit:
    """번역 뷰 4튜플 → 러너 실행 단위(원어 유닛과 노드 어휘로 갈린다 — step 행·격리율 분모 분리)."""
    return Unit(
        node=NODE_ID,
        key=unit_key(
            NODE_ID, "view", anime=key.anime_id, n=key.boundary_n, lang=key.lang, block=key.block_type
        ),
        coords=key.as_dict(),
    )


class TranslateNode:
    """번역 뷰 노드 — (작품×N×언어×블록) 단위 멱등(원어와 같은 저장 계약·다른 생산 경로)."""

    node_id = NODE_ID

    def __init__(
        self,
        repo: MaterializeRepository,
        config: MaterializeConfig,
        localizer: Localizer,
        *,
        blocks: Sequence[str],
        model_identity: tuple[tuple[str, str], ...],
        render_prompts: RenderPrompts,
        langs: Sequence[str] = ("ko",),
        judge: ViewJudge | None = None,
        repair_binder: ViewRepairBinder | None = None,
        quality_sink: QualityReviewSink | None = None,
        translation_cache: TranslationCacheStore | None = None,
        reason_sink: ViewReviewReasonSink | None = None,
        semantic=None,
        on_recipe_rerun: Callable[[str], None] | None = None,
    ) -> None:
        self._repo = repo
        self._config = config
        self._localizer = localizer
        # 의미 누수 자문 — 뷰 산출 직후 비차단 기록(원어 노드와 같은 배선). 미주입 = 자문 미배선.
        self._semantic = semantic
        self._blocks = tuple(blocks)
        self._langs = tuple(langs)
        self._model_identity = model_identity
        self._render_prompts = render_prompts
        self._judge = judge
        self._repair_binder = repair_binder
        self._quality_sink = quality_sink
        self._translation_cache = translation_cache
        self._reason_sink = reason_sink
        self._planned: tuple[JobSpec, list[ViewKey]] | None = None
        # 번역 세대·재수리 상한을 올려 옛 판을 다시 옮기는 계획이면 부른다(승인 승계를 닫는 자리).
        self._on_recipe_rerun = on_recipe_rerun
        self._recipe_rerun_seen = False
        # 이번 잡이 읽은 공개 회차 기록(번역 행, 뷰 → 이름별 행) — 계획 때 한 번 읽고, 같다고 판정되거나 다시
        # 쓰이면 읽은 행만 정리한다(대표 판이 사람 수정본이면 저장소가 붙든다).
        self._reveal_pending: dict[ViewKey, tuple[NameRevealPendingRow, ...]] = {}
        # 기준값 대리 저장소(잡 수명 — 같은 묶음은 같은 객체, 승계 판정 재료).
        self._baseline_repos: dict[frozenset[tuple[str, int | None]], BaselinePolicyRepo] = {}

    # ── Node 계약 ──────────────────────────────────────────────────
    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> list[Unit]:
        from pipeline.materialize.node import invalidate_cast_gate_cache

        invalidate_cast_gate_cache(self._repo)  # 노드 실행 경계 — 게이트 입력을 새로 읽는다.
        self._baseline_repos = {}
        keys = self.planned_keys(job)
        self._planned = (job, keys)  # verdict 분모는 계획 시점 집합(재판별 증발 금지 — 원어와 동일).
        return [translated_view_unit(key) for key in keys]

    def planned_keys(self, job: JobSpec) -> list[ViewKey]:
        """계획 축 = **원어 판 실재 × 번역 언어** 중 판별 통과분 — 계획·분모의 단일 산식.

        요청 구간을 읽지 않는다: 번역할 것의 정의가 「존재하는 원어 뷰」라, 원어 노드(선행)가
        산출한 좌표가 곧 이 노드의 모수다. 요청 구간 산술을 복제하면 열린 끝점 해소·축 교집합
        규칙까지 복제해야 하고, 어긋난 좌표는 원천 부재 격리로만 남는다.

        스윕 후보의 판별은 1패스(원어 행 읽기)로 대부분 끝난다. 저장 지문이 빈 값(전환 백필·격리)
        이거나 원천 스냅샷이 없으면 비교 없이 후보로 승격한다 — 모르는 것을 같다고 읽지 않는다.
        """
        stored_pass1 = self._repo.view_pass1_digests(job.anime_id)
        self._recipe_rerun_seen = False
        markers = sorted(self._repo.view_markers())
        self._reveal_pending = self._read_reveal_pending(job.anime_id, markers)
        keys: list[ViewKey] = []
        for marker in markers:
            anime_id, boundary_n, lang, block = marker
            if anime_id != job.anime_id or lang != SOURCE_LANG or block not in self._blocks:
                continue
            for target in self._langs:
                key = ViewKey(
                    anime_id=anime_id, boundary_n=boundary_n, lang=target, block_type=block
                )
                if self._stale(
                    key, stored_pass1.get((anime_id, boundary_n, target, block))
                ):
                    keys.append(key)
        if self._recipe_rerun_seen and self._on_recipe_rerun is not None:
            # 사람이 안 본 기계 재번역이 섞인 잡이다 — 원천 상태 갈래의 승계까지 닫는다(재승인 대상).
            self._on_recipe_rerun(RECIPE_RERUN)
        return keys

    def _stale(self, key: ViewKey, stored_pass1: str | None) -> bool:
        """이 번역 뷰가 다시 만들어져야 하는가 — 1패스(원천 지문) → 2패스(성분 전량) 순.

        1패스가 같아도 「아직 모른다」다(마스킹·표기 치환·부착 데이터는 원천과 무관하게 움직인다) —
        결론은 한쪽 방향으로만 낸다(원어 판별과 같은 규율).
        """
        stored = self._repo.stored_input_hash(key)
        if stored is None:
            return True  # 재생성 예약·행 부재 — 비교 없이 재생성.
        # **격리 판은 산출물이 아니다** — 재시도 대상. 계획 게이트가 순수 해시 비교뿐이면 번역
        # 실패·계약 위반 격리 판이 해시 일치로 계획에서 영구 이탈해, 빈 payload가 격리율 분모에도
        # 안 잡힌 채 굳는다(원어 exists의 격리 예외가 막던 실측 사고 — 번역 실패 147장 — 의
        # 계획층 재발. 적대 검증 confirmed).
        view = self._repo.get_view(key)
        if view is not None and view.is_isolated:
            return True
        if k_view_raised(view, self._config) or generation_behind(
            view, render_prompts=self._render_prompts, model_identity=self._model_identity
        ):
            # 재수리 상한·산출 세대를 올렸다 — 그 전 제조 축으로 멈춘·만든 판을 다시 태운다.
            self._recipe_rerun_seen = True
            return True
        pass1 = translated_pass1(
            key,
            repo=self._repo,
            render_prompts=self._render_prompts,
            model_identity=self._model_identity,
        )
        if pass1 is None:
            return True  # 원천 스냅샷 부재 — 격리 기록을 위해 실행한다.
        if stored_pass1 and stored_pass1 not in pass1:
            return True
        # 받아들이는 해시는 지금 정의 값과 옛 정의(v1.2.0) 값이다 — 정의 교체만으로는 다시 만들지 않는다.
        accepted = translated_prefix_hashes(
            key,
            repo=self._repo,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
        )
        if accepted is None or stored not in accepted:
            return True
        # 해시가 못 보는 한글 가림 표기가 풀렸는가 — 해시가 같을 때만 묻는다(가림 집합 계산이 비싸다).
        if published_mask_lifted(key, view, repo=self._repo, config=self._config):
            return True
        # 거꾸로 공개를 늦춘 이름의 한글 표기가 게시본에 드러난 채인가 — 늦춤 기록이 있는 뷰만 본다.
        if self._mask_added(key, view):
            return True
        self._copy_card_sources(key)
        resolve_rebuild_pending(self._repo, key)  # 같음 — 원어 행이 남아 있지 않으면 기록을 지운다.
        self._release_reveal(key)
        return False

    def run(self, unit: Unit, ctx) -> RunResult:
        key = _key_from_coords(unit.coords)
        previous = self._semantic.published(unit) if self._semantic is not None else None
        outcome = assemble_translated_view(
            key,
            repo=self._repo,
            config=self._config,
            localizer=self._localizer,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
            judge=self._judge,
            repair_binder=self._repair_binder,
            quality_sink=self._quality_sink,
            translation_cache=self._cache_for(key),
            reason_sink=self._reason_sink,
        )
        result = RunResult(
            output_hash=outcome.record.input_hash,
            isolated=outcome.record.is_isolated,
            detail={
                "status": outcome.record.status,
                "source_unavailable": outcome.record.isolation_marker == "source_unavailable",
            },
        )
        self._copy_card_sources(key)
        self._release_reveal(key)  # 다시 썼다 — 이번 잡이 읽은 공개 회차 기록을 정리한다.
        if self._semantic is not None:
            # 비차단 — 산출·격리 판정에 들어가지 않는다.
            self._semantic.advise(unit, ctx, previous=previous)
        return result

    def _read_reveal_pending(
        self, anime_id: int, markers: Sequence[tuple[int, int, str, str]]
    ) -> dict[ViewKey, tuple[NameRevealPendingRow, ...]]:
        """이 노드가 맡는 언어·블록의 공개 회차 기록 — 같은 자리 원어 판이 사라진 행은 지운다(축 정리).

        번역 뷰의 모수는 원어 판이라, 원어 판이 없는 자리의 행은 이 노드가 다시 볼 일이 없다.
        """
        reader = getattr(self._repo, "name_reveal_pending", None)
        if reader is None:
            return {}
        present = set(markers)
        kept: dict[ViewKey, tuple[NameRevealPendingRow, ...]] = {}
        for key, rows in reveal_rows_by_view(reader(anime_id)).items():
            if key.anime_id != anime_id or key.lang not in self._langs or key.block_type not in self._blocks:
                continue
            if (key.anime_id, key.boundary_n, SOURCE_LANG, key.block_type) not in present:
                resolve_name_reveal_pending(self._repo, key, rows)
                continue
            kept[key] = rows
        return kept

    def reveal_rows(self, key: ViewKey) -> tuple[NameRevealPendingRow, ...]:
        """이번 잡이 읽은 그 번역 뷰의 공개 회차 기록 행(없으면 빈 튜플)."""
        return self._reveal_pending.get(key, ())

    def baseline_hashes(self, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> frozenset[str]:
        """그 행 이름들의 공개 회차를 기준값으로 되돌린 정책으로 계산한 번역 지문(지금 정의·옛 정의)."""
        proxy = baseline_repo(self._baseline_repos, self._repo, rows)
        hashes = translated_prefix_hashes(
            key,
            repo=proxy,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
        )
        return frozenset(hashes or ())

    def _mask_added(self, key: ViewKey, view) -> bool:
        rows = self._reveal_pending.get(key, ())
        return bool(rows) and published_mask_added(key, view, rows, repo=self._repo, config=self._config)

    def _release_reveal(self, key: ViewKey) -> None:
        resolve_name_reveal_pending(self._repo, key, self._reveal_pending.pop(key, ()))

    def _copy_card_sources(self, key: ViewKey) -> None:
        """원어 활성 판의 카드 출처를 이 번역 판에 묶어 옮긴다 — 번역 판이 그 원어 판과 같은 원천일 때만.

        부르는 자리는 둘이다: 방금 원어 활성 판의 원천 스냅샷으로 이 판을 만들었거나, 저장 해시가 지금
        원어 판의 원천 지문으로 낸 해시와 같다고 확인했을 때(같은 스냅샷 = 같은 카드 대응·같은 본문).
        다시 만들어질 판이 남은 번역 뷰는 부르지 않는다 — 그 판의 카드는 지금 원어와 다를 수 있다.
        """
        source = ViewKey(
            anime_id=key.anime_id,
            boundary_n=key.boundary_n,
            lang=SOURCE_LANG,
            block_type=key.block_type,
        )
        best_effort_card_sources(self._repo, "copy_card_sources", source, key)

    def _cache_for(self, key: ViewKey) -> TranslationCache | None:
        if self._translation_cache is None:
            return None
        return self._translation_cache.cache_for(
            translation_namespace(lang=key.lang),
            recipe=recipe_origin(self._localizer.model, self._localizer.prompt_version),
        )

    def exists(self, unit: Unit) -> bool:
        """산출물 존재(2단 검증 ②) — 같은 번역 입력 해시로 산출됐는가. 격리 판은 산출물이 아니다."""
        key = _key_from_coords(unit.coords)
        stored = self._repo.stored_input_hash(key)
        if stored is None:
            return False
        view = self._repo.get_view(key)
        if view is not None and view.is_isolated:
            return False
        if k_view_raised(view, self._config):
            return False
        accepted = translated_prefix_hashes(
            key,
            repo=self._repo,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
        )
        if accepted is None or stored not in accepted:
            return False
        if published_mask_lifted(key, view, repo=self._repo, config=self._config):
            return False
        if self._mask_added(key, view):
            return False
        self._copy_card_sources(key)
        resolve_rebuild_pending(self._repo, key)
        self._release_reveal(key)
        return True

    def artifact_missing(self, unit: Unit) -> bool:
        return self._repo.get_view(_key_from_coords(unit.coords)) is None

    def verdict(self, job: JobSpec) -> Verdict:
        if self._planned is not None and self._planned[0] == job:
            verdict = self.verdict_over(self._planned[1])
        else:
            verdict = self.verdict_over(self.planned_keys(job))
        # 물질화의 끝(번역이 마지막 단계) — 잡 정책 스냅숏을 닫고, 그 사이 어드민 저장이 옮긴 공개 회차를 이번
        # 잡이 쓴 뷰에 대조해 기록한다. 대조가 실패하면 판정이 예외로 서서 잡이 실패한다(옛 정책으로 쓴 판을
        # 다시 볼 장치를 잃은 채 성공으로 끝나지 않게).
        end = getattr(self._repo, "end_policy_snapshot", None)
        if end is not None:
            verdict.detail["reveal_drift_rows"] = end(job.anime_id)
        return verdict

    def verdict_over(self, keys: Sequence[ViewKey]) -> Verdict:
        """격리율 — 분자 = 격리 마커·행 부재 뷰, 분모 = 계획 뷰 수(원어 노드와 같은 산식)."""
        isolated = sum(1 for key in keys if self._is_isolated(key))
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,
            isolated_count=isolated,
            isolation_denominator=len(keys),
            detail={"planned_views": len(keys)},
        )

    def _is_isolated(self, key: ViewKey) -> bool:
        view = self._repo.get_view(key)
        return view is None or view.is_isolated
