"""읽기요약 — season-summary 롤링·블록요약 compaction·recap(FR-9).

  - **season-summary 롤링**: 입력 = 직전 요약 버전 + 이번 회차 episode-summary delta → 새 버전
    (reveal=N). **캐논 delta만**(필러 미투입 — 필러 회차 N 버전 = 직전 캐논 버전 그대로). 매 K화마다
    유닛 내 캐논 delta 전체 map-reduce 재통합(체인 드리프트 리셋). 유닛 = 위키 방영 시즌.
  - **블록요약 compaction**(개정): 물질화가 **항목 단위로 고른 뷰 항목**을 넘겨주면 그 항목들을
    **압축 카드 ≤N장**으로 접는다. 산출은 문단이 아니라 **카드 배열**이고, 물질화가 그것으로 raw 항목
    배열을 **대체**한다(종전 요약 문단 슬롯은 철회). 구동 주체는 물질화이며(뷰별 열거는 그쪽 소관
) 선택도 물질화가 끝낸 뒤 넘긴다 — 재현이 아니라 **동일 값 전달**이라 divergence는 0이다.
  - **recap**: 아크·K화 유닛(챗봇 compacted memory, 생성·임베딩은 1차). 유닛 완주 시점에만 노출.

**요약 누출 1줄이라도 → 요약 폐기, 원문 뷰 폴백** — 생성 게이트에 이름 노출 정책 **동일
union**(recap→챗 경로 포함). provenance(원본 delta id)로 재추출·재임베딩 후 낡음 감지.
근거는 delta만(모델 기억 금지). LLM 생성은 경계 뒤(테스트 픽스처).

**시즌 요약 길이 상한**: 생성 프롬프트에 문장·자수 상한을 명시하고 산출을 **결정적으로**
다시 검증한다(프롬프트 약속만으로 두지 않는다). 위반 = 재호출 K회 → 그래도 위반이면 격리다.
장문을 잘라 싣지 않는다 — 문장 중간 절단은 요약이 아니라 사실 왜곡이다.
"""

from __future__ import annotations

import json
import re
from collections.abc import Mapping  # 런타임 isinstance(카드 형태 검증) — 주석 전용 아님
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from orchestration.hashing import input_hash

from pipeline.extract.grounding import payload_language_drift
from pipeline.process.models import ReadingSummary, SummaryKind

if TYPE_CHECKING:
    from collections.abc import Sequence

    from gates.name_exposure import NameExposurePolicyTable

    from pipeline.process.models import DeltaRecord


@runtime_checkable
class SummaryLlm(Protocol):
    """요약 생성 LLM 경계(b, 생성 경량 티어). 근거 = 입력 delta만(모델 기억 금지)."""

    def roll(self, previous: str, episode_delta: str, *, violation: str = "") -> str:
        """롤링 — 직전 버전 + 이번 회차 delta → 새 버전(입력 상수).

        `violation` = 길이 재호출일 때 **직전 산출이 어긴 상한**(첫 콜은 빈 문자열). 같은 프롬프트를
        그대로 다시 태우면 재호출이 동전 던지기다 — 모델은 자기가 무엇을 어겼는지 모른다.
        """
        ...

    def reintegrate(self, delta_texts: Sequence[str], *, violation: str = "") -> str:
        """K화 map-reduce 재통합 — 유닛 내 delta 전체 재생성(드리프트 리셋). `violation`은 `roll`과 같다."""
        ...

    def compact(self, delta_texts: Sequence[str]) -> str:
        """recap compaction — 선택된 프로즈를 한 문단으로 압축."""
        ...

    def compact_cards(
        self,
        groups: Sequence[Sequence[str]],
        *,
        block: str = "",
        max_chars: int = 0,
        violation: str = "",
        language_violation: str = "",
        shape_violation: str = "",
    ) -> Sequence[Mapping[str, Any]]:
        """블록요약 compaction — **그룹마다 카드 1장**(제목·설명 + 그 그룹의 번호). 개수는 입력 그룹과 1:1.

        `block`은 압축 대상 블록의 슬러그다 — 바인딩이 그 블록의 의미 정의를 콜에 실어 압축이 블록
        성격을 지우지 않게 한다(설정 항목이 사건 서사로 다듬어지던 실측 파손의 자리).

        그룹을 코드가 나눠 넘기는 이유는 카드의 회차 좌표를 코드가 찍기 위해서다(회차 좌표는 코드 스탬프) —
        모델이
        자유롭게 묶으면 어느 카드가 어느 회차인지 말할 근거가 없다.

        카드는 자기가 어느 그룹에서 나왔는지 `group`(1부터)으로 되짚어 준다. 배열 순서만 믿으면 순서를
        바꾼 산출이 개수 검증을 그대로 통과하고, 그 상태로 좌표를 찍으면 회차 표기가 조용히 거짓이 된다.

        `violation`·`language_violation`·`shape_violation`은 재호출일 때 직전 산출이 어긴 길이 상한·출력 언어·
        카드 형태다(첫 콜은 빈 값).
        """
        ...


@dataclass(frozen=True)
class SeasonLengthLimits:
    """시즌 요약 길이 상한(값은 잡 설정 주입, 코드 기본값 없음).

    `retry_k` = 위반 시 재호출 횟수(0이면 재시도 없이 격리). 최초 1회 + 재호출 K = 총 K+1회다.
    """

    max_sentences: int
    max_chars: int
    retry_k: int = 0


