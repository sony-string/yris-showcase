"""이미 파생된 회차의 결정적 사실을 새 규칙으로 다시 만든다 — LLM 0·모델 사실 불변·같은 파일일 때만.

코드만 배포하면 파생이 끝난 회차는 다시 돌지 않는다(파생 노드의 멱등 스킵). 화자 표기 규칙·엔딩 위치에 맞춘
예고 판별 같은 결정적 규칙을 고쳐도 운영 회차의 사실은 옛 규칙 그대로 남고, 한 작품 안에서 옛 회차와 새
회차의 규칙이 섞인다. 파생을 다시 돌리면 모델을 다시 부르게 되고(비용), 모델 사실은 실행마다 답이 달라
지금 잘 서 있는 근거까지 흔든다. 그래서 이 명령은 **결정적 축만** 다시 계산한다: 같은 자막 파일을 다시
받아 회차 경계·대사 이름 스캔·화자 표기 근거를 지금 규칙으로 만들고, 모델 사실은 저장된 그대로 실어 새
버전 하나로 바꾼다. 계산은 파생 노드와 같은 함수를 쓴다(`pipeline.subtitle.derive`) — 따로 두면 재처리한
회차와 새로 파생한 회차가 같은 자막에서 다른 근거를 갖는다.

**같은 파일임을 저장된 값으로 증명할 수 있을 때만 쓴다.** 파생 기록은 파일 이름도 지문도 남기지 않는다.
그 사이 트랙 선택 규칙이 바뀌었고(릴리스 표지 순위), 트랙이 다르면 화자 표기에서 나오는 근거가 통째로
달라진다(진격거 대체 트랙은 27화부터만 화자 표기가 있다). 다른 파일로 다시 만들면 다른 자막에서 나온
사실이 조용히 옛 사실을 덮는다. 그래서 저장된 값과 하나라도 어긋나면 그 회차는 건너뛰고 사유를 보고한다:
  - 다시 받은 트랙 = 파생 기록의 트랙 = 활성 사실의 트랙(활성 트랙이 둘 이상이면 어느 쪽인지 갈리지 않는다),
  - 줄 수 = 파생 기록의 대사 줄 수(옛 파생은 파일 전체, 엔딩 뒤 구간을 잘라 넘기는 파생은 남긴 앞부분을 센다),
  - 옛 결정적 사실마다 그 표기가 그 줄에 실제로 있다(대사 스캔은 엄격 매처, 화자 표기는 줄 머리 표기),
  - 그런 사실이 하나 이상 있다(없으면 내용으로 대조할 것이 없다),
  - 모델 사실의 줄 번호가 파일 안에 있다.

건드리지 않는 것: 모델 사실의 서술·줄 번호·표기·예고 여부(표기 사후 검사를 소급하는 것은 따로 승인받을
단계라 명시 옵션으로만 연다), 다른 트랙, 등장 근거 표(재처리가 다시 쓰면 현재 출연 목록으로 통째로 교체돼
능력표 해시가 흔들린다 — 이 명령이 고치는 규칙은 등장 근거와 무관하다), 파생 상태 행(대사 줄 수가 다음
재처리의 지문이다), 이름 정책·보강 후보·뷰. 행을 지우지 않는다 — 옛 버전은 비활성으로 남아 감사에 쓰인다.

결정적 사실이 그대로면 **쓰지 않는다**. 보강 후보의 사실 참조 키에 버전 지문이 들어 있어, 내용이 같은데
버전만 바꾸면 안전 사유로 멈춘 후보의 자동 재판정 연결이 공연히 끊긴다. 같은 명령을 두 번 돌리면 두 번째는
바뀌는 회차가 없다.

**계산을 다 끝낸 뒤에 쓴다.** 회차마다 받고 쓰기를 번갈아 하면 도중에 끊겼을 때(소스·DB 예외, 프로세스
종료) 앞 회차만 쓰인 채 보고가 남지 않고, 다시 돌리면 「쓰기 전」이 이미 바뀐 뒤라 그 회차들의 이동이
보고에서 사라진다. 그래서 전 회차를 계산하고(이때 실패하면 아무것도 안 쓰인다) 명령이 보고를 먼저 남긴
다음, 바뀐 회차를 하나씩 쓴다. 쓰기 직전마다 그 작품의 잡이 대기·실행 중인지와 그 회차의 활성 버전이
계산 때 그대로인지를 다시 본다 — 계산하는 사이에 잡이 같은 회차를 다시 썼으면 그 위를 옛 계산으로 덮지
않는다.

순수 계산 + 포트(DB 무접근 구현은 어댑터 몫). 자막 원문은 전이 값이다 — 산출에는 표기와 줄 번호만 담긴다.
"""

