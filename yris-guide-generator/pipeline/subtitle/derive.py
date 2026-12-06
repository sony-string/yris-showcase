"""②′ subtitle_derive 노드(격리-진행형) + 순수 호출 진입점(러너 소비).

자막 대사 → 회차 사실 파생(structured output·CoT 라인 인용·재현율 계약). 정합(③)의 선행 입력
(구조 변화 1). 회차·max_episode_touched = 코드 스탬프(LLM 출력 회차 미사용).

이름 노출 사실은 축이 둘이다: 모델 파생분과, 수집된 이름 표기를 자막에 훑는 **결정적 스캔**
(`pipeline.subtitle.name_scan`). 둘을 더한 것이 그 회차의 노출 근거이고 대체 관계가 아니다 — 모델은
로스터 밖 호칭·별칭까지 잡지만 실행마다 답이 달라지고, 스캔은 아는 표기만 잡지만 같은 자막이면 항상
같은 답을 낸다. 자막 원문은 비저장이라 스캔은 여기서만 가능하다(이후 단계에 재현 수단이 없다). 결정적
스캔은 수집 표기 전체에 더해 성이나 이름 한쪽(이름 조각 — `pipeline.subtitle.name_fragments`)도 낱말
경계 검사로 훑는다. 조각을 확인해 준 읽기 병기가 앞 회차에 있을 수 있어, 확인된 조각을 회차별로 남기고
다음 회차가 읽는다.

SDH/CC 트랙은 엔딩 위치를 줄 목록에서 잡아(`pipeline.subtitle.ending`) 예고 시작을 거기에 맞추고, 엔딩 뒤
구간(덤·C파트·표지 없는 예고)은 잘라낸 앞부분만 모든 축에 넘긴다 — 모델 입력·인용 검증·대사 스캔·화자
표기 집계(후리가나 예외 포함)·등장 근거가 같은 줄 집합을 본다. 뒤만 자르므로 줄 번호는 원래 그대로다. 줄
목록으로 엔딩을 못 잡은 파일(♪ 관례가 없는 트랙)은 자막 큐의 시각으로 잡고, 그때 엔딩 뒤 짧은 블록은 자르지
않고 예고처럼 다음 화로 미룬다 — 미루는 것도 예고 시작 하나로 모든 축에 같이 걸린다.

자막 화자 표기(「（エレン）」)는 대사가 아니라 제작자가 붙인 이름이라 스캔에서 떼고 **따로** 센다
(`pipeline.subtitle.speaker_reveal`) — 표기 한 줄이 대사보다 먼저 이름을 열던 경로를 같은 회차 규칙으로
좁힌다. 모델 파생 사실도 같은 구멍을 지난다: 인용 원문은 표기를 뗀 대사 부분과 대조하므로 표기만 옮긴
인용은 맞지 않고(표기만 있는 줄을 가리킨 인용은 판정에서 빠진다), 대사를 옮긴 인용이 통과한 사실의 이름 표기가
그 줄의 화자 표기에만 있을 수 있다. 그래서 원문이 대사와 맞은 줄의 대사 부분에 그 표기가 없으면 표기만
비운다(사실은 서술로 남는다 — 실패 방향은 과차단).

실패 정책:
  - 전체 실패(파싱 깨짐·호출 실패 잔여·소스 조회 실패) = K회 재호출 후 그 회차만 격리 + 마커 + 경보.
  - 부분 오염(일부 사실만 인용 부재/불일치) = 그 사실만 드롭(재호출 없음 — 나머지 유지).
  - 서술이 자막 대사를 글자째 옮긴 사실 = 인용이 맞아도 드롭(`pipeline.subtitle.source_copy` — 서술은
    영속되므로 거기 대사가 실리면 원문 비저장이 서술 열로 깨진다).
  - 산출량 부족 = **차단도 강등도 아니다.** 자막 분량 대비 상대 비율로 재고, 기준 미만이면 어드민
    참고 신호만 남긴다(재현율 강화 재호출은 설정이 켤 때만 — 운영은 끈다). 인용 검증을 통과한 사실은
    개별로 신뢰할 수 있어 폐기하지 않는다 — 적게 나온 이유가 모델의 과소추출인지 그 회차 자막이 원래
    짧은 것인지는 결과만으로 갈리지 않고, 그 구별을 못 하는 채로 사실을 버리면 멀쩡한 근거가 사라진다.
    이 검증의 주 쓰임은 모델·프롬프트를 바꿀 때의 회귀 탐지(Eval)이지 회차 품질 판정이 아니다.

무자막 위키-only 폴백은 **어드민이 부재를 확정한 회차에만** 허용한다(확정 흐름은 mapping_validate).
버퍼 회차 = derive만 ×1콜(검역 미래 증거) — 종료·격리율 모수 제외이고 부재 확정도 요구하지 않는다.
"""

from __future__ import annotations

import json
import re
from collections import Counter
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from adapters.subs import SOURCE, SubsSourceError
from gates.name_exposure import present_surfaces, surface_match_core
from llm.observation import observed_redactions
from llm.prompts_subtitle import DERIVE_SCHEMA, KOREAN_PROSE_PATTERN
from observability.trace import MarkerKind
from orchestration.dag import SUBTITLE_DERIVE
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.subtitle.citations import CitationCheck, numbered_prompt, numbered_redaction, verify_citations
from pipeline.subtitle.ending import body_lines, episode_bounds
from pipeline.subtitle.enums import FactDropReason, SubtitleFactEvidence, SubtitleFactType, ensure_member
from pipeline.subtitle.name_boundary import compound_only
from pipeline.subtitle.name_fragments import NameFragments
from pipeline.subtitle.name_scan import NameSighting, dialogue_line, scan_name_sightings, strip_speaker_tags
from pipeline.subtitle.name_surface import accept_surface, surface_language
from pipeline.subtitle.ports import SubtitleDoc
from pipeline.subtitle.presence import resolve_presence, surface_key
from pipeline.subtitle.preview import anchors_in_preview
from pipeline.subtitle.ranges import compute_episode_scope
from pipeline.subtitle.records import Citation, EpisodeDeriveRecord, NameFragmentConfirmation, SubtitleFact
from pipeline.subtitle.source_copy import SourceCopyGuard
from pipeline.subtitle.speaker_reveal import SpeakerReveal, speaker_reveals

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_subtitle import SubtitlePromptStore
    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext

    from pipeline.collect.assets import CharacterCast
    from pipeline.subtitle.config import SubtitleConfig
    from pipeline.subtitle.ending import EpisodeBounds
    from pipeline.subtitle.ports import (
        EpisodeAxisPort,
        NameSurfacePort,
        SubtitleSource,
    )
    from pipeline.subtitle.store import SubtitleStore

MODEL_ROLE = "subtitle_derive"  # 재현율 검증 통과 모델만(경량 금지)

_KOREAN_PROSE = re.compile(KOREAN_PROSE_PATTERN)  # 모델 사실 서술의 언어 — 스키마 패턴과 같은 식


# ── 순수 파생 산출(target: derive 소비 — DB 무접근) ─────────────
@dataclass(frozen=True)
class DerivedFact:
    """LLM 파생 사실 1건(인용 포함 — 검증 전).

    `name_surface`는 이름 노출 사실에서만 채워진다 — 서술(`content`)과 자리를 나눈 **이름 표면**이고,
    서술이 그 자리에 오면 파서가 거부해 빈 값이 된다(그 사실은 이름 정책·reveal 하향 근거가 되지
    못한다 = 과차단 방향).
    """

    fact_type: str
    content: str
    citations: tuple[Citation, ...]
    name_surface: str = ""