# 폐기 사유 어휘 — 실물의 폐기 갈래 그대로다. 격리 행의 사유 컬럼도 이 값을 쓴다(어휘 이중화 금지).
DISCARD_LEAK = "leak"  # 누출 1줄 이상(스포일러) — 원문 뷰 폴백
DISCARD_OVER_LENGTH = "over-length"  # 길이 상한 초과가 재호출 K회 뒤에도 남음(편집 품질)
DISCARD_CARD_SHAPE = "card-shape"  # 압축 카드 개수·형태·그룹 귀속 위반 — raw 항목 배열 폴백
DISCARD_REASONS = (DISCARD_LEAK, DISCARD_OVER_LENGTH, DISCARD_CARD_SHAPE)
# 압축 카드에 한글이 섞인 채 재호출 뒤에도 남음 — raw 항목 배열 폴백. 물질화 카드 폐기 기록(`encode_discard`)
# 에만 실리고 격리 행에는 가지 않는다(블록 카드 폐기는 격리가 아니다) — 그래서 위 격리 어휘에 넣지 않는다.
DISCARD_CARD_LANGUAGE = "card-language"


@dataclass(frozen=True)
class SummaryOutcome:
    """요약 생성 결과 — 누출·길이 위반 시 폐기(원문 뷰 폴백). `summary=None` + `discarded=True`.

    폐기 시에도 `unit_id`·`boundary_n`을 담아(폐기된 요약은 summary=None이라 좌표 소실 방지) 노드가
    격리 기록을 영속할 수 있게 한다(verdict 격리율 집계·완결 판정 근거).

    `reason` = 폐기 갈래(위 어휘). 길이 위반과 누출은 **원인이 다르다** — 하나는 편집 품질이고 하나는
    스포일러라, 검수 화면에서 섞이면 무엇을 손봐야 하는지가 사라진다. 누출 이름 목록이 비어 있다는
    사실로 갈래를 되짚던 자리를 값 하나로 바꾼다(빈 목록은 「누출 아님」과 「이름 미확보」를 구분 못 한다).

    블록 카드(`compact_block`)만은 누출이 폐기가 아니다 — `summary`가 있으면서 `leaked_names`가
    비어 있지 않은 산출이 그 경우다(게시 게이트가 가린다는 전제 — 그 함수 docstring).
    """

    summary: ReadingSummary | None
    discarded: bool = False
    leaked_names: tuple[str, ...] = field(default_factory=tuple)
    unit_id: str = ""
    boundary_n: int = 0
    reason: str = ""
    # 길이 폐기의 **실측 위반**(예: "sentences 5 > 3"). 갈래(`reason`)만으로는 상한이 빡빡한 것인지
    # 모델이 재작성을 못 한 것인지 갈리지 않아, 값을 되묻는 자리마다 다시 실행해야 했다.
    violation: str = ""


def _version(*parts: object) -> str:
    """콘텐츠 해시 버전(프롬프트는 중앙 버전드 자산) — 물질화 입력 해시 성분(요약 변경 → 재물질화 트리거)."""
    return input_hash([str(p) for p in parts])


def _gate(
    text: str, *, anime_id: int, boundary_n: int, name_policy: NameExposurePolicyTable
) -> list[str]:
    return name_policy.prose_leaks(text, anime_id, boundary_n)


# 문장 종결부(EN 생성 기준 + 전각 종결부 방어) — 요약은 추출 언어(영어)로 생산된다.
_SENTENCE_END = re.compile(r"[.!?。！？]+")


def sentence_count(text: str) -> int:
    """문장 수(결정적) — 종결부호로 끊어 내용 있는 조각을 센다. 종결부호가 없으면 1문장."""
    stripped = text.strip()
    if not stripped:
        return 0
    return sum(1 for part in _SENTENCE_END.split(stripped) if part.strip()) or 1


def length_violation(text: str, limits: SeasonLengthLimits) -> str | None:
    """길이 상한 위반 사유(없으면 None) — 프롬프트 약속이 아니라 **코드**가 판정한다."""
    chars = len(text.strip())
    if chars > limits.max_chars:
        return f"chars {chars} > {limits.max_chars}"
    sentences = sentence_count(text)
    if sentences > limits.max_sentences:
        return f"sentences {sentences} > {limits.max_sentences}"
    return None


def _generate_within_limits(produce, limits: SeasonLengthLimits | None) -> tuple[str, str | None]:
    """길이 상한을 만족하는 산출을 K회까지 재호출해 확보 — (텍스트, 마지막 위반 사유|None).

    상한 미주입(None)은 검증 없음이다(길이 축을 안 쓰는 호출자 — recap·블록요약). 위반이 남으면
    호출자가 격리한다: 여기서 자르지 않는다(절단 = 사실 왜곡).

    재호출에는 **직전 위반 사유를 실어 보낸다**(`produce(violation)`). 같은 프롬프트를 그대로 다시
    태우면 같은 입력에 같은 상한이라 모델이 같은 길이로 답하기 쉽다 — 실측에서 경계 1 시즌 요약이
    매 잡 3콜을 태우고도 한 번도 통과하지 못했고, 그 경계의 요약이 영영 서지 않았다.
    """
    text = produce("")
    if limits is None:
        return text, None
    violation = length_violation(text, limits)
    attempts = max(0, limits.retry_k)
    for _ in range(attempts):
        if violation is None:
            break
        text = produce(violation)
        violation = length_violation(text, limits)
    return text, violation