from __future__ import annotations

import re
from collections import Counter
from dataclasses import dataclass, field, replace
from enum import Enum
from typing import TYPE_CHECKING

from adapters.subs import SubsSourceError
from gates.name_exposure import present_surfaces, surface_match_core
from orchestration.hashing import input_hash

from pipeline.subtitle.derive import (
    _bounds_detail,
    cast_of,
    episode_view,
    scan_episode_names,
    scanned_name_facts,
    speaker_name_facts,
    spoken_in,
)
from pipeline.subtitle.enums import SubtitleFactEvidence, SubtitleFactType
from pipeline.subtitle.name_fragments import NameFragments
from pipeline.subtitle.name_scan import dialogue_line, speaker_labels
from pipeline.subtitle.preview import anchors_in_preview
from pipeline.subtitle.speaker_reveal import speaker_reveals

if TYPE_CHECKING:
    from collections.abc import Callable, Iterable, Mapping, Sequence

    from pipeline.subtitle.ending import EpisodeBounds
    from pipeline.subtitle.name_scan import SpeakerLabel
    from pipeline.subtitle.ports import NameSurfacePort, SubtitleDoc, SubtitleSource
    from pipeline.subtitle.records import EpisodeDeriveRecord, NameFragmentConfirmation, SubtitleFact
    from pipeline.subtitle.store import SubtitleStore

# 버전 해시 재료 — 재처리가 만든 버전을 파생 버전과 가르고, 재처리 규칙이 바뀌면 같은 입력도 다른 버전이 된다.
RESCAN_RULE = "subtitle-rescan-1"

_MODEL = SubtitleFactEvidence.MODEL.value
_MENTION = SubtitleFactEvidence.SCAN_MENTION.value
_SPEAKER = SubtitleFactEvidence.SCAN_SPEAKER.value
# 근거 축 열이 생기기 전에 결정적 스캔이 쓰던 고정 문구 — 열이 모델로 남은 옛 스캔 행을 알아본다.
_LEGACY_MENTION = re.compile(r"^자막이 「(.+)」 표기로 이름을 부른다$")


class EpisodeStatus(str, Enum):
    """회차 재처리 결과 — 결정적 사실이 바뀌었나·그대로인가·같은 파일을 증명하지 못해 건너뛰었나."""

    CHANGED = "changed"
    UNCHANGED = "unchanged"
    SKIPPED = "skipped"


class SkipReason(str, Enum):
    """건너뛴 사유(닫힌 어휘) — 값은 보고 JSON의 키이고 설명은 `SKIP_DESCRIPTIONS`."""

    NO_RECORD = "no_record"
    NOT_DERIVED = "not_derived"
    LINE_COUNT_UNRECORDED = "line_count_unrecorded"
    NO_FACTS = "no_facts"
    MULTI_TRACK = "multi_track"
    MIXED_VERSIONS = "mixed_versions"
    SOURCE_ABSENT = "source_absent"
    SOURCE_ERROR = "source_error"
    TRACK_MISMATCH = "track_mismatch"
    LINE_COUNT_MISMATCH = "line_count_mismatch"
    ANCHOR_MISMATCH = "anchor_mismatch"
    UNPROVABLE = "unprovable"
    MODEL_ANCHOR_OUT_OF_RANGE = "model_anchor_out_of_range"


SKIP_DESCRIPTIONS: dict[SkipReason, str] = {
    SkipReason.NO_RECORD: "파생 기록이 없다",
    SkipReason.NOT_DERIVED: "파생 상태가 정상이 아니다(무자막 폴백·격리)",
    SkipReason.LINE_COUNT_UNRECORDED: "파생 기록에 대사 줄 수가 없다(줄 수를 남기기 전의 파생 — 지문이 없다)",
    SkipReason.NO_FACTS: "활성 사실이 없다",
    SkipReason.MULTI_TRACK: "활성 트랙이 둘 이상이다",
    SkipReason.MIXED_VERSIONS: "활성 사실의 버전이 둘 이상이다",
    SkipReason.SOURCE_ABSENT: "자막을 다시 받지 못했다(소스에 그 회차 파일이 없다)",
    SkipReason.SOURCE_ERROR: "자막 조회가 실패했다",
    SkipReason.TRACK_MISMATCH: "다시 받은 트랙이 파생 기록과 다르다",
    SkipReason.LINE_COUNT_MISMATCH: "줄 수가 파생 기록과 다르다",
    SkipReason.ANCHOR_MISMATCH: "옛 결정적 사실의 표기가 그 줄에 없다",
    SkipReason.UNPROVABLE: "내용으로 대조할 결정적 사실이 없다",
    SkipReason.MODEL_ANCHOR_OUT_OF_RANGE: "모델 사실의 줄 번호가 파일 밖이다",
}