@dataclass(frozen=True)
class DeriveOutput:
    """derive 순수 산출 — 파생 사실 + 사용 트랙 + 파싱 성공 여부(전체 실패 판별).

    `rejected_surfaces` = 표면 자리에 서술이 와서 거부한 건수(조용한 성공 금지 — 모델·프롬프트가
    계약을 안 지키고 있다는 신호이고, 그 회차의 이름 하향이 통째로 없어지는 원인이다).
    `malformed` = 형식이 깨져 파싱에서 떨어진 사실 항목 수(모델 사실 수·탈락 수의 일부로 기록된다).
    """

    facts: tuple[DerivedFact, ...]
    track: str
    parse_ok: bool = True  # False = 전체 실패(파싱 깨짐 — K 재호출 후 격리)
    rejected_surfaces: int = 0
    malformed: int = 0


@dataclass(frozen=True)
class RecallSignal:
    """산출량 참고 신호 — 자막 분량 대비 상대 비율과 기준 미만 여부(순수 판정·비차단)."""

    ratio: float | None  # 그라운딩 사실 수 / 대사 줄 수(줄이 0이면 None)
    dialogue_lines: int
    below_floor: bool


def recall_signal(*, fact_count: int, dialogue_lines: int, floor_ratio: float) -> RecallSignal:
    """산출량을 **자막 분량으로 나눠** 본다 — 절대 개수는 회차 길이를 구분하지 못한다.

    같은 5건이라도 대사 400줄 회차에서는 적고 40줄짜리 총집편에서는 정상이다. 절대 하한 하나로 두면
    조용한 회차가 늘 미달로 잡히고, 그것이 강등이던 시절엔 멀쩡한 사실까지 폐기됐다.

    줄 수가 0이면 비율이 정의되지 않는다 — 판정하지 않는다(빈 자막은 부재·소스 실패 축에서 잡힌다).
    """
    if dialogue_lines <= 0:
        return RecallSignal(ratio=None, dialogue_lines=dialogue_lines, below_floor=False)
    ratio = fact_count / dialogue_lines
    return RecallSignal(
        ratio=ratio, dialogue_lines=dialogue_lines, below_floor=ratio < floor_ratio
    )


def derive_once(
    *,
    doc: SubtitleDoc,
    model: str,
    llm: StructuredExtractionClient,
    prompts: SubtitlePromptStore,
    emphasis: bool = False,
) -> DeriveOutput:
    """자막 1회차 → 파생 사실(순수 — DB 무접근·부수효과 0). 러너의 `target: derive` 진입점.

    ⚠️ 영속·멱등 스킵·재개는 파이프라인 지휘자(노드) 몫 — 이 함수는 LLM 호출·파싱만(순수
    채점 함수와 동형). 원문(doc.lines)은 전이 — 저장·로깅 금지(마스킹은 llm/ 경계).

    채널은 **structured output**(`DERIVE_SCHEMA` responseSchema 강제)이다 — 이 모듈의 파싱 정책
    (전체 실패 = K회 재호출 후 격리)이 성립하려면 형식이 프롬프트 문면이 아니라 provider 쪽에서
    강제돼야 한다(문면 정본은 ai/ 레포 — 이 레포가 JSON 요구를 보장할 수 없다).
    """
    numbered = numbered_prompt(doc.lines)
    system = prompts.derive_system(emphasis=emphasis).text
    user = prompts.derive_user(numbered)
    # 자막 계열 콜이라 관측 레코드는 본문을 애초에 안 싣지만, 구간 표시는 그것과 별개로 남긴다:
    # 반출 표는 purpose 하나로 판정하므로 이 콜이 언젠가 반출 계열로 옮겨지면 표시가 없는 쪽이
    # 곧 유출이다. 표시가 붙어 있으면 그 이동이 자막 원문 노출을 데려오지 않는다.
    try:
        with observed_redactions(numbered_redaction(numbered, len(doc.lines))):
            raw = llm.complete_structured(
                model=model, system=system, user=user, schema=DERIVE_SCHEMA,
                purpose="subtitle:derive",
            )
    except AttributeError:
        # 산문 채널 회귀(complete_structured 부재)는 전송 실패가 아니다 — 조용히 격리로 접으면
        # 채널 어긋남이 결정적 스위트에서 은폐된다(픽스처 가드가 시끄럽게 죽는 것이 계약).
        raise
    except Exception:
        # **전송 실패도 파생 실패다**(채점과 같은 규율 — 파싱 실패와 같은 K 재호출 예산을 쓰고
        # 잔여면 「전체 실패」 격리로 수렴한다). 예외를 그대로 흘리면 이 회차에 파생 기록이 안
        # 남아 종료 판정 모수에서 통째로 빠진다 — 자막이 있는데 못 읽은 회차가 조용히 사라진다.
        return DeriveOutput(facts=(), track=doc.track, parse_ok=False)
    return _parse_derive(raw, doc.track)


def _parse_derive(raw: str, track: str) -> DeriveOutput:
    """LLM 응답(structured output) 파싱. JSON 깨짐·facts 부재 = 전체 실패(parse_ok=False).

    이름 노출 사실의 표면 필드는 여기서 **거부 판정**을 통과해야 산다 — 서술 문장이 표면 자리에 오면
    그 값만 버리고(사실은 서술로 유지) 거부 건수를 센다. 표면을 잃은 사실은 이름 정책 키도 하향 근거도
    되지 못하므로 실패 방향은 노출이 아니라 과차단이다.
    """
    try:
        data = json.loads(raw)
        facts_raw = data["facts"]
        if not isinstance(facts_raw, list):
            raise TypeError
    except (json.JSONDecodeError, KeyError, TypeError):
        return DeriveOutput(facts=(), track=track, parse_ok=False)

    facts: list[DerivedFact] = []
    rejected = 0
    malformed = 0
    for item in facts_raw:
        try:
            cites = tuple(
                Citation(line=int(c["line"]), quote=_quote_of(c)) for c in item["citations"]
            )
            fact_type = ensure_member(SubtitleFactType, str(item["fact_type"]))
            content = str(item["content"])
        except (KeyError, TypeError, ValueError):
            malformed += 1
            continue  # 개별 사실 파싱 실패 — 그것만 드롭(부분 오염, 나머지 유지)
        surface = ""
        if fact_type == SubtitleFactType.NAME_REVEAL.value:
            raw_surface = str(item.get("name_surface", "") or "")
            surface = accept_surface(raw_surface)
            if raw_surface.strip() and not surface:
                rejected += 1
        facts.append(
            DerivedFact(fact_type=fact_type, content=content, citations=cites, name_surface=surface)
        )
    return DeriveOutput(
        facts=tuple(facts), track=track, parse_ok=True, rejected_surfaces=rejected, malformed=malformed
    )


def _quote_of(citation: dict) -> str:
    """인용 원문 — 문자열이 아니면(결손·null) 빈 값이고, 빈 인용은 검증에서 떨어진다(fail-safe).

    옛 자리(claim)로 대체하지 않는다: 그 자리는 서술 언어로 번역된 주장이라 원문 대조 재료가 아니다.
    """
    quote = citation.get("quote")
    return quote if isinstance(quote, str) else ""