# ── season-summary 롤링 ─────────────────────────────────────────────
def _require_one_delta_per_episode(episode_deltas: Sequence[DeltaRecord]) -> None:
    """롤링 입력 계약 — 회차 오름차순·회차당 정확히 1건. 위반은 예외(조용한 진행 금지).

    두 조건을 한 번에 본다: 앞 회차보다 작거나 같은 회차가 뒤에 오면 정렬이 깨졌거나(순서) 같은
    회차가 두 번 들어온 것이다(중복). 어느 쪽이든 K화 눈금과 요약 행 키가 동시에 어긋난다.
    """
    previous: int | None = None
    for delta in episode_deltas:
        current = delta.max_episode_touched
        if previous is not None and current <= previous:
            raise ValueError(
                "시즌 롤링 입력은 회차 오름차순·회차당 1건이어야 한다 — "
                f"회차 {previous} 뒤에 회차 {current}가 들어왔다(delta_id={delta.delta_id})"
            )
        previous = current


def roll_season(
    *,
    anime_id: int,
    unit_id: str,
    previous: ReadingSummary | None,
    episode_delta: DeltaRecord,
    boundary_n: int,
    llm: SummaryLlm,
    name_policy: NameExposurePolicyTable,
    limits: SeasonLengthLimits | None = None,
    salt: str = "",
    reuse: Mapping[str, ReadingSummary] | None = None,
) -> SummaryOutcome:
    """한 회차 롤링. 필러 회차 = 직전 캐논 버전 그대로. 누출·길이 위반 = 폐기(원문 폴백)."""
    if not episode_delta.is_canon:
        # 필러 회차 N 버전 = 직전 캐논 버전 그대로(롤링에 필러 delta 미투입).
        if previous is None:
            return SummaryOutcome(summary=None)
        carried = ReadingSummary(
            summary_key=f"season:{anime_id}:{unit_id}:n={boundary_n}",
            anime_id=anime_id,
            kind=SummaryKind.SEASON,
            unit_id=unit_id,
            boundary_n=boundary_n,
            text=previous.text,
            source_delta_ids=previous.source_delta_ids,
            version=previous.version,
        )
        return SummaryOutcome(summary=carried)

    prev_text = previous.text if previous else ""
    prev_ids = previous.source_delta_ids if previous else ()
    source_ids = (*prev_ids, episode_delta.delta_id)
    version = _version("season", unit_id, boundary_n, source_ids, salt)
    # **이 경계의 요약은 이 경계 이하 회차만 반영한다.** 그래서 뒤 회차가 들어와도 이 요약의 입력은
    # 그대로이고, 같은 버전이 이미 있으면 다시 만들 이유가 없다 — 다시 만들면 같은 사실이 다른 문장으로
    # 나와 이미 검수·승인된 경계의 게시본이 이유 없이 흔들린다(실측: 3~4화 증분이 경계 1·2 시즌 요약을
    # 통째로 다시 써서 같은 내용의 다른 표현이 됐다). 버전에는 delta 체인과 함께 정책·프롬프트·설정
    # 소금이 들어가므로, 그것들이 바뀌면 재사용이 자동으로 풀린다.
    carried = reuse.get(version) if reuse else None
    if carried is not None and not _gate(
        carried.text, anime_id=anime_id, boundary_n=boundary_n, name_policy=name_policy
    ):
        # 승계분에도 **게이트를 다시 건다**. 이름 정책은 회차가 늘 때마다 커지므로 재사용 키에 넣으면
        # 키가 매 잡 바뀌어 재사용이 전건 미스된다(실측: 정책 351행 · 재사용 0). 그렇다고 안 보면
        # 새로 등재된 미공개 이름이 옛 요약에 남아 있어도 통과한다. 키가 아니라 **검사**로 다루면
        # 둘 다 성립한다 — 게이트는 순수 함수라 콜이 들지 않고 판정은 정확하다.
        return SummaryOutcome(summary=replace(carried, boundary_n=boundary_n, version=version))
    text, violation = _generate_within_limits(
        lambda last: llm.roll(prev_text, episode_delta.text, violation=last), limits
    )
    if violation is not None:
        # 상한 초과가 K회 재호출 뒤에도 남음 — 격리(장문 게시도, 절단도 하지 않는다).
        return SummaryOutcome(
            summary=None, discarded=True, reason=DISCARD_OVER_LENGTH, violation=violation,
            unit_id=unit_id, boundary_n=boundary_n,
        )
    leaked = _gate(text, anime_id=anime_id, boundary_n=boundary_n, name_policy=name_policy)
    if leaked:
        return SummaryOutcome(
            summary=None, discarded=True, reason=DISCARD_LEAK, leaked_names=tuple(leaked),
            unit_id=unit_id, boundary_n=boundary_n,
        )
    summary = ReadingSummary(
        summary_key=f"season:{anime_id}:{unit_id}:n={boundary_n}",
        anime_id=anime_id,
        kind=SummaryKind.SEASON,
        unit_id=unit_id,
        boundary_n=boundary_n,
        text=text,
        source_delta_ids=source_ids,
        version=version,
    )
    return SummaryOutcome(summary=summary)