@dataclass(frozen=True)
class RescanOptions:
    """재처리 선택지 — 기본은 규칙 변경분만 다시 만드는 쪽이다.

    `frozen_universe`(기본 켜짐): 대사 스캔 표기 우주를 옛 결정적 사실의 표기로 묶는다. 표기 우주는 이름
    정책 행이 늘면서 커졌기 때문에, 지금 우주로 훑으면 규칙 변경과 무관하게 새로 잡히는 대사 근거가 섞인다.
    그 근거 자체는 대사에서 실제로 불린 이름이라 틀린 것은 아니지만, 이름 공개를 앞당기는 방향이고 다음
    잡이 반영하면 단조 병합 때문에 되돌릴 수 없다 — 그래서 기본은 묶어 두고, 넣으려면 명시해서 끈다(보고는
    그 근거를 「우주 확대」로 따로 표시한다).

    `strip_label_only_model_surfaces`: 모델 이름 공개 사실 가운데 표기가 인용 줄의 대사 부분에 없는 것의
    표기를 비운다(서술은 남는다) — 새 파생이 하는 사후 검사를 옛 모델 사실에 소급하는 것이다. 모델 사실을
    바꾸는 유일한 경로라 따로 승인받은 뒤에만 켠다. 꺼져 있어도 해당 건수는 보고한다.
    """

    frozen_universe: bool = True
    strip_label_only_model_surfaces: bool = False


@dataclass(frozen=True)
class FactRow:
    """결정적 사실 한 건의 보고 표현 — 표기·근거 축·줄 번호·예고 여부(원문 없음).

    `growth`는 대사 스캔 추가분에만 선다: 옛 사실 어디에도 없던 표기가 대사 스캔으로 새로 잡혔다는 뜻이고,
    파생 당시보다 표기 우주가 커진 몫이다(규칙 변경분이 아니다). 화자 표기 근거는 출연 목록에서 나오므로
    표기 우주와 무관하다. `fragment`는 이름 조각 스캔이 낸 추가분이다 — 조각도 출연 목록에서 계산하는 규칙
    변경분이라 `growth`가 서지 않는다.
    """

    surface: str
    evidence: str
    lines: tuple[int, ...]
    preview: bool
    growth: bool = False
    fragment: bool = False


@dataclass(frozen=True)
class ModelNotes:
    """모델 사실에 대한 관찰 — 이 명령은 모델 사실을 바꾸지 않으므로(옵션 제외) 건수만 남긴다.

    `label_only`: 표기가 인용 줄의 대사 부분에 이름으로 없는 이름 공개 사실(화자 표기에만 이름이 있거나,
    가타카나 한 낱말 표기가 더 긴 말의 일부로만 쓰였다 — `spoken_in`).
    `label_only_stripped`: 그중 이번 실행이 표기를 비운 수(옵션을 켰을 때만 0이 아니다).
    `preview_drift`: 저장된 예고 여부가 지금 경계로 다시 판정한 값과 다른 사실.
    `outside_view`: 엔딩 뒤 구간에 줄 번호가 걸린 사실 — 새 파생이라면 그 줄을 모델이 보지 않아 생기지
    않았을 사실이다(남길지는 따로 정할 일이라 세기만 한다).
    """

    kept: int = 0
    label_only: int = 0
    label_only_stripped: int = 0
    preview_drift: int = 0
    outside_view: int = 0


@dataclass(frozen=True)
class EpisodeRescan:
    """회차 하나의 재처리 결과. `old_facts`·`new_facts`는 작품 단위 영향 계산용이고 보고에는 싣지 않는다."""

    anime_id: int
    episode: int
    status: EpisodeStatus
    reason: SkipReason | None = None
    detail: str = ""
    track: str | None = None
    file_label: str = ""
    old_version: str = ""
    new_version: str = ""
    line_count_basis: str = ""  # 대사 줄 수가 맞은 기준 — "full"(파일 전체) | "body"(엔딩 뒤를 뺀 앞부분)
    verified_anchors: int = 0
    bounds: dict[str, int | bool | str | None] | None = None
    added: tuple[FactRow, ...] = ()
    removed: tuple[FactRow, ...] = ()
    model: ModelNotes = field(default_factory=ModelNotes)
    old_facts: tuple[SubtitleFact, ...] = ()
    new_facts: tuple[SubtitleFact, ...] = ()
    # 이 회차가 확인해 준 이름 조각(다시 받은 파일에서 계산)과, 저장된 확인과 다른가 — 사실이 그대로여도
    # 확인만 바뀔 수 있다(뒤 회차의 조각 스캔이 이 확인을 읽는다).
    confirmations: tuple[NameFragmentConfirmation, ...] = ()
    confirmations_changed: bool = False