def _surface_key(surface: str) -> str:
    """이름 표기의 중복 판정 키 — **매처가 실제로 세는 글자**(접힘 후 분리자 제거 코어).

    문자열 정확 비교로는 같은 이름이 갈린다: 모델은 반각 가운뎃점을, 수집 로스터는 전각을 내고
    대소문자·발음기호도 축마다 다르다. 매처와 같은 좌표로 접으면 그 이형들이 한 키로 모인다.
    """
    return surface_match_core(surface)[1]


def spoken_in(surface: str, anchors: Sequence[int], lines: Sequence[str]) -> bool:
    """그 표기가 검증된 줄 가운데 하나의 **대사 부분**(화자 표기를 뗀 줄)에 이름으로 불렸는가.

    대사 부분은 두 줄로 끊긴 표기까지 뗀 줄이다 — 뒷줄의 「カルステン）」을 대사로 남기면 표기에만 있는
    이름을 든 모델 사실이 그대로 통과한다. 판정은 결정적 대사 스캔(`scan_name_sightings`)과 같다 — 엄격
    매처로 찾고, 가타카나 한 낱말 표기는 더 긴 말의 일부로만 쓰인 줄(「上腕二頭キング」·「リン800グラム」)을
    뺀다. 스캔만 거르고 여기서 거르지 않으면 모델이 그 줄을 근거로 든 사실로 같은 이름이 같은 회차에 열린다.
    """
    for anchor in anchors:
        if not 1 <= anchor <= len(lines):
            continue
        dialogue = dialogue_line(lines, anchor)
        if present_surfaces(dialogue, [surface], strict=True) and not compound_only(dialogue, surface):
            return True
    return False


# ── 결정적 근거 축 — 노드와 재처리 명령이 같은 함수를 쓴다 ───────────────
# 재처리 명령(`pipeline.subtitle.rescan`)은 이미 파생된 회차의 결정적 사실만 새 규칙으로 다시 만든다. 경계·
# 스캔·사실 조립을 노드와 따로 두면 같은 자막에서 재처리한 회차와 새로 파생한 회차의 근거가 갈리고, 규칙을
# 고칠 때마다 두 벌을 맞춰야 한다. 그래서 한 벌만 둔다.
def episode_view(doc: SubtitleDoc) -> tuple[EpisodeBounds, SubtitleDoc]:
    """회차 경계와 근거 축이 볼 자막 — 경계는 여기서 한 번만 잡아 모든 축에 같이 건다.

    축마다 따로 잡으면 같은 줄이 한쪽에서는 근거가 되고 다른 쪽에서는 빠진다. 엔딩 위치에 맞춰 예고를 가르고,
    줄 목록으로 잡은 엔딩의 뒤 구간(덤·C파트·표지 없는 예고)은 잘라낸 앞부분만 돌려준다 — 뒤만 자르므로 줄
    번호는 원래 그대로다. 문서에 큐(표시 시각)가 있으면 줄 목록으로 못 잡은 엔딩을 시각으로 잡는다. 돌려주는
    자막에는 큐를 싣지 않는다 — 경계 판정 말고는 큐를 읽는 축이 없다.
    """
    bounds = episode_bounds(doc.lines, doc.track, doc.cues)
    return bounds, SubtitleDoc(track=doc.track, lines=body_lines(doc.lines, bounds))


def cast_of(names: NameSurfacePort | None, anime: int) -> list[CharacterCast]:
    """출연 목록 — 이름 포트가 없거나 출연 목록 읽기가 없으면(미배선 픽스처) 빈 목록."""
    reader = getattr(names, "character_cast", None) if names is not None else None
    return list(reader(anime)) if reader is not None else []


def dialogue_sightings(lines: Sequence[str], surfaces: Iterable[str]) -> tuple[NameSighting, ...]:
    """이름 표기를 자막 **대사**에 훑는다 — 줄 번호는 1:1로 보존된다(표기를 뗀 줄도 같은 자리에 남는다).

    줄 머리 화자 표기는 떼고 훑는다 — 표기는 제작자가 붙인 이름이라 대사에서 불린 것이 아니고, 그대로
    두면 표기 한 줄이 대사보다 먼저 이름을 연다(화자 표기 근거는 `speaker_reveals`가 따로 센다).
    """
    return scan_name_sightings(strip_speaker_tags(lines), surfaces)


@dataclass(frozen=True)
class EpisodeNameScan:
    """한 회차 대사 스캔 — 전체 표기 스캔과 이름 조각 스캔을 합친 최초 등장 + 이 회차가 확인해 준 조각.

    `fragment_surfaces`는 조각 스캔이 낸 표기다(근거 축은 둘 다 대사 스캔이라 사실에는 갈려 남지 않는다 —
    진단과 재처리 보고만 가른다).
    """

    sightings: tuple[NameSighting, ...] = ()
    fragment_surfaces: frozenset[str] = frozenset()
    confirmations: tuple[NameFragmentConfirmation, ...] = ()


def scan_episode_names(
    anime: int,
    ordinal: int,
    lines: Sequence[str],
    surfaces: Iterable[str],
    cast: Sequence[CharacterCast],
    earlier: Iterable[NameFragmentConfirmation],
) -> EpisodeNameScan:
    """회차 대사에서 수집 표기 전체와 이름 조각을 훑는다 — 노드와 재처리 명령이 같은 함수를 쓴다.

    `earlier`는 앞 회차들이 확인해 준 조각이다(이 회차 이후 것은 무시한다). 이 회차가 확인한 조각은 이
    회차부터 쓴다. 조각과 같은 표면은 전체 표기 스캔에서 뺀다 — 조각 사실이 이름 정책 행의 표면으로
    들어가면 다음 잡의 전체 표기 스캔 대상이 되는데, 그 스캔은 가타카나 경계만 보는 엄격 매처라 「フォル」
    같은 조각이 경계 검사 없이 「フォル盆地」에 걸려 공개가 앞당겨진다. 어느 인물의 전체 이름과 같은 표면은
    빼지 않는다.
    """
    fragments = NameFragments(cast)
    found = tuple(
        NameFragmentConfirmation(anime_id=anime, episode_ordinal=ordinal, surface=surface, entity_ref=ref)
        for surface, ref in fragments.confirmations(lines)
    )
    confirmed = [item for item in earlier if item.episode_ordinal < ordinal] + list(found)
    skip = fragments.scan_keys(confirmed, ordinal)
    universe = [surface for surface in surfaces if surface_key(surface) not in skip]
    full = dialogue_sightings(lines, universe)
    by_fragment = fragments.scan(strip_speaker_tags(lines), confirmed, ordinal)
    first: dict[str, int] = {}
    for sighting in (*full, *(NameSighting(surface=f.surface, line=f.line) for f in by_fragment)):
        first[sighting.surface] = min(first.get(sighting.surface, sighting.line), sighting.line)
    merged = tuple(
        sorted(
            (NameSighting(surface=surface, line=line) for surface, line in first.items()),
            key=lambda sighting: (sighting.line, sighting.surface),
        )
    )
    return EpisodeNameScan(
        sightings=merged,
        fragment_surfaces=frozenset(f.surface for f in by_fragment),
        confirmations=found,
    )