def roll_season_series(
    *,
    anime_id: int,
    unit_id: str,
    episode_deltas: Sequence[DeltaRecord],
    llm: SummaryLlm,
    name_policy: NameExposurePolicyTable,
    rollup_interval_k: int,
    limits: SeasonLengthLimits | None = None,
    salt: str = "",
    reuse: Mapping[str, ReadingSummary] | None = None,
    close_unit: bool = False,
) -> list[SummaryOutcome]:
    """시즌 유닛 전 회차 롤링 — 매 K화 map-reduce 재통합(드리프트 리셋). 회차순 정렬 전제.

    `episode_deltas`는 회차 오름차순의 episode-summary delta(**회차당 1**). 캐논만 롤링에 투입,
    필러 N은 직전 캐논 버전 캐리. 재통합은 유닛 내 **캐논** delta 전체 기준.

    `close_unit`이면 **유닛의 마지막 캐논 회차도 재통합**으로 닫는다. 롤링 산출은 이번 회차 사실이
    중심이라(직전 요약은 연결어 한 절로 줄어든다 — 실측 34콜 전부) 시즌 관통 요약은 재통합에서만
    나오는데, 시즌 길이가 K의 배수가 아니면 시즌 끝 경계가 롤링이라 **완결 시즌의 요약이 마지막
    회차 요약**이 됐다(실측: 25화짜리 1기 요약 = 25화 내용). 뒤 시즌으로 넘어간 독자가 보는 앞
    시즌 카드는 그 시즌의 마지막 경계 요약이므로, 그 경계만은 전 회차 기준이어야 한다.

    `reuse`(버전 → 저장 요약)를 주면 **입력이 그대로인 경계는 다시 만들지 않는다**. 경계 k의 요약은
    k 이하 회차만 반영하므로 뒤 회차가 들어와도 그 입력이 변하지 않는다 — 종전에는 새 회차 하나가
    유닛 전체를 다시 돌려, 이미 검수된 앞 경계의 게시본이 같은 사실의 다른 문장으로 갈렸다.

    「회차당 1」은 주석 전제가 아니라 **입력 계약**이고 여기서 코드가 확인한다: K화 재통합 시점을
    세는 눈금이 리스트 위치라, 한 회차가 여러 건으로 들어오면 눈금이 회차가 아니라 건수가 돼
    재통합이 엉뚱한 시점에 발동하고 같은 회차의 요약 행끼리 서로를 덮어쓴다(실측 — 3회차 유닛에
    23건이 투입됐다). 상류에서 회차 요약은 콜당 delta 1건으로 막혀 있으므로 이 확인에 걸리는 것은
    옛 데이터거나 접합이 어긋난 경우다 — 조용히 잘라 이어가지 않고 즉시 알린다.
    """
    _require_one_delta_per_episode(episode_deltas)
    outcomes: list[SummaryOutcome] = []
    previous: ReadingSummary | None = None
    canon_seen: list[DeltaRecord] = []
    # 닫는 자리 = 유닛의 마지막 **캐논** 회차(마지막이 필러면 그 회차는 직전 캐논 버전을 캐리한다).
    closing_index = (
        max((i for i, d in enumerate(episode_deltas, start=1) if d.is_canon), default=0)
        if close_unit
        else 0
    )
    # 입력 계약(회차당 1)이 확인된 뒤라 `index`는 유닛 안 **회차 순번**이다 — K화 재통합 눈금이
    # 건수가 아니라 회차를 센다는 뜻이고, 그것이 이 눈금의 원래 의미다.
    for index, delta in enumerate(episode_deltas, start=1):
        n = delta.max_episode_touched
        if delta.is_canon and (index % rollup_interval_k == 0 or index == closing_index):
            canon_seen.append(delta)
            source_ids = tuple(d.delta_id for d in canon_seen)
            version = _version("season-reintegrate", unit_id, n, source_ids, salt)
            carried = reuse.get(version) if reuse else None
            if carried is not None and not _gate(
                carried.text, anime_id=anime_id, boundary_n=n, name_policy=name_policy
            ):
                previous = replace(carried, boundary_n=n, version=version)
                outcomes.append(SummaryOutcome(summary=previous))
                continue
            text, violation = _generate_within_limits(
                lambda last, seen=tuple(canon_seen): llm.reintegrate(
                    [d.text for d in seen], violation=last
                ),
                limits,
            )
            if violation is not None:
                outcomes.append(
                    SummaryOutcome(
                        summary=None, discarded=True, reason=DISCARD_OVER_LENGTH,
                        violation=violation, unit_id=unit_id, boundary_n=n,
                    )
                )
                continue
            leaked = _gate(text, anime_id=anime_id, boundary_n=n, name_policy=name_policy)
            if leaked:
                outcomes.append(
                    SummaryOutcome(
                        summary=None, discarded=True, reason=DISCARD_LEAK,
                        leaked_names=tuple(leaked), unit_id=unit_id, boundary_n=n,
                    )
                )
                continue
            summary = ReadingSummary(
                summary_key=f"season:{anime_id}:{unit_id}:n={n}",
                anime_id=anime_id,
                kind=SummaryKind.SEASON,
                unit_id=unit_id,
                boundary_n=n,
                text=text,
                source_delta_ids=source_ids,
                version=version,
            )
            previous = summary
            outcomes.append(SummaryOutcome(summary=summary))
            continue
        outcome = roll_season(
            anime_id=anime_id,
            unit_id=unit_id,
            previous=previous,
            episode_delta=delta,
            boundary_n=n,
            llm=llm,
            name_policy=name_policy,
            limits=limits,
            salt=salt,
            reuse=reuse,
        )
        if delta.is_canon:
            canon_seen.append(delta)
        if outcome.summary is not None:
            previous = outcome.summary
        outcomes.append(outcome)
    return outcomes


