"""delta 도메인 타입 — 라인 인용·delta 사실·버전 체인(`delta`· 불변식 1).

**핵심 불변식**:
  - **라인 번호가 영속 앵커**: 인용 원문(자막·줄거리)은 저장·로깅하지 않고
    라인 번호만 영속한다. `RawCitation`(LLM 출력·전이 — quote 보유)은 그라운딩 검증에만 쓰고,
    영속되는 `LineCitation`은 라인 번호만 담는다.
  - **reasoning은 게시 스키마 밖**(사용자에게 닿는 모든 바이트가 게이팅 대상): 진단 데이터라 관측 로그(라인
  인용)에만. delta 사실은
    블록 어휘까지만(view 저작 금지 — delta ≠ view).
  - **append-only 버전 체인**(델타는 추가 전용·과거 불변): 재추출 = 새 `DeltaVersion` append + 활성 포인터
  전환. 과거
    버전 불변(수정·삭제 금지 — 저장소가 강제). 버전 체인 = (작품, 통산 회차, 블록) 단위.
  - **회차 스탬프·max_episode_touched는 코드가 찍는다**(회차 좌표는 코드 스탬프) — LLM 출력 회차 숫자 유입
  경로 없음.
"""

from __future__ import annotations

import hashlib
import unicodedata
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from orchestration.hashing import input_hash

from pipeline.extract.vocab import Block, DeltaKind, Lane

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence
    from uuid import UUID


@dataclass(frozen=True)
class RawCitation:
    """LLM 출력 인용(전이 — 영속 금지). `quote`는 그라운딩 검증(라인 실재·일치)에만 쓰인다.

    검증 후 `quote`는 버려지고 `line`만 `LineCitation`으로 영속한다(원문 비저장).
    """

    line: int  # 입력 줄 번호(1-기반 — call.py가 매긴 앵커)
    quote: str  # 근거 원문 조각(전이 — 검증용, 영속 금지)


@dataclass(frozen=True)
class LineCitation:
    """영속되는 그라운딩 앵커 — 라인 번호만(원문 비저장). 원문 없이도 '몇 번 라인 근거'는 감사 가능."""

    line: int


@dataclass(frozen=True)
class DeltaFact:
    """추출된 delta 하나 — 블록 어휘까지(view 저작·필드 배치 금지,/delta ≠ view).

    `fold_key`는 레지스트리 스냅샷 경유로 민팅된 키다(registry.minting). `payload`는 블록별
    delta 어휘(구현 재량). `citations`가 이 사실의 그라운딩 근거(모델 사전지식 근거 금지).
    """

    block: Block
    kind: DeltaKind
    fold_key: str
    payload: Mapping[str, Any]
    citations: Sequence[LineCitation]
    # 인용 문장 지문 — 추출 때 인용한 줄들의 원문을 번호순으로 이은 해시(`cited_digest_for`). 근거 문장이
    # 지금도 그대로인지 계약 뷰가 같은 규칙으로 다시 계산해 맞대는 재료다. 본문이 아니라 「어디서 얻었나」라
    # 묶음 해시·동등 비교에 넣지 않는다. 없음 = 인용 없음(보강·수집 사실) 또는 기록 전 사실.
    cited_digest: str | None = field(default=None, compare=False)

    def __post_init__(self) -> None:
        # 근거 없는 delta는 그라운딩 후처리가 격리한다 — 도메인 타입은 방어적으로 비-빈을 요구하지
        # 않는다(격리 판정은 grounding.py 소관). 여기선 타입 정합만 최소 보장.
        if not isinstance(self.block, Block) or not isinstance(self.kind, DeltaKind):
            msg = "DeltaFact.block/kind는 닫힌 어휘(vocab) enum이어야 한다"
            raise TypeError(msg)


# 원천 판정 종류 — 추출이 읽은 원천(위키 살균 줄거리 / 자막 줄거리).
SOURCE_BASIS_WIKI = "wiki"
SOURCE_BASIS_SUBTITLE = "subtitle"


@dataclass(frozen=True)
class SourceRef:
    """추출이 읽은 원천 판 — 위키는 개정 번호, 자막 줄거리는 판 번호(같은 회차 안 1부터).

    근거 문장을 보여 줄 때 「추출 당시 위키 개정본」 링크와 「자막 줄거리 판이 바뀌었는가」 판정에 쓴다. 묶음
    해시·채점 식별자·뷰 입력 지문에는 넣지 않는다 — 넣으면 본문이 같은 재추출이 재채점·재생성을 부른다.
    """

    basis: str
    revision: str | None = None
    synopsis_version: int | None = None

    def __post_init__(self) -> None:
        if self.basis == SOURCE_BASIS_WIKI:
            ok = self.revision is not None and self.synopsis_version is None
        elif self.basis == SOURCE_BASIS_SUBTITLE:
            version = self.synopsis_version
            ok = self.revision is None and isinstance(version, int) and version >= 1
        else:
            ok = False
        if not ok:
            msg = f"원천 판 짝이 어긋났다: {self.basis!r}·{self.revision!r}·{self.synopsis_version!r}"
            raise ValueError(msg)