def rescan_episode(
    anime: int,
    ordinal: int,
    *,
    store: SubtitleStore,
    source: SubtitleSource,
    names: NameSurfacePort | None,
    options: RescanOptions | None = None,
    earlier: Sequence[NameFragmentConfirmation] | None = None,
) -> EpisodeRescan:
    """회차 하나를 다시 계산한다(쓰지 않는다 — 쓰기는 `write_rescan`).

    `earlier`는 앞 회차들이 확인해 준 이름 조각이다. 주지 않으면 저장된 확인을 읽는다 — 여러 회차를 차례로
    돌 때는 `rescan_episodes`가 앞 회차에서 방금 계산한 확인을 넘긴다.
    """
    stored = list(store.name_fragments(anime))
    if earlier is None:
        earlier = [item for item in stored if item.episode_ordinal < ordinal]
    return _rescan_one(anime, ordinal, store, source, names, options or RescanOptions(), earlier, stored)


def _rescan_one(
    anime: int,
    ordinal: int,
    store: SubtitleStore,
    source: SubtitleSource,
    names: NameSurfacePort | None,
    options: RescanOptions,
    earlier: Sequence[NameFragmentConfirmation],
    stored: Sequence[NameFragmentConfirmation],
) -> EpisodeRescan:
    cast = cast_of(names, anime)
    proven = _prove_same_file(anime, ordinal, store, source, NameFragments(cast).spoken)
    if isinstance(proven, EpisodeRescan):
        return proven

    kept_model, notes = _carry_model_facts(proven, options)
    universe = _scan_universe(anime, names, proven.deterministic, frozen=options.frozen_universe)
    preview_start = proven.bounds.preview_start
    lines = proven.view.lines
    scan = scan_episode_names(anime, ordinal, lines, universe, cast, earlier)
    sightings = scan.sightings
    speakers = speaker_reveals(lines, cast, cutoff=preview_start)
    track = proven.track
    scanned = scanned_name_facts(anime, ordinal, track, sightings, kept_model, "", preview_start)
    speaker = speaker_name_facts(
        anime, ordinal, track, speakers, [*kept_model, *scanned], "", preview_start
    )
    fresh = (*scanned, *speaker)

    old_counts = Counter(map(_row_key, proven.deterministic))
    new_counts = Counter(map(_row_key, fresh))
    known = {_match_key(fact.name_surface) for fact in proven.active if fact.name_surface}
    added = tuple(
        _fact_row(
            fact,
            growth=(
                fact.evidence == _MENTION
                and _match_key(fact.name_surface) not in known
                and fact.name_surface not in scan.fragment_surfaces
            ),
            fragment=fact.evidence == _MENTION and fact.name_surface in scan.fragment_surfaces,
        )
        for fact in fresh
        if (new_counts - old_counts)[_row_key(fact)]
    )
    removed = tuple(
        _fact_row(fact)
        for fact in proven.deterministic
        if (old_counts - new_counts)[_row_key(fact)]
    )
    result = EpisodeRescan(
        anime_id=anime,
        episode=ordinal,
        status=EpisodeStatus.UNCHANGED,
        track=track,
        file_label=proven.label,
        old_version=proven.old_version,
        line_count_basis=proven.basis,
        verified_anchors=sum(len(fact.line_anchors) for fact in proven.deterministic),
        bounds=_bounds_detail(proven.bounds),
        model=notes,
        old_facts=proven.active,
        new_facts=proven.active,
        confirmations=scan.confirmations,
        confirmations_changed=_pairs(scan.confirmations)
        != _pairs(item for item in stored if item.episode_ordinal == ordinal),
    )
    if not (added or removed or notes.label_only_stripped):
        return result
    batch = (*kept_model, *fresh)
    new_version = _version(proven.old_version, ordinal, track, batch, proven.bounds)
    return replace(
        result,
        status=EpisodeStatus.CHANGED,
        new_version=new_version,
        added=added,
        removed=removed,
        new_facts=tuple(replace(fact, version_hash=new_version, is_active=True) for fact in batch),
    )