# ── 블록요약 compaction ─────────────────────────────────────────────
def block_summary_key(anime_id: int, block: str, view_key: str) -> str:
    """블록요약 행 식별자 — 생산(`compact_block`)과 소비(물질화 재사용 조회)가 공유하는 단일 산식."""
    return f"block:{anime_id}:{block}:{view_key}"


def compaction_body_digest(text: str) -> str:
    """카드 행 **본문**의 지문 — 판에 남기는 값과 후보 산출의 대조값이 같은 산식을 쓰게 하는 단일 정의.

    콘텐츠 버전(`block_summary_version`)과 다른 축이다: 버전은 카드를 **무엇으로 만들 것인가**(선택
    서명·프롬프트·모델·정책)의 함수라 LLM 앞에서 정해지고, 이 값은 **무엇이 나왔는가**라 LLM 뒤에
    정해진다. 그래서 이 값은 해시 성분이 될 수 없고(무LLM 프리픽스가 알 수 없다) 트리거의 대조
    축으로만 쓴다.
    """
    return input_hash({"cards": text})


def block_summary_version(
    *,
    block: str,
    view_key: str,
    boundary_n: int,
    source_delta_ids: Sequence[str],
    salt: str = "",
    policy_version: str = "",
) -> str:
    """블록요약 **옛 산식** 콘텐츠 버전 — 새 카드는 `card_version`으로 찍고, 이 값은 이미 저장된 행을
    알아보는 데만 쓴다.

    성분 = 뷰 좌표 + 항목 단위 선택 서명(순서 무관) + `salt` + `policy_version`(그 경계의 마스킹
    표면 지문). 정책 성분이 문제였다: 카드 프롬프트는 정책을 싣지 않으므로 정책이 바뀌어도 모델
    입력은 한 글자도 안 바뀌는데, 이 성분 때문에 버전이 갈려 같은 입력으로 카드를 다시 썼다(진격의
    거인 1~94화 반영 잡: 병합 한 건이 1~47화 카드 82장을 문장만 바꿔 재생산, 그중 세계관 3장은
    재생산 길이 초과로 폐기돼 원문 나열로 떨어졌다).

    옛 행은 이 산식으로 찍혀 있다. 산식을 버리면 배포 직후 카드 전량이 한 번 더 재생산되므로, 물질화가
    현행 정책으로 이 값을 다시 계산해 저장 행과 맞대고 같으면 그 카드를 그대로 싣는다.
    """
    return _version(
        "block", block, view_key, boundary_n, tuple(sorted(source_delta_ids)), salt, policy_version
    )


def card_version(
    *,
    block: str,
    view_key: str,
    boundary_n: int,
    groups: Sequence[Sequence[str]],
    salt: str = "",
) -> str:
    """압축 카드 콘텐츠 버전 — **카드 콜에 실제로 실리는 입력**의 함수(LLM 없이 결정적).

    성분 = 뷰 좌표 + 그룹별 항목 텍스트(순서 그대로 — 그룹 순서가 카드 순서다) + `salt`(프롬프트
    버전·모델·카드 길이 상한). 모델이 보는 값만 담았으므로 버전이 같으면 같은 입력이고, 버전이
    다르면 입력이 실제로 바뀐 것이다.

    선택 서명이 아니라 그룹 텍스트를 담는 이유: 선택이 같아도 임베딩이 바뀌면 의미 클러스터가 다시
    묶여 그룹 수가 달라진다. 선택 서명만 보면 옛 카드가 재사용 판정을 받는데 그룹 수가 안 맞아
    실리지도 못해, 그 뷰는 원문 나열로 굳고 재생산도 안 됐다.
    """
    return _version("cards", block, view_key, boundary_n, input_hash([list(g) for g in groups]), salt)


def encode_cards(cards: Sequence[Mapping[str, str]]) -> str:
    """압축 카드 배열 → `reading_summary.text` 영속 형태(JSON). 저장 스키마는 그대로 재사용한다.

    산출 형태만 문단에서 카드로 바뀌었을 뿐 생성·캐시 기반(행 키·콘텐츠 버전·재사용 판정)은 종전에
    세운 것을 그대로 쓴다(DDL 변경 없음). 키 정렬 직렬화라 같은 카드면 같은 문자열이다.
    """
    return json.dumps([dict(card) for card in cards], ensure_ascii=False, sort_keys=True)


def encode_discard(reason: str, *, attempts: int) -> str:
    """카드 폐기 기록 → `reading_summary.text` 영속 형태. 카드 배열이 아니라 객체라 `decode_cards`가
    None을 낸다(카드로 실리지 않는다).

    폐기를 행으로 남기는 이유는 재시도 횟수다. 행이 없으면 카드 부재가 매 잡 「만들어야 하는데 없다」로
    읽혀, 같은 입력으로 같은 폐기를 잡마다 되풀이했다. `attempts`는 그 행의 버전(입력)으로 시도해 폐기된
    횟수이고, 입력이 바뀌면 새 버전이라 처음부터 다시 센다.
    """
    return json.dumps({"attempts": attempts, "discarded": reason}, sort_keys=True)