def cited_digest_for(citations: Sequence[LineCitation], lines: Sequence[str]) -> str | None:
    """인용 문장 지문 — 인용 줄 번호를 중복 없이 오름차순으로, 그 줄 원문을 줄바꿈으로 이어 sha256.

    정규화하지 않는다: 계약 뷰가 SQL로 같은 값을 다시 계산하는데, 파이썬 정규화(접기·공백 압축)는 SQL에서
    똑같이 재현되지 않는다. 공백만 바뀐 원천도 「바뀜」으로 보이는 쪽(과경고)을 택한다. 인용이 없거나 줄이
    범위 밖이면 기록하지 않는다(추출은 계속 — 지문은 근거 표시 재료라 추출을 막을 이유가 아니다).
    """
    numbers = sorted({c.line for c in citations})
    if not numbers or numbers[0] < 1 or numbers[-1] > len(lines):
        return None
    text = "\n".join(lines[n - 1] for n in numbers)
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def normalize_body(value: Any) -> Any:
    """본문 정규화 — 문자열은 NFC, 매핑·시퀀스는 원소별 재귀(키도 정규화 대상).

    같은 글자가 결합/분해 표기로 갈리면(`한글` vs `한글`) 같은 본문이 다른 해시를 얻어 재추출마다
    파생물이 전부 무효화된다 — 원천이 위키·자막이라 표기 혼재가 실제로 온다.
    """
    if isinstance(value, str):
        return unicodedata.normalize("NFC", value)
    if isinstance(value, dict):
        return {normalize_body(k): normalize_body(v) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [normalize_body(item) for item in value]
    return value


def body_hash_for(facts: Sequence[DeltaFact]) -> str:
    """버전 본문 해시 — 사실 payload만 정규화해 뜬 content-addressed 값.

    **payload만** 담는다: reasoning·라인 인용·provenance·회차 스탬프는 "어느 본문인가"가 아니라
    "어떻게·언제 얻었는가"라, 넣으면 본문이 그대로인 재추출까지 새 해시를 얻어 하류가 전량 재계산된다.

    사실 순서는 유지한다(추출 순서 자체가 결정적 불변식이다). 순서만 바뀐 재추출은 새 해시를 얻어
    파생물을 다시 만들게 되는데, 이는 과잉 무효화(비용) 방향이라 안전하다 — 반대로 본문이 바뀌었는데
    같은 해시가 나오는 경로는 없다.
    """
    return input_hash([normalize_body(dict(fact.payload)) for fact in facts])


@dataclass(frozen=True)
class DeltaVersion:
    """한 (회차×블록) 추출 1회의 결과 — delta 사실 집합 + 버전 메타(append-only 불변 원소).

    재추출은 같은 체인 키에 **새 버전을 append**한다(과거 버전 내용 불변). **활성 포인터는
    저장소 소관**(체인당 정확히 1 —-1)이지 이 불변 행의 필드가 아니다(포인터 전환이
    과거 행 UPDATE로 오인되지 않게 분리). `max_episode_touched`·`lane`·`filler_arc_id`는 코드
    스탬프(LLM 출력 회차 숫자 미사용). `reasoning_citations`는 관측 로그용(게시 스키마 밖).
    """

    anime_id: int  # 작품 네임스페이스(어드민 발급 PK — 4항)
    episode_ordinal: int  # 통산 회차(코드 스탬프)
    block: Block
    lane: Lane
    filler_arc_id: str | None
    version: int  # 체인 내 1-기반 버전 번호(append 순서 — 불변)
    facts: Sequence[DeltaFact]
    provenance: str = "extracted"  # extracted|enriched-auto|enriched-manual|corrected
    reasoning_citations: Sequence[LineCitation] = field(default_factory=tuple)
    # 이 버전을 append한 런의 trace_id(관측 딥링크 축). 저장소가 append 시점에 런 채널에서
    # 읽어 찍는다. append-only라 이 값은 곧 생성 런이고, 런 채널 밖 쓰기(테스트)는 None이다.
    generated_trace_id: str | None = None
    # 본문 정규화 해시 — 이 버전이 담은 본문의 content-addressed 식별자. 비우면 facts에서 민팅한다
    # (버전 행이 서는 순간 값이 반드시 있게 — 빈 해시가 파생 키로 새어 나가면 서로 다른 본문이 같은
    # 키를 공유한다). 저장소에서 읽어 되살릴 때는 그 행에 적힌 값을 그대로 실어 재계산을 피한다.
    body_hash: str = ""
    # 원천 판 — 추출이 읽은 판. 교정·삭제·보강·수집이 쌓는 버전은 활성 버전의 값을 그대로 이어받는다.
    # 없음 = 기록 전 버전(또는 원천을 읽을 수 없었던 추출). 동등 비교에 넣지 않는다.
    source_ref: SourceRef | None = field(default=None, compare=False)
    # 이 버전을 쌓은 원천 사실 명령 — 그 명령의 재소화가 이 판을 보고 «이미 반영됨»을 안다(값 비교로는
    # 같은 값의 사본·부모 변경 뒤 자식을 가르지 못한다). 추출·보강·수집·다른 명령의 판은 없음이고 이어받지
    # 않는다 — 그 판을 만든 명령을 가리키는 값이라서다. 동등 비교·묶음 해시·채점 식별자 밖이다.
    source_command_id: UUID | None = field(default=None, compare=False)

    def __post_init__(self) -> None:
        if not self.body_hash:
            object.__setattr__(self, "body_hash", body_hash_for(self.facts))

    @property
    def max_episode_touched(self) -> int:
        """스포일러 경계 스탬프(스포일러 경계는 회차 스탬프 상한) — 이 회차 delta라 통산 회차와 동일(코드
        스탬프, LLM 무관여)."""
        return self.episode_ordinal

    @property
    def chain_key(self) -> tuple[int, int, str]:
        """버전 체인 식별 — (작품, 통산 회차, 블록). 재추출이 이 체인에 새 버전을 append."""
        return (self.anime_id, self.episode_ordinal, self.block.value)