def write_rescan(store: SubtitleStore, result: EpisodeRescan) -> bool:
    """바뀐 회차만 새 버전으로 쓴다(그 트랙의 옛 버전은 같은 쓰기 안에서 비활성으로 남는다). 반환 = 썼나.

    이름 조각 확인이 바뀌었으면 그 회차의 확인도 통째로 바꾼다(사실이 그대로여도 — 반환은 사실 쓰기만 본다).
    """
    if result.status is EpisodeStatus.SKIPPED or result.track is None:
        return False
    if result.confirmations_changed:
        store.put_name_fragments(result.anime_id, result.episode, list(result.confirmations))
    if result.status is not EpisodeStatus.CHANGED:
        return False
    store.put_facts(
        result.anime_id, result.episode, result.track, list(result.new_facts), result.new_version
    )
    return True


def rescan_episodes(
    anime: int,
    episodes: Iterable[int],
    *,
    store: SubtitleStore,
    source: SubtitleSource,
    names: NameSurfacePort | None,
    options: RescanOptions | None = None,
    write: bool = False,
) -> list[EpisodeRescan]:
    """회차들을 차례로 다시 계산한다 — `write`면 전 회차 계산이 끝난 뒤 바뀐 회차를 차례로 쓴다.

    계산 도중 예외로 끊기면 아무것도 쓰이지 않는다. 명령은 `write` 없이 계산하고 보고를 남긴 뒤
    `write_rescans`로 쓴다.
    """
    options = options or RescanOptions()
    stored = list(store.name_fragments(anime))
    # 앞 회차 확인은 이번에 다시 계산한 회차면 그 계산을, 아니면(건너뜀·범위 밖) 저장된 확인을 쓴다.
    computed: dict[int, tuple[NameFragmentConfirmation, ...]] = {}
    results: list[EpisodeRescan] = []
    for ordinal in episodes:
        earlier = [
            item for item in stored if item.episode_ordinal < ordinal and item.episode_ordinal not in computed
        ]
        earlier += [item for episode, rows in computed.items() if episode < ordinal for item in rows]
        result = _rescan_one(anime, ordinal, store, source, names, options, earlier, stored)
        if result.status is not EpisodeStatus.SKIPPED:
            computed[ordinal] = result.confirmations
        results.append(result)
    if write:
        write_rescans(store, results)
    return results


@dataclass(frozen=True)
class WriteOutcome:
    """쓰기 결과 — 쓴 회차, 계산 뒤 활성 버전이 바뀌어 건너뛴 회차, 멈춘 회차(그 회차부터 안 씀).

    멈춘 까닭은 둘이다: 그 작품의 잡이 대기·실행 중이 됐거나(`stale_blocker`가 None), 계산 뒤 다른 쓰기가 바꾼
    앞 회차(`stale_blocker`)의 이름 조각 확인이 계산 때와 달라졌다 — 뒤 회차는 계산 때의 확인을 읽고 계산했다.
    """

    written: tuple[int, ...] = ()
    stale: tuple[int, ...] = ()
    stopped_at: int | None = None
    confirmed: tuple[int, ...] = ()  # 이름 조각 확인을 바꿔 쓴 회차(사실 쓰기와 별개로 센다)
    stale_blocker: int | None = None


def write_rescans(
    store: SubtitleStore,
    results: Sequence[EpisodeRescan],
    *,
    proceed: Callable[[], bool] | None = None,
    on_written: Callable[[EpisodeRescan], None] | None = None,
) -> WriteOutcome:
    """바뀐 회차를 차례로 쓴다(회차 하나가 한 트랜잭션) — 쓰기 직전마다 두 가지를 다시 본다.

    `proceed`가 거짓이면(그 작품의 잡이 대기·실행 중) 그 회차부터 멈춘다. 잡이 반쯤 바뀐 사실 집합을 읽지
    않게 하는 것이고, 남은 회차는 다시 실행하면 그대로 다시 계산된다. 그 회차·트랙의 활성 버전이 계산 때와
    다르면 쓰지 않는다 — 계산하는 사이에 다른 쓰기(잡의 격리 재시도 등)가 그 회차를 바꾼 것이라, 옛 계산으로
    덮으면 그 쓰기가 사라진다. 그 회차에 지금 저장된 이름 조각 확인이 계산 때 확인과 다르면 뒤 회차도 쓰지
    않고 멈춘다 — 뒤 회차는 계산 때 확인을 읽고 조각 사실을 만들었으므로, 쓰면 저장된 확인과 어긋난 사실이
    남는다. `on_written`은 쓴 회차마다 불린다(명령이 진행을 그때그때 남긴다).
    """
    written: list[int] = []
    stale: list[int] = []
    confirmed: list[int] = []
    blocker: int | None = None
    for result in results:
        changed = result.status is EpisodeStatus.CHANGED
        if not (changed or result.confirmations_changed) or result.track is None:
            continue
        if blocker is not None or (proceed is not None and not proceed()):
            return WriteOutcome(
                written=tuple(written),
                stale=tuple(stale),
                stopped_at=result.episode,
                confirmed=tuple(confirmed),
                stale_blocker=blocker,
            )
        if _active_version(store, result) != result.old_version:
            # 그사이 다른 쓰기가 이 회차를 바꿨다 — 그 쓰기가 남긴 조각 확인도 옛 계산으로 덮지 않는다.
            stale.append(result.episode)
            stored = (c for c in store.name_fragments(result.anime_id) if c.episode_ordinal == result.episode)
            if _pairs(stored) != _pairs(result.confirmations):
                blocker = result.episode
            continue
        wrote = write_rescan(store, result)
        if result.confirmations_changed:
            confirmed.append(result.episode)
        if wrote:
            written.append(result.episode)
            if on_written is not None:
                on_written(result)
    return WriteOutcome(written=tuple(written), stale=tuple(stale), confirmed=tuple(confirmed))