def decode_discard(text: str) -> tuple[str, int] | None:
    """폐기 기록이면 (사유, 폐기 횟수), 아니면 None."""
    try:
        parsed = json.loads(text)
    except (TypeError, ValueError):
        return None
    if not isinstance(parsed, dict) or not isinstance(parsed.get("discarded"), str):
        return None
    attempts = parsed.get("attempts")
    return parsed["discarded"], attempts if isinstance(attempts, int) else 1


def decode_cards(text: str) -> tuple[dict[str, str], ...] | None:
    """영속된 카드 배열 복원 — 형태가 어긋나면 None(재사용 포기 → 이번 조립이 다시 생산).

    구버전(문단) 행이 남아 있어도 여기서 None이 나와 조용히 문단이 카드 자리에 실리지 않는다.
    """
    try:
        parsed = json.loads(text)
    except (TypeError, ValueError):
        return None
    if not isinstance(parsed, list) or not parsed:
        return None
    cards: list[dict[str, str]] = []
    for card in parsed:
        if not isinstance(card, dict):
            return None
        cards.append({str(k): v for k, v in card.items() if isinstance(v, str)})
    return tuple(cards)


def _card_length_violation(cards: Sequence[Mapping[str, str]], max_chars: int) -> str:
    """카드 description 길이 위반 문구 — 없으면 빈 문자열(재호출 violation 채널과 같은 형태)."""
    over = [
        f"카드 {index}: description {len(card.get('description', ''))}자 > {max_chars}자"
        for index, card in enumerate(cards, start=1)
        if len(card.get("description", "")) > max_chars
    ]
    return " · ".join(over)


# 카드 게이트 축 → 남았을 때의 폐기 사유.
_CARD_DISCARDS = {
    "shape": DISCARD_CARD_SHAPE,
    "length": DISCARD_OVER_LENGTH,
    "language": DISCARD_CARD_LANGUAGE,
}


def _card_notes(raw: Any, groups: Sequence[Sequence[str]], card_max_chars: int) -> dict[str, str]:
    """카드 산출의 위반 문구(축 → 문구, 형태 → 길이 → 언어 순) — 없으면 빈 dict.

    형태가 어긋나면 형태 문구 하나만 낸다(길이·언어를 잴 카드가 없다).
    """
    cards = _valid_cards(raw, expected=len(groups))
    if cards is None:
        return {"shape": _card_shape_violation(raw, expected=len(groups))}
    notes = {
        "length": _card_length_violation(cards, card_max_chars) if card_max_chars else "",
        "language": _card_language_violation(cards, groups),
    }
    return {axis: note for axis, note in notes.items() if note}


def _card_shape_violation(raw: Any, *, expected: int) -> str:
    """형태 위반 문구 — `_valid_cards`가 거부한 이유를 재호출이 고칠 수 있게 짚는다."""
    if not isinstance(raw, (list, tuple)) or not raw:
        return "카드 없음"
    found: list[str] = []
    if len(raw) != expected:
        found.append(f"카드 {len(raw)}장 · 그룹 {expected}개")
    seen: set[int] = set()
    for index, card in enumerate(raw, start=1):
        if not isinstance(card, Mapping):
            found.append(f"카드 {index}: 형태 불명")
            continue
        group = _group_number(card.get("group"), expected=expected)
        where = f"그룹 {group}" if group is not None else f"카드 {index}"
        if group is None or group in seen:
            found.append(f"{where}: 그룹 칸 불명·중복")
        if group is not None:
            seen.add(group)
        for name, label in (("title", "제목"), ("description", "설명")):
            value = card.get(name)
            if not isinstance(value, str) or not value.strip():
                found.append(f"{where}: {label} 빔")
    return " · ".join(found) or "형태 위반"


def _card_language_violation(
    cards: Sequence[Mapping[str, str]], groups: Sequence[Sequence[str]]
) -> str:
    """그 그룹 항목에 없던 한글이 섞인 카드의 위반 문구 — 없으면 빈 문자열.

    판정은 추출의 출력 언어 고정과 같은 술어다(`payload_language_drift`). 입력 항목에 이미 한글이 있으면
    모델의 언어 이탈이 아니라 재호출해도 영어 카드가 나올 근거가 없어 짚지 않는다(번역 레인의 외국 문자
    가드가 원문에 없는 문자만 보는 것과 같은 축). 카드는 `_valid_cards`가 그룹 순서로 세운 뒤다.
    """
    drifted = [
        f"카드 {index}"
        for index, (card, group) in enumerate(zip(cards, groups, strict=False), start=1)
        if payload_language_drift([card.get("title", ""), card.get("description", "")])
        and not payload_language_drift(list(group))
    ]
    return " · ".join(drifted)


