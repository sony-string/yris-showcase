"""process 슬라이스 경계 Protocol — LLM·임베딩·로스터·관련도·저장소·삽입곡 링크 포트.

**단위 테스트는 실 LLM·실 임베딩·라이브 API를 호출하지 않는다** — 전부 이 포트
뒤에 두고 고정 픽스처로 결정적 경로만 검증한다(실패 경로 포함). 프로덕션 배선(`pipeline.assembly`
관례)이 실 어댑터를 주입한다.

- `EmbeddingClient` : 임베딩 모델 호출(모델·차원은 잡 설정 주입 — 코드 기본값 금지).
- `RosterSource`    : ko.wikipedia 인물 로스터 소스(어댑터 공통 인터페이스 정본은 —
                       **통합 시 치환**, 여기선 문서 계약 맞춤 로컬 포트).
- `Relevance`       : 관련도 공용 결정적 모듈(정의 정본). 프로덕션 주입 = 그 정본
                       `materialize.relevance.SHARED_RELEVANCE`(divergence 0 구조 보장).
- `ProcessRepository` : 상류 읽기(delta·entity·derive) + 소유 4테이블 쓰기 + glossary 교정 소화.
- `SongCatalog`     : 삽입곡 목록(곡명·아티스트 — 삽입곡 delta 유래, FR-19 링크 질의 입력).
- `SongLinkStore`   : `song_link` 소유 테이블 읽기·쓰기(상태 전이·재검증 축).
- `YoutubeLinkSource` / `SpotifyLinkSource` : 링크 어댑터 경계(실 API는 트랜스포트 뒤 — 결정적
                       픽스처로 전 경로 검증). **이 경계 뒤로 `llm/`이 닿지 않는다**.

요약·recap 생성·음차·글로서리 심판·용어 번역은 전부 `llm.client_extract.StructuredExtractionClient`
하나를 탄다(무상태 단발). 산문 단발 경계는 이 슬라이스에 주입되지 않는다 — 게시되는 문자열을
내는 콜에 자유 서식 채널을 두면 모델이 본문에 덧붙인 무엇이든 그대로 게시분이 된다.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence
    from uuid import UUID

    from adapters.spotify import SpotifyCandidate
    from adapters.youtube import YoutubeCandidate, YoutubeVideoDetail

    from pipeline.cast import CastMember
    from pipeline.process.models import (
        DeltaRecord,
        DeriveFact,
        EmbeddingChunk,
        EntityName,
        GlossaryEntry,
        ManualTermRecord,
        NamePolicyRow,
        NameRevealChange,
        ReadingSummary,
        SummaryIsolation,
    )
    from pipeline.process.song_link import LinkPlatform, SongLink, SongRef, SongSearchAttempt


@dataclass(frozen=True)
class RosterEntry:
    """ko.wikipedia 로스터 한 인물 — 표시명 + 원어 병기(가나·로마자) + 별칭.

    3단 매칭 1순위(정확 원어 키)는 `original_readings`(괄호 병기)를 EN 이름과 정확 대조하고, 병기가
    비면 2순위 퍼지가 `display_ko`(로마자화 대조) 대상이 된다.
    """

    display_ko: str
    original_readings: tuple[str, ...] = ()  # JP 가나·로마자 병기(없으면 빈 튜플 → 퍼지 대상)
    aliases: tuple[str, ...] = ()


@dataclass(frozen=True)
class CharacterName:
    """수집된 캐릭터 이름 2표기 — 라틴 표기 + 원어 표기(collect `character_name` 읽기 모델).

    ko.wikipedia 로스터의 병기는 문서마다 갈린다: 로마자만 실린 문서가 흔하고(실측 — 원피스),
    자막이 내는 표면은 원어(가나)라 그 조합에서는 같은 인물의 이름 공개 근거가 표기 차이만으로
    통째로 버려진다. 이 축이 두 표기를 한 인물의 것으로 묶어 그 근거를 잇는다.

    **마스킹 표면이 아니라 증거 연결 축이다** — 원어 표기는 프로즈 치환 목록에 오르지 않는다
    (가나 표면의 부분문자열 치환은 본문을 갉는다).
    """

    name_full: str  # 라틴 표기(로스터 병기와 대조하는 축)
    name_native: str | None = None  # 원어 표기(가나·한자 — 자막 표면과 대조하는 축)


@dataclass(frozen=True)
class RosterResult:
    """로스터 파싱 결과 — 인물 목록 + provenance(채택 문서 제목) + 성패 신호.

    `resolved=False` = ko.wikipedia에 로스터가 없는 작품(파서 결함이 아님 — 음차 유지 + 수기 사전
    폴백). `source_title` = 작품 정체 확인으로 채택한 문서 제목(어드민 글로서리 검수 노출).
    """

    entries: tuple[RosterEntry, ...] = ()
    resolved: bool = True
    source_title: str | None = None
    detail: str = ""


@dataclass(frozen=True)
class AnimeTitles:
    """작품 타이틀(collect `anime_meta` 산출) — 로스터 진입점 후보 체인의 입력.

    `title_ko_provenance`가 `manual`이면 **수기 입력값이 수집값에 우선**한다(교정 마커 감지 시 재유도).
    `native`(일어 원제)는 체인에서 제외되므로 이 포트가 아예 노출하지 않는다 — 후보로 오를 수 없는
    값을 넘겨 두면 순서만 바꿔도 native가 체인에 끼는 사고가 난다.
    """

    title_ko: str | None = None
    title_ko_provenance: str | None = None
    title_romaji: str | None = None
    title_english: str | None = None


@dataclass(frozen=True)
class RosterResolution:
    """로스터 진입점 해소 기록 — `anime_meta.roster_resolution`에 남기는 진단·재현 기록.

    `attempted`는 실제로 시도한 후보 필드 순서(해소 실패 원인 추적 — 후보 자체가 없었는지, 있었는데
    문서가 안 나왔는지가 갈린다). DDL 소유는 collect지만 **쓰기 주체는 이 슬라이스**다.
    """

    resolved: bool
    candidate_field: str | None = None  # title_ko | title_romaji | title_english
    entrypoint: str | None = None  # 채택 후보 문자열
    document_title: str | None = None  # 해소된 ko.wikipedia 문서명
    attempted: tuple[str, ...] = ()

    def as_record(self) -> dict[str, object]:
        """영속 형태(JSONB) — 컬럼 어휘는 기록 전용이라 계약 표면이 그대로 노출한다."""
        return {
            "resolved": self.resolved,
            "candidate_field": self.candidate_field,
            "entrypoint": self.entrypoint,
            "document_title": self.document_title,
            "attempted": list(self.attempted),
        }


@dataclass(frozen=True)
class MetaCorrection:
    """미소화 메타 교정 마커 1건 — 증분 잡이 감지해 파급(재유도·재물질화)을 수행할 대상.

    `episode_ordinal=None` = 작품 축(`title_ko`). `corrected_at`(마지막 교정 시각)은 **클리어의
    판별값**이다 — 소화를 마친 잡은 자기가 읽은 이 값과 현재 값이 같을 때만 마커를 지운다.
    """

    field: str
    corrected_at: datetime
    episode_ordinal: int | None = None


@runtime_checkable
class EmbeddingClient(Protocol):
    """임베딩 모델 경계(무상태). 모델·차원은 잡 설정 주입 — 코드 기본값 금지."""

    def embed(self, texts: Sequence[str], *, model: str, dimension: int) -> list[tuple[float, ...]]:
        """텍스트 배치를 벡터 배치로. 길이·차원 계약: len(반환)==len(texts), 각 벡터 len==dimension."""
        ...


@runtime_checkable
class RosterSource(Protocol):
    """ko.wikipedia 인물 로스터 소스(어댑터 정본 — 통합 시 치환)."""

    def fetch_roster(self, anime_id: int, entrypoint: str) -> RosterResult:
        """작품 로스터를 가져온다. 429/503 백오프는 어댑터 내부 — 실패는 우아한 강등."""
        ...


@runtime_checkable
class Relevance(Protocol):
    """관련도 공용 결정적 모듈(정의 정본 — 프로덕션은 그 정본 인스턴스를 주입받는다).

    fold된 과거 delta 후보(캐논 레인·필러 제외) 중 N 뷰 노출분을 임베딩 유사도 + 최근성으로 선택한다.
    k·유사도 임계·최근 창·항목 예산·회차당 상한·유사도 예약분은 잡 설정 주입(🔴 운영 튜닝, 코드
    기본값 금지).

    ⚠️ **블록요약은 이제 이 포트를 부르지 않는다**: 물질화가 항목 단위로 선택을 끝낸 뒤 그
    항목을 넘겨주므로 압축 근거와 뷰 항목이 재현이 아니라 **같은 값**이다. 이 포트는 물질화 자신의
    선택 경로로만 쓰이며, 시그니처 정합은 정본과 유지한다(가산 인자 생략 = 구 거동).
    """

    def select(
        self,
        candidates: Sequence[DeltaRecord],
        *,
        boundary_n: int,
        k: int,
        similarity_threshold: float,
        recent_window: int | None = ...,
        item_cap: int | None = ...,
        item_count: Any = ...,
        episode_item_cap: int | None = ...,
        similarity_reserve: int | None = ...,
        recency_of: Any = ...,
    ) -> list[DeltaRecord]:
        """N 뷰 노출분 선택(결정적, 무LLM). 캐논 후보만·≤N·상한 k(+ 창 고정·항목 예산·회차 배분)."""
        ...


class ProcessRepository(Protocol):
    """상류 읽기 + 소유 4테이블 쓰기 포트. 구현 = in-memory(테스트)·PG(프로덕션).

    상류(delta·entity/entity_name·derive)는 **읽기만** — DDL 비침범(규율). 소유 산출은 쓰기.
    재개의 권위는 DB 상태(무엇이 이미 산출됐는가) — content-addressed 멱등.
    """

    # ── 상류 읽기(픽스처 주입 — DDL 비침범) ────────────────────────
    def anime_titles(self, anime_id: int) -> AnimeTitles | None:
        """작품 타이틀(`anime_meta` — collect 산출). 로스터 진입점 자동 유도의 입력.

        None = 메타 미수집(후보 0 → 유도 불가). 운영자 등록 문자열(`onboarding_config` 위키
        진입점)은 **로스터 진입점이 아니다** — 진입점은 이 타이틀에서 유도한다.
        """
        ...

    def active_deltas(self, anime_id: int) -> list[DeltaRecord]:
        """활성 포인터 delta만(superseded 제외 — 임베딩·요약 소비 대상)."""
        ...

    def entity_names(self, anime_id: int) -> list[EntityName]:
        """entity/entity_name(글로서리 매칭·이름 정책 입력 — reveal_episode는 권위)."""
        ...

    def name_exposure_facts(self, anime_id: int) -> list[DeriveFact]:
        """derive 회차별 사실 중 이름 노출(첫 등장) — 이름 정책 입력."""
        ...

    def character_names(self, anime_id: int) -> list[CharacterName]:
        """수집된 캐릭터 이름 2표기(`character_name` — collect 산출). 이름 정책의 표기 연결 축.

        빈 목록 = 미수집(작품 등록에 AniList 항목이 없거나 수집 전) — 그 작품은 로스터 병기만으로
        근거를 잇고, 못 이으면 종전대로 sentinel(전 회차 마스킹)이다. 없는 축이 마스킹을 느슨하게
        만들지 않는다.
        """
        ...

    def source_prose(self, anime_id: int) -> list[tuple[int, str]]:
        """회차 줄거리 원문(살균문) — (회차, 본문). 이름 정책의 줄거리 원문 축 입력.

        빈 목록 = 원문 미수집. 이 축은 공개 회차를 내리기만 하므로 비어도 마스킹이 느슨해지지 않는다.
        """
        ...

    def character_cast(self, anime_id: int) -> list[CastMember]:
        """출연 목록(`character_cast` — collect 산출). 글로서리 인물 등재 게이트의 대조 정본.

        빈 목록 = 미수집(소스 미등록 작품) — 게이트 비활성으로 종전 동작 그대로다. 이름 2표기
        (`character_names`)와 달리 라틴 표기뿐인 인물·BACKGROUND도 실린다(제외 판단은 게이트 몫).
        """
        ...

    def manual_term_rows(self, anime_id: int) -> list[ManualTermRecord]:
        """그 작품 수기 사전 **유효 등재 행** — 읽기. 승격 배선이 원 표면을 알아야 해서 연다.

        `term_ko_sources`가 돌려주는 맵은 키가 정규화 표면이라 글로서리 행에 실을 원 표면이 없다.
        철회분은 여기서도 빠진다(읽기 쪽 규율 단일).
        """
        ...

    def term_ko_sources(self, anime_id: int) -> tuple[dict[str, str], dict[str, str]]:
        """비인물 용어 KO 소스 계층 (ko.wikipedia 정확 키, 수기 사전) 맵 — 읽기.

        **수기 사전 = `glossary_manual_term`(0044) 실 조회**다 — 어드민이 계약 ⑤로 등재한 (표면 →
        표기)이고 소비 우선순위가 계층 최우선이다(`glossary.match_term`). 맵 키는 정규화 표면
        (`normalize_surface_key`)이라 매칭 쪽 재정규화가 무연산이다.

        철회된 등재는 이 맵에 실리지 않는다. 계층 최우선 채널이라 어떤 후속 판정으로도 밀려나지
        않으므로, 철회가 소비까지 닿지 않으면 물렀다고 믿는 표기가 다음 잡에서 그대로 나온다.

        **ko.wikipedia 정확 키는 아직 빈 맵**이다 — 용어·설정 문서에서 무엇을 정확 키로 삼을지가 스펙
        미확정이라 이번 범위 밖(명시). 나무위키·langlinks는 자동 소스 아님(사람 참조용·실측 기각).
        """
        ...

    # ── 소유 4테이블 쓰기 ───────────────────────────────────────
    def existing_embedding_keys(self, anime_id: int) -> set[str]:
        """이미 임베딩된 청크 키(멱등 — 이미 있으면 건너뜀)."""
        ...

    def embeddings_of(self, anime_id: int) -> list[EmbeddingChunk]:
        """그 작품의 임베딩 청크 전량(벡터 포함) — 주제 키 근접 중복 계측이 소비한다.

        두 어댑터가 이미 구현하고 있었으나 포트 표면에 선언이 없어, 인메모리 dict를 직접 만지는
        소비자가 PG 어댑터에서 죽는 실측이 한 번 있었다(물질화가 PG 위에서 처음 돈 스모크). 소비는
        반드시 이 표면만 거친다.
        """
        ...

    def write_embedding(self, chunk: EmbeddingChunk) -> None: ...

    def prune_embeddings(self, anime_id: int, valid_source_ids: set[str], *, model: str = "") -> None:
        """유효 원천(활성 delta id · 현 recap 버전 source_id) 밖 임베딩 청크를 삭제한다.

        폐기된 recap·비활성 delta·구버전 recap의 임베딩이 벡터 코퍼스에 남아 챗봇 RAG로 서빙되는
        것(recap→챗 게이팅 회귀 누출·스테일)을 막는다 — 임베딩은 add-only가 아니라 권위적 정리 대상.
        """
        ...

    def write_glossary_entry(self, entry: GlossaryEntry) -> None: ...

    def write_name_policy(
        self, row: NamePolicyRow, expected: tuple[int | None, str | None] | None = None
    ) -> bool:
        """이름 정책 행 upsert(name_key 기준). 로스터·자막 행은 삭제하지 않는다 — 로스터 일시 실패
        시에도 기존 마스킹 행을 지우지 않는다(fail-safe — 실패 방향은 항상 과차단, 절대 누출 금지).

        `expected`는 정책 단계가 읽은 그 줄의 (공개 회차, 근거)다. 지금 줄이 그 값과 다르면(그 사이 사람이
        저장·되돌리기) 쓰지 않고 거짓을 돌려준다 — 알림도 내지 않는다. None = 읽을 때 줄이 없었다(가드 없음).
        """
        ...

    def record_name_reveal_change(self, change: NameRevealChange) -> None:
        """공개 회차 변경 기록 1행을 남긴다(지우지 않는다)."""
        ...

    def delete_name_policy(self, anime_id: int, name_key: str) -> bool:
        """은퇴한 **레지스트리** 행 하나를 지운다 — 이름 행이 사라진 엔티티 키(옛 파괴형 병합의 잔재).

        지울 수 있는 행의 판정·안전판(대량 삭제 거부)은 호출자 몫이다(`name_policy.retired_registry_keys`).
        """
        ...

    def write_reading_summary(self, summary: ReadingSummary) -> None: ...

    def replace_reading_summaries(
        self, anime_id: int, summaries: Sequence[ReadingSummary], managed_kinds: frozenset[str]
    ) -> None:
        """작품의 `managed_kinds`(요약 서브스테이지 산출 = season·recap) 요약을 **권위적으로 교체**.

        누출로 폐기됐거나 사라진 경계의 이전 clean 요약 행이 남아 서빙되는 것을 막는다(recap→챗
        게이팅 회귀 누출 — 폐기 요약은 write가 없어 upsert만으로는 구 행이 영생한다).
        block-summary(materialize
        뷰별 구동)는 `managed_kinds` 밖이라 건드리지 않는다.
        """
        ...

    def set_summary_input_hash(self, anime_id: int, value: str) -> None:
        """요약 서브스테이지가 반영한 활성 delta 집합의 content hash 기록(증분 재진입 판정 축)."""
        ...

    def summary_input_hash(self, anime_id: int) -> str | None:
        """마지막 요약 실행이 반영한 활성 delta 집합 해시(exists(SUMMARY) — None=미실행)."""
        ...

    def replace_summary_isolations(
        self, anime_id: int, isolations: Sequence[SummaryIsolation]
    ) -> None:
        """작품의 요약/recap 격리 기록을 **권위적으로 교체**(이번 실행의 폐기 집합으로).

        요약은 매 실행이 전량 재처리하므로 폐기 집합을 권위적으로 재기록한다 — 사라진 경계의 스테일
        격리가 verdict 격리율을 부풀려 차단 전환을 오작동시키는 것을 막는다(상태 마커
        영속 + 정합 유지).
        """
        ...

    def summary_isolations(self, anime_id: int) -> list[SummaryIsolation]:
        """작품의 요약/recap 격리 기록(verdict 격리율 집계 — 폐기 요약은 write 없어 이 기록이 근거)."""
        ...

    # ── 소유 테이블 읽기(종료 조건·멱등·요약 스테일) ────────────────
    def embedding_chunk_count(self, anime_id: int) -> int: ...

    def embedded_source_ids(self, anime_id: int) -> set[str]:
        """임베딩된 원천(delta·recap) source_id 집합(커버리지 100% 종료 조건 판정)."""
        ...

    def glossary_entries(self, anime_id: int) -> list[GlossaryEntry]:
        """산출된 글로서리 엔트리(KO 이름 커버리지 종료 조건 판정 모수)."""
        ...

    def name_policy_rows(self, anime_id: int) -> list[NamePolicyRow]: ...

    def reading_summaries(self, anime_id: int) -> list[ReadingSummary]: ...

    # ── 크로스 슬라이스 쓰기(anime_meta — DDL은, 쓰기는 여기) ──
    def write_roster_resolution(self, anime_id: int, resolution: RosterResolution) -> None:
        """로스터 진입점 해소 기록을 `anime_meta`에 남긴다(크로스 슬라이스 접점)."""
        ...

    def roster_resolution(self, anime_id: int) -> RosterResolution | None:
        """저장된 유도 기록(None = 미기록). 기록 단위의 **완결도 판정 축** — 읽기 전용.

        완결도를 기록 자체로 재는 유일한 방법이다: 쓰기 경로가 형제 서브스테이지에 얹혀 있으면
        그 단위가 스킵될 때 기록이 조용히 누락된다.
        """
        ...

    def set_glossary_input_hash(self, anime_id: int, value: str) -> None:
        """글로서리 산출이 반영한 로스터의 content hash 기록(완결도의 로스터 축 — 3단 매칭 입력)."""
        ...

    def glossary_input_hash(self, anime_id: int) -> str | None:
        """마지막 글로서리 산출이 반영한 로스터 해시(None = 미실행)."""
        ...

    def pending_meta_corrections(self, anime_id: int) -> list[MetaCorrection]:
        """미소화 메타 교정 마커(수기 교정 감지 — 계약 ④가 기록, 이 슬라이스가 소화)."""
        ...

    def clear_meta_correction(
        self, anime_id: int, episode_ordinal: int | None, corrected_at: datetime
    ) -> bool:
        """소화 완료 마커 **조건부 클리어**(compare-and-clear). 반환 = 실제로 지웠는가.

        잡이 소화 시작 시 읽은 교정 시각을 넘긴다 — 그 사이 새 교정이 도착했으면 지우지 않는다
        (마커 잔존 → 다음 잡 재처리). 무조건 클리어는 소화 중 도착한 교정을 조용히 유실시킨다.
        """
        ...

    # ── glossary 교정 소화(증분 잡 명령 소화 모드 — glossary_correct) ──
    def update_glossary_display_ko(
        self, anime_id: int, entity_id: str, lang: str, display_ko: str | None
    ) -> bool:
        """수기 사전 교정 반영 — display_ko 갱신(입력 해시 변경 → 부분 재물질화 트리거)."""
        ...


# ── 삽입곡 링크(FR-19) ────────────────────────────────
@runtime_checkable
class SongCatalog(Protocol):
    """작품의 삽입곡 목록 — 링크 질의·검수 표시의 입력(삽입곡 delta 유래 곡명/아티스트).

    ⚠️ 곡명·아티스트는 **자체 수집 데이터**지 검색 응답 사본이 아니다(0027 주석) — 저장 규정 대상
    밖이고, 수기 입력 행의 `song_title` 조달원도 여기다.
    """

    def songs(self, anime_id: int) -> Sequence[SongRef]:
        """그 작품의 삽입곡 전량(순서는 결정적 — 같은 입력이면 같은 수집 순서)."""
        ...


@runtime_checkable
class SongLinkStore(Protocol):
    """`song_link` 소유 테이블 포트 — 구현 = 인메모리(테스트·조립)·PG(프로덕션).

    due 선정·상태 필터는 호출측 결정적 코드가 한다(작품당 행이 곡 수 규모라 전량 읽기가 자연스럽고,
    판정식이 SQL과 코드로 갈리면 뷰(`v_song_link`)와 재검증 대상이 어긋난다 — publish 계약이
    "뷰 산출과 재검증 대상 선정이 같은 식을 참조"를 요구한다).
    """

    def links(self, anime_id: int) -> list[SongLink]:
        """작품의 링크 행 전량(사멸 행 포함 — 재수집·수기 후보 추적 근거)."""
        ...

    def get_link(self, link_id: UUID) -> SongLink | None:
        """행 단건(명령 소화 대상 조회 — 없으면 None = 비차단 잔존 판정 근거)."""
        ...

    def upsert_link(self, link: SongLink) -> None:
        """행 upsert(`link_id` 키 — content-addressed라 재수집이 후보를 부풀리지 않는다)."""
        ...

    # ── 검색 시도 이력(후보 0 곡의 재검색 종료 조건) ────────
    def search_attempts(self, anime_id: int) -> list[SongSearchAttempt]:
        """작품의 검색 실패 이력 전량(수집 대상 판정 입력 — 백오프·정지 축)."""
        ...

    def upsert_search_attempt(self, attempt: SongSearchAttempt) -> None:
        """(작품, 곡, 플랫폼) 키 upsert — 실패 1회 적립 + 다음 시도 기한."""
        ...

    def clear_search_attempt(self, anime_id: int, song_key: str, platform: LinkPlatform) -> None:
        """후보 확보 시 이력 파기 — 다음 재수집(반려·사멸 후)이 백오프를 물려받지 않는다."""
        ...


@runtime_checkable
class YoutubeLinkSource(Protocol):
    """YouTube 어댑터 경계(`adapters.youtube.YoutubeAdapter`) — search + `videos.list` 배치."""

    def search(self, query: str, *, limit: int) -> Sequence[YoutubeCandidate]: ...

    def videos(self, video_ids: Sequence[str]) -> Mapping[str, YoutubeVideoDetail]:
        """보강·생존 확인 공용(50개/콜) — **응답에 없는 ID = 삭제·비공개**."""
        ...


@runtime_checkable
class SpotifyLinkSource(Protocol):
    """Spotify 어댑터 경계(`adapters.spotify.SpotifyAdapter`) — 곡 단위 검색 + 트랙 생존 확인."""

    def search(self, query: str, *, limit: int) -> Sequence[SpotifyCandidate]: ...

    def track_alive(self, track_id: str) -> bool: ...