def _active_version(store: SubtitleStore, result: EpisodeRescan) -> str | None:
    """그 회차·트랙의 지금 활성 버전 — 하나가 아니면 None(계산 때 증명한 상태가 아니다)."""
    versions = {
        fact.version_hash
        for fact in store.active_facts(result.anime_id, result.episode)
        if fact.track == result.track
    }
    return next(iter(versions)) if len(versions) == 1 else None


# ── 내부 ──────────────────────────────────────────────────────────────
@dataclass(frozen=True)
class _Proven:
    """같은 파일임이 증명된 회차의 재료 — 다시 받은 자막·경계·옛 사실의 두 갈래."""

    track: str
    old_version: str
    label: str
    doc: SubtitleDoc
    view: SubtitleDoc
    bounds: EpisodeBounds
    basis: str
    active: tuple[SubtitleFact, ...]
    deterministic: tuple[SubtitleFact, ...]
    model: tuple[SubtitleFact, ...]


def _prove_same_file(
    anime: int,
    ordinal: int,
    store: SubtitleStore,
    source: SubtitleSource,
    fragment_spoken: Callable[[str, str], bool],
) -> _Proven | EpisodeRescan:
    """저장된 값으로 같은 파일임을 증명한다 — 못 하면 건너뛴 결과(사유 포함)를 돌려준다.

    `fragment_spoken`은 이름 조각 사실의 앵커 확인이다(출연 목록으로 계산한 조각 스캔의 판정 — 전체명 안에서
    불린 조각까지 받는다).
    """
    record = store.episode_derive(anime, ordinal)
    if record is None:
        return _skipped(anime, ordinal, SkipReason.NO_RECORD)
    if record.status != "ok" or record.isolated:
        return _skipped(anime, ordinal, SkipReason.NOT_DERIVED, record.status)
    if record.dialogue_line_count <= 0:
        # 줄 수를 기록하기 전에 파생된 회차는 같은 파일 증명의 첫 지문이 없다 — 줄 수 불일치와 갈라 세야
        # 운영에서 이 이유로 못 도는 회차가 몇인지 dry-run이 바로 보인다.
        return _skipped(anime, ordinal, SkipReason.LINE_COUNT_UNRECORDED, track=record.track)
    active = tuple(store.active_facts(anime, ordinal))
    if not active:
        return _skipped(anime, ordinal, SkipReason.NO_FACTS, track=record.track)
    tracks = sorted({fact.track for fact in active})
    if len(tracks) > 1:
        return _skipped(anime, ordinal, SkipReason.MULTI_TRACK, ",".join(tracks))
    track = tracks[0]
    versions = sorted({fact.version_hash for fact in active})
    if len(versions) > 1:
        return _skipped(anime, ordinal, SkipReason.MIXED_VERSIONS, track=track)
    old_version = versions[0]

    try:
        fetched = _fetch(source, anime, ordinal)
    except SubsSourceError:
        return _skipped(anime, ordinal, SkipReason.SOURCE_ERROR, track=track, old_version=old_version)
    if fetched is None:
        return _skipped(anime, ordinal, SkipReason.SOURCE_ABSENT, track=track, old_version=old_version)
    doc, label = fetched

    def skip(reason: SkipReason, detail: str = "") -> EpisodeRescan:
        return _skipped(
            anime, ordinal, reason, detail, track=track, file_label=label, old_version=old_version
        )

    if doc.track != track or record.track != track:
        return skip(SkipReason.TRACK_MISMATCH, f"기록 {record.track} · 다시 받음 {doc.track}")
    bounds, view = episode_view(doc)
    basis = _line_count_basis(record, doc, view)
    if not basis:
        return skip(
            SkipReason.LINE_COUNT_MISMATCH, f"기록 {record.dialogue_line_count} · 파일 {len(doc.lines)}"
        )
    deterministic = tuple(fact for fact in active if _is_deterministic(fact))
    model = tuple(fact for fact in active if not _is_deterministic(fact))
    labels = dict(speaker_labels(doc.lines))
    mismatched = [
        fact for fact in deterministic if not _anchored(fact, doc.lines, labels, fragment_spoken)
    ]
    if mismatched:
        return skip(
            SkipReason.ANCHOR_MISMATCH,
            ", ".join(f"{f.name_surface}@{list(f.line_anchors)}" for f in mismatched[:5]),
        )
    if not deterministic:
        return skip(SkipReason.UNPROVABLE)
    if any(anchor > len(doc.lines) for fact in model for anchor in fact.line_anchors):
        return skip(SkipReason.MODEL_ANCHOR_OUT_OF_RANGE)
    return _Proven(
        track=track,
        old_version=old_version,
        label=label,
        doc=doc,
        view=view,
        bounds=bounds,
        basis=basis,
        active=active,
        deterministic=deterministic,
        model=model,
    )