def _group_number(value: Any, *, expected: int) -> int | None:
    """카드가 밝힌 그룹 번호(1..expected) — 정수 또는 정수 문자열만. 벗어나면 None.

    bool은 파이썬에서 int의 하위 타입이라 명시적으로 뺀다(`True`가 1번 그룹으로 통하면 안 된다).
    """
    if isinstance(value, bool):
        return None
    if isinstance(value, str):
        value = value.strip()
        if not (value.isdigit() or (value.startswith("-") and value[1:].isdigit())):
            return None
        value = int(value)
    if not isinstance(value, int):
        return None
    return value if 1 <= value <= expected else None


def _valid_cards(raw: Any, *, expected: int) -> tuple[dict[str, str], ...] | None:
    """LLM 산출 카드 검증·재정렬 — 개수 1:1 + 제목·설명 + **그룹 번호**. 어긋나면 None(압축 실패, raw 폴백).

    개수를 강제하는 이유는 카드 i의 회차 좌표가 **그룹 i**에서 오기 때문이다(회차 좌표는 코드 스탬프) —
    개수가 어긋나면
    어느 카드가 어느 구간인지 말할 수 없고, 그 상태로 좌표를 찍으면 회차 표기가 거짓이 된다.

    개수만으로는 **순서**가 지켜졌는지 말할 수 없다: 그룹을 뒤섞어 낸 산출도 개수는 맞으므로 그대로
    통과하고, 좌표는 뒤바뀐 그룹의 것으로 찍힌다(노출 상한 구조라 스포일러는 아니지만 회차 표기가
    거짓이 된다). 그래서 순서를 프롬프트 약속으로 두지 않고 카드가 밝힌 그룹 번호로 되짚어
    **그룹 축(시간순) 오름차순으로 다시 세운다**. 번호가 1..N 순열이 아니면(빠짐·중복·범위 밖·미기재)
    귀속 자체를 말할 수 없으므로 폐기다 — 순서를 추측해 고치는 것보다 원문 항목 배열이 정직하다.

    산출 카드에는 그룹 번호를 남기지 않는다(재정렬을 마친 뒤에는 배열 위치가 곧 그룹이고, 영속·뷰
    payload에 들어갈 자리도 없다).
    """
    if not isinstance(raw, (list, tuple)) or len(raw) != expected:
        return None
    numbered: list[tuple[int, dict[str, str]]] = []
    for card in raw:
        if not isinstance(card, Mapping):
            return None
        title, description = card.get("title"), card.get("description")
        if not isinstance(title, str) or not title.strip():
            return None
        if not isinstance(description, str) or not description.strip():
            return None
        group = _group_number(card.get("group"), expected=expected)
        if group is None:
            return None
        numbered.append((group, {"title": title.strip(), "description": description.strip()}))
    if sorted(group for group, _ in numbered) != list(range(1, expected + 1)):
        return None
    return tuple(card for _, card in sorted(numbered, key=lambda pair: pair[0]))


