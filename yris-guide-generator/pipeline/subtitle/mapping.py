"""②′ 진입 전 무LLM 매핑 검증(mapping_validate — 차단형) + 어드민 명령 선행 소화기 2종.

이 노드가 지키는 것은 하나다: **생성 구간의 어느 회차도 「자막 상태를 모르는 채」 파생으로 넘어가지
않는다.** 회차축 권위는 Fandom 통산화(episode_axis)이고, subs 확정 매핑은 provenance=auto/manual로
그 축에 기록된다.

범위 한정이 이 노드의 성립 조건이다. 자막 원천의 파일 목록은 작품 전량이라(장편은 천 단위 파일) 전량 매핑·전량
해소를 요구하면 1~3화 검증에 미확정 천 건대를 수기로 확정해야 해서 운영이 불가능하다. 그래서
시도·큐 적재·정지 판정을 **잡 요청 범위 + 검역 버퍼**로 좁힌다 — 범위 밖 파일은 건드리지 않는다.

좁히면서 잃는 안전망은 「부재 확인」이 대신 받는다: 범위 안 회차에 자막이 한 건도 안 붙으면 자동으로
폴백하지 않고 잡을 세워 어드민에게 올린다. 소스에 정말 없는 것과 우리가 못 붙인 것은 화면 없이는
구별되지 않고, 후자를 조용히 통과시키면 자막 있는 회차가 위키만으로 생성돼 버린다.

소스 에러를 빈 매핑 "성공"으로 처리하지 않는다 — 차단 sentinel로 승격한다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

from adapters.subs import SOURCE, SubsSourceError
from orchestration.dag import MAPPING_VALIDATE
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.subtitle.ranges import compute_episode_scope
from pipeline.subtitle.records import AbsenceIssue, MappingIssue, SourceEntry
from pipeline.subtitle.season_axis import (
    confirmed_ordinal,
    entry_for_episode,
    season_of,
)

if TYPE_CHECKING:
    from collections.abc import Iterable

if TYPE_CHECKING:
    from collections.abc import Sequence

    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand

    from pipeline.subtitle.config import SubtitleConfig
    from pipeline.subtitle.ports import (
        AxisPosition,
        EpisodeAxisPort,
        MappingCandidate,
        SubtitleSource,
    )
    from pipeline.subtitle.store import SubtitleStore

# 소스 에러 차단 sentinel(빈 매핑 성공 금지). entry/file은 예약 키(정상 파일명과 충돌 없음).
_SOURCE_SENTINEL = ("__source__", "__error__")


def episode_evidence_key(candidates: Iterable[MappingCandidate], ordinal: int) -> str:
    """그 회차를 주장하는 파일 집합의 지문 — 부재 확정이 언제 낡았는지 판별하는 축.

    확정 당시의 지문을 행에 남겨 두고 매 검증에서 다시 계산해 비교한다. 같으면 어드민이 본 상황이
    그대로라 다시 묻지 않고, 다르면 새 파일이 올라온 것이라 확정을 거둔다. 목록 전체가 아니라
    **그 회차를 주장하는 파일만** 보는 이유는, 무관한 회차의 파일 하나가 추가됐다고 확정한 회차를
    전부 되묻지 않기 위해서다.
    """
    claiming = sorted(
        f"{cand.entry}\x1f{cand.file}"
        for cand in candidates
        if ordinal in cand.placement_estimates
    )
    return input_hash({"n": ordinal, "files": claiming})


class MappingValidateNode:
    """`mapping_validate` 노드(BLOCKING·무LLM). 러너가 subtitle_derive 앞에 집행."""

    node_id: str = MAPPING_VALIDATE

    def __init__(
        self,
        *,
        store: SubtitleStore,
        adapter: SubtitleSource,
        axis: EpisodeAxisPort,
        subtitle_config: SubtitleConfig,
    ) -> None:
        self._store = store
        self._adapter = adapter
        self._axis = axis
        self._config = subtitle_config
        # 이 잡에서 본 소스 목록. verdict가 run과 **같은 사실** 위에서 판정하게 하고, 목록 조회를
        # 잡당 1회로 묶는다(verdict가 따로 부르면 그 사이 소스가 바뀌어 두 판정이 갈릴 수 있다).
        self._listing: dict[int, list[MappingCandidate]] = {}

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        # 단일 검증 단위(회차 좌표 불요 — 실효 구간은 collect 몫).
        return [Unit(node=self.node_id, key=unit_key(self.node_id, "validate", anime=job.anime_id))]

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        job = ctx.job
        anime = job.anime_id
        scope = compute_episode_scope(job, self._axis, self._config.buffer_k)
        generation = tuple(scope.generation)
        in_scope = set(generation) | set(scope.buffer)
        aired = set(self._axis.aired_ordinals(anime))

        if not self._adapter.enabled:
            # 소스를 끈 것은 「자막 없이 간다」는 운영 결정이지 사람이 확인할 상태가 아니다. 이 자리를
            # 부재 후보로 처리하면 토글 한 번이 회차 수만큼의 확인 요구가 되고, 확정된 부재는 소스를
            # 다시 켠 뒤에도 남는다. 이전 소스 에러 차단도 함께 푼다 — 끈 소스의 장애는 물을 것이 없다.
            self._store.resolve_mapping_issue(anime, SOURCE, *_SOURCE_SENTINEL)
            return RunResult(
                output_hash=input_hash({"mapping": "source_disabled", "anime": anime}),
                isolated=False,
                detail={"source_disabled": True},
            )

        try:
            candidates = self._listing_for(anime, refresh=True)
        except SubsSourceError:
            # 소스 에러 → 빈 매핑 성공 금지 → 차단 sentinel(verdict 미충족 → fail-loud).
            self._put_source_sentinel(anime)
            return RunResult(
                output_hash=input_hash({"mapping": "source_error", "anime": anime}),
                isolated=True,
                detail={"source_error": True},
            )
        # 소스 복구 시 이전 소스 에러 sentinel 해소(전이적 429/503이 영구 wedge되지 않게).
        self._store.resolve_mapping_issue(anime, SOURCE, *_SOURCE_SENTINEL)

        # 축 좌표는 잡당 한 번만 읽는다 — 시즌 환산과 회차별 진입 엔트리 판정이 같은 값을 본다.
        positions = list(self._axis.axis_positions(anime))
        self._record_source_entries(anime, candidates)
        pending = self._record_confident_mappings(anime, candidates, in_scope, aired, positions)
        # 확정이 무효가 된 회차의 승인을 먼저 거둔다(아래 판정이 그 승인을 settled로 읽지 않게).
        self._invalidate_stale_confirmations(anime, generation, candidates)
        open_gen = self._open_generation(anime, generation, candidates)
        # 자막이 붙은 회차의 미확정 부재 후보는 철회한다 — 남겨 두면 큐가 이미 해결된 회차를
        # 계속 「확인해 달라」고 말하고, 어드민은 큐를 믿지 않게 된다. 실재하는 후보만 훑는다
        # (전 회차를 도는 온보딩 잡에서 회차 수만큼 쓰기를 던지지 않게).
        # 범위 밖 회차의 후보는 건드리지 않는다 — 이전 잡이 올린 확인 대기분을 좁은 범위의 잡이
        # 지우면 어드민의 처리 대기 목록이 잡을 돌릴 때마다 줄어든다.
        in_generation = set(generation)
        for issue in self._store.absence_issues(anime, unconfirmed_only=True):
            if issue.source != SOURCE:
                continue
            if issue.episode_ordinal in in_generation and issue.episode_ordinal not in open_gen:
                self._store.discard_absence_issue(anime, SOURCE, issue.episode_ordinal)
        self._refresh_queue(anime, pending, open_gen, candidates, positions)

        return RunResult(
            output_hash=input_hash(
                {"mapping": "validate", "anime": anime, "open": sorted(open_gen)}
            ),
            isolated=bool(open_gen),
            detail={"unmapped_generation_episodes": sorted(open_gen)},
        )

    def _listing_for(self, anime: int, *, refresh: bool = False) -> list[MappingCandidate]:
        if refresh or anime not in self._listing:
            self._listing[anime] = list(self._adapter.list_mappings(anime))
        return self._listing[anime]

    # ── ① 확정 매핑 기록(통산 표기 우선) ───────────────────────────────
    def _record_confident_mappings(
        self,
        anime: int,
        candidates: Sequence[MappingCandidate],
        in_scope: set[int],
        aired: set[int],
        positions: Sequence[AxisPosition],
    ) -> list[MappingCandidate]:
        """자동 확정분을 축에 기록하고, 미확정으로 남은 후보를 돌려준다.

        절대 통산 표기(「第N話」)를 단 파일을 먼저 소화한다 — 그 표기가
        작품 전체에서 유일한 축이다. 표기 없는 파일의 관례 번호는 그 다음이고, 앞에서 이미 붙은 회차는
        건드리지 않는다(같은 회차의 다중 트랙은 정상이라 둘 다 붙는다 — 트랙 우선순위는 fetch가 고른다).

        시즌 안에서 다시 센 번호는 여기서 축 대비 통산으로 옮긴다. 파일명만 보는 파서는 그 환산을 할 수
        없어(옮길 축이 파일명에 없다) 후보로만 내놓고, 축을 쥔 이 자리가 확정한다 — 그 환산이 없으면
        절대 통산 표기를 싣지 않는 시즌제 작품은 자동 확정이 전멸한다.

        **범위 밖 파일은 시도하지 않는다.** 확정할 수 있어도 이 잡이 쓰지 않을 회차라 축에 쌓아 둘
        이유가 없고, 쌓으면 1~3화 잡이 1,000행대 매핑을 남긴다.
        """
        pending: list[MappingCandidate] = []
        by_priority = sorted(
            candidates, key=lambda c: (0 if c.absolute_marked else 1, c.entry, c.file)
        )
        for cand in by_priority:
            settled = self._axis.subs_ordinal(anime, cand.entry, cand.file)
            if settled is not None and self._axis.subs_mapping_is_manual(
                anime, cand.entry, cand.file
            ):
                continue  # 사람이 정한 확정 — 축이 움직여도 그대로(파서가 못 읽어도 큐로 안 돌린다)
            ordinal = confirmed_ordinal(cand, positions)
            if ordinal is None:
                if settled is not None:
                    continue  # 파서가 못 읽어도 기존 auto 확정을 큐로 되돌리지 않는다(재차단 방지)
                pending.append(cand)
                continue
            if ordinal == settled:
                continue  # 축이 그대로면 다시 쓸 것이 없다
            if ordinal not in in_scope:
                continue  # 범위 밖 = 미시도(축 오염·큐 노이즈 0)
            if ordinal not in aired:
                # 방영 축에 없는 번호 = 파서가 뭔가를 잘못 읽었다는 뜻이라 확정하지 않는다.
                pending.append(cand)
                continue
            self._axis.record_subs_mapping(anime, cand.entry, cand.file, ordinal, "auto")
        return pending

    # ── ①′ 작품↔소스 엔트리 대응 영속 ──────────────────────────────
    def _record_source_entries(
        self, anime: int, candidates: Sequence[MappingCandidate]
    ) -> None:
        """이번 목록에서 해소된 엔트리 대응을 남긴다(재발견마다 갱신).

        해소 자체는 잡을 돌릴 때마다 다시 일어나지만 그 결과는 잡과 함께 사라진다. 어드민의 부재
        확인·매핑 교정은 소스를 눈으로 봐야 끝나는 판단이라, 남기지 않으면 확정할 때마다 작품 이름으로
        소스를 다시 뒤지게 된다. 파일 목록을 이미 손에 쥔 이 자리가 그 대응을 아는 유일한 지점이다.

        사라진 엔트리의 행은 지우지 않는다 — 소스가 잠깐 목록을 덜 주는 것과 엔트리가 없어진 것은
        여기서 구별되지 않고, 지우면 그 사이의 확인이 링크를 잃는다(파일 수 0이 그 단서를 대신 나른다).
        """
        seen: dict[str, tuple[str, int | None, int]] = {}
        for cand in candidates:
            entry_url, season, count = seen.get(cand.entry, (cand.entry_url, cand.entry_season, 0))
            seen[cand.entry] = (entry_url or cand.entry_url, season, count + 1)
        for entry, (entry_url, season, count) in sorted(seen.items()):
            self._store.put_source_entry(
                SourceEntry(
                    anime_id=anime,
                    source=SOURCE,
                    entry=entry,
                    entry_url=entry_url,
                    season=season,
                    file_count=count,
                )
            )

    # ── ② 생성 구간의 미해결 회차 ───────────────────────────────────
    def _open_generation(
        self, anime: int, generation: Sequence[int], candidates: Sequence[MappingCandidate]
    ) -> set[int]:
        """생성 구간에서 **자막도 없고 부재 확정도 없는** 회차 — 이 노드가 잡을 세우는 유일한 이유."""
        available = {(c.entry, c.file) for c in candidates}
        open_gen: set[int] = set()
        for n in generation:
            if self._has_fetchable_file(anime, n, available):
                continue
            issue = self._store.absence_issue(anime, SOURCE, n)
            if issue is not None and issue.is_confirmed:
                continue  # 어드민이 「없다」를 확정한 회차 — 위키-only 진행 허용
            open_gen.add(n)
        return open_gen

    def _has_fetchable_file(
        self, anime: int, ordinal: int, available: set[tuple[str, str]]
    ) -> bool:
        """확정 매핑이 **지금 받을 수 있는 파일**을 가리키는가.

        매핑 행이 있다는 사실만으로 자막이 있다고 보면 안 된다. 소스에서 파일이 이름을 바꾸거나
        사라지면 행은 남고 파일은 없는데, 그 상태를 「해결됨」으로 읽으면 그 회차는 부재 후보로도
        안 올라가고(확정할 행이 없으니 부재 확정 명령도 실패한다) 파생 단계에서 격리만 반복한다 —
        어드민에게는 「확인해 달라」는 말도, 확인할 대상도 남지 않는다. 교정 오타로 실재하지 않는
        파일을 확정한 경우도 같은 자리에 빠진다.
        """
        if self._axis.manual_file_url(anime, ordinal):
            # 어드민이 그 회차에 직접 매단 파일 주소 — 자막 받기가 목록을 거치지 않고 이 주소로 받으므로
            # 매핑 행의 소스 키(회차 고정 값)로 목록 파일을 찾지 않는다.
            return True
        return any(key in available for key in self._axis.subs_files_for(anime, ordinal))

    def _invalidate_stale_confirmations(
        self, anime: int, generation: Sequence[int], candidates: Sequence[MappingCandidate]
    ) -> None:
        """확정 당시와 후보 구성이 달라진 회차의 부재 확정을 거둔다.

        부재 확정은 「그때 소스를 봤더니 없더라」는 판단이다. 나중에 그 회차를 주장하는 파일이
        새로 올라오면 그 판단의 전제가 깨진 것이라, 확정을 영구 면제로 두면 자막이 실재하는 회차가
        영영 위키만으로 생성된다 — 이 흐름이 막으려던 바로 그 사고다. 반대로 후보 구성이 그대로면
        건드리지 않는다(잡을 돌릴 때마다 같은 회차를 다시 묻지 않게).
        """
        for n in generation:
            issue = self._store.absence_issue(anime, SOURCE, n)
            if issue is None or not issue.is_confirmed:
                continue
            if issue.evidence_key != episode_evidence_key(candidates, n):
                self._store.invalidate_absence_confirmation(anime, SOURCE, n)

    # ── ③ 큐 갱신(미해결 회차분만) ──────────────────────────────────
    def _refresh_queue(
        self,
        anime: int,
        pending: Sequence[MappingCandidate],
        open_gen: set[int],
        candidates: Sequence[MappingCandidate],
        positions: Sequence[AxisPosition],
    ) -> None:
        """미해결 회차마다 부재 후보를 올리고, 그 회차를 주장하는 미확정 파일을 교정 재료로 싣는다.

        해소 경로가 둘이라는 점이 중요하다: 어드민은 후보 파일 하나를 그 회차로 확정하거나(매핑 교정),
        정말 없다고 확정한다(부재 확정). 둘 중 무엇이든 그 회차는 열린 상태에서 빠진다. 후보 파일만
        큐에 올리고 부재 확정 문을 안 열면, 후보가 전부 오답인 회차에서 잡이 영영 안 풀린다.

        회차마다 **열어야 할 엔트리**를 함께 적는다 — 엔트리는 시즌 단위 폴더라 확인할 곳이 회차마다
        갈리고, 그 판정은 축을 쥔 이 자리만 내릴 수 있다.
        """
        claims: dict[int, list[MappingCandidate]] = {n: [] for n in open_gen}
        for cand in pending:
            for n in set(cand.placement_estimates) & open_gen:
                claims[n].append(cand)

        entries = sorted({(c.entry, c.entry_season) for c in candidates})
        queued: set[tuple[str, str]] = set()
        for n in sorted(open_gen):
            for cand in claims[n]:
                if (cand.entry, cand.file) not in queued:
                    self._put_issue(anime, cand)
                    queued.add((cand.entry, cand.file))
            self._store.put_absence_issue(
                AbsenceIssue(
                    anime_id=anime,
                    episode_ordinal=n,
                    source=SOURCE,
                    candidate_count=len(claims[n]),
                    evidence_key=episode_evidence_key(candidates, n),
                    marker=(
                        "배정 자막 0건 — 소스 확인 후 부재 확정 또는 후보 파일 매핑 교정"
                        if claims[n]
                        else "배정 자막 0건·후보 파일 없음 — 소스 확인 후 부재 확정"
                    ),
                    entry=entry_for_episode(entries, season_of(positions, n)),
                )
            )

    # ── 차단 판정 ───────────────────────────────────────────────────
    def exists(self, unit: Unit) -> bool:
        # 무LLM·저비용이라 항상 재실행(멱등 — 재개 시 재검증이 안전, 재차단 방지는 store 상태로).
        return False

    def verdict(self, job: JobSpec) -> Verdict:
        """차단형 — 소스 에러 sentinel 또는 생성 구간 미해결 회차가 있으면 fail-loud 정지.

        미해결 회차 집합은 **매번 다시 센다**. 그래야 어드민이 한 회차를 확정한 순간 그 회차가 판정에서
        빠지고, 범위 밖·이전 잡이 남긴 큐 항목이 이 잡을 붙잡지 않는다(전량 해소 요구의 폐지가 여기서
        실효를 갖는다).
        """
        anime = job.anime_id
        if not self._adapter.enabled:
            # 끈 소스에는 물을 것이 없다(자막 없이 가는 것이 그 설정의 의미다).
            return Verdict(
                character=TerminationCharacter.BLOCKING,
                satisfied=True,
                isolated_count=0,
                detail={"source_disabled": True},
            )
        scope = compute_episode_scope(job, self._axis, self._config.buffer_k)
        try:
            candidates = self._listing_for(anime)
        except SubsSourceError:
            # 목록을 못 읽으면 판정 근거가 없다 — 통과시키지 않는다.
            return Verdict(
                character=TerminationCharacter.BLOCKING,
                satisfied=False,
                isolated_count=1,
                detail={"source_error": True},
            )
        open_gen = self._open_generation(anime, scope.generation, candidates)
        source_error = any(
            (issue.entry, issue.file) == _SOURCE_SENTINEL
            for issue in self._store.mapping_issues(anime, unresolved_only=True)
        )
        blocked = len(open_gen) + int(source_error)
        return Verdict(
            character=TerminationCharacter.BLOCKING,
            satisfied=(blocked == 0),
            isolated_count=blocked,
            detail={
                "unmapped_generation_episodes": sorted(open_gen),
                "source_error": source_error,
            },
        )

    # ── 이슈 적재 ────────────────────────────────────────────────────
    def _put_issue(self, anime: int, cand: MappingCandidate) -> None:
        self._store.put_mapping_issue(
            MappingIssue(
                anime_id=anime,
                source=cand.source,
                entry=cand.entry,
                file=cand.file,
                entry_url=cand.entry_url,
                file_url=cand.file_url,
                parser_candidates=cand.parser_ordinals,
                is_resolved=False,
            )
        )

    def _put_source_sentinel(self, anime: int) -> None:
        entry, file = _SOURCE_SENTINEL
        self._store.put_mapping_issue(
            MappingIssue(
                anime_id=anime,
                source=SOURCE,
                entry=entry,
                file=file,
                entry_url="",
                file_url="",
                parser_candidates=(),
                is_resolved=False,
            )
        )


def make_mapping_correct_digester(
    store: SubtitleStore, axis: EpisodeAxisPort, adapter: SubtitleSource | None = None
):
    """`mapping_correct` 소화기(잡 유형 불문 ②′ 진입 전 선행 — 무LLM).

    소화 = episode_axis subs 행 provenance=manual 기록 + 그 매핑 이슈 해소 + 그 회차의 미확정 부재
    후보 철회(자막이 붙었으니 부재 후보는 더 이상 참이 아니다). 이 선행 소화가 없으면 매핑 차단으로
    정지된 런을 재제출해도 명령이 안 읽혀 같은 차단이 반복된다.

    **실재하지 않는 파일·회차의 확정은 실패로 돌려준다**(어댑터가 주입된 경우). 조용히 받아 주면
    오타 한 번이 실재하지 않는 파일을 가리키는 매핑 행으로 남고, 그 회차는 「해결됨」으로 읽혀
    부재 후보에도 안 올라간다 — 어드민은 확정이 반영됐다고 읽는데 파생은 계속 격리된다.

    target_key `{anime_id, source, entry, file}` · correction `{ordinal}`.
    """

    def _digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        target = command.target_key or {}
        correction = command.correction or {}
        anime = target.get("anime_id")
        source = target.get("source", SOURCE)
        entry = target.get("entry")
        file = target.get("file")
        ordinal = correction.get("ordinal")
        if anime is None or entry is None or file is None or not isinstance(ordinal, int):
            return False  # 계약 위반 페이로드 = 소화 실패(비차단 잔존 — 러너가 마커)
        if isinstance(ordinal, bool):  # bool은 int의 서브클래스다 — 통산화 값이 아니다
            return False
        if int(ordinal) not in set(axis.aired_ordinals(int(anime))):
            return False  # 방영 축에 없는 회차 — 확정해도 닿을 자막이 없다
        if adapter is not None and not _file_exists(adapter, int(anime), str(entry), str(file)):
            return False
        axis.record_subs_mapping(int(anime), str(entry), str(file), int(ordinal), "manual")
        store.resolve_mapping_issue(int(anime), str(source), str(entry), str(file))
        store.discard_absence_issue(int(anime), str(source), int(ordinal))
        return True

    return _digest


def _file_exists(adapter: SubtitleSource, anime: int, entry: str, file: str) -> bool:
    """확정 대상 파일이 지금 소스에 실재하는가. 소스 조회 실패는 「모른다」라 확정을 미룬다."""
    try:
        return any((c.entry, c.file) == (entry, file) for c in adapter.list_mappings(anime))
    except SubsSourceError:
        return False


def make_absence_confirm_digester(store: SubtitleStore):
    """`subtitle_absence_confirm` 소화기 — 어드민의 「이 회차 자막은 실제로 없다」 확정.

    매핑 교정과 나란히 ②′ 진입 전에 선행 소화한다. 이 명령이 있어야 자막이 없는 회차가 위키 산문만으로
    진행될 수 있고, 확정 전에는 잡이 서 있다 — 무자막 생성은 사람이 승인한 뒤에만 일어난다.

    큐에 없는 회차의 확정은 실패로 돌려준다: 조용히 새 확정을 만들면 오타 회차가 영구 면제로 남고,
    어드민은 자기가 본 회차가 확정된 줄 안다.

    target_key `{anime_id, source, episode_ordinal}` · correction 없음.
    """

    def _digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        target = command.target_key or {}
        anime = target.get("anime_id")
        source = target.get("source", SOURCE)
        ordinal = target.get("episode_ordinal")
        if anime is None or not isinstance(ordinal, int) or isinstance(ordinal, bool):
            return False
        return store.confirm_absence_issue(int(anime), str(source), int(ordinal))

    return _digest