def _skipped(
    anime: int,
    ordinal: int,
    reason: SkipReason,
    detail: str = "",
    *,
    track: str | None = None,
    file_label: str = "",
    old_version: str = "",
) -> EpisodeRescan:
    return EpisodeRescan(
        anime_id=anime,
        episode=ordinal,
        status=EpisodeStatus.SKIPPED,
        reason=reason,
        detail=detail,
        track=track,
        file_label=file_label,
        old_version=old_version,
    )


def _fetch(source: SubtitleSource, anime: int, ordinal: int) -> tuple[SubtitleDoc, str] | None:
    """자막과 파일 이름 — 이름을 주는 어댑터가 아니면 이름 없이(보고에 빈 값)."""
    labeled = getattr(source, "fetch_subtitle_labeled", None)
    if labeled is not None:
        return labeled(anime, ordinal)
    doc = source.fetch_subtitle(anime, ordinal)
    return None if doc is None else (doc, "")


def _line_count_basis(record: EpisodeDeriveRecord, doc: SubtitleDoc, view: SubtitleDoc) -> str:
    """기록된 대사 줄 수가 무엇과 맞나 — 파일 전체("full")·엔딩 뒤를 뺀 앞부분("body")·어긋남("")."""
    count = record.dialogue_line_count
    if count <= 0:
        return ""
    if count == len(doc.lines):
        return "full"
    if count == len(view.lines):
        return "body"
    return ""


def _is_deterministic(fact: SubtitleFact) -> bool:
    """결정적 축의 사실인가 — 근거 축 열로 가르고, 열이 모델로 남은 옛 스캔 행은 고정 문구로 알아본다.

    열을 더한 마이그레이션이 옛 행을 표시했지만, 그 뒤에 옛 코드가 쓴 행은 기본값(모델)으로 들어간다.
    문구로 한 번 더 보지 않으면 그 행이 모델 사실로 남아 옛 규칙의 근거가 그대로 실려 간다.
    """
    if fact.evidence in (_MENTION, _SPEAKER):
        return True
    if fact.evidence != _MODEL or fact.fact_type != SubtitleFactType.NAME_REVEAL.value:
        return False
    match = _LEGACY_MENTION.match(fact.content)
    return match is not None and bool(fact.name_surface) and match.group(1) == fact.name_surface


def _anchored(
    fact: SubtitleFact,
    lines: Sequence[str],
    labels: Mapping[int, SpeakerLabel],
    fragment_spoken: Callable[[str, str], bool],
) -> bool:
    """옛 결정적 사실의 표기가 그 줄에 실제로 있나 — 같은 파일 증명의 내용 축.

    대사 스캔 사실은 옛 규칙이 화자 표기가 붙은 줄을 통째로 훑었으므로 줄 전체나 표기를 뗀 대사 어느
    쪽에서든 엄격 매처로 잡히면 된다(이름 조각 사실은 조각 스캔의 판정으로도 본다). 화자 표기 근거는
    줄마다 그 줄의 화자 표기(`labels` — 두 줄로 끊긴 표기는 앞 줄 번호)가 그 표기여야 한다.
    """
    if not fact.line_anchors:
        return False
    for anchor in fact.line_anchors:
        if not 1 <= anchor <= len(lines):
            return False
        line = lines[anchor - 1]
        if fact.evidence == _SPEAKER:
            label = labels.get(anchor)
            if label is None or _match_key(label.name) != _match_key(fact.name_surface):
                return False
        elif not (
            present_surfaces(line, [fact.name_surface], strict=True)
            or present_surfaces(dialogue_line(lines, anchor), [fact.name_surface], strict=True)
            or fragment_spoken(dialogue_line(lines, anchor), fact.name_surface)
        ):
            return False
    return True