def compact_block(
    *,
    anime_id: int,
    block: str,
    view_key: str,
    boundary_n: int,
    groups: Sequence[Sequence[str]],
    source_delta_ids: Sequence[str],
    llm: SummaryLlm,
    name_policy: NameExposurePolicyTable,
    version: str,
    card_max_chars: int = 0,
    card_target_chars: int = 0,
) -> SummaryOutcome:
    """블록요약(compaction) — 뷰 항목 그룹 → **압축 카드 배열** → 길이 게이트 → 누출 관측.

    관련도 재현이 아니라 **동일 값 전달**이다: 물질화가 항목 단위로 선택·정렬·좌표 스탬프까지 끝낸
    항목을 그룹으로 잘라 넘기므로, 압축 근거 집합과 뷰가 실을 집합은 재현이 아니라 같은 값이다
    (divergence 0이 구조 보장에서 항등으로 강화됐다 — 「동일 호출 재현」 규약이 이행하던 역할).

    산출은 문단이 아니라 카드다 — 물질화가 이 배열로 raw 항목 배열을 **대체**한다. 카드 개수·형태·
    그룹 귀속·길이 상한·출력 언어 위반이 재호출 1회 뒤에도 남으면 **폐기**하고 물질화가 raw 항목 배열로
    폴백한다(정보 소실 없는 실패 방향 — 빈 배열이 아니다). 그룹 귀속은 카드가 밝힌 번호로 검증·
    재정렬하므로 모델이 순서를 바꿔 내도 좌표는 원 그룹 축을 따른다.

    **이름 누출은 폐기 사유가 아니다** — 시즌 요약·recap과 다른 점이다. 그 둘은 게시 게이트를 지나지
    않고 저장돼 챗봇 기억이 되므로 누출 즉시 폐기가 맞지만, 블록 카드는 원문 항목과 같은 뷰 배열에
    실려 게시 게이트의 마스킹을 문자열 리프 전수 경로로 똑같이 지난다. 실측(진격의 거인 프로드
    1~37화)에서 누출 폐기 27건은 전부 원문 항목에도 같은 이름이 있었고, 폴백된 원문은 그 이름을
    마스킹 토큰으로 가린 채 게시됐다 — 폐기가 막은 스포일러는 0건이고 잃은 것은 압축뿐이었다.
    누출 표면은 `leaked_names`로 관측만 남긴다(정책 과차단의 실측 재료).

    `card_target_chars`는 프롬프트가 요구하는 길이(생성 목표)이고 `card_max_chars`는 코드가 판정하는
    상한이다. 둘을 가르는 이유는 생성기가 글자를 세지 않기 때문이다 — 상한을 그대로 요구하면 산출이
    상한을 중심으로 ±10% 흔들려 재호출 뒤에도 절반 가까이가 몇 자 차이로 폐기됐다(실측 15쌍 중 6쌍,
    604~655자). 목표를 상한 아래에 두면 그 흔들림이 상한 안에 들어온다. 0 = 미주입(상한을 그대로
    요구 — 픽스처 하위호환).
    """
    asked_chars = card_target_chars or card_max_chars

    def call(**notes: str) -> Any:
        return llm.compact_cards(
            [list(group) for group in groups], block=block, max_chars=asked_chars, **notes
        )

    # 카드 게이트 3축(형태 → 길이 → 출력 언어) — 프롬프트 약속만으로 두지 않는 결정적 강제다(시즌 요약
    # length_violation과 같은 규율). 첫 산출이 하나라도 어기면 어긴 축의 문구를 전부 실어 **1회** 재호출하고
    # (콜당 최대 2회), 재호출 산출을 같은 순서로 다시 본다 — 남으면 그 축의 사유로 폐기 → raw 폴백(정보 무손실
    # 실패 방향). 위반 1차 산출로 조용히 되돌아가면 게이트가 게이트가 아니게 된다. 형태가 어긋난 산출은 길이·
    # 언어를 잴 카드가 없어 형태 문구만 싣는다. 한글 판정은 그 그룹 항목에 없던 한글만 본다(지시문 언어를
    # 따라간 산출 — 실측 9행).
    raw = call()
    notes = _card_notes(raw, groups, card_max_chars)
    if notes:
        raw = call(
            shape_violation=notes.get("shape", ""),
            violation=notes.get("length", ""),
            language_violation=notes.get("language", ""),
        )
        failed = next(iter(_card_notes(raw, groups, card_max_chars)), None)
        if failed is not None:
            return SummaryOutcome(
                summary=None, discarded=True, reason=_CARD_DISCARDS[failed],
                unit_id=view_key, boundary_n=boundary_n,
            )
    cards = _valid_cards(raw, expected=len(groups))
    if cards is None:  # 위 판정이 이미 걸렀다 — 판정과 검증이 갈리는 날을 위한 같은 방향의 폐기.
        return SummaryOutcome(
            summary=None, discarded=True, reason=DISCARD_CARD_SHAPE,
            unit_id=view_key, boundary_n=boundary_n,
        )
    text = encode_cards(cards)
    # 누출 검출은 관측이지 게이트가 아니다(위 docstring) — 카드는 그대로 나가고 게시 게이트가 가린다.
    leaked = _gate(
        " ".join(f"{c['title']} {c['description']}" for c in cards),
        anime_id=anime_id,
        boundary_n=boundary_n,
        name_policy=name_policy,
    )
    summary = ReadingSummary(
        summary_key=block_summary_key(anime_id, block, view_key),
        anime_id=anime_id,
        kind=SummaryKind.BLOCK,
        unit_id=view_key,
        boundary_n=boundary_n,
        text=text,
        # provenance는 **delta id 그대로**다 — 스테일 판정(`is_stale`)이 활성 delta 집합과 대조한다.
        source_delta_ids=tuple(source_delta_ids),
        version=version,
    )
    return SummaryOutcome(
        summary=summary, leaked_names=tuple(leaked), unit_id=view_key, boundary_n=boundary_n
    )


# ── recap(아크·K화) ────────────────────────────────────────────────
def build_recap(
    *,
    anime_id: int,
    unit_id: str,
    unit_deltas: Sequence[DeltaRecord],
    boundary_n: int,
    llm: SummaryLlm,
    name_policy: NameExposurePolicyTable,
) -> SummaryOutcome:
    """recap 생성(챗봇 compacted memory) — 캐논만, 유닛 완주 회차 경계, 동일 union 게이트.

    `boundary_n` = 유닛 끝 회차(다 본 시점에만 노출 — off-by-one 없음). 누출 = 폐기.
    """
    canon = [d for d in unit_deltas if d.is_canon and d.active]
    text = llm.compact([d.text for d in canon])
    leaked = _gate(text, anime_id=anime_id, boundary_n=boundary_n, name_policy=name_policy)
    if leaked:
        return SummaryOutcome(
            summary=None, discarded=True, reason=DISCARD_LEAK, leaked_names=tuple(leaked),
            unit_id=unit_id, boundary_n=boundary_n,
        )
    source_ids = tuple(d.delta_id for d in canon)
    summary = ReadingSummary(
        summary_key=f"recap:{anime_id}:{unit_id}",
        anime_id=anime_id,
        kind=SummaryKind.RECAP,
        unit_id=unit_id,
        boundary_n=boundary_n,
        text=text,
        source_delta_ids=source_ids,
        version=_version("recap", unit_id, boundary_n, source_ids),
    )
    return SummaryOutcome(summary=summary)


# ── 스테일 감지(provenance) ─────────────────────────────────────────
def is_stale(summary: ReadingSummary, active_delta_ids: frozenset[str]) -> bool:
    """provenance(원본 delta id) 검증 — 재추출·재임베딩으로 원본이 비활성이면 낡음.

    source_delta_ids 중 하나라도 활성 집합 밖이면 stale → 재생성 대상. 조용한 지속 차단.
    """
    return any(delta_id not in active_delta_ids for delta_id in summary.source_delta_ids)
