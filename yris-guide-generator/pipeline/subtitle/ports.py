"""接점 포트 — 타 슬라이스 소유 데이터/함수의 로컬 Protocol(픽스처 주입 · 배선은 컴포지션 루트).

병렬 세션 대기 금지: 각 접점은 문서 계약대로 로컬 Protocol을 두고, 테스트는 픽스처/페이크로
주입한다. **실 구현 접속은 `pipeline.assembly`가 한다** — 공용 위치에 base 신설 금지.

  - `SubtitleSource`  : subs 자막 어댑터 인터페이스(정본 계약 = ⓐ~ⓔ). 구현은
                        `adapters/subs.py`(로컬) — 어댑터 공통 base 통일은 잔여 과제.
  - `EpisodeAxisPort` : `episode_axis`(소유 테이블) 읽기 + subs 매핑 행 쓰기 표면.
                        배선 = `store_bridge.CollectSubtitleAxis`.
  - `NameSurfacePort` : 수집된 캐릭터 이름 표기 읽기(derive 결정적 이름 스캔 입력).
                        배선 = `store_bridge.CollectNameSurfaces`.
  - `DeltaPort`       : `delta`(소유) 읽기 + promote 시 append.
                        배선 = `store_bridge.ExtractDeltaPort`.
  - `RegistryPort`    : 레지스트리 스냅샷(수용 조건 ⑤ 신규 엔티티 검사).
                        배선 = `store_bridge.RegistryExistencePort`.
  - `DeltaScorer`     : delta층 순수 채점 함수(계약).
                        배선 = `scoring_bridge.SafetyArmedDeltaScorer`(안전 union 장착).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Protocol, runtime_checkable

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.collect.assets import CharacterCast
    from pipeline.subtitle.records import HarnessFinding


# ── subs 자막 어댑터(SubtitleSource) ────────────────────────────────
@dataclass(frozen=True)
class MappingCandidate:
    """(엔트리, 파일)→통산화 매핑 후보(subs 어댑터 산출 — 매핑 검증 입력).

    `resolved_ordinal`이 확정(단일 신뢰 파스)이면 매핑 성공, None/모호면 매핑 이슈(fail-loud).
    링크·파일명·URL은 메타데이터라 원문 비저장 무저촉("링크만").
    """

    source: str  # "subs"
    entry: str  # 소스 엔트리(시즌 폴더)
    file: str  # 자막 파일명
    entry_url: str
    file_url: str
    resolved_ordinal: int | None = None  # 확정 통산화(None = 미확정)
    parser_ordinals: tuple[int, ...] = field(default_factory=tuple)  # 파서 추정 후보
    # 시즌내화(SxxEyy)·소수 표식 — 추정값이 절대 통산화가 아님을 나타낸다(생성 구간 배제 불가 판정용).
    season_relative: bool = False
    is_decimal: bool = False
    # 이 파일이 **어느 회차일 수 있는가**의 추정 집합. 빈 튜플 = 회차를 하나도 주장하지 않는 파일
    # (묶음 아카이브·범위 표기·특별편·소수). 매핑 시도·큐 적재의 범위 한정 판정이 이 값을 쓴다.
    placement_estimates: tuple[int, ...] = field(default_factory=tuple)
    # 파일명이 절대 통산 표기(「第N話」)를 달고 있는가 — 통산 표기 우선 매핑의 판별 축.
    absolute_marked: bool = False
    # 이 파일이 온 엔트리가 대응하는 시즌(None = 미상). 등록에서 시즌마다 별개 항목을 받으므로
    # 엔트리는 시즌 단위이고, 그 시즌 번호가 시즌 로컬 번호를 통산으로 옮기는 축이 된다.
    entry_season: int | None = None
    # 파일명 SxxEyy가 정확히 하나일 때의 (시즌, 시즌내 번호). 여기의 시즌은 **파일 세트 관례 축**이라
    # 우리 축과 같다는 보장이 없다 — 시즌내 번호의 공급원이자 엔트리 시즌의 대조 재료로만 쓴다.
    season_pair: tuple[int, int] | None = None
    # 이 파일이 온 시즌에 엔트리가 몇 개인가. 파트 분할 시즌(3기 = Part 1·Part 2 두 항목)은 엔트리가
    # 둘이고, 그때 시즌 표기 없는 맨 번호는 **파트 안에서 다시 센 번호**일 수 있다(Part 2의 01은
    # 시즌 13화). 엔트리가 하나뿐인 시즌의 맨 번호는 시즌 로컬로 읽어도 되므로 기본값이 1이다.
    season_entry_count: int = 1
    # 이 파일이 온 시즌에서 시즌 표기 파일들이 쓴 시즌내 번호 집합(정렬·중복 제거). 파일 세트가 0화부터
    # 세는 시즌(무직전생 2기 `S02E00`)을 알아보는 재료다 — 우리 축은 시즌내 순위를 1부터
    # 매기므로 그런 세트는 번호마다 한 칸 앞 회차에 붙는다(뒤 회차 자막이 앞 회차 근거가 되는 방향).
    season_release_numbers: tuple[int, ...] = ()


@dataclass(frozen=True)
class SubtitleCue:
    """자막 줄 하나의 표시 정보(전이 — 메모리만, 저장·로깅 금지). `cues[i-1]` = 줄 번호 i의 큐.

    글자는 담지 않는다(글자는 `SubtitleDoc.lines`). 줄 목록에 없는 엔딩 신호 — 대사가 끊긴 시간, ASS
    스타일 이름 — 를 회차 경계 판정에 넘기는 데만 쓰고, 판정이 내보내는 것은 줄 번호뿐이다.
    """

    start: float | None  # 표시 시작(초). 시각을 못 읽었으면 None
    end: float | None  # 표시 끝(초)
    style: str = ""  # ASS 스타일 이름(SRT는 빈 값)
    karaoke: bool = False  # ASS 원문에 카라오케 태그(\k)가 있었나
    group: int = 0  # 한 큐에서 나온 줄은 같은 값(SRT 여러 줄 큐) — ASS는 이벤트마다 다르다


@dataclass(frozen=True)
class SubtitleDoc:
    """자막 문서(전이 — 메모리만, 영속 금지). `lines[i-1]` = 줄 번호 i의 원문.

    `track` = 사용 트랙(SDH/CC/plain). derive가 줄 번호를 매겨 LLM에 주고, 인용 검증 후 폐기한다.
    `cues` = 줄과 1:1인 표시 시각·스타일(없으면 None — 줄만 주는 소스). 회차 경계 판정만 읽는다.
    """

    track: str  # TrackProvenance 값
    lines: tuple[str, ...]  # 줄 단위 원문(전이 — 저장·로깅 금지)
    cues: tuple[SubtitleCue, ...] | None = field(default=None, repr=False)


@runtime_checkable
class SubtitleSource(Protocol):
    """subs 자막 어댑터 경계(정본 계약 = ⓐ~ⓔ)."""

    @property
    def enabled(self) -> bool:
        """소스 토글. 꺼진 소스는 「자막 없이 간다」는 운영 결정이지 사람이 확인할 상태가 아니다."""
        ...

    def list_mappings(self, anime_id: int) -> list[MappingCandidate]:
        """생성 대상 엔트리의 (엔트리,파일) 매핑 후보. 에러는 예외 승격(ⓒ — 빈 데이터 성공 금지)."""
        ...

    def fetch_subtitle(self, anime_id: int, episode_ordinal: int) -> SubtitleDoc | None:
        """그 회차 자막(SDH/CC 우선). None = 자막 자체 부재(무자막 폴백 대상). 원문 비저장(ⓐ)."""
        ...


# ── 수집 로스터 이름 표기(결정적 이름 스캔 입력) ────────────────────
@runtime_checkable
class NameSurfacePort(Protocol):
    """수집된 캐릭터 이름 표기 읽기 — derive의 결정적 이름 노출 스캔 입력.

    배선 = `store_bridge.CollectNameSurfaces`(collect 소유 `character_name`). 미배선은 빈 목록이고,
    그 구간은 종전대로 LLM 파생 사실만이 노출 근거다 — 축이 없다고 마스킹이 느슨해지지 않는다.
    """

    def known_name_surfaces(self, anime_id: int) -> list[str]:
        """그 작품의 알려진 이름 표기 전량(라틴·원어 — 어느 쪽이 자막과 만날지는 작품마다 다르다)."""
        ...

    def character_cast(self, anime_id: int) -> list[CharacterCast]:
        """출연 목록 행(참조·2표기·비중·별칭) — 등장 근거의 표기→참조 연결 재료.

        표면 목록과 달리 참조를 품고, 비중(MAIN)은 같은 첫 이름을 나눠 가진 인물 사이의 결정적 판별축이다.
        """
        ...


# ── episode_axis(소유) 읽기 + subs 행 쓰기 ──────────────────
@dataclass(frozen=True)
class AxisPosition:
    """축 1행의 좌표 — 통산 회차와 그 회차의 시즌 좌표.

    `season`·`in_season_no`는 시즌 보간이 실패한 회차에서 None이다(축 자체는 통산으로 확정돼 있다).
    시즌 로컬 파일 번호를 통산으로 옮기려면 이 대응이 필요한데, 통산만 주는 표면으로는 그 환산이
    불가능해 시즌제 작품의 자막이 통째로 수기 확정 대상이 된다.
    """

    ordinal: int
    season: int | None
    in_season_no: int | None


@runtime_checkable
class EpisodeAxisPort(Protocol):
    """`episode_axis` 읽기 + subs 매핑 행 쓰기(계약 ⓔ — 회차축 권위 = Fandom 통산화)."""

    def aired_ordinals(self, anime_id: int) -> list[int]:
        """방영 통산화 목록(회차축 권위 — 매핑 검증 대상)."""
        ...

    def axis_positions(self, anime_id: int) -> list[AxisPosition]:
        """축 전 행의 (통산, 시즌, 시즌내 번호) — 시즌 로컬 번호 환산·회차의 시즌 판별 재료."""
        ...

    def max_aired_ordinal(self, anime_id: int) -> int | None:
        """최대 방영 통산화(버퍼 범위·버퍼 대상 유무 판정의 단일 출처)."""
        ...

    def record_subs_mapping(
        self, anime_id: int, entry: str, file: str, ordinal: int, provenance: str
    ) -> None:
        """subs 매핑 행 기록(provenance auto/manual — 쓰기 경계는 이 행에 한정)."""
        ...

    def subs_ordinal(self, anime_id: int, entry: str, file: str) -> int | None:
        """확정된 subs 매핑 통산화(미확정이면 None)."""
        ...

    def subs_mapping_is_manual(self, anime_id: int, entry: str, file: str) -> bool:
        """그 파일의 확정이 **사람이 정한 것**인가(auto 파생분과 구별).

        auto 확정은 축에서 파생된 값이라 축이 움직이면 따라가야 하고, manual 확정은 사람의 판단이라
        축이 움직여도 그대로 남는다. 이 구별이 없으면 둘 중 하나가 깨진다 — 전부 재계산하면 수기 교정이
        지워지고, 전부 보존하면 축이 고쳐져도 낡은 좌표가 파일을 붙들고 있는다(실측: 진격의 거인에서
        S01E01 파일이 옛 축의 통산 3에 묶인 채 남아, 축을 고쳐도 통산 1이 계속 미해결이었다).
        """
        ...

    def manual_file_url(self, anime_id: int, episode_ordinal: int) -> str | None:
        """사람이 그 회차에 직접 매단 자막 파일 주소(없으면 None — 종전대로 목록 경유).

        소스 목록에 안 잡히는 파일을 붙이는 유일한 통로다(계약 `map_subtitle_file`). 목록 조회를
        거치지 않으므로 소스가 그 파일을 아는지와 무관하게 자막이 붙는다.
        """
        ...

    def subs_files_for(self, anime_id: int, episode_ordinal: int) -> list[tuple[str, str]]:
        """통산화 → 확정 매핑(auto/manual)된 (엔트리, 파일) 목록(역방향 — 자막 fetch 해소용).

        회차축 권위 = episode_axis라 자막 파일 해소도 이 확정 매핑을 신뢰원으로 쓴다(파서 재파싱보다
        우선) — mapping_correct로 확정된 파서-미확정 파일(SxxEyy·소수)도 fetch 가능하게(리뷰 A).
        """
        ...

    def fandom_evidence(self, anime_id: int, episode_ordinal: int) -> list[str]:
        """그 회차 Fandom측 근거(union의 Fandom 성분 — source_chunk 살균분, score용)."""
        ...


# ── delta(소유) 읽기 + promote append ─────────────────────────
@dataclass(frozen=True)
class DeltaRef:
    """채점/보강 대상 delta 참조(소유 — 읽기 전용 뷰)."""

    delta_id: str
    anime_id: int
    episode_ordinal: int  # reveal(회차 스탬프 — 코드 유래)
    block_type: str
    content: str  # 사실 요지(원문 아님 — 파생분)
    # 이 delta가 가리키는 엔티티(fold 키 + payload 참조) — 검역 인용의 엔티티 대조·미래 증거
    # 선별 축. 빈 값 = 축 재료 없음(엔티티 대조 판정 불가 — 좌표 실재 검증만으로 후퇴).
    entity_ids: tuple[str, ...] = ()
    # 이 delta를 무엇이 만들었나(추출 어휘 그대로). 수집 유래는 LLM이 관여하지 않은 카탈로그
    # 메타데이터라 채점 축이 원리적으로 성립하지 않는다. 빈 값 = 미상(종전 거동 — 채점한다).
    provenance: str = ""


@runtime_checkable
class DeltaPort(Protocol):
    """`delta` 읽기 + promote 시 append(append-only — 과거 행 불변)."""

    def deltas(self, anime_id: int) -> list[DeltaRef]:
        """채점 대상 delta(정합 산출분)."""
        ...

    def get_delta(self, anime_id: int, delta_id: str) -> DeltaRef | None: ...

    def append_enriched_delta(
        self, anime_id: int, payload: dict, provenance: str, reveal_ordinal: int,
        dedup_key: str | None = None,
    ) -> str:
        """promote 시에만 enriched delta append. 반환 = delta_id(reveal=출처 회차).

        `dedup_key`(후보 id 등)가 주어지면 동일 키 재append는 기존 delta_id를 반환(멱등 — at-least-once
        명령 소화의 append-후·마킹-전 크래시 창 커버, 리뷰 B). 통합 시 append 계약과 정합 필요.
        """
        ...


# ── 레지스트리 스냅샷(수용 조건 ⑤) ────────────────────────────────────
@runtime_checkable
class RegistryPort(Protocol):
    """레지스트리 스냅샷 읽기(신규 엔티티 민팅 검사 — 수용 조건 ⑤ + 프롬프트 참조 어휘)."""

    def entity_exists(self, anime_id: int, entity_id: str) -> bool:
        """기존 레지스트리에 존재하는 엔티티인지(신규 필요 = 사람 큐)."""
        ...

    def entity_listing(self, anime_id: int, *, reveal_ordinal: int) -> Sequence[tuple[str, str]]:
        """reveal ≤ 회차인 (엔티티 id, 표시명) 목록 — 보강 구조화 프롬프트의 참조 어휘.

        주입 없이는 모델이 레지스트리 id를 알 길이 없다 — id 형식만 강제하고 목록을 안 주면
        모델의 유일한 순응 답이 빈 배열이고, 참조 없는 후보는 fold 키를 세울 수 없어 승격이
        원리적으로 막힌다(실측: 후보 165건 전량 참조 0개 → 자동 승격 0). reveal로 거르는 이유는
        미래 회차에야 공개되는 이름을 이 회차 보강의 어휘로 주지 않기 위해서다(조기 누설 방향).
        """
        ...


# ── delta층 채점 함수(순수 — DB 무접근) ───────────────────────
@dataclass(frozen=True)
class ScoringVerdict:
    """ 채점 함수 출력(계약 — {판정, 신뢰도, findings}).

    `unsafe`는 안전 검사(중앙 union) 실패 표식 — 지휘자가 round0_unsafe/rejected_unsafe로 매핑.
    """

    passed: bool  # 판정(pass|fail)
    confidence: float  # 신뢰도(0~1)
    findings: tuple[HarnessFinding, ...] = ()
    unsafe: bool = False


@runtime_checkable
class DeltaScorer(Protocol):
    """ delta층 순수 채점 함수(부수효과 0·DB 무접근 — 4계약 ①).

    지휘(수리 루프 K=2 · 정지 사유 산출 · 영속)는 호출자(enrich 노드) 몫 — 이 함수는 채점만.
    """

    def score(self, *, layer: str, mode: str, target: dict, context: dict) -> ScoringVerdict:
        """층(delta|view)·모드(per_card|whole_view)·대상·컨텍스트(fresh-only) → 판정."""
        ...