def _carry_model_facts(
    proven: _Proven, options: RescanOptions
) -> tuple[tuple[SubtitleFact, ...], ModelNotes]:
    """모델 사실을 그대로 싣는다 — 옵션이 켜졌을 때만 화자 표기에만 이름이 있는 사실의 표기를 비운다.

    사후 검사의 대상 줄은 파일 전체다 — 물음은 「인용 줄의 대사 부분에 그 표기가 있나」 하나다.
    """
    carried: list[SubtitleFact] = []
    label_only = stripped = 0
    for fact in proven.model:
        surface = fact.name_surface
        kept = fact
        if fact.fact_type == SubtitleFactType.NAME_REVEAL.value and surface and not spoken_in(
            surface, fact.line_anchors, proven.doc.lines
        ):
            label_only += 1
            if options.strip_label_only_model_surfaces:
                kept = replace(fact, name_surface="", name_lang="")
                stripped += 1
        carried.append(kept)
    body, preview_start = len(proven.view.lines), proven.bounds.preview_start
    notes = ModelNotes(
        kept=len(carried),
        label_only=label_only,
        label_only_stripped=stripped,
        preview_drift=sum(
            1
            for fact in proven.model
            if fact.is_preview != anchors_in_preview(fact.line_anchors, preview_start)
        ),
        outside_view=sum(
            1 for fact in proven.model if any(anchor > body for anchor in fact.line_anchors)
        ),
    )
    return tuple(carried), notes


def _scan_universe(
    anime: int,
    names: NameSurfacePort | None,
    deterministic: Sequence[SubtitleFact],
    *,
    frozen: bool,
) -> list[str]:
    """대사 스캔 표기 우주 — 기본은 옛 대사 스캔 표기만, 옵션을 끄면 지금 우주 ∪ 옛 표기.

    옛 표기를 늘 더하는 이유: 지금 우주에서 빠진 표기의 근거가 재처리 때문에 사라지면 규칙 변경과 무관한
    손실이 섞인다.
    """
    previous = [fact.name_surface for fact in deterministic if fact.evidence != _SPEAKER]
    if frozen:
        return previous
    current = names.known_name_surfaces(anime) if names is not None else []
    return [*current, *previous]


def _match_key(surface: str) -> str:
    return surface_match_core(surface)[1]


def _row_key(fact: SubtitleFact) -> tuple[object, ...]:
    """결정적 사실의 비교 키 — 근거 축·표기·서술·언어 태그·줄 번호·예고 여부(버전 지문은 뺀다)."""
    return (
        fact.evidence,
        fact.name_surface,
        fact.content,
        fact.name_lang,
        tuple(fact.line_anchors),
        fact.is_preview,
    )


def _fact_row(fact: SubtitleFact, *, growth: bool = False, fragment: bool = False) -> FactRow:
    evidence = _MENTION if fact.evidence == _MODEL else fact.evidence
    return FactRow(
        surface=fact.name_surface,
        evidence=evidence,
        lines=tuple(fact.line_anchors),
        preview=fact.is_preview,
        growth=growth,
        fragment=fragment,
    )


def _pairs(items: Iterable[NameFragmentConfirmation]) -> set[tuple[str, str]]:
    return {(item.surface, item.entity_ref) for item in items}


def _version(
    old_version: str,
    ordinal: int,
    track: str,
    batch: Sequence[SubtitleFact],
    bounds: EpisodeBounds,
) -> str:
    """새 버전 지문 — 옛 버전·재처리 규칙·새 배치 내용·회차 경계(같은 입력이면 같은 지문)."""
    return input_hash(
        {
            "rescan_of": old_version,
            "rule": RESCAN_RULE,
            "n": ordinal,
            "track": track,
            "facts": [
                (
                    fact.fact_type,
                    fact.content,
                    fact.name_surface,
                    list(fact.line_anchors),
                    fact.is_preview,
                    fact.evidence,
                )
                for fact in batch
            ],
            "bounds": _bounds_detail(bounds),
        }
    )