def scanned_name_facts(
    anime: int,
    ordinal: int,
    track: str,
    sightings: Sequence[NameSighting],
    grounded: Sequence[SubtitleFact],
    version: str,
    preview_start: int | None,
) -> list[SubtitleFact]:
    """스캔 등장 → 이름 노출 사실. 모델이 이미 낸 표기는 싣지 않는다.

    중복 판정은 **매처 좌표**(접힘 후 분리자 제거 코어)로 한다 — 모델은 가운뎃점 폭이나 표기
    이형이 갈린 값을 내므로 문자열 정확 비교로는 같은 이름이 두 사실로 남는다. 중복 자체는 노출
    판정을 바꾸지 않지만(둘 다 같은 회차·같은 이름), 회차 사실 목록이 같은 이름으로 부풀면
    어드민 검수 표면과 산출량 진단이 함께 흐려진다.

    그라운딩은 검증이 아니라 **구성**으로 참이다: 이 표기가 그 줄에 있다는 것을 방금 결정적으로
    확인해서 만든 사실이라, 모델 사전지식을 잡으려는 인용 검증을 다시 걸 대상이 아니다.
    """
    if not sightings:
        return []
    seen = {_surface_key(fact.name_surface) for fact in grounded if fact.name_surface}
    facts: list[SubtitleFact] = []
    for sighting in sightings:
        key = _surface_key(sighting.surface)
        if not key or key in seen:
            continue
        seen.add(key)
        anchors = (sighting.line,)
        facts.append(
            SubtitleFact(
                anime_id=anime,
                episode_ordinal=ordinal,  # 코드 스탬프(회차 좌표는 코드 스탬프)
                fact_type=SubtitleFactType.NAME_REVEAL.value,
                content=f"자막이 「{sighting.surface}」 표기로 이름을 부른다",
                track=track,
                max_episode_touched=ordinal,  # 코드 스탬프(회차 좌표는 코드 스탬프)
                version_hash=version,
                line_anchors=anchors,
                grounded=True,
                name_surface=sighting.surface,
                name_lang=surface_language(sighting.surface),
                is_preview=anchors_in_preview(anchors, preview_start),
                evidence=SubtitleFactEvidence.SCAN_MENTION.value,
            )
        )
    return facts


def speaker_name_facts(
    anime: int,
    ordinal: int,
    track: str,
    speakers: Sequence[SpeakerReveal],
    earlier: Sequence[SubtitleFact],
    version: str,
    preview_start: int | None,
) -> list[SubtitleFact]:
    """화자 표기 근거 → 이름 노출 사실. 같은 표기가 이미 본편 근거로 있으면 싣지 않는다.

    중복 판정은 스캔분과 같은 매처 좌표다. 다만 앞선 근거가 **예고 구간**뿐이면 싣는다 — 예고 근거는
    다음 화로 밀리므로, 본편에서 규칙을 채운 표기를 그 때문에 버리면 이 회차 공개가 한 화 늦어진다.

    서술은 고정 문구에 표기 문자열 하나만 담는다(대사 원문은 싣지 않는다). 그라운딩은 스캔분과 같이
    구성으로 참이다 — 그 줄 머리에 그 표기가 있다는 것을 방금 결정적으로 확인해서 만든 사실이다.
    """
    if not speakers:
        return []
    seen = {
        _surface_key(fact.name_surface)
        for fact in earlier
        if fact.name_surface and not fact.is_preview
    }
    facts: list[SubtitleFact] = []
    for reveal in speakers:
        key = _surface_key(reveal.surface)
        if not key or key in seen:
            continue
        seen.add(key)
        facts.append(
            SubtitleFact(
                anime_id=anime,
                episode_ordinal=ordinal,  # 코드 스탬프(회차 좌표는 코드 스탬프)
                fact_type=SubtitleFactType.NAME_REVEAL.value,
                content=f"자막 화자 표기가 「{reveal.surface}」로 이름을 붙인다",
                track=track,
                max_episode_touched=ordinal,  # 코드 스탬프(회차 좌표는 코드 스탬프)
                version_hash=version,
                line_anchors=reveal.lines,
                grounded=True,
                name_surface=reveal.surface,
                name_lang=surface_language(reveal.surface),
                is_preview=anchors_in_preview(reveal.lines, preview_start),
                evidence=SubtitleFactEvidence.SCAN_SPEAKER.value,
            )
        )
    return facts


def admission(
    fact: DerivedFact,
    lines: Sequence[str],
    segments: Sequence[int | None],
    guard: SourceCopyGuard,
) -> tuple[CitationCheck, str]:
    """모델 사실 1건의 적재 판정 — (인용 검증 결과, 탈락 사유). 사유가 빈 값이면 적재한다.

    인용 검증이 먼저다: 인용이 안 맞는 것은 사전지식 신호라 사유로 더 강하다. 인용이 맞은 사실만 서술이
    대사를 옮겼는지, 서술이 한국어인지 본다. 저장 단계와 산출량 재추출의 판 비교가 이 한 술어를 쓴다 —
    갈리면 저장에서 떨어질 사실이 많은 판이 재추출에서 이긴다.

    서술 언어는 스키마 패턴(`KOREAN_PROSE_PATTERN`)이 생성 단계에서 묶지만, 패턴을 강제하지 못하는 경로(엄격
    구조화 출력이 아닌 provider·픽스처)로 들어온 일본어 서술이 그대로 저장되지 않게 같은 식으로 한 번 더 본다.
    """
    check = verify_citations(fact.citations, lines, segment_starts=segments)
    if not check.all_grounded:
        return check, check.drop_reason
    if guard.copies(fact.content):
        return check, FactDropReason.CONTENT_COPIES_SOURCE.value
    if not _KOREAN_PROSE.fullmatch(fact.content):
        return check, FactDropReason.CONTENT_NOT_KOREAN.value
    return check, ""


@dataclass(frozen=True)
class _Persisted:
    """한 회차 적재분 — 근거 축별 사실 + 화자 표기에만 이름이 있어 표기를 비운 모델 사실 수 + 적재 판정
    (`admission`)에서 떨어진 모델 사실의 사유별 건수."""

    grounded: list[SubtitleFact]
    scanned: list[SubtitleFact]
    speaker: list[SubtitleFact]
    label_only_surfaces: int
    citation_drops: Counter[str] = field(default_factory=Counter)


@dataclass(frozen=True)
class _DropTally:
    """모델 산출의 적재 전 탈락 집계 — 모델 사실 수(형식 깨진 항목 포함)·탈락 수·사유별 건수(사유 이름순)."""

    model_facts: int
    dropped: int
    reasons: tuple[tuple[str, int], ...]

    @staticmethod
    def of(out: DeriveOutput, citation_drops: Counter[str]) -> _DropTally:
        reasons = Counter(citation_drops)
        if out.malformed:
            reasons[FactDropReason.MALFORMED.value] += out.malformed
        return _DropTally(
            model_facts=len(out.facts) + out.malformed,
            dropped=sum(reasons.values()),
            reasons=tuple(sorted(reasons.items())),
        )

    def detail(self) -> str:
        """경보·진단용 한 줄 — 사유 이름과 건수뿐이다(원문 없음)."""
        return ", ".join(f"{reason} {count}" for reason, count in self.reasons)


