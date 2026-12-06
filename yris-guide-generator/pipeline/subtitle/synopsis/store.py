"""자막 줄거리 저장소 — 레코드(판·문장·이름표)와 `SynopsisStore` 포트(0191 두 표).

한 회차의 줄거리는 시도마다 새 판(version)으로 쌓이고, accepted 판 하나가 활성(지금 읽는 판)이 된다.
활성 판은 고정이다 — 프롬프트·규칙이 바뀌어도 다시 만들지 않는다. 그 회차의 delta가 그 판에서 나오므로,
판이 조용히 바뀌면 delta와 근거가 갈린다. 재생성은 새 판 + 활성 전환으로만 한다(추가 전용). 받아들인 판을
거둘 길은 사람의 철회 명령(`retract-synopsis` — 활성만 내리고 판은 남긴다) 하나다.

원문 비저장 규율은 레코드 생성 지점에서 강제한다: 문장·검증 사유에 가나·한자가 16자 이상 이어지면
거부한다(15자 이하는 이름·낱말 수준이다). 버린 문장도 남기므로 — 원문 대사를 옮겨 적어 버려진 문장이
그대로 적재되면 그게 원문 저장이다. 호출측(노드)이 `scrub_long_japanese`로 먼저 잘라 낸다.

이름표 원어 표기는 이 검사를 받지 않는다. 값이 출연 목록 원어명(이나 그 조각)에서만 오므로 대사 원문이
들어올 길이 없고, 가운뎃점·장음까지 세는 연속 판정은 서양식 전체명(「サウロス・ボレアス・グレイラット」
16자)을 원문으로 오인한다 — 그 회차부터 줄거리가 전부 예외로 격리된다.
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass, field
from datetime import datetime
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from llm.prompts_synopsis import LONG_JAPANESE_RUN, VERDICT_SUPPORTED, VERDICT_UNSUPPORTED

from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE
from pipeline.subtitle.ending import ENDING_FROM_LINES, ENDING_FROM_TIMING

if TYPE_CHECKING:
    from pipeline.collect.plot_basis import PlotBasisDecision
from pipeline.subtitle.enums import TrackProvenance

# ── 어휘(0191 CHECK와 같은 집합 — 갈리면 테스트가 잡는다) ─────────────────
STATUS_ACCEPTED = "accepted"
STATUS_ISOLATED = "isolated"
STATUSES = (STATUS_ACCEPTED, STATUS_ISOLATED)

ISOLATION_SUBTITLE_MISSING = "subtitle_missing"  # 자막 원천 회차인데 자막 파일이 없다
ISOLATION_SUBTITLE_FETCH_FAILED = "subtitle_fetch_failed"  # 자막 조회 에러(일시적 — 다음 잡이 다시 집는다)
ISOLATION_SYNOPSIS_CALL_FAILED = "synopsis_call_failed"  # 줄거리 콜 파싱·전송 실패가 재호출 뒤에도 남음
ISOLATION_VERIFIER_UNAVAILABLE = "verifier_unavailable"  # 검증 콜 실패 — 검증 안 된 서술은 저장 안 함
ISOLATION_TOO_FEW_SENTENCES = "too_few_sentences"  # 재작성·폐기 뒤 남은 문장이 최소 미만
ISOLATION_REASONS = (
    ISOLATION_SUBTITLE_MISSING,
    ISOLATION_SUBTITLE_FETCH_FAILED,
    ISOLATION_SYNOPSIS_CALL_FAILED,
    ISOLATION_VERIFIER_UNAVAILABLE,
    ISOLATION_TOO_FEW_SENTENCES,
)

SENTENCE_ACCEPTED = "accepted"
SENTENCE_DROPPED = "dropped"
SENTENCE_STATES = (SENTENCE_ACCEPTED, SENTENCE_DROPPED)

VERDICTS = (VERDICT_SUPPORTED, VERDICT_UNSUPPORTED)

# 이름표 행이 들어온 경로 — 대사에서 불림·화자 표기 근거·대사에서 불린 비스포일러 별칭.
NAME_SOURCE_SPOKEN = "spoken"
NAME_SOURCE_LABEL = "label"
NAME_SOURCE_ALIAS = "alias"
NAME_SOURCES = (NAME_SOURCE_SPOKEN, NAME_SOURCE_LABEL, NAME_SOURCE_ALIAS)

TRACKS = tuple(track.value for track in TrackProvenance)
ENDING_SOURCES = (ENDING_FROM_LINES, ENDING_FROM_TIMING)


def scrub_long_japanese(text: str | None) -> str:
    """가나·한자 16자 이상 연속을 「[…]」로 바꾼다 — 저장 전에 호출측이 거치는 정리(원문 조각 차단)."""
    return LONG_JAPANESE_RUN.sub("[…]", text or "")


def _reject_raw(value: str | None, what: str) -> None:
    if value and LONG_JAPANESE_RUN.search(value):
        raise ValueError(f"{what}에 가나·한자 16자 이상 연속 — 원문 조각은 저장하지 않는다")


def _positive_lines(lines: tuple[int, ...], what: str) -> None:
    for n in lines:
        if isinstance(n, bool) or not isinstance(n, int) or n < 1:
            raise ValueError(f"{what}: 자막 줄 번호는 1 이상 정수다 — {n!r}")


@dataclass(frozen=True)
class SynopsisSentence:
    """판 안 문장 하나 — 영어 파생 서술·근거 줄·상태·결함 코드·검증 판정.

    accepted 문장은 근거 줄이 있고 독립 검증을 통과했으며(판정 supported) 남은 결함이 없다. 검증 안 된
    서술은 읽는 쪽(추출·이름 근거)에 나가지 않는다는 규칙을 레코드가 지킨다.
    """

    seq: int
    text: str
    line_anchors: tuple[int, ...]
    state: str
    rewritten: bool = False
    defects: tuple[str, ...] = ()
    verdict: str | None = None
    verifier_reason: str | None = None

    def __post_init__(self) -> None:
        if self.seq < 1:
            raise ValueError(f"문장 순번은 1부터다: {self.seq}")
        if self.state not in SENTENCE_STATES:
            raise ValueError(f"문장 상태 어휘 밖: {self.state!r}")
        if self.verdict is not None and self.verdict not in VERDICTS:
            raise ValueError(f"검증 판정 어휘 밖: {self.verdict!r}")
        _positive_lines(self.line_anchors, "문장 근거 줄")
        _reject_raw(self.text, "문장")
        _reject_raw(self.verifier_reason, "검증 사유")
        if self.state == SENTENCE_ACCEPTED:
            if not self.text.strip() or not self.line_anchors:
                raise ValueError("accepted 문장은 본문과 근거 줄이 있다")
            if self.verdict != VERDICT_SUPPORTED:
                raise ValueError("accepted 문장은 독립 검증을 통과했다(판정 supported)")
            if self.defects:
                raise ValueError(f"accepted 문장에 남은 결함: {self.defects}")


@dataclass(frozen=True)
class NameTableEntry:
    """이름표 행 하나 — 이름 표기만(영문·원어 표기·그 표기가 처음 불린 회차·들어온 경로·인물 참조)."""

    english: str
    japanese: str
    first_episode: int
    source: str
    entity_ref: str | None = None

    def __post_init__(self) -> None:
        if not self.english.strip() or not self.japanese.strip():
            raise ValueError("이름표 행은 영문과 원어 표기가 다 있다")
        if self.source not in NAME_SOURCES:
            raise ValueError(f"이름표 출처 어휘 밖: {self.source!r}")
        if self.first_episode < 1:
            raise ValueError(f"첫 회차는 1 이상이다: {self.first_episode}")

    def as_json(self) -> dict[str, Any]:
        return {
            "english": self.english,
            "japanese": self.japanese,
            "first_episode": self.first_episode,
            "source": self.source,
            "entity_ref": self.entity_ref,
        }

    @classmethod
    def from_json(cls, raw: Mapping[str, Any]) -> NameTableEntry:
        return cls(
            english=str(raw["english"]),
            japanese=str(raw["japanese"]),
            first_episode=int(raw["first_episode"]),
            source=str(raw["source"]),
            entity_ref=(str(raw["entity_ref"]) if raw.get("entity_ref") else None),
        )


@dataclass(frozen=True)
class SynopsisRecord:
    """줄거리 판 하나 — 입력 성분 요약·모델/문면/규칙 버전·문장들(0191 `subtitle_synopsis` 1행 + 문장 행).

    `version`·`attempt_count`·`is_active`·`created_at`은 저장소가 정한다(넣을 때 값은 무시된다).
    """

    anime_id: int
    episode_ordinal: int
    status: str
    input_hash: str
    model: str
    prompt_version: str
    rewrite_prompt_version: str
    verifier_model: str
    verifier_prompt_version: str
    rule_version: str
    isolation_reason: str | None = None
    track: str | None = None
    subtitle_digest: str | None = None
    line_count: int = 0
    cut_line: int | None = None
    ending_source: str | None = None
    preview_start: int | None = None
    recap_lines: tuple[int, ...] = ()
    opaque_speakers: int = 0
    name_table: tuple[NameTableEntry, ...] = ()
    overview_digest: str | None = None
    basis_decided_at: datetime | None = None
    rewrite_rounds: int = 0
    stats: Mapping[str, Any] = field(default_factory=dict)
    generated_trace_id: str | None = None
    sentences: tuple[SynopsisSentence, ...] = ()
    # ── 저장소가 정하는 값 ──
    version: int = 0
    attempt_count: int = 1
    is_active: bool = False
    created_at: datetime | None = None

    def __post_init__(self) -> None:
        if self.status not in STATUSES:
            raise ValueError(f"판 상태 어휘 밖: {self.status!r}")
        if (self.status == STATUS_ISOLATED) != (self.isolation_reason is not None):
            raise ValueError(f"격리 ⇔ 사유 짝 위반: {self.status}/{self.isolation_reason}")
        if self.isolation_reason is not None and self.isolation_reason not in ISOLATION_REASONS:
            raise ValueError(f"격리 사유 어휘 밖: {self.isolation_reason!r}")
        if self.is_active and self.status != STATUS_ACCEPTED:
            raise ValueError("활성 판은 accepted뿐이다")
        if self.track is not None and self.track not in TRACKS:
            raise ValueError(f"트랙 어휘 밖: {self.track!r}")
        if self.ending_source is not None and self.ending_source not in ENDING_SOURCES:
            raise ValueError(f"엔딩 출처 어휘 밖: {self.ending_source!r}")
        if not self.input_hash:
            raise ValueError("입력 해시가 없다 — 재지출 방지 축이다")
        if min(self.line_count, self.opaque_speakers, self.rewrite_rounds) < 0 or self.attempt_count < 1:
            raise ValueError("개수는 0 이상, 시도 수는 1 이상이다")
        _positive_lines(self.recap_lines, "복습 줄")
        seqs = [s.seq for s in self.sentences]
        if len(seqs) != len(set(seqs)):
            raise ValueError(f"문장 순번 중복: {seqs}")
        if self.status == STATUS_ACCEPTED:
            if self.track is None or self.subtitle_digest is None:
                raise ValueError("accepted 판은 어느 자막에서 나왔는지(트랙·다이제스트)를 안다")
            if not self.accepted_sentences:
                raise ValueError("accepted 판에 accepted 문장이 없다")
        elif self.accepted_sentences:
            raise ValueError("격리 판의 문장은 전부 dropped다(읽는 쪽에 나가지 않는다)")

    @property
    def accepted_sentences(self) -> tuple[SynopsisSentence, ...]:
        """읽는 쪽이 보는 문장 — accepted만, 순번 순."""
        return tuple(
            sorted((s for s in self.sentences if s.state == SENTENCE_ACCEPTED), key=lambda s: s.seq)
        )

    @property
    def accepted_texts(self) -> tuple[str, ...]:
        return tuple(s.text for s in self.accepted_sentences)


def current_synopsis(
    record: SynopsisRecord | None, decision: PlotBasisDecision | None
) -> SynopsisRecord | None:
    """지금 회차 원천 판정에 맞는 활성 판 — 판정이 자막 원천이고 판을 만들 때의 판정 시각이 같을 때만.

    축 소급 정리로 판정이 지워지고 같은 좌표에 다른 회차가 다시 판정되면 시각이 갈린다. 그 판은 다른 회차의
    자막에서 나온 것이라 읽지도, 「이미 만들었다」로 세지도 않는다. 판정이 없거나 위키 원천이면 읽을 판이
    없다.
    """
    if record is None or decision is None or decision.basis != PLOT_BASIS_SUBTITLE:
        return None
    if record.basis_decided_at != decision.decided_at:
        return None
    return record


@runtime_checkable
class SynopsisStore(Protocol):
    """자막 줄거리 저장소 포트 — 인메모리(결정적 테스트)·PG(프로덕션)가 같은 의미론을 구현한다."""

    def active(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        """그 회차의 활성 판(없으면 None)."""
        ...

    def actives(self, anime_id: int) -> dict[int, SynopsisRecord]:
        """작품의 활성 판 전량(회차 → 판) — 읽는 쪽이 회차마다 조회하지 않게 한 번에."""
        ...

    def latest(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        """그 회차의 가장 최근 판(상태 무관) — 같은 입력 해시 재시도 차단의 재료."""
        ...

    def put_accepted(self, record: SynopsisRecord) -> SynopsisRecord:
        """accepted 판을 새 판 번호로 넣고 활성으로 전환한다(직전 활성은 내린다) — 한 쓰기 단위."""
        ...

    def put_isolated(self, record: SynopsisRecord) -> SynopsisRecord:
        """격리 판을 새 판 번호로 넣는다(활성은 건드리지 않는다)."""
        ...

    def bump_attempt(self, anime_id: int, episode_ordinal: int, version: int) -> int:
        """그 판의 시도 수를 하나 올리고 새 값을 돌려준다(같은 입력 해시로 다시 실패했을 때)."""
        ...

    def deactivate(self, anime_id: int, episode_ordinal: int, version: int) -> bool:
        """그 판이 아직 활성이면 활성을 내리고 참, 이미 아니면(그사이 바뀜) 거짓 — 철회 명령의 쓰기.

        판과 문장은 지우지 않는다(추가 전용 — 무엇을 읽었는지 남는다). 활성 판이 없어진 회차는 다음 잡의
        줄거리 단계가 지금 규칙으로 새 판을 만든다.
        """
        ...