# ── ②′ 노드 ─────────────────────────────────────────────────────────
class SubtitleDeriveNode:
    """`subtitle_derive` 노드(ISOLATE_PROCEED). 러너가 mapping_validate 통과 후 집행."""

    node_id: str = SUBTITLE_DERIVE

    def __init__(
        self,
        *,
        store: SubtitleStore,
        adapter: SubtitleSource,
        axis: EpisodeAxisPort,
        llm: StructuredExtractionClient,
        prompts: SubtitlePromptStore,
        subtitle_config: SubtitleConfig,
        names: NameSurfacePort | None = None,
    ) -> None:
        self._store = store
        self._adapter = adapter
        self._axis = axis
        self._llm = llm
        self._prompts = prompts
        self._config = subtitle_config
        # 미배선(None)이면 결정적 스캔 없이 종전대로 LLM 파생 사실만이 노출 근거다 — 근거가 주는
        # 방향이라 마스킹이 느슨해지지 않는다(과차단).
        self._names = names

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        if config.review_only:
            # 검수 전용 프로파일(OpenAI 대체) — 자막 derive는 새 회차 재료라 돌리지 않는다. 기존 기록은 그대로
            # 쓰이고, 격리된 회차는 다음 기본 프로파일 잡이 다시 집는다.
            return []
        scope = compute_episode_scope(job, self._axis, self._config.buffer_k)
        anime = job.anime_id
        units: list[Unit] = []
        for n in scope.generation:
            units.append(
                Unit(
                    node=self.node_id,
                    key=unit_key(self.node_id, "episode", anime=anime, n=n),
                    coords={"anime": anime, "n": n},
                )
            )
        for n in scope.buffer:
            units.append(
                Unit(
                    node=self.node_id,
                    key=unit_key(self.node_id, "episode", anime=anime, buffer=True, n=n),
                    coords={"anime": anime, "n": n, "buffer": True},
                )
            )
        return units

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        ordinal = int(unit.coords["n"])
        is_buffer = bool(unit.coords.get("buffer", False))
        model = ctx.config.models[MODEL_ROLE]

        try:
            doc = self._adapter.fetch_subtitle(ctx.job.anime_id, ordinal)
        except SubsSourceError:
            # 소스 조회 실패를 예외로 흘려보내면 이 회차에 derive 기록이 남지 않아 종료 판정의
            # 모수에서 통째로 빠진다 — 자막이 있는데 못 받은 회차가 아무 흔적 없이 지나간다.
            # 실행 실패 축이므로 격리로 계상한다(무자막 폴백과 섞지 않는다).
            return self._record_isolated(ctx, ordinal, is_buffer, 0, "자막 조회 실패 — 소스 에러")
        if doc is None:
            return self._record_absent(ctx, ordinal, is_buffer)
        return self._derive_and_persist(ctx, ordinal, doc, model, is_buffer)

    def _derive_and_persist(
        self, ctx: NodeContext, ordinal: int, doc: SubtitleDoc, model: str, is_buffer: bool
    ) -> RunResult:
        anime = ctx.job.anime_id
        # 본편 밖 구간의 경계는 한 번만 잡고 모든 근거 축에 같이 건다 — 재처리 명령도 같은 함수로 잡는다.
        # 줄 목록으로 잡은 엔딩의 뒤 구간은 잘라낸 앞부분만 넘긴다 — 모델이 그 줄을 보지 않고, 인용 검증·스캔·
        # 화자 표기 집계·등장 근거도 같은 줄 집합을 본다. 예고와 달리 다음 화로 미루지 않는다(그 구간 사실이
        # 아예 없다). 시각으로 잡은 엔딩의 뒤 블록은 잘라내지 않고 예고 시작에 들어 있다(다음 화로 미룬다).
        full_lines = len(doc.lines)
        bounds, doc = episode_view(doc)
        preview_start = bounds.preview_start
        # 인용 원문을 여러 줄 이어 대조할 때 넘지 않는 경계 — 예고 시작과 잘라낸 엔딩 뒤 시작. 잘라낸 줄은
        # 모델이 보지 않아 인용되면 줄 부재로 떨어지지만, 경계를 함께 넘기면 그 판정이 줄 목록 길이에만
        # 기대지 않는다.
        segments = (preview_start, bounds.post_ending_start)
        k = self._config.derive_retry_k
        parse_retries = 0
        out = derive_once(doc=doc, model=model, llm=self._llm, prompts=self._prompts)

        # 전체 실패(파싱 깨짐·호출 실패 잔여) = K회 재호출 후 격리.
        while not out.parse_ok and parse_retries < k:
            parse_retries += 1
            out = derive_once(doc=doc, model=model, llm=self._llm, prompts=self._prompts)
        if not out.parse_ok:
            return self._record_isolated(ctx, ordinal, is_buffer, parse_retries, "전체 실패 — 파싱/호출 잔여")

        out, recall_retries = self._retry_if_barren(
            out, doc, model, is_buffer, self._config.derive_recall_retry_k, segments
        )
        scan = self._scan_names(anime, ordinal, doc)
        sightings = scan.sightings
        speakers = self._speaker_reveals(anime, doc, preview_start)
        version = self._facts_hash(ordinal, out, sightings, speakers, bounds)
        persisted = self._verify_and_persist(
            anime, ordinal, out, doc, sightings, speakers, version, preview_start, segments
        )
        if self._names is not None:
            # 확인된 조각은 다음 회차가 읽는다 — 자막 원문은 비저장이라 지금 남기지 않으면 되살릴 수 없다.
            self._store.put_name_fragments(anime, ordinal, list(scan.confirmations))
        grounded, scanned, speaker_facts = persisted.grounded, persisted.scanned, persisted.speaker
        drops = _DropTally.of(out, persisted.citation_drops)
        signal = recall_signal(
            # 모수는 **모델 산출분만**이다. 결정적 스캔분을 함께 세면 로스터가 큰 작품에서 비율이
            # 늘 기준을 넘어, 모델이 그 회차에서 사실을 거의 못 뽑은 것이 신호로 드러나지 않는다 —
            # 이 신호의 쓰임이 모델·프롬프트 회귀 탐지라 그 혼입은 신호를 통째로 무의미하게 만든다.
            fact_count=len(grounded),
            dialogue_lines=len(doc.lines),
            floor_ratio=self._config.recall_signal_ratio,
        )
        # 참고 신호는 경보 채널에 올리지 않는다 — 게시를 막지도, 사람 조치를 요구하지도 않는 값이라
        # 경보로 흘리면 실제로 잡을 세우는 마커들 사이에 섞여 채널의 신호 대 잡음을 떨어뜨린다.
        # 도달 경로는 아래 기록 행과 그 위의 어드민 읽기 표면이다.
        self._store.put_episode_derive(
            EpisodeDeriveRecord(
                anime_id=anime, episode_ordinal=ordinal, status="ok",
                fact_count=len(grounded) + len(scanned) + len(speaker_facts), track=out.track,
                # 파싱 실패 재호출 + 산출량 미달 재호출 — 「이 회차에 몇 번 더 태웠나」가 한 축이다.
                retry_count=parse_retries + recall_retries,
                is_buffer=is_buffer,
                dialogue_line_count=signal.dialogue_lines,
                recall_ratio=signal.ratio,
                recall_signal_ratio=self._config.recall_signal_ratio,
                # 버퍼 회차는 검역 증거 공급용 1콜이라 산출량 판정 대상이 아니다.
                recall_signal=signal.below_floor and not is_buffer,
                marker=("모델이 이 회차 자막에서 충분한 사실을 못 뽑았을 가능성"
                        if signal.below_floor and not is_buffer else ""),
                model_fact_count=drops.model_facts,
                dropped_fact_count=drops.dropped,
                drop_reasons=drops.reasons,
            )
        )
        if drops.model_facts and not grounded:
            # 모델이 사실을 냈는데 하나도 적재되지 않았다 — 산출량 신호만으로는 「덜 뽑았다」와 갈리지 않아,
            # 인용 검증이 전량을 버리던 동안 아무 흔적 없이 지나갔다. 모델·프롬프트·검증 계약 어긋남 신호다.
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"derive:n={ordinal}",
                detail=f"모델 사실 {drops.model_facts}건 전량 적재 전 탈락({drops.detail()})",
            )
        if out.rejected_surfaces:
            # 표면 자리에 서술이 온 건수 — 조용히 넘기면 그 회차의 이름 하향이 통째로 사라진 채
            # 아무 흔적도 남지 않는다(실검수에서 문장형 정책 행이 절반 가까이 쌓인 경로).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"derive:n={ordinal}",
                detail=f"이름 표면 거부 {out.rejected_surfaces}건(서술문 유입)",
            )
        persisted_facts = (*grounded, *scanned, *speaker_facts)
        named = sum(1 for fact in persisted_facts if fact.name_surface)
        return RunResult(
            output_hash=version,
            isolated=False,
            detail={
                **_bounds_detail(bounds),
                # 잘라낸 엔딩 뒤 줄 수 — 산출량 신호의 분모(대사 줄 수)는 모델이 본 줄만 센다.
                "post_ending_lines": full_lines - len(doc.lines),
                "name_surfaces": named,
                "rejected_surfaces": out.rejected_surfaces,
                "preview_facts": sum(1 for fact in persisted_facts if fact.is_preview),
                # 결정적 스캔이 낸 몫 — 모델 산출과 갈라 놓는다. 둘을 합쳐 놓으면 이 회차의 노출
                # 근거가 어느 축에서 왔는지 사라져, 모델 산출이 통째로 비어도 합계만 보고 넘어간다.
                "scanned_names": len(scanned),
                # 그중 이름 조각 스캔이 낸 몫과, 이 회차가 확인해 준 조각 수.
                "fragment_names": sum(1 for f in scanned if f.name_surface in scan.fragment_surfaces),
                "fragment_confirmations": len(scan.confirmations),
                # 화자 표기 규칙이 낸 몫도 같은 이유로 따로 센다.
                "speaker_names": len(speaker_facts),
                # 화자 표기에만 이름이 있어 표기를 비운 모델 사실 수 — 0이 아니면 모델이 화자 표기를
                # 이름 공개로 읽고 있다는 신호다(사실 자체는 서술로 남았다).
                "label_only_surfaces": persisted.label_only_surfaces,
                # 모델이 낸 사실 수와 적재 전 탈락 수·사유 — 파생 기록 행에도 같은 값이 남는다.
                "model_facts": drops.model_facts,
                "dropped_facts": drops.dropped,
                "drop_reasons": dict(drops.reasons),
            },
        )

    def _retry_if_barren(
        self,
        out: DeriveOutput,
        doc: SubtitleDoc,
        model: str,
        is_buffer: bool,
        k: int,
        segments: Sequence[int | None],
    ) -> tuple[DeriveOutput, int]:
        """산출량이 기준 미만이면 **재현율 강화 문면으로 다시 뽑고, 가장 많이 나온 판을 쓴다**.

        종전 재호출은 파싱 실패에만 걸렸다 — 「형식은 멀쩡한데 내용이 거의 없는」 산출은 그대로
        영속됐다. 실측이 그 구멍을 보여줬다: 4화가 501줄에서 5건만 남아 비율 0으로 신호가 섰는데,
        같은 자막·같은 모델로 3회 다시 뽑자 40·40·51건이 나왔다(다른 회차 대역과 같다). 그날 그
        호출이 이상치였을 뿐이고, 그 이상치가 **직전 판을 덮어써서** 33건 있던 회차가 5건이 됐다.

        횟수(`k`)는 파싱 실패 재호출과 따로인 `derive_recall_retry_k`다(0 = 끔 — 운영은 끈다). 한 값을
        공유하던 동안 같은 문면으로 두 번 더 부르기만 해 파생 단계 비용의 약 3분의 2를 썼다. 켤 때는
        재현율 강화 문면을 붙인다 — 같은 문면 재호출은 이상치를 피하는 것 말고는 바뀌는 것이 없다.

        **더 나은 판만 채택한다.** 재호출이 더 적게 나오면 첫 판을 지킨다 — 그러지 않으면 지금
        고치려는 손실(나쁜 판이 좋은 판을 덮어씀)이 재호출 안에서 그대로 재발한다.

        판정 모수는 **인용 검증을 통과한 수**다. 모델이 낸 개수로 재면 근거 없는 사실을 많이 지어낸
        판이 이기는데, 그 판은 저장 단계에서 어차피 떨어져 같은 자리로 돌아온다.

        버퍼 회차는 대상이 아니다 — 검역 증거 공급용 1콜이라 산출량 판정 자체를 받지 않는다
        (신호를 `not is_buffer`로 끄는 것과 같은 근거).

        기준을 넘지 못한 채 소진해도 **격리하지 않는다**. 산출량이 적다는 사실은 격리도 강등도 아닌
        참고 신호라는 기존 판단은 그대로다(짧은 회차·총집편이 늘 미달로 잡히던 자리) — 이 변경은
        「한 번 더 뽑아본다」까지이고, 그 뒤의 처리는 종전 그대로 신호와 배지다.
        """
        if is_buffer or k <= 0:
            return out, 0
        best, best_count = out, self._grounded_count(out, doc, segments)
        retries = 0
        while retries < k and self._below_floor(best_count, doc):
            retries += 1
            candidate = derive_once(
                doc=doc, model=model, llm=self._llm, prompts=self._prompts, emphasis=True
            )
            if not candidate.parse_ok:
                continue
            count = self._grounded_count(candidate, doc, segments)
            if count > best_count:
                best, best_count = candidate, count
        return best, retries

    def _grounded_count(
        self, out: DeriveOutput, doc: SubtitleDoc, segments: Sequence[int | None]
    ) -> int:
        """적재될 사실 수 — 영속 전에 재는 산출량 모수(저장 단계와 같은 술어 `admission`)."""
        guard = SourceCopyGuard(doc.lines)
        return sum(1 for fact in out.facts if not admission(fact, doc.lines, segments, guard)[1])

    def _below_floor(self, fact_count: int, doc: SubtitleDoc) -> bool:
        return recall_signal(
            fact_count=fact_count,
            dialogue_lines=len(doc.lines),
            floor_ratio=self._config.recall_signal_ratio,
        ).below_floor

    def _verify_and_persist(
        self,
        anime: int,
        ordinal: int,
        out: DeriveOutput,
        doc: SubtitleDoc,
        sightings: Sequence[NameSighting],
        speakers: Sequence[SpeakerReveal],
        version: str,
        preview_start: int | None,
        segments: Sequence[int | None] = (),
    ) -> _Persisted:
        """라인 인용 결정적 검증 → 그라운딩된 사실만 subtitle_fact 영속(부분 오염 = 그 사실 드롭).

        인용이 맞아도 서술이 자막 대사를 글자째 옮긴 사실은 떨어진다(`admission`). 영속되는 것은 서술·표면·줄
        번호·판정뿐이고 인용 원문(quote)은 어디에도 실리지 않는다 — 원문 그 자체라 대조에만 쓰고 버린다.

        예고 구간 판정은 **검증된 앵커 위에서** 한다 — 모델이 주장한 위치가 아니라 인용 검증을 통과한
        줄 번호가 그 사실이 어디서 왔는지의 유일한 근거다. 대사 없는 줄이라 판정에서 빠진 인용의 줄도
        실재하는 줄이라 앵커에 남고 예고 판정에 든다(빼면 예고 쪽 근거를 놓치는 방향이다). 예고 구간에 걸친
        사실은 플래그만 달고 버리지 않는다(다음 화 사실로서는 유효하다 — 컷오프 판정이 N+1로 취급한다).

        이름 공개 사실의 표기는 원문이 대사와 맞은 줄(`spoken_anchors`)의 **대사 부분**에 실제로 있어야
        산다. 인용 원문은 대사 부분과 대조하므로 표기만 옮긴 인용은 맞지 않고, 표기만 있는 줄을 가리킨 인용은
        판정에서 빠져 그 줄에 들지 않는다. 그래도 대사를 옮긴 인용으로 통과한 사실의 표기가 그 줄의
        화자 표기에만 있을 수 있다(줄 머리가 「（ジーク）」이고 대사에는 이름이 없는 줄) — 그대로 두면 결정적
        축에서 막은 화자 표기 공개가 모델 축으로 새어 든다. 대조는 결정적 스캔과 같은 판정(엄격 매처 + 더
        긴 말의 일부로만 쓰인 가타카나 낱말 제외 — `spoken_in`)이고, 못 찾으면 표기만 비운다: 서술은 남고
        이 사실이 공개 근거가 되지 못할 뿐이다. 모델이 표기를 다른 문자 체계로 내도 여기서 떨어지므로 실패
        방향은 과차단이다.

        결정적 이름 스캔분과 화자 표기 근거는 같은 배치에 실어 한 번에 영속한다(버전 = 세 축의 합). 반환은
        축별 세 갈래다 — 산출량 신호가 모델 축만 세야 하고, 진단에서도 근거의 출처가 갈려 있어야 한다.
        """
        grounded: list[SubtitleFact] = []
        label_only = 0
        drops: Counter[str] = Counter()
        guard = SourceCopyGuard(doc.lines)
        for fact in out.facts:
            check, reason = admission(fact, doc.lines, segments, guard)
            if reason:
                drops[reason] += 1
                continue  # 인용 부재/불일치(사전지식 의심)·대사를 옮긴 서술 → 그 사실만 드롭
            surface = fact.name_surface
            if surface and not spoken_in(surface, check.spoken_anchors, doc.lines):
                surface = ""
                label_only += 1
            grounded.append(
                SubtitleFact(
                    anime_id=anime,
                    episode_ordinal=ordinal,  # 코드 스탬프(회차 좌표는 코드 스탬프)
                    fact_type=fact.fact_type,
                    content=fact.content,
                    track=out.track,
                    max_episode_touched=ordinal,  # 코드 스탬프(회차 좌표는 코드 스탬프)
                    version_hash=version,
                    line_anchors=check.line_anchors,
                    grounded=True,
                    name_surface=surface,
                    # 언어 태그는 코드 스탬프 — 모델이 말한 언어를 믿지 않는다(회차 좌표와 같은 규율).
                    name_lang=surface_language(surface),
                    is_preview=anchors_in_preview(check.line_anchors, preview_start),
                    evidence=SubtitleFactEvidence.MODEL.value,
                )
            )
        scanned = scanned_name_facts(
            anime, ordinal, out.track, sightings, grounded, version, preview_start
        )
        speaker = speaker_name_facts(
            anime, ordinal, out.track, speakers, [*grounded, *scanned], version, preview_start
        )
        self._store.put_facts(anime, ordinal, out.track, [*grounded, *scanned, *speaker], version)
        self._persist_presence(anime, ordinal, out.track, doc, preview_start)
        return _Persisted(
            grounded=grounded,
            scanned=scanned,
            speaker=speaker,
            label_only_surfaces=label_only,
            citation_drops=drops,
        )

    def _persist_presence(
        self, anime: int, ordinal: int, track: str, doc: SubtitleDoc, preview_start: int | None
    ) -> None:
        """회차 등장 인물 근거(화자 표기·이름 언급) — 결정적·LLM 무관, 그 (회차×트랙)을 통째로 교체.

        차회 예고 구간의 줄은 보지 않는다. 예고에 나오는 인물은 다음 화 인물이라, 그 줄의 화자 표기·이름
        언급을 이 회차 등장으로 남기면 능력표가 아직 안 나온 인물의 능력을 이 회차에 싣는다. 예고 사실처럼
        다음 화로 미루지도 않는다 — 등장 근거는 그 회차 자막에서만 나오고, 다음 화 자막이 같은 인물을 직접
        증언한다. 뒤만 자르므로 남은 행의 줄 번호는 원래 그대로다.

        이름 포트가 출연 목록을 못 주면(미배선 픽스처) 화자 표기만 참조 없이 남는다 — 소비처는 잇지
        못한 행을 쓰지 않으므로 근거가 줄 뿐 잘못 잇지는 않는다.
        """
        lines = doc.lines if preview_start is None else doc.lines[: max(preview_start - 1, 0)]
        rows = resolve_presence(anime, ordinal, track, lines, cast_of(self._names, anime))
        self._store.put_presence(anime, ordinal, track, rows)

    # ── 결정적 이름 스캔(비LLM 노출 근거 축) ─────────────────────────
    def _scan_names(self, anime: int, ordinal: int, doc: SubtitleDoc) -> EpisodeNameScan:
        """수집된 이름 표기와 이름 조각을 자막 대사에 훑는다(포트 미배선이면 빈 결과 — `scan_episode_names`).

        앞 회차들이 확인해 준 조각을 저장소에서 읽는다 — 출연 목록이 없으면 조각도 확인도 없다.
        """
        if self._names is None:
            return EpisodeNameScan()
        earlier = [
            item for item in self._store.name_fragments(anime) if item.episode_ordinal < ordinal
        ]
        return scan_episode_names(
            anime,
            ordinal,
            doc.lines,
            self._names.known_name_surfaces(anime),
            cast_of(self._names, anime),
            earlier,
        )

    def _speaker_reveals(
        self, anime: int, doc: SubtitleDoc, cutoff: int | None
    ) -> tuple[SpeakerReveal, ...]:
        """화자 표기 규칙을 통과한 이름 — 출연 목록이 없으면(미배선 픽스처) 빈 결과.

        출연 목록이 없으면 유일성·정체 별칭을 판정할 재료가 없다. 그 상태로 표기를 세면 규칙의 방어선이
        통째로 빠지므로 세지 않는다(근거가 주는 방향 — 과차단).
        """
        return speaker_reveals(doc.lines, cast_of(self._names, anime), cutoff=cutoff)

    def _record_absent(self, ctx: NodeContext, ordinal: int, is_buffer: bool) -> RunResult:
        """자막 부재 — **어드민이 확정한 회차만** 위키-only 폴백으로 진행한다.

        버퍼 회차는 검역 증거 공급이 목적이라 확보 실패가 정상 범위이고 잡을 세우지 않는다.
        생성 구간 회차인데 확정이 없다면 앞단 검증이 세웠어야 할 잡이 여기까지 온 것이므로, 조용히
        폴백하지 않고 격리한다 — 무자막 생성은 사람이 승인한 뒤에만 일어난다는 규율이 여기서도 같다.
        """
        anime = ctx.job.anime_id
        if not self._adapter.enabled:
            # 소스를 끈 잡은 자막 없이 가는 것이 그 설정의 의미다 — 회차마다 부재 확인을 요구하면
            # 토글 한 번이 확인 요구 N건이 된다.
            return self._record_wiki_only(ctx, ordinal, is_buffer, "자막 소스 비활성 — 위키-only 진행")
        confirmed = self._store.absence_issue(anime, SOURCE, ordinal)
        if not is_buffer and (confirmed is None or not confirmed.is_confirmed):
            return self._record_isolated(
                ctx, ordinal, is_buffer, 0, "자막 부재 미확정 — 어드민 확인 전 진행 불가"
            )
        return self._record_wiki_only(
            ctx, ordinal, is_buffer,
            "버퍼 회차 자막 확보 실패(검역 증거 축소)" if is_buffer
            else "부재 확정 후 위키-only 진행(검역 예외 마커)",
        )

    def _record_wiki_only(
        self, ctx: NodeContext, ordinal: int, is_buffer: bool, marker: str
    ) -> RunResult:
        """자막 없이 위키 산문만으로 진행한 회차를 기록한다(격리 아님)."""
        self._store.put_episode_derive(
            EpisodeDeriveRecord(
                anime_id=ctx.job.anime_id, episode_ordinal=ordinal, status="fallback",
                fact_count=0, track=None,
                is_fallback=True, is_buffer=is_buffer, sentinel_names_masked=True,
                marker=marker,
            )
        )
        # 관측 경보(폴백 발생 가시화 — 조용한 성공 0). 진단 문자열만 남긴다(원문 금지).
        ctx.observer.mark(
            MarkerKind.ISOLATION, subject=f"derive:n={ordinal}", detail="무자막 폴백", alerting=True
        )
        return RunResult(output_hash=input_hash({"derive": "fallback", "n": ordinal}), isolated=False)

    def _record_isolated(
        self, ctx: NodeContext, ordinal: int, is_buffer: bool, retries: int, reason: str
    ) -> RunResult:
        """전체 실패 K회 후 그 회차 격리 + 마커 + 경보(structured output이 못 잡는 실패 계열)."""
        self._store.put_episode_derive(
            EpisodeDeriveRecord(
                anime_id=ctx.job.anime_id, episode_ordinal=ordinal, status="isolated",
                fact_count=0, retry_count=retries,
                isolated=True, is_buffer=is_buffer, marker=reason,
            )
        )
        ctx.observer.mark(
            MarkerKind.ISOLATION, subject=f"derive:n={ordinal}", detail=reason, alerting=True
        )
        return RunResult(output_hash=input_hash({"derive": "isolated", "n": ordinal}), isolated=True)

    def exists(self, unit: Unit) -> bool:
        # 멱등 스킵 — 이 회차 derive 기록이 있고 격리 아님(재개 시 재호출 0, 콜 예산).
        # anime는 coords에 담긴다(회차 스코프 단위의 축 값 — collect의 coords['n'] 계약과 무관).
        record = self._store.episode_derive(int(unit.coords["anime"]), int(unit.coords["n"]))
        return record is not None and not record.isolated

    def verdict(self, job: JobSpec) -> Verdict:
        """ISOLATE_PROCEED — 격리율 = 실행 실패 격리 / 생성 구간 회차(버퍼 제외).

        모수에 드는 것은 **실행이 실패한 회차**뿐이다(파싱 깨짐·소스 조회 실패·부재 미확정). 산출량이
        적다는 신호는 여기 들어오지 않는다 — 비차단 참고 신호를 차단 전환 비율에 넣으면 증분 잡처럼
        모수가 작은 실행에서 신호 한 건이 곧 잡 정지가 된다(2회차 잡의 1건 = 1/2). 부재 확정을 거친
        위키-only 폴백도 격리가 아니다(사람이 승인한 정상 경로).
        """
        records = [r for r in self._store.episode_derive_records(job.anime_id) if not r.is_buffer]
        denominator = len(records)
        isolated = sum(1 for r in records if r.status == "isolated")
        signals = sum(1 for r in records if r.recall_signal)
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,
            isolated_count=isolated,
            isolation_denominator=denominator,
            detail={
                "isolated_episodes": isolated,
                "generation_episodes": denominator,
                "recall_signals": signals,  # 비차단 참고 — 판정에 관여하지 않는다
            },
        )

    # ── 해시 ────────────────────────────────────────────────────────
    def _facts_hash(
        self,
        ordinal: int,
        out: DeriveOutput,
        sightings: Sequence[NameSighting] = (),
        speakers: Sequence[SpeakerReveal] = (),
        bounds: EpisodeBounds | None = None,
    ) -> str:
        # 표면이 해시 성분이다 — 같은 서술에서 표면만 달라진 재파생은 내용이 바뀐 것이고(이름 정책
        # 키와 하향 근거가 갈린다), 성분에서 빼면 그 변화가 같은 버전으로 덮여 하류가 낡은 채 남는다.
        # 스캔 등장도 같은 이유로 성분이다: 수집 로스터가 늘면 모델 산출이 한 글자도 안 바뀌어도
        # 이 회차의 노출 근거가 달라지는데, 버전이 그대로면 그 변화가 하류에 안 보인다.
        # 화자 표기 근거와 각 축의 근거 종류도 성분이다 — 같은 표기가 대사 스캔에서 화자 표기 근거로
        # 옮겨 가거나 출연 목록이 바뀌어 화자 근거만 달라져도, 빼면 그 변화가 같은 버전으로 덮인다.
        # 회차 경계(엔딩·예고 시작)도 성분이다 — 경계가 움직이면 같은 사실의 예고 판정이 갈린다.
        model = SubtitleFactEvidence.MODEL.value
        mention = SubtitleFactEvidence.SCAN_MENTION.value
        speaker = SubtitleFactEvidence.SCAN_SPEAKER.value
        payload = {
            "n": ordinal,
            "track": out.track,
            "facts": [(f.fact_type, f.content, f.name_surface, model) for f in out.facts],
            "scanned": [(s.surface, s.line, mention) for s in sightings],
            "speaker": [(r.surface, list(r.lines), speaker) for r in speakers],
            "bounds": _bounds_detail(bounds) if bounds is not None else None,
        }
        return input_hash(payload)


def _bounds_detail(bounds: EpisodeBounds) -> dict[str, int | bool | str | None]:
    """회차 경계의 진단 값 — 엔딩 시작·끝 줄, 끊긴 엔딩 여부, 엔딩을 잡은 단계(줄 목록·시각), 잘라낸 엔딩 뒤
    구간·예고 시작 줄(없으면 None). 줄 번호와 단계 이름뿐이다 — 자막 시각은 싣지 않는다.

    단계가 버전 재료인 이유: 같은 줄 번호라도 줄 목록 엔딩은 뒤 구간을 잘라내고 시각 엔딩은 다음 화로 미룬다.
    """
    ending = bounds.ending
    return {
        "ending_start": None if ending is None else ending.start,
        "ending_end": None if ending is None else ending.end,
        "ending_interrupted": None if ending is None else ending.interrupted,
        "ending_source": None if ending is None else ending.source,
        "post_ending_start": bounds.post_ending_start,
        "preview_start": bounds.preview_start,
    }
