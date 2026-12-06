# Architecture: 애니메이션 가이드 생성 파이프라인

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-FDH-9 |
| 목적 | PRD-FDH-9 파이프라인의 구현 청사진 — 실행 구조·저장소·데이터 모델·계약·AI 품질 인프라 확정 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-9 (`docs/story/FDH-9/prd.md`, Approved) |
| 후행 문서 | SPEC-FDH-9-orchestration · collect · extract · subtitle · process · materialize · publish · harness · eval (§11) |
| 상태 | Approved |
| 최종 수정일 | 2026-07-28 |

---

## 1. 개요 & 설계 원칙 (Overview & Principles)

`yris-guide-generator`(Python)는 **온디맨드 배치 파이프라인**이다 — 상시 서버가 아니며(infrastructure.md 결정 #3, 1차 로컬/수동 실행 허용 B7), 어드민 트리거(ECS RunTask) 또는 스케줄로 잡이 떠서 수집→추출→정합→자막 트랙→가공→물질화를 수행하고 종료한다. 오케스트레이션은 하이브리드(decisions.md D-21): 톱레벨은 자체 결정적 DAG 러너 + 잡 상태 테이블, LLM-밀집 구간(추출×리뷰×수리 루프)만 LangGraph 서브그래프. 산출물은 스테이징 **PostgreSQL+pgvector 논리 DB `yris_guide_gen`**(AI 소유·쓰기, §6 D-9·decisions.md D-37)까지만 쓰고, 게시 승격(DynamoDB 쓰기)은 admin-api 소유의 단일 경로다(decisions.md D-19·decisions.md D-20). 어드민 서버와의 연동은 HTTP가 아니라 **스테이징 DB에 직접 접근**하되 그 접근을 **최소화된 계약 표면**(contract 스키마)으로 좁혀 성립한다(decisions.md D-37 2항 + §6 D-2).

**핵심 원칙** (이 ARCH 고유분 — 전역 원칙 P1~P12는 재서술하지 않음)

- **계약 표면 최소화 = decisions.md D-37 직접 접근의 수단**: decisions.md D-37은 어드민이 `yris_guide_gen`에 **직접 접근**(사본 없이 원본)함을 확정하고 접근 수단을 `[범위 밖 — ARCH]`로 위임했다. 그 수단을 여기서 확정한다 — 어드민 계정에 raw 테이블 스키마는 GRANT하지 않고 `contract` 스키마의 **계약 뷰 25종 + 쓰기 함수 16종만** GRANT한다(PostgreSQL 스키마 레벨 권한 — 표면 목록·시그니처 정본 = SPEC-FDH-9-publish §3). 파이프라인이 raw 스키마를 바꿔도 뷰가 계약을 유지하면 어드민이 안 깨지므로, 이 뷰가 decisions.md D-37 🔴 미결 ②(스키마 결합)의 anti-corruption layer다. 향후 물리 분리 시 뷰→GET·쓰기→POST 1:1 치환(§5).
- **생산 시점 분리**: 게시 payload와 진단·검수 데이터는 물질화가 **쓰는 순간부터** 분리 저장한다(P8의 구현). 게시 승격은 payload의 **무변환 바이트 복사** — 승격 시점 필터링이라는 실패 계열을 구조적으로 제거(§4·§5).
- **단일 코드경로·파라미터화**: 작품 규모(중편/초장편)에 따른 코드 분기가 없다(decisions.md D-27 ③). 잡은 '회차 구간' 파라미터만 안다(§6 D-5).
- **상태·재개의 권위는 DB**: 잡·단계·뷰 상태는 전부 `yris_guide_gen`에 영속하고, 러너·그래프 체크포인터는 편의 장치다(P4, decisions.md D-21 계약 ⓐ).
- **파이프라인 제어 흐름에 LLM 판단 금지**: DAG 엣지·종료 조건·스탬프는 결정적 코드만(P6·P11).

## 2. 기술 제약 & 목표 (Technical Constraints & Goals)

| 항목 | 값 |
|---|---|
| 성능 목표 | 온라인 경로 없음 — **사용자 조회당 LLM·fold 비용 0**(SC-6, decisions.md D-20). 재물질화 대상 판별은 **무LLM 프리픽스로 뷰당 밀리초급**(ai-pipeline §6.7). 온보딩 잡 소요 시간 목표는 `[미정 — 운영 실측]`(MON-6 리드타임으로 계측 후 설정) |
| 제약 | C-1(스포일러 0)·C-2(원문 비저장, 로그 경유 포함)·C-5(그라운딩) · P1~P12 전량 · 서빙 스토어 쓰기 권한 없음(decisions.md D-19, NFR-3) · 모델 배정 잡 주입, 코드 기본값 금지(ai-pipeline §6.12) |
| 규모 | 1차 3작품(전부 중편, decisions.md D-27 — 작품 수 FDH-32 개정) · 작품당 뷰 ≈ 회차×2언어×선택 블록(주술회전급 ≈ 470뷰) · 검수 모수(전수 기준) ~1,700건+ — **실 검토는 위험 신호 뷰 + 회차 일괄 승인만**(decisions.md D-23 신호 기반 모델의 규모 전제) |
| 처리 모드 | 오프라인 배치 — 잡 2종(온보딩/증분), 단일 잡 제출, ECS RunTask 온디맨드(1차 로컬/수동 허용 B7). 작품당 활성 잡 1개(§6 D-7) |
| 비용 목표 | `[미정 — §6 D-4 모델 실측 후 상한 등재]` — 실측 전 목표 수치를 못 박지 않는다(통제 장치는 §10 비용 인프라). 참고 어림치: 1차 3작품 일괄 일회성 ~$15~65(infrastructure.md, 모델 미확정 폭) |

## 3. 시스템 구조 & 컴포넌트 (Architecture & Components)

### Frontend

해당 없음 — 어드민 화면(온보딩 폼·잡 조회·검수 큐)은 `yris-admin-web` 소관(FDH-8·29·30). 이 파이프라인은 화면을 갖지 않는다.

### Backend

해당 없음(이 레포에 BE 구현 없음) — 단 **접점 2개**가 §5 계약으로 고정된다: ① `yris-admin-api`가 계약 표면 소비(트리거·잡 상태·검수 큐·판정 쓰기) + 게시 승격 워커 소유 ② `yris-core-api`가 게시본(DynamoDB) 키 조회. 두 서비스의 내부 구현은 각 스토리(FDH-8·29·30·7) 소관.

### AI · 파이프라인 (yris-guide-generator)

**스택** (§6 D-1): Python 배치 CLI(웹 프레임워크 없음) · 자체 DAG 러너 · LangGraph(LLM-밀집 서브그래프) · google-genai(Gemini, §6 D-4) · PostgreSQL+pgvector · Langfuse+호출 로그 DB.

**레포 구조와 책임**:

```
yris-guide-generator/
├─ orchestration/ # 자체 DAG 러너 · 잡/단계 상태 · 종료 조건(결정적 코드) · 동시성(§6 D-7)
├─ pipeline/ # DAG 노드 구현 — collect / extract / reconcile / subtitle(derive·score·enrich)
│ # / process(임베딩·글로서리·요약·이름정책·삽입곡 링크 매칭 §6 D-17) / materialize(fold→gate②·재물질화 판별)
├─ adapters/ # 소스 어댑터(Fandom·자막 원천·TMDB·ko.wikipedia·AniList·YouTube Data API·Spotify Web API) — 공통 계약 ⓐ~ⓔ(ai-pipeline §6.1)
│ # 이미지 어댑터는 저작권 토글 격리(decisions.md D-28) + S3 적재(§6.11 이미지 저장 계약)
│ # 링크 어댑터 2종(YouTube·Spotify)은 llm/ import 금지(AI 격리 — SD-7 ③·§6 D-17)
├─ gates/ # 결정적 게이트(gate①·②) · forward-vocab · 이름 노출 정책 union — 중앙 단일 소스(P12)
├─ registry/ # 엔티티·전 fold 키 레지스트리(P10) · 스냅샷 · 레인 스코프(§6.14)
├─ llm/ # Gemini 클라이언트(무상태 P7·모델 주입·재시도/백오프) · 프롬프트 스토어(버전=콘텐츠 해시)
│ # · LangGraph 서브그래프 정의 · 관측 미들웨어(마스킹 C-2)
├─ harness/ # 품질 하네스 2층 + 빠른/느린 루프(§6.9 계약 코드 강제)
├─ contracts/ # contract 스키마 DDL(계약 뷰·쓰기 계약) · 게시본 논리 계약 스키마(§4.4) — 대외 공유 산출물
├─ observability/ # 호출 로그 · Langfuse 배선 · run trace_id · P9 마커/경보 집계
├─ evalset/ # 누적 Eval셋(EV-n 케이스 파일) · 골든셋(train/holdout) · 기준선 점수
└─ tests/ # 결정적 테스트(ai/testing.md §2) + pytest Eval 러너(§6 D-8)
```

### 다이어그램

```mermaid
graph TD
 subgraph ADMIN["yris-admin-api (BE 소유)"]
 TRG["트리거/재실행<br/>(ECS RunTask)"]
 RD["검수·잡 조회<br/>(계약 뷰 SELECT)"]
 WR["판정 쓰기<br/>(전이 UPDATE · 명령 INSERT)"]
 PW["게시 승격 워커<br/>(payload 무변환 복사)"]
 end

 subgraph GG["yris-guide-generator (AI 소유 · 온디맨드 태스크)"]
 RUN["DAG 러너 + 잡 상태"]
 NODES["노드: 수집→추출→정합→자막→가공→물질화"]
 GATE["중앙 게이트·정책 (P12 단일 소스)"]
 end

 subgraph STG["스테이징 yris_guide_gen (PG+pgvector)"]
 TBL["소유 테이블 (raw)"]
 CV["contract 스키마<br/>계약 뷰 25종 · 쓰기 함수 16종"]
 end

 DDB["DynamoDB 게시본<br/>(published만, BE 소유)"]
 S3["S3 콘텐츠 이미지 버킷"]
 EXT["외부: Fandom·자막 원천·TMDB·ko.wikipedia·AniList·YouTube·Spotify API · Gemini API"]
 CORE["yris-core-api<br/>(키 조회)"]

 TRG -->|RunTask 파라미터| RUN
 RUN --> NODES --> TBL
 NODES --> GATE
 NODES <--> EXT
 NODES -->|이미지 바이트| S3
 TBL --- CV
 RD --> CV
 WR --> CV
 PW -->|approved 감지| CV
 PW -->|PutItem| DDB
 CORE -->|GetItem/Query| DDB
```

## 4. 데이터 모델 (Data Model)

> 스테이징의 정본은 이 절이다 — [`data-model.md`](../../context/data-model.md) §2.3의 사전 초안을 대체·구체화하며, **리뷰 승인 시 data-model.md 승격을 제안**한다(그 문서 소유권 규칙). 개별 컬럼·인덱스 상세는 슬라이스 SPEC 재량(ai-pipeline §6.13 "테이블 스키마는 구현 재량"), 여기서는 엔티티 경계·핵심 필드·불변식·상태 전이만 못 박는다.
>
> **작품 축 소유 경계(decisions.md D-37 3항)**: **작품·시즌·회차 목록의 정본은 `yris_core`**(`anime`·`season`·`episode`)이고 **어드민이 직접 온보딩 INSERT**한다(작품 PK도 어드민 발급 — decisions.md D-37 4항). 아래 `episode_axis`는 그 회차 목록의 **사본이 아니라 파이프라인 가공 축**이다 — 통산화 정규화·필러 스탬프·수집 상태 같은 생성 전용 데이터만 보유하고, 회차 식별은 `yris_core.episode`를 논리 참조한다(사본 금지 decisions.md D-37 3항 준수). **3튜플의 어느 부분이 `yris_core.episode`의 속성이고 어느 부분이 파이프라인 가공인지의 정확한 분담은 data-model.md 합동 확정**(→ 리뷰 후속).

### 4.1 스테이징 `yris_guide_gen` 엔티티

| 그룹 | 테이블 | 핵심 필드·책임 |
|---|---|---|
| 작품·축 | `onboarding_config` | 작품(논리 참조: `yris_core.anime` ID — 어드민 발급 PK, decisions.md D-37 4항) · 위키 진입점 · **블록 선택 집합**(생성 모수 — 안 든 블록은 delta·뷰를 만들지 않음; 통상 운영은 10블록 다 생성 후 안 어울리는 블록을 게시 세팅에서 숨김(FDH-31)이나, 선택을 줄여 생성 자체를 생략할 수도 있다 — 코드 분기 없이 집합 크기 차이) · 소스 토글(이미지 어댑터, decisions.md D-28) · 필러 구간 그룹(decisions.md D-29) · 시즌 매핑 폴백 · **유입 = 등록형**(어드민 폼 → 쓰기 계약 ③ 등록 함수, 잡은 읽기·검증만 — SD-1·§6 D-13; 테이블 소유 슬라이스 = FDH-88) · ko.wikipedia 로스터 진입점은 **별도 입력 없음**(작품 타이틀 자동 유도 — 해소 기록은 `anime_meta` 소재, §6 D-13·D-16) |
| 작품·축 | `episode_axis` | **파이프라인 가공 축**(회차 목록 정본은 `yris_core.episode` — decisions.md D-37, 여기는 사본 아님): 회차축 3튜플 정규화(P11) · `canon\|filler`+`filler_arc_id` 스탬프 · 축 제외 목록(무번호·소수, §6.14) · 타 소스 회차 매핑 · 회차별 수집 상태(성공/실패/빈-plot — P9). 회차 식별은 `yris_core.episode` 논리 참조 |
| 작품·축 | `filler_list` | 작품별 필러 목록 정본(decisions.md D-29) — 2채널 신호·provenance(auto/manual)·어드민 큐 신호 3종 |
| 작품·축 | `anime_meta` | **작품·회차 메타(§6 D-16)** — 작품 타이틀 3종(AniList native/romaji/english)+KO(TMDB) · provenance(`collected`/`manual` — **수기가 수집에 우선, 재수집이 안 덮음** SD-4·SD-5) · KO 미확보 마커(P9 — 영속 컬럼 아님, 계약 표면 산출값 `title_ko IS NULL`·수기 입력 시 자동 해소) · 회차명(en/ko — TMDB 수집분 영속 정본 위치, 수기 교정 동일 규칙) · ko.wikipedia 로스터 진입점 해소 기록(어느 후보(KO/romaji/english)로 어느 문서명이 해소됐나 — §6 D-13, 진단·재현용) · **교정 마커(대상 필드·마지막 교정 시각 — 쓰기 FDH-94 ④·감지 FDH-92·소화 완료 시 조건부 클리어(compare-and-clear, SD-13))** · 물리 실체 = 작품 축(`anime_meta`)·회차 축(`anime_meta_episode`) 2테이블(DDL = FDH-89 §5) |
| 원천 | `wiki_profile` | plot 헤딩 프로파일 — 사람 검수분 병합 보호 플래그(재학습은 명시 옵션) |
| 원천 | `source_chunk` | 살균된 줄거리 청크(줄 번호 앵커). 자막 원문은 여기 포함 비저장(C-2) |
| 원천 | `asset` | 이미지 자산 — **S3 키 + reveal 스탬프 + provenance만**(바이트 DB 비저장, §6.11) · 정체 노출형 의심 신호(§6 D-6) |
| 추출·정합 | `delta` | **append-only** 회차 사실 · `max_episode_touched`(코드 스탬프) · 레인 상속 · 버전 체인+활성 포인터(P2) · provenance(`extracted`/`enriched-auto`/`enriched-manual`/`corrected`) · **본문 정규화 해시**(버전별 민팅 — 검토 기록·임베딩이 "어느 버전인가"를 가리키는 축, §6 D-11) |
| 추출·정합 | `entity` / `entity_name` | 작품 네임스페이스 id(§6.13) · boundary-versioned 이름(`reveal_episode`) · 가면↔본명 링크 · 기원 레인(§6.14) |
| 가공 | `glossary_entry` | 표시 고유명사 KO 표기(decisions.md D-30) — provenance 3종(`exact-match`/`llm-generated`/`manual` — 수기 교정 시 전이·**재생성 비덮어쓰기 보호**·위험 신호 제외, SD-14) · **매칭 단계(`exact-key`/`fuzzy`/`llm-judge`/`transliteration` — FR-8 단계별 검토·MON-5 승급률의 축)** · 노출 빈도(검수 큐 정렬 키) |
| 가공 | `name_exposure_policy` | 이름별 노출 허용 시작 회차 — 가이드·요약·recap·챗·하네스 공통 union(§6.7) · **다표면 목록 컬럼**(surfaces — KO 표시명+로마자 병기 전부; 마스킹·완결도 비교·뷰 입력 해시의 공통 성분이라 영속 필수, §6.5·C-1) |
| 가공 | `embedding` | pgvector — delta 청크 + compacted memory(아크·K화), as-of-N 메타(통산화) · 청크 키 = 출처+**본문 해시** content-addressed(재추출 시 옛 해시 청크 정리 — §6 D-11) · ⚠️ `vector(3072)`는 표준 pgvector ANN 인덱스 차원 상한(2000) 초과 — 인덱스 전략 `[미정 — halfvec 캐스트 인덱스 vs 차원 축소, §6 D-4 모델 실측과 함께 확정]` |
| 가공 | `reading_summary` | 시즌요약 롤링 버전(시즌 유닛, decisions.md D-27) · recap(아크·K화) · 블록요약(compaction) — provenance(원본 delta id + **캐논/필러 스탬프·시즌 매핑 스냅샷**(재분류·매핑 교정 스테일 감지 축 — FDH-92 §3), 스테일 감지 P9) |
| 가공 | `song_link` | **삽입곡 외부 링크(§6 D-17)** — 곡 논리 키(삽입곡 delta 참조) · platform enum(`youtube\|spotify`) · **최소 식별자만**(videoId/trackId + URL — 검색 응답 나머지 비영속, SD-6·SD-7 저장 규정) · 결정론 매칭 점수 · 상태(`candidate→approved\|rejected`, `manual` 수기 입력, `manual_pending` 차단 수기 대기(SD-12), **`removed` 재검증 사멸**(식별자·URL 파기 후 곡 키·상태·사유만 잔존 — SD-6·7 "실패 시 삭제" 이행)) · 재검증 시각(`last_verified_at`)·재검증 기한(`verify_due_at` — due 판정 축, 판정 = 기한 경과·기록 주체 = 재검증 코드, FDH-92 §3·SD-8) · 실패 마커(`verify_failed` — 만료 초과·확인 실패 경보 P9, 죽음 감지는 `removed`가 표시 — SD-9) · 승인 부분 유니크(곡·플랫폼당 `approved\|manual` ≤ 1 — 최신 승인 대체 소화, SD-10) · Spotify 접근 차단 시 수기 강등 마커 |
| 물질화·게시 | `materialized_view` | **식별자 4튜플(작품·N·언어·블록) 유니크 · `payload` JSONB(게시 스키마 필드만 — P8) · 입력 해시 2종(전체 = 재물질화 판별 · 프로즈 영향 = 하네스·semantic 멱등 축 — FDH-93 §3 해시 2층) · 상태(§4.3) · 위험 신호 플래그 6종 · 격리/폴백 마커 · 승인·승계 이력 · **카드 ↔ 사실 대응**(어드민 값 교정이 화면의 카드 하나를 지목하는 축 — payload 밖. FE 렌더 계약이 미선언 필드를 거부해 본문에 실을 수 없고, 실어도 어드민 내부 식별자가 사용자 게시본까지 나간다)** |
| 자막 트랙 | `subtitle_fact` / `reliability_score` / `enrichment_candidate` / `subtitle_mapping_issue` / `subtitle_derive_status` | derive 사실(원문 비저장·트랙 provenance) · score 채점(forward-bleed 검역 플래그) · enrich 후보(inert 대기 → **수용 조건 5종 전부 통과 시 자동 promote(`enriched-auto` delta 삽입)**, 미통과분만 사람 큐(`v_enrichment_queue`, 비차단) — ai-pipeline §6.8; **편입 계약 = 후보 선영속·블록 스키마 정합·결정적 병합 — §6 D-14**) · 자막 매핑 표면 백킹(`v_subtitle_mapping` — 매핑 상태 전체) · derive 진행 상태 |
| 하네스·검수 | `quality_review` | 하네스 판정(층×블록·닫힌 criterion·정지 사유 5종 영속) · **검토 대상 식별 = (대상 논리 키, 본문 해시) 2단**(어느 대상의 어느 버전을 검토했는가 — §6 D-11) |
| 하네스·검수 | `semantic_review` | 의미 누수 검수 기록 + 신뢰도 점수(decisions.md D-10 "항상 산출"의 저장처) · **식별 키 = (뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전)**(자문 승계·재사용 축 — 프로즈 불변 재물질화 뷰는 직전 자문 유지, FDH-93 §3) |
| 하네스·검수 | `review_command` | **어드민 판정 명령**(§6 D-2) — 유형 enum 10종(블록 재생성/delta 교정/soft-hide/번역 재실행/이름·용어 교정/**enrich 후보 promote**/enrich 후보 기각(`enrich_reject`)/자막 매핑 교정(`mapping_correct`)/**링크 확정(`song_link_confirm` — 자동 후보 승인 또는 수기 URL 입력)**/**링크 기각(`song_link_reject`)** — 매핑 2종은 확장 2026-07-20, 링크 2종은 §6 D-17) · 소화 상태(파이프라인이 후속 잡에서 소비) |
| 실행·관측 | `pipeline_job` | 잡(타입 온보딩/증분 · **회차 구간 파라미터**(§6 D-5) · 모델 배정 · 상태) — **작품당 running 1 부분 유니크(§6 D-7)** |
| 실행·관측 | `pipeline_step_state` | 노드×단위 실행 상태 · 종료 조건 판정값 · 격리율 — 재개의 권위(P4) |
| 실행·관측 | `llm_call_log` | 호출 기록(모델 정체성·프롬프트 해시·마스킹된 입출력 — C-2) — Langfuse와 이중 기록, 권위는 DB |

**contract 스키마 (계약 표면 — §6 D-2)**: 읽기 뷰 **25종** + 쓰기 함수 **16종** + `review_command` 어휘 **13종** — 표면 목록·행 단위·시그니처·의미론 정본 = SPEC-FDH-9-publish §3(뷰별 컬럼 사전 = `yris-guide-generator/contracts/store.py` 레코드·`yris-guide-generator/migrations/`). 대표 축만 여기 적는다: `v_job_status`(**job_type 노출 = `onboarding|incremental|invalid` 3값** — 퇴화 행은 read-side 센티넬 'invalid'로 COALESCE 노출, 소비자 FDH-29 전파 필요) · `v_review_queue`(게시 대상 뷰 전체 — 위험 신호 6종·게시본 전문·신호 사유·판 번호)·`v_review_card_target`(그 게시본의 카드별 값 교정 지목 — 화면이 클릭한 카드를 사실로 옮기는 축) · 판 축 표면 `v_view_versions`·`v_view_transition`(재생성이 쌓는 판 이력·자동 전이 포함 상태 이력) · 매핑·자막·곡·글로서리·메타·등록·억제·활동 표면(각 상태 전체 또는 검수 대상 — SPEC §3 등급표). 쓰기 = 상태 전이 조건부 UPDATE(전이 가드 SQL 내장)·검역 유지 확인·명령 적재/취소·잡 취소 요청·게시 롤백/검수 판 선택(판 포인터 조작)·억제 해제·등록/교정/철회(즉시 쓰기 계열 — 명령 큐 비경유 입력). 행위자 축은 전 표면 `actor_name TEXT`(어드민 이름). admin-api 계정에는 이 표면만 GRANT. ※ **PG 각주**: 계약 함수는 search_path 고정으로 **접속 DB 안에서 해소**된다 — 같은 DB 내 스키마 분리로는 격리가 성립하지 않으므로 테스트·다중 환경은 DB 단위로 격리한다(구조 E2E 실측).

### 4.2 ERD (핵심 관계만)

```mermaid
erDiagram
 onboarding_config ||--o{ episode_axis : ""
 onboarding_config ||--|| filler_list : ""
 onboarding_config ||--o| anime_meta : "작품 메타(§6 D-16)"
 delta ||--o{ song_link : "곡 논리 키(§6 D-17)"
 episode_axis ||--o{ source_chunk : ""
 episode_axis ||--o{ delta : "회차 스탬프"
 entity ||--o{ entity_name : "reveal 버전"
 entity ||--o{ delta : "fold 키(레지스트리)"
 delta ||--o{ embedding : ""
 delta ||--o{ reliability_score : "자막∪Fandom 채점"
 subtitle_fact ||--o{ reliability_score : "근거"
 enrichment_candidate ||--o| delta : "promote 시 append"
 materialized_view }o--o{ delta : "입력 해시로 참조"
 materialized_view ||--o{ quality_review : "뷰층"
 materialized_view ||--o{ review_command : "판정 명령"
 pipeline_job ||--o{ pipeline_step_state : ""
```

### 4.3 불변식 · 상태 전이

**불변식** (스키마·권한 수준 강제 — 대응 테스트는 ai/testing.md §2):
1. `delta`는 append-only — 과거 행 UPDATE/DELETE는 권한으로 거부, 재추출 = 새 버전 + 활성 포인터 전환(P2). 버전 체인당 활성 포인터 정확히 1. **보강 병합 편입도 같은 관용구**(병합 결과를 새 버전으로 append — 기존 버전은 비활성 이력으로 보존, §6 D-14).
2. `materialized_view` 4튜플 유니크, `payload`에는 게시 스키마 필드만 존재(진단 필드 혼입 금지 — P8 생산 시점 분리).
3. 작품당 `running` 잡 ≤ 1 (부분 유니크 인덱스, §6 D-7).
4. `published` 전이는 `approved`에서만, DynamoDB에는 published 뷰만 존재(decisions.md D-19).
5. `entity_id`는 작품 네임스페이스 포함(§6.13), 모든 fold 키는 레지스트리 경유(P10).
6. 회차축·`max_episode_touched` 값은 코드 스탬프만(P11) — LLM 출력 숫자 유입 경로 없음.

**뷰 상태 전이** (정본 = ai-pipeline §6.7, 쓰기 주체만 이 ARCH가 확정 — §6 D-2):

```
draft → validated [파이프라인 — gate①·② + forward-bleed 검역 통과]
(검역 해제) draft → validated [admin-api — 사람-필수 해제(해제자 기록, ai-pipeline §6.7 위험 신호 ①).
 조건부 UPDATE가 게이트①·② 통과 기록을 결정적으로 재확인해 해제와 동시 전이
 — 파이프라인 재실행 불요(즉시성, §6 D-2 근거와 정합)]
validated → approved [admin-api — 사람 승인(회차 일괄), 조건부 UPDATE 계약]
approved → published [admin-api — 승격 워커, PutItem 후 마킹]
published → hidden [admin-api — soft-hide(decisions.md D-10), 게시본 제거+스테이징 마킹]
(재물질화 시) approved 자동 승계 or draft 강등 [파이프라인 — 승계 조건 판정(§6.7)]
(반려) validated/approved → draft + review_command [admin-api 판정 → 파이프라인 소화]
```

**잡 상태 전이**: `queued → running → succeeded | failed`(+`canceled` · 치유 전이 `queued→failed` — stale 고아 정리 전용, SPEC-FDH-9-orchestration §2·§5 「추가 2026-07-20」). 재개는 잡 재제출 — `pipeline_step_state`가 이미 완료된 단위를 멱등 스킵(P4).

### 4.4 게시본(DynamoDB) 논리 계약 (§6 D-3 — 생산자 몫 확정분)

- **아이템 = (작품, N, 언어, 블록) 완성 뷰**: 식별자 4튜플(값 정규화: 통산화 N·언어 `en|ko`·블록 타입 enum 10종·작품 ID에 키 구분자 문자 금지) + `payload`(스테이징 `materialized_view.payload`의 **무변환 복사**) + 최소 메타(콘텐츠 버전=입력 해시, 게시 시각).
- **작품 메타 아이템**: 총 화수·완결 여부(decisions.md D-22 예외)·**게시 상한 회차**(구간 생성 시 "여기까지 준비됨" — §6 D-5) — 서빙이 N 선택 범위를 제한하는 근거.
- **불변식**: published만 존재 · 게시본 = 항상 마지막 승인본(교체 시 서빙 공백 없음) · **아이템 400KB 한도**(물질화 compaction이 생산 시점에 보장) · 진단·provenance 필드 부재(P8).
- **물리 키·GSI·soft-hide의 아이템 표현**: `[미정 — FDH-7(가이드 페이지) ARCH 합동 확정]`(decisions.md D-19 🔴 유지, 사유 = 소유자 BE·소비자 core-api 몫). **키 제안 1안(제안 지위, 합동 논의 출발점)**: PK=`{anime}#{lang}#{N}`, SK=`{block}` — 페이지 로드(한 뷰의 선택 블록 ~5개) = Query 1콜, 단일 블록 = GetItem, GSI 불요(어드민 조회는 전부 스테이징 소관), soft-hide = 아이템 제거(published만 존재 불변식 유지).

## 5. 인터페이스 & 계약 (Interfaces & Contracts)

### (동기 API) BE 제공 ↔ FE 소비

해당 없음 — 파이프라인은 HTTP 서버를 노출하지 않는다(§6 D-1). 어드민 FE가 소비하는 REST는 admin-api가 이 절의 계약 위에 구현한다(FDH-8·29·30).

### (비동기·파이프라인) 어드민 연동 계약 — PRD FR-17 계약 4종 + FR-8 글로서리 교정 (§6 D-2)

| # | 계약 | 표면 | 방향 |
|---|---|---|---|
| ① | 생성 트리거 / Job 상태 | **RunTask 파라미터**(아래) + `v_job_status` SELECT | admin-api → 파이프라인 / ← 조회 |
| ② | 검수 큐 조회 | `v_review_queue` SELECT — 위험 신호 6종 플래그·격리·게시본 전문(payload) | admin-api ← 스테이징 |
| ③ | promote·반려·회수 | 쓰기 계약(§4.1 ①②) — 상태 전이 조건부 UPDATE(승인·반려 강등·hidden·published 마킹·**검역 해제**) + `review_command` INSERT(유형별 라우팅, decisions.md D-23). **enrich 미통과 후보**는 `v_enrichment_queue` SELECT(비차단 사람 큐) + `review_command(enrich 후보 promote)` INSERT — 소화 = 늦은 promote 절차(ai-pipeline §6.8: `enriched-manual` delta append → 신규 delta 임베딩 → 부분 재물질화 → 승계 재게시) | admin-api ↔ 스테이징 |
| ④ | 글로서리 검수·교정 (FR-8) | `v_glossary` SELECT(등재 전체 — `needs_review` 갈래·노출 빈도순 · **매칭 단계별**) + `review_command(이름·용어 교정)` INSERT → 부분 재물질화로 반영 | admin-api ↔ 스테이징 |
| ⑤ | 작품·회차 메타 조회·교정 (FR-17 ④) | `v_anime_meta` SELECT(타이틀 3종+KO·회차명 en/ko·미확보 마커 — 검수·코어 반입 참고) + 쓰기 계약 ④ **즉시 UPDATE**(수기 provenance — 파급(로스터 재유도·재물질화 해당분)은 다음 증분 잡이 교정 마커 감지, 감지 규칙 상세 = 슬라이스 SPEC, §6 D-16) | admin-api ↔ 스테이징 |
| ⑥ | 삽입곡 링크 검수 (FR-19) | `v_song_link` SELECT(링크 전량·점수·재검증 상태) + `review_command(song_link_confirm\|song_link_reject)` INSERT → 증분 잡 소화(링크 상태 반영 + 해당 뷰 재물질화, §6 D-17) | admin-api ↔ 스테이징 |

- **RunTask 파라미터 스키마**: 잡 타입(`onboarding|incremental` — FR-16 2종 유지) · 작품 ID · **회차 구간**(온보딩 기본값 전체·끝점 명시 가능 / 증분은 시작점 자동 산출 — §6 D-5) · 소스 토글(이미지 어댑터 decisions.md D-28) · (증분 잡 선택) 대상 명령 범위 — **반려·교정·늦은 promote 명령 소화와 부분 재물질화, 만료 임박 링크 재검증(§6 D-17)은 별도 잡 타입이 아니라 증분 잡의 실행 모드**다(신규 회차 0이어도 유효 — §6 D-5). **`onboarding_config` 생성은 이 파라미터가 아니라 쓰기 계약 ③(등록 함수) 경유**(등록형 — SD-1·§6 D-13): 어드민 폼이 작품 등록 시 저장하고 잡은 존재·필수 재료 검증만 한다(결손 = 명시 거부·재제출 멱등 재개). **모델 배정은 RunTask 파라미터가 아니라 파이프라인 config(잡 설정)에서 온다**(ai-pipeline §6.12 "잡 설정으로 주입"·decisions.md D-41) — admin이 매번 넘기지 않으며 "코드 기본값 금지"는 config 명시를 뜻한다(하드코딩 상수 금지). 파라미터·타입 상세는 SPEC-FDH-9-publish §3(FDH-94).
- **게시 승격 계약 (PG 스테이징 → DynamoDB)**: admin-api 승격 워커가 `v_promotion_queue`에서 approved(및 승계 재게시 대기) 뷰를 감지(폴링형) → payload **무변환 복사**로 PutItem(§4.4) → published 마킹(쓰기 계약 ①). 파이프라인은 DynamoDB 자격 증명 자체를 갖지 않는다(NFR-3). ※ decisions.md D-37이 논리 DB 간 데이터 이동을 "어드민 직접 접근으로 소멸"시켰으나, **이 경계는 PG 논리 DB가 아니라 엔진이 다른 DynamoDB로의 승격**이라 별개 스토어 간 쓰기다(decisions.md D-19·decisions.md D-37 — DynamoDB는 3분할 밖). 그 발행 신뢰성은 `v_promotion_queue`가 **아웃박스 역할**로 담보: published 마킹 실패 시 뷰가 큐에 잔존 → 재감지 → 멱등 PutItem 재수행(무변환 복사라 덮어쓰기 무해) = at-least-once, 브로커·아웃박스 테이블 불요.
- **soft-hide 전파의 이 문서 몫**: hidden 마킹·게시본 제거·재검증 후 재게시는 위 계약으로 완결. **시즌/작품 일괄 가리기는 전용 명령 없이 admin-api가 대상 뷰를 열거해 뷰 단위 `soft_hide`를 일괄 발행**(파이프라인 계약 불변 — SD-2). **정적 페이지·검색 사본 등 서빙 파생물로의 전파는 `[범위 밖 — 서빙 ARCH]`**(decisions.md D-17 파생 🔴, decisions.md 미해결).
- **마이그레이션 경로**(§6 D-2 부속): 향후 스테이징 물리 분리(별도 인스턴스·별도 소유) 시 뷰 25종 → GET 25개·쓰기 함수 16종 → POST 16개로 1:1 치환. admin-api는 repository 구현만 교체 — **어드민이 계약 표면(뷰·쓰기)에만 결합**하고 raw 테이블·크로스-DB 조인에 의존하지 않으므로(§6 D-2), decisions.md D-37이 어드민에 허용한 직접 접근을 미래에 API로 좁혀도 코드 구조가 불변이다. (표면을 뷰로 좁힌 것 자체가 이 이식성의 전제 — raw 결합이면 물리 분리가 곧 대규모 재작성.)

### 단계 간 데이터 계약

- **입력 소스 → 정규화**: 소스 어댑터 공통 계약 ⓐ~ⓔ(ai-pipeline §6.1 — 원문 비저장·회차 스탬프+provenance·에러 예외 승격·어댑터 토글·회차축 권위 Fandom 단일)를 그대로 채택, `adapters/`가 구현.
- **추출 출력 → 저장**: JSON schema strict + 추론-우선(reasoning 최상단·라인 인용) — 정본 [`ai/conventions.md`](../../context/ai/conventions.md) §4. reasoning은 관측 레이어만(P8).
- **모델 I/O 원형**: PRD §5·§6 참조(재서술 금지). judge 호출 계약(신뢰도·플래그 출력)은 PRD §6-c.
- **트리거·재실행 단위**: 잡 2종(부분 재물질화·명령 소화는 증분 잡의 실행 모드 — 별도 타입 아님, §6 D-5). 멱등 단위 = 노드×(회차|블록|뷰) content-addressed(P4) — 동일 입력 재실행은 스킵, 부분 실패 재개는 `pipeline_step_state` 기준. 반려·늦은 promote의 재물질화 반경 = 해당 블록×경계 N≥k×언어 중 입력 해시 변경분만(ai-pipeline §6.7 2단계 판별).
- **블록 payload 스키마 개정 2종(정본 = `yris-guide-generator/contracts/fe-view`, 소유 FDH-93)**: ① 능력정리(블록 10) = **(사용자·능력·설명) 3열 고정** — 자동 열 폐지, 설명 근거-우선 빈칸 허용(SD-3) ② 삽입곡(블록 06) = 기존 곡별 **`youtubeLink`·`spotifyLink` 필드의 값 의미 확정**(신규 필드 아님 — required·`additionalProperties:false` 유지): 승인 링크 URL 우선, 부재 시 fallback 검색 URL 결정적 생성(항상 채워짐 — 상세 FDH-93 §3). **링크 상태는 뷰 입력 해시 성분**(FM-7 해시 완전성 — 확정·기각·수기·재검증 제거 시 해당 뷰만 재물질화. 성분 전체·해시 2층·비-delta 후보 산출 규칙 정본 = FDH-93 §3·ai-pipeline §6.7 — 회차명·FE 계약 버전 성분 포함).
- **보강 편입 계약(enrich → delta)**: 보강 구조화 출력은 **해당 블록 delta 스키마 정합**이어야 한다(자유 텍스트 봉투 금지 — 뷰 계약 격리 방지). 편입 순서 = **후보 선영속 → append 시도 → 실패 시 `pending_human` 강등**(어떤 실패에서도 후보가 증발하지 않는다). 같은 fold 키 충돌 = **결정적 병합**(기존 값 유지·빈 필드만 채움·목록 필드 합집합 → "기존+α" 새 버전 append — LLM 무관여), 인물 참조 0 후보 = **블록별 키 규약**(인물 필수 블록은 격리). 상세·근거 = §6 D-14.
- **실행·관측 집계 계약**: 노드 verdict의 격리율 분모 = **이번 잡이 계획한 단위 수**(재물질화 단위 포함 — 전 노드 공통) · 실효 구간 기록 = **성공 단위 기준**(수집 실패 회차가 완료로 기록되지 않는다) · 명령 소화 = **잡 유효성 확인(fencing·취소 검사) 뒤**, 완료 마킹 = **그 잡의 재물질화 완료 뒤** · DRIFT 마커 = 흔적 없는 산출물 유실만(재실행이 정상인 노드·입력 해시 불일치로 확인된 스테일 갱신은 제외). 상세·근거 = §6 D-15.

## 6. 주요 기술 결정 & 근거 (Decisions)

> 로컬 결정 번호(§6 D-n). 각 결정에 수거 출처(PRD 마커·전역 미해결)를 표기한다. **전역 장부 연동은 리뷰 승인 시점에 일괄 제안**한다(아래 "전역 연동 대기" — decision-pinning.md 승급 프로토콜).

### D-1: 실행 스택 — Python 배치 CLI + 자체 DAG 러너 + LangGraph 서브그래프 + google-genai (→FR-16, NFR-2)
- 결정: 웹 프레임워크 없는 배치 CLI 단일 엔트리(RunTask/로컬 공용). 오케스트레이션 프레임워크(Airflow·Prefect 등) 미도입 — 자체 결정적 러너 + 잡 상태 테이블.
- 대안: 상시 API 서버(FastAPI) — 온디맨드 배치 전제(infrastructure 결정 #3)와 충돌, 기각. 범용 오케스트레이터 — decisions.md D-21이 이미 "자체 러너"로 확정(종료 조건을 명시적 코드로), 재론 없음.
- 이유: decisions.md D-21·infrastructure 결정 #2·#3의 직접 파생. 수거: PRD §14 "DAG 러너 구현 `[범위 밖 — ARCH/SPEC]`" — 구조는 여기서, 러너 내부 구현은 SPEC-FDH-9-orchestration.

### D-2: 어드민 연동 = 스테이징 DB 계약 표면(decisions.md D-37 접근 수단) + 전이별 쓰기 분담 (→FR-13·17, FR-8)
- 결정: decisions.md D-37은 어드민이 `yris_guide_gen`에 **직접 접근**(사본 없이 원본)함을 확정하고 접근 수단을 `[범위 밖 — ARCH]`로 위임했다 — 그 수단을 **`contract` 스키마 뷰 25종 + 쓰기 함수 16종만 GRANT**(raw 테이블 스키마 미GRANT — 표면 목록·시그니처 정본 = SPEC-FDH-9-publish §3)로 확정한다. 쓰기 분담 — 사람 행위 전이(승인·반려 판정·hidden·published 마킹·**forward-bleed 검역 해제** — 해제는 게이트 통과 기록의 결정적 재확인과 동시 전이, §4.3)는 admin-api가 조건부 UPDATE(직접·즉시 반영), 반려 사유·교정 상세·enrich 후보 promote는 `review_command` INSERT 후 파이프라인이 소화, 기계 전이(draft→validated·승인 승계)는 파이프라인 전담.
- 대안: raw 테이블 전량 GRANT(decisions.md D-37 "직접 접근"의 소박한 해석) — decisions.md D-37 스스로 연 🔴 미결 ②(스키마 결합: 파이프라인이 컬럼 바꾸면 어드민이 조용히 깨짐)를 그대로 떠안음, 기각 / 순수 명령 큐(승인까지 큐 경유 — 승인·승격 반영이 온디맨드 잡 실행에 종속돼 검수 리드타임 훼손, 기각) / 파이프라인 경량 API(상시 서버 필요 — 온디맨드 전제·decisions.md D-37 직접 접근과 충돌, 기각).
- 이유: **뷰가 anti-corruption layer** — 파이프라인 raw 스키마 변경이 계약 뷰만 유지하면 어드민을 안 깨므로 decisions.md D-37 🔴 ②의 완화책이다. 승인 즉시성(decisions.md D-23)과 소유권 경계(쓰기 주체 열거)를 동시에 확보. 향후 물리 분리 시 1:1 API 치환 경로(§5). 수거: PRD FR-17 "계약 형태 `[범위 밖 — ARCH]`" + FR-8 "검토·교정 UI/API `[범위 밖 — ARCH]`"(API/데이터 계약분 — UI는 어드민 스토리 소관) + decisions.md D-37 2항 "어드민 크로스 DB 접근 수단 `[범위 밖 — ARCH]`".

### D-3: 게시본 계약 — 논리 계약은 이 ARCH 확정, 물리 키·GSI는 FDH-7 ARCH 합동 (→FR-10·13, NFR-4)
- 결정: §4.4 논리 계약(4튜플 정규화·payload 무변환 복사·400KB·published만 존재·게시 상한 메타) 확정 + 키 제안 1안 동봉(제안 지위). 물리 키·GSI·soft-hide 아이템 표현은 합동 이연.
- 대안: 이 ARCH 단독 키 확정 — 소유자(BE, decisions.md D-19)·소비자(core-api) 몫 침범, 기각.
- 이유: 생산자가 소유하는 것(내용물 계약·안전 스키마 P8)과 소유자·소비자가 정할 것(물리 최적화)의 분리. 수거: PRD §5 "저장소·테이블 스키마 `[범위 밖 — ARCH]`" + decisions.md 🔴 "DynamoDB 테이블 설계"(합동 대기로 사유 갱신 제안).

### D-4: LLM 모델 — 용도별 잠정 배정 + 실측 승급 게이트 (→FR-3·7·8·12·14, §10, PRD §15)
- 결정: 용도별 Gemini 티어 잠정 배정 — 생성(추출·요약·번역) = 경량 고속 티어 / 채점·검증(score·enrich·심판·글로서리 심판) = 상위 추론 티어(P5 생성과 분리) / **자막 derive = 재현율 검증 통과 모델만**(경량 티어 금지 — PoC 과소추출 사고 구속) / 임베딩 = gemini-embedding-001(3072). 확정(🟢) 조건 = 구현 초기 Eval 실측(EV-8 derive 재현율 포함) 통과. 배정값은 잡 설정으로 주입(코드 기본값 금지).
- 대안: 즉시 확정(실측 없는 확정 — PRD §7 구속 조건 위반, 기각) / 미배정 유지(비용 추정·임계 T 설계·구현 착수의 선행 의존 미해소, 기각).
- 이유: PRD가 `[범위 밖 — ARCH/실측]`으로 넘긴 구조 그대로 — ARCH는 배정 구조·확정 절차를 정하고 확정은 실측이 한다. **전역 구속력(챗봇 등)이 있어 전역 결정으로 승급 — `decisions.md D-41`(🟢 — 세부 모델 값 🔴) 신설(2026-07-15)**, 이 §6 D-4는 그 전역 결정의 파이프라인 국소 상세다. 수거: decisions.md 미해결 "LLM 모델" 항목 → decisions.md D-41로 해소.

### D-5: N 범위 정책 = 잡 '회차 구간' 파라미터 + 증분 잡 재사용 (→FR-16, US-4, decisions.md D-27 미결)
- 결정: 온보딩 잡 구간 기본값 = 전체(끝점 명시 가능), 증분 잡 시작점 = DB 상태로 자동 산출(`마지막 처리 회차+1`)·끝점 기본 = 소스 최신. **다음 구간 자동 큐잉 없음** — 필요 시(주간 연재·초장편 운영에서 수요 확인 시) 잡 제출 레이어로 후속 추가. 부분 생성 작품은 '게시 상한 회차' 메타 산출(§4.4). 코드에 작품 규모 분기 없음. **잡 타입은 FR-16의 2종 유지** — 반려·교정·늦은 promote 명령 소화와 부분 재물질화는 별도 잡 타입이 아니라 **증분 잡의 실행 모드**(신규 회차 0이어도 유효, §5)다.
- 대안: 지연 물질화 자동 트리거 선설계 — 트리거 정책 근거 부재(임의 결정)·비용 자동 지출·검수 적체 유발, 기각.
- 이유: decisions.md D-27 ③("N 범위 정책은 파라미터")의 구현 확정. 처리 구간 안에서 모든 N 커버(decisions.md D-27 ② 불변식). 수거: PRD §2 비목표 "초장편 N 범위 정책 `[범위 밖 — ARCH/SPEC]`" + decisions.md D-27 미결(해소 제안 — 전역 연동 대기).

### D-6: 캐릭터 이미지 — 정체 노출형 자동 판별 + 수동 큐레이션 큐 (→FR-2, PRD §13·§15)
- 결정: AniList 어댑터는 캐릭터당 단일 canonical 이미지 수집(S3 적재, decisions.md D-28 토글 뒤). `alternativeSpoiler` 보유 또는 가면↔본명 링크 보유 캐릭터 = '정체 노출형 의심' **자동 판별** → 해당 이미지 reveal = 본명 `reveal_episode` 상속(그 전 N 미노출 = fail-safe) + 어드민 큐 적재(수동 큐레이션: 가면 이미지 업로드 또는 미노출 유지). 일반 캐릭터는 first_seen 스탬프 자동.
- 대안: 전 캐릭터 사람 승인(전수 검수 — decisions.md D-23 신호 기반 원칙과 충돌, 기각) / 대체 소스 어댑터 1차 추가(작품별 비정형 소스 — 코드 무수정 온보딩 SC-4 위협·C-2 재확인 비용, 기각).
- 이유: 실패 방향이 항상 과차단(decisions.md D-10·decisions.md D-23 정렬), PRD §13 검증된 정책의 판별·소싱 구체화. 수거: PRD FR-2·§15 "이미지 소스 전략 `[범위 밖 — ARCH]`" + decisions.md D-28 하위 `[미정 — 운영/ARCH]`(정체 노출형 판별 절차 — ARCH 몫 해소, 전역 연동 대기).

### D-7: 잡 동시성 = 작품당 활성 잡 1개 (DB 직렬화) (→FR-15·16, NFR-1)
- 결정: `pipeline_job`에 부분 유니크 제약(작품×running) — 위반 제출은 명시 거부(명시 에러). 작품 내부 병렬(회차별 derive·물질화 등)은 DAG 내부에서 허용.
- 대안: 단계 수준 락(소수 인원 운영에 과설계, 기각) / 낙관 실행(레지스트리 스냅샷·롤링 요약 체인의 순서 의존이 멱등으로 안 막히는 품질 비결정성 — P9 계열 재도입, 기각).
- 이유: 결정적·단순, 온디맨드 배치와 정합. 수거: 인터뷰 축(동시성 제어).

### D-8: Eval 러너 = pytest 통합 + 기준선 파일 + Langfuse 점수 추이 (→FR-14, SC-3, §10)
- 결정: Eval 케이스(evalset/ 파일)를 pytest 파라미터화로 실행 — 채점은 파이프라인의 결정적 검사기·judge 모듈을 import 재사용(이중 채점기 금지). 회귀 게이트 = 프롬프트/모델 경로 변경 PR에서 필수 CI 잡, 케이스별 점수를 기준선 파일(레포 커밋)과 비교(하락 = fail, 안전·치명 waiver 불가 마커), 점수는 Langfuse에 기록(프롬프트 해시별 추이). 전용 도구(promptfoo류)는 게이트 밖 로컬 실험용으로만 선택 사용.
- 대안: promptfoo 게이트 — Node 이질 툴체인·러너 이원화·커스텀 채점(라인 인용 실재·역로마자화·union 라벨) 브릿지 비용, 기각.
- 이유: 채점기의 무게중심이 "우리 결정적 코드"라 import 가능한 러너가 구조 우위 + 러너 단일화(decisions.md D-13 CI 정합). 수거: evaluation.md §6 `D-n 후보 — Eval 러너·골든셋 저장 포맷·CI 결합`(해소 제안 — 전역 연동 대기).

### D-9: 스테이징 = 단일 RDS 내 별도 논리 DB `yris_guide_gen` (→NFR-3)
- 결정: infrastructure.md 07-11 다이어그램 방향 채택 — `CREATE DATABASE yris_guide_gen`, AI 계정 소유, admin-api 계정에는 contract 표면만 GRANT. 물리 인스턴스 토폴로지는 `[범위 밖 — 인프라(ARCH-FDH-10)]`(NFR-3 유지 — 논리 경계·소유권 불변식만 이 문서가 전제).
- 대안: `yris_admin` 내 스키마 분리 — 크로스-DB 강제 격리(조인·트랜잭션 불가) 상실로 §6 D-2 마이그레이션 경로(§5) 약화, 기각.
- 이유: 논리 DB 분리가 물리 분리와 동형의 코드 구조를 지금부터 강제. **decisions.md D-37 1항이 `yris_guide_gen`을 논리 DB 3분할의 정식 원소로 이미 확정**(2026-07-15)했으므로 이 결정은 그와 정합하는 재서술이다. 수거: PRD NFR-3 "물리 토폴로지 `[범위 밖 — ARCH/인프라]`"(물리 인스턴스 토폴로지만 잔여 — 논리 열거는 decisions.md D-37이 닫음).

### D-10: 슬라이스 = 파이프라인 결 9분해 (→§11 전체)
- 결정: §11의 9슬라이스(orchestration·collect·extract·subtitle·process·materialize·publish·harness·eval) — 단계 결로 끊되 추출+정합처럼 한 쌍인 것만 결합.
- 대안: Jira 4그룹 정렬(코어 스파인이 FR 11개짜리 거대 혼합 SPEC — 결정론/AI 템플릿 택일 불가, 기각) / 노드별 완전 세분 11+(소수 인원 운영에 문서·크로스 참조 비용 과다, 기각).
- 이유: 슬라이스 순도(템플릿 택일 명확)와 관리 비용의 균형. 수거: 슬라이스 경계 택일(인터뷰 축).

### D-11: delta 본문 해시 — 논리 키 + 콘텐츠 버전의 2단 식별 (→FR-5·FR-9·FR-14, NFR-6)
- 결정: `delta` 버전 행에 **본문 정규화 해시**를 저장 시점에 민팅한다(물질화 뷰의 입력 해시와 같은 content-addressed 관용구). 소비 3곳 — ① `quality_review`의 검토 대상 식별 = (대상 논리 키, 본문 해시) 쌍(기록 함수 시그니처에 해시 인자 추가) ② 임베딩 청크 키에 본문 해시 포함 + 재임베딩 시 같은 출처의 다른 해시 청크 정리 ③ 재추출 스테일 판별 보조.
- 대안: delta 행 자동증가 id를 버전 식별자로 — 체인 스코프 id는 재추출 후에도 불변이라 "어느 버전인가"를 못 가리킴(검증 실측: 재추출 시 임베딩 청크 키 불변 → 스테일 벡터 잔존·검토 기록 연결 불가), 기각. 검토 기록에 본문 전문 저장 — C-2(원문 최소화)·중복 저장, 기각.
- 이유: 품질 검토 기록(FR-14)·RAG 인덱스 최신성(FR-9)·버전 감사 세 문제가 같은 뿌리(버전 축 부재)라 해시 하나로 함께 풀린다. 수거: 통합 검증(2026-07-27)이 확정한 마지막 미배선 지점(quality_review 기록 계약)의 선행 결정.

### D-12: forward-vocab 층 — 소유 process·판정 = 용어 첫 등장 회차 (→FR-10·FR-11, C-1)
- 결정: 선행 어휘 층("아직 공개 안 된 회차의 용어" 차단 — gates/ 중앙 union의 어휘 축)의 **소유 = process 슬라이스**(용어집 생성 주체 — 신규 수집 없이 용어집의 첫 등장 회차 정보 재사용). 판정 규칙 = **용어 첫 등장 회차 > 조회 경계 N이면 차단**. 어휘 공집합 시 = 미판정(이름 마스킹 축만 동작 — 현행 유지, fail-open 아님을 문면 명시).
- 대안: 별도 어휘 수집 축 신설 — 용어집이 이미 보유한 정보의 중복 수집, 기각. 미구현 방치 — 이름이 아닌 스포일러(능력명·조직명)에 방어 부재 지속, 기각.
- 이유: 검증(2026-07-23)에서 소유·판정 규칙이 스펙 전무(주입 표면만 존재·공집합)임이 확인된 공백의 해소. 수거: 통합 검증 문서 후속 등재분.

### D-13: onboarding_config — 소유 FDH-88·등록형 유입·ko.wikipedia 진입점 자동 유도 (→FR-1·FR-16) 「자동 유도 배선 확정」
- 결정: **SD-1(등록형 유입 — 쓰기 계약 ③ 등록 함수)의 파이프라인 국소 상세.** 테이블 소유 슬라이스 = **FDH-88(orchestration)** — 읽기·수리 검증 주체(store 코드 위치)와 소유를 일치시켜 DDL 마이그레이션을 이 슬라이스가 추가한다. **ko.wikipedia 로스터 진입점은 운영자 입력 항목이 아니다** — 수집된 작품 타이틀(`anime_meta`, §6 D-16)로 자동 유도한다. **(개정) 선행 의존이던 작품 타이틀 수집이 PRD FR-2 개정(SD-4)으로 확정돼 배선을 확정한다**: 진입점 후보 체인 = **KO 작품명 → romaji → english**(native 제외 — 리다이렉트 실효 낮음), 각 후보는 기구현 체인(접미사 변형·작품 정체 2검사·위임 union·우아한 강등) 그대로, **어드민 수기 입력 KO가 수집값에 우선**(교정 시 재유도 — §5 ⑤), 해소 기록(어느 후보·어느 문서명)은 `anime_meta`에 남긴다(진단·재현용 — 종전 "onboarding_config 기록 컬럼" 계획을 §6 D-16 테이블 신설에 따라 이동).
- 대안: 소유 FDH-89(collect — 작품·축 그룹 이웃) — 읽기 주체와 소유가 갈려 마이그레이션·계약 관리가 두 슬라이스에 걸침, 기각. ko.wikipedia 진입점 운영자 입력 — 자동 유도 가능한 정보의 중복 입력 요구, 기각. romaji/english를 KO 자리에 폴백 표기 — 미확보 상태 은폐로 수기 교정 신호 약화, 기각(SD-4).
- 이유: 코드 실측(2026-07-27)에서 읽는 코드만 있고 테이블 DDL이 부재함이 확인된 공백의 해소 — 소유 미지정이 원인. 수거: 구조 E2E 검증 보고 사항 ① + PRD FR-8 개정(SD-4 — 자동 유도 체인)·§6 D-13 자체의 "미배선" 문면 해소.

### D-14: 보강 편입 계약 — 블록 스키마 정합·후보 선영속·결정적 병합 (→FR-12, C-1·C-5)
- 결정: ① 보강 구조화 출력은 **해당 블록 delta 스키마 정합**(자유 텍스트 봉투 폐지 — 추출 노드와 동일 방식. 봉투 그대로 편입 시 뷰 계약(additionalProperties:false)에서 그 회차 이상 전 뷰 격리). ② 편입 순서 = **후보 선영속 → append 시도 → 실패 시 `pending_human` 강등** — 어떤 실패에서도 후보가 무상태 증발하지 않는다(검증 실측: 현행 순서(append 선행)는 실패 시 후보가 검수 큐에도 안 남음). ③ 같은 fold 키 충돌 = **결정적 병합** — 기존 사실 값 유지·빈 필드만 보강으로 채움·목록 필드는 합집합으로 "기존+α" 사실을 만들어 **새 버전 append**(append-only·활성 포인터 불변식 1 준수 — 기존 버전은 비활성 이력, LLM 재작성 무관여로 그라운딩 훼손 0). 신규 항목(다른 키)은 충돌 없이 병렬 편입. ④ 인물 참조 0 후보 = **블록별 fold 키 규약** — 비인물 블록(회차/시즌 요약·타임라인·단서·추리·음악·세계관)은 블록별 슬러그 키 허용, 인물 필수 블록(인물 관계·능력·전투)은 참조 0이면 격리(사람 큐). 구체 키 형식은 슬라이스 SPEC(FDH-90·91).
- 대안: ③에서 LLM이 완성본(기존+α) 출력 — 기존의 근거 있는 문장을 재작성하며 훼손할 위험(C-5 재검증 부담), 기각. 충돌 = 전면 실패 유지 — 같은 항목 보강 자동화 포기, 기각(신규 항목만 자동으로는 커버리지 갭 해소가 반쪽). ④에서 참조 0 전면 격리 — 비인물 보강 자동화 포기, 기각.
- 이유: 봉투→블록 변환 규칙 부재가 마커 #8(append 멱등)의 실경로 성공 0의 원인임이 검증(2026-07-27~28)에서 확정 — 이 계약이 보강 반영 기능의 선행 조건. 수거: 통합 검증 문서 후속 + 사용자 리뷰 확정(2026-07-27~28 택일).

### D-15: 실행·관측 계약 보정 — 구조 E2E 검증 후속 4건 + 관찰 보류 1건 (→FR-15·FR-16, NFR-1·NFR-6)
- 결정: ① 노드 verdict의 격리율 분모 = **이번 잡이 계획한 단위 수**(재물질화 단위 포함 — extract·process 기존 관례와 통일, materialize의 미기입(항상 0 보고)을 이 기준으로 해소) ② 실효 구간 기록 = **성공 단위 기준**(계획 기준이면 구간 끝 수집 실패 회차가 완료로 기록돼 영구 스킵) ③ 명령 소화 = **잡 유효성 확인(fencing·취소 검사) 뒤**·완료 마킹 = **그 잡의 재물질화 완료 뒤**(취소·좀비 잡의 명령 소비와 "마킹만 완료·작업 소실" 창을 함께 봉쇄 — 재물질화 예약 장부의 별도 영속 불요) ④ DRIFT 마커 = **흔적 없는 산출물 유실만**(매 잡 재실행이 정상인 노드는 선언적 제외, 입력 해시 불일치로 확인된 스테일 뷰는 "갱신 대상"으로 별도 분류 — 경보 소음화 방지). ⑤ 격리 임계×요약 폐기 상호작용(마스킹 이름 포함 요약 통째 폐기로 정상 작품 격리율이 배포 임계 초과 가능) = `[미정 — Phase B 실데이터 실측 후 분리 여부 결정]` 🔴(의도적 운영 보류).
- 대안: ①에서 분모 = 저장 뷰 전량 — 잡과 무관한 이력이 비율을 희석해 임계가 무뎌짐, 기각. ③에서 예약 장부 DB 영속 — 마킹 시점 이동으로 같은 창이 닫히므로 테이블 신설은 과설계, 기각.
- 이유: 구조 E2E(2026-07-28)가 실측으로 드러낸 실행·관측 계약의 공백/오탐 4건의 확정 — 전부 잡 라이프사이클·관측 의미론이라 슬라이스 SPEC(FDH-88·93) 개정의 상위 근거가 필요했다. 수거: 구조 E2E 검증 보고 사항 + 사용자 리뷰 확정(2026-07-27~28).

### D-16: 작품·회차 메타 = `anime_meta` 신설 + 조회 뷰·즉시 교정 계약 (→FR-2·FR-17 ④, SD-4·SD-5)
- 결정: 작품 타이틀 3종+KO·회차명(en/ko)·KO 미확보 마커·로스터 해소 기록을 담는 **`anime_meta` 테이블 신설**(§4.1 — 회차 제목 기구현 영속의 정본 위치도 이 테이블로 확정). **소유 슬라이스 = FDH-89(collect — 주 생산자인 타이틀·회차명 수집 어댑터와 일치)**, 계약 표면(`v_anime_meta` 뷰 + 쓰기 계약 ④ 즉시 UPDATE 함수) 구현은 FDH-94(계약 전담). 교정 함수는 수기 provenance를 기록하고, **수기 행은 재수집이 덮지 않는다**(SD-4·SD-5). 교정의 파급(로스터 재유도·재물질화 — 회차명이 뷰 입력에 걸리는 경우에 한함, 통상 0)은 즉시 실행이 아니라 **다음 증분 잡이 교정 마커를 감지**해 수행. **유도 기록 컬럼의 쓰기 주체는 process(FDH-92)** — 소유(FDH-89 DDL)와 분리되는 크로스 슬라이스 쓰기 접점.
- 대안: `onboarding_config` 컬럼 확장 — 등록형(어드민 폼 쓰기 전용, SD-1)에 파이프라인 수집 쓰기가 섞여 유입 경로 단일성 훼손, 기각(3b 택일). 교정 = `review_command` 소화형 — 증분 잡 실행까지 교정 저장 자체가 지연돼 검수 리드타임 훼손(교정 저장과 파급 실행은 분리 가능한데 묶는 셈), 기각(3b 택일).
- 이유: 수집 산출물·수기 교정·유도 기록이 같은 생명주기(작품 단위 메타)라 한 테이블이 응집적이고, 즉시 UPDATE + 지연 파급 분리가 기존 패턴(glossary 교정의 저장·반영 분리)과 정합. 수거: PRD FR-17 ④ "계약 형태 `[범위 밖 — ARCH]`" + SD-5 "반영 경로·표면 형태 `[범위 밖 — ARCH]`".

### D-17: 삽입곡 링크 파이프라인 — process 소유 매칭 노드·전용 큐·증분 잡 재검증 (→FR-19, SD-6·SD-7)
- 결정: ① **링크 수집·매칭 노드 = 가공(process) 단계, 소유 FDH-92** — 곡 목록이 삽입곡 delta에서 나오므로 추출 후 가공이 자연스럽고, 글로서리(delta 기반 외부 소스 보강)와 동형 패턴. 어댑터 2종(YouTube Data API `search.list`/`videos.list`·Spotify `search`)은 `adapters/` 소재(FDH-89 공통 base 상속 — 구현·토글은 FDH-92 몫). ② **매칭 = 결정론 점수제**(곡명+아티스트 질의 · 완전일치 가점·cover/remix/live/karaoke류 감점·ISRC·앨범명-작품 타이틀 활용 — 가중치 수치는 잡 설정·실측 마커, FDH-92 §3), YouTube 신호 2종(음악 카테고리·licensedContent)은 **`videos.list` 보강 콜(50개 배치·콜당 1유닛)로 확보**(search.list 응답엔 부재), **AI 격리 = 코드 경계**(링크 어댑터·매칭 모듈은 `llm/` import 금지 — 검색 응답의 LLM·임베딩·프롬프트 투입 금지, SD-7 ③). ③ 저장 = `song_link`(§4.1 — 최소 식별자·raw 응답 비영속), 검수 = **전용 표면 `v_song_link`(링크 전량·검증 상태) + `review_command` 2종**(`song_link_confirm`(승인·수기 URL)·`song_link_reject`) — 소화는 증분 잡(링크 상태 반영 + 해당 뷰 재물질화). ④ **재검증 = 증분 잡 실행 모드**(due 링크의 `videos.list` 배치(50개/콜)·Spotify 단건 GET — **due 판정식 = FDH-92 §3 정본**) + **주기 보장은 운영 스케줄 제출**(YouTube 30일 상한 대비 주 1회 권장) + 만료 초과·확인 실패 마커·경보(P9 — 스케줄 누락 가시화, SD-9) + **사멸 감지 = `removed` 전이 + 해당 뷰 재물질화(fallback 복귀 — 죽은 링크 게시 잔존 0)**. ⑤ fallback 검색 URL 생성 = **물질화 프로젝션**(FDH-93 — 승인 링크 부재 시 기존 `youtubeLink`·`spotifyLink` 필드에 결정적 URL 생성, PRD FR-19 규칙). Spotify 접근 차단 = 수집 스킵 + 수기 강등 마커(P9). YouTube search 쿼터 소진 = 잔여 곡 미수집 마커 + 다음 증분 잡 이월(FDH-92 §3).
- 대안: 노드 소유 collect(FDH-89) — 수집 시점엔 곡 delta가 없어 DAG 재배치 필요, 기각(3b 택일). 검수 = `v_review_queue` 확장 — 뷰(4튜플) 단위 큐에 곡 단위 항목 혼입으로 소비자 분기 강요, 기각(3b 택일). 전용 재검증 배치 — 잡 타입 축 증가로 FR-16(2종) 개정 필요·쿼터상 불필요(재검증 전량이 유닛 수 개), 기각(3b 택일). 링크의 delta 편입(append) — 링크는 근거 기반 사실이 아니라 외부 참조라 delta 로그 오염, `song_link` 별도 축 유지.
- 이유: PRD FR-19·SD-6·SD-7 확정의 구조 배선 — 준수 설계 4종(곡 단위 조회 경계·최소 저장·AI 격리·Premium 계정 관리)이 각각 코드 경계·스키마·계약에 착지한다. 수거: PRD FR-19 "검수 표면·재검증 주기 `[범위 밖 — ARCH]`".

### 전역 연동 (승인 시 반영 완료 — 2026-07-15)

> 이 ARCH가 Approved된 시점(2026-07-15)에 아래 전역 승급을 반영했다. decisions.md D-37(2026-07-15) 정합상 **decisions.md D-15 논리 DB 열거·decisions.md D-15 3·4항·decisions.md D-19 스테이징 공유 방식**은 decisions.md D-37이 이미 닫아 제외했다(이 ARCH가 전역에 새로 제안할 것 없음 — §5·§6 D-2·§6 D-9는 decisions.md D-37 준수 재서술).

| 전역 항목 | 반영 결과 | 근거 |
|---|---|---|
| decisions.md D-05 데이터 구조 | **🟢 확정** — 에이전트 추출+append-only 로그+RDB 레지스트리, 그래프DB 미도입 ✅반영 | §3·§4 |
| LLM 모델 | **신규 전역 `decisions.md D-41`(🟢 — 세부 모델 값 🔴) 신설** — 용도별 잠정 배정+실측 승급 게이트 ✅반영 | §6 D-4 |
| decisions.md D-27 미결(N 범위 정책) | **해소** — 잡 회차 구간 파라미터 방식 ✅반영 | §6 D-5 |
| decisions.md D-19 물리 테이블 설계 🔴 | 🔴 유지, **사유 갱신** — FDH-7 ARCH 합동 대기(논리 계약은 §4.4 확정) ✅반영 | §6 D-3 |
| decisions.md D-28 하위 `[미정 — 운영/ARCH]` | **판별 방식 해소** — 자동 판별(alternativeSpoiler ∨ 가면↔본명 링크)+수동 큐레이션 큐(검수 SOP 잔여) ✅반영 | §6 D-6 |
| evaluation.md `D-n 후보` | **해소** — pytest 통합·기준선·Langfuse ✅반영 | §6 D-8 |
| data-model.md §2.3·§4 | **후속 합동 확정 대기** — §4 정본 승격 + 작품 축 소유 경계(episode_axis ↔ `yris_core.episode`)는 FDH-7·data-model 합동 | §4.1 (decisions.md D-37 정합) |

## 7. 리스크 & 트레이드오프 (Risks → Mitigation)

- [뷰 상태 머신 쓰기 주체 2개(파이프라인·admin-api)] → 전이 가드를 쓰기 계약(조건부 UPDATE) 안에 내장해 불법 전이가 SQL 수준에서 실패 + 전이 전수 테스트(ai/testing.md §2 게시 상태 머신 항목).
- [저장소 이원화(스테이징 PG ↔ 게시 DynamoDB) 정합 — infrastructure.md 리스크 메모 ②] → 관계형 질의(정합 coref·resolve·검수 조회)는 전부 스테이징 단계에서 종료하고, 승격은 payload 무변환 복사 1종뿐 — DynamoDB에 관계형 요구가 전이되는 경로 없음(§4.4·§5). 이 구조로 리스크 메모 ②의 "ARCH-FDH-9 검증" 요구를 충족.
- [append-only(P2)의 near-duplicate가 RAG 후보 다양성 잠식 — 보충 delta가 원본과 따로 임베딩돼 검색 후보 K개를 나눠 가짐] → ① 정합(reconcile)의 보수적 근접 중복 병합이 임베딩 이전에 명확한 중복 제거 ② 활성 포인터로 superseded 버전은 fold·임베딩 대상에서 제외(옛 버전 혼입 없음) ③ 요약·물질화는 도달한 유사 delta를 버리지 않고 함께 통합(다양성 손실 아님). 잔여 위험 = 병합도 통합도 아닌 어중간한 near-duplicate뿐이며, append-only의 안전·감사(부분 실패 창 제거·스포일러 스탬프 감사) 이득이 이를 압도.
- [payload 400KB 초과] → 물질화가 생산 시점 검증(초과 = 격리+마커, P9) + 긴 프로즈 블록은 블록요약(compaction)이 상한 내 압축.
- [1차 로컬/수동 실행(B7) 중 자격 증명·데이터 경로] → 로컬 실행도 동일 코드·동일 DB 계정 경계(AI 계정) 사용, DynamoDB 자격 증명은 로컬에도 미배포(승격은 항상 admin-api) — 서빙-쓰기 우회 경로 없음.
- [외부 소스·Gemini rate limit로 온보딩 런 사망] → 어댑터·LLM 클라이언트 공통 백오프 재시도(ko.wikipedia 429/503 사례 — ai-pipeline §6.5), 실패는 격리-진행(§6.12 종료 조건 성격).
- [모델 실측 후 교체 파급] → 모델 정체성이 입력 해시에 포함돼 재물질화·Eval 회귀가 구조적으로 트리거(ai/conventions.md §2) — 교체 비용은 §6 D-4 승급 게이트 시점에 1회 계획 지출.
- [검수 처리량(사람) 병목] → 이 ARCH 범위 밖 운영 리스크(decisions.md D-23 신호 기반 모델이 완화) — 큐 체류 시간 MON-6 계측만 이 문서 소관(§10).

## 8. 비기능 대응 방안 (How NFRs are met)

- (→NFR-1 멱등·재개) 노드×단위 content-addressed id + `pipeline_step_state` 재개(권위 DB) + 작품당 잡 직렬화(§6 D-7)로 재실행 안전. 대응 테스트 = ai/testing.md §2 P4 항목.
- (→NFR-2 오케스트레이션) 자체 DAG 러너: 노드 인터페이스(입력 셀렉터·실행·종료 조건 판정)를 코드로 고정, §6.12 DAG 표의 종료 조건을 노드별 함수로 구현(차단형/격리-진행형 구분 포함). 단일 잡 제출, run-level trace_id 관통(Langfuse+로그 DB).
- (→NFR-3 저장소 경계) `yris_guide_gen` AI 계정 소유(§6 D-9) + admin-api는 contract 표면만 GRANT(§6 D-2) + 파이프라인 태스크 IAM에 DynamoDB 권한 부재. 물리 토폴로지 `[범위 밖 — 인프라(ARCH-FDH-10)]`.
- (→NFR-4 게시 스키마 격리) payload/진단 생산 시점 분리(§4.1) + 승격 무변환 복사(§5) — "승격 시 필터링" 경로가 코드에 존재하지 않음. 게시 스키마에 진단 필드 부재 테스트(ai/testing.md §2).
- (→NFR-5 관측·저작권) `llm/` 관측 미들웨어가 호출 기록·Langfuse 반출 전에 원문 마스킹/해시(C-2) — 어댑터·프롬프트 조립부가 아니라 **관측 반출 단일 지점**에서 강제. reasoning 라인 번호가 영속 앵커(ai/conventions.md §4).
- (→NFR-6 fail-open 관측성) P9 3종 세트의 구현 위치 고정 — ① 상태 마커 = 각 테이블 상태 컬럼(§4.1) ② 재계산 경로 = `review_command`·재물질화 잡·재수집 워크리스트 ③ 집계 경보 = observability 모듈이 마커 집계 → Datadog 알람(decisions.md D-25).

## 9. 시퀀스 다이어그램 (Key Flows)

**온보딩 E2E (SC-1 데모 경로)**:

```mermaid
sequenceDiagram
 participant AW as admin-web
 participant AA as admin-api
 participant PJ as 파이프라인 잡(RunTask)
 participant ST as 스테이징 yris_guide_gen
 participant DD as DynamoDB 게시본

 AW->>AA: 온보딩 요청(작품·위키·블록 선택·구간)
 AA->>PJ: RunTask(파라미터 §5) — 작품당 활성 잡 1 검사
 PJ->>ST: ①수집→②′derive→②추출→③정합→③′score→③″enrich→④가공→⑤물질화
 Note over PJ,ST: 각 노드 종료 조건 판정(§6.12) · draft→validated(게이트+검역)
 AA->>ST: v_review_queue 조회(위험 신호 필터)
 AW->>AA: 회차 일괄 승인
 AA->>ST: 조건부 UPDATE validated→approved
 AA->>ST: v_promotion_queue 감지
 AA->>DD: PutItem(payload 무변환 복사) 후 published 마킹
```

**반려 → 부분 재물질화 → 승인 승계**:

```mermaid
sequenceDiagram
 participant AA as admin-api
 participant ST as 스테이징
 participant PJ as 후속 증분 잡(명령 소화 모드)

 AA->>ST: 반려 — 조건부 UPDATE(draft 강등) + review_command INSERT(유형)
 PJ->>ST: 명령 소화 — 유형별 라우팅(decisions.md D-23: 재생성/교정 delta append/번역 재실행/이름·용어 교정)
 PJ->>ST: 입력 해시 변경 뷰만 재물질화(§6.7 2단계 판별)
 PJ->>ST: 승계 판정 — 변경 원인 전부 사람 승인분 + 새 신호 0 → approved 유지
 AA->>ST: 승계 뷰 v_promotion_queue 재감지 → 자동 재게시(재승인 없음)
```

## 10. AI 품질·평가·비용 인프라 (AI Quality / Eval / Cost Infra)

- **Eval 하네스**: 누적 Eval셋(EV-1~23, PRD §9)·골든셋(train/holdout)·기준선 점수 = `yris-guide-generator/evalset/` · 러너 = pytest 통합(§6 D-8, `-m eval` 마커) · 실행 = 로컬 + CI. 케이스 채점은 파이프라인 결정적 검사기·judge 모듈 재사용.
- **회귀 게이트**: 프롬프트/모델 경로 변경 PR → Eval 잡 필수(경로 필터, 변경 감지 자체는 콘텐츠 해시 P12가 담보) → 기준선 대비 점수 하락 = merge 차단, **안전·치명(C-1·C-5) 케이스는 waiver 불가 마커**(evaluation.md §3). 통과 시 기준선 갱신 커밋.
- **judge 운영**: 임계치 `T`(enrich 자동 promote·자동 반영)는 **운영 설정(잡 설정·설정 테이블)에 위치** — 코드 상수 금지, 초기 보수값, `[미정 — 운영 데이터 튜닝]`(decisions.md D-10 🔴 의도적 운영 보류 참조). judge성 컴포넌트(자막 score·하네스 심판)는 라벨드 메타-Eval 별도 유지(evaluation.md §2 — forward-bleed 검역 재현율이 안전 KPI 최우선).
- **AI 관측성**: 호출 로그(DB, 권위) + Langfuse 이중 기록, run-level trace_id 관통, Eval 점수도 Langfuse 기록(프롬프트 해시별 추이 — §6 D-8). 원문 마스킹은 NFR-5 배선. 일반 인프라 관측(Datadog, decisions.md D-25)과 분리 — MON-1~7(PRD §10)의 AI 지표는 이 배선에서 산출.
- **비용 인프라**: 발생 지점·통제 장치는 PRD §13 참조(재서술 금지). 이 ARCH가 추가하는 구조 — 모델 배정 잡 주입(§6 D-4)·`llm_call_log`의 모델×노드별 토큰 집계(작품당 온보딩 비용 실측 산출 → §6 D-4 승급 게이트와 §2 비용 상한 등재의 입력).

## 11. 슬라이스 분해 & 후행 SPEC 매핑 (Slices & SPEC Mapping)

**후행 SPEC 목록**: SPEC-FDH-9-orchestration · SPEC-FDH-9-collect · SPEC-FDH-9-extract · SPEC-FDH-9-subtitle · SPEC-FDH-9-process · SPEC-FDH-9-materialize · SPEC-FDH-9-publish · SPEC-FDH-9-harness · SPEC-FDH-9-eval

**슬라이스 × FR 커버리지**:

| 슬라이스 (SPEC 키) | 도메인 | 커버하는 FR | 유형 | 태스크 키 |
|---|---|---|---|---|
| SPEC-FDH-9-orchestration | AI | FR-15, FR-16 (+NFR-1·2) | 결정론 | FDH-88 |
| SPEC-FDH-9-collect | AI | FR-1, FR-2(작품 타이틀 수집·`anime_meta` 소유 — §6 D-16), FR-18(목록·축·스탬프) | 결정론 | FDH-89 |
| SPEC-FDH-9-extract | AI | FR-3(+SD-3 능력 설명 근거-우선 — 추출분), FR-4, FR-5, FR-6 | AI | FDH-90 |
| SPEC-FDH-9-subtitle | AI | FR-12 | AI | FDH-91 |
| SPEC-FDH-9-process | AI | FR-7, FR-8(로스터 자동 유도 체인 — §6 D-13), FR-9, FR-19(링크 매칭·재검증 — §6 D-17 주 소유) (임베딩 청킹 상세는 `[범위 밖 — SPEC]` 이 슬라이스로) | AI | FDH-92 |
| SPEC-FDH-9-materialize | AI | FR-10, FR-11, FR-18(fold 2레인·오버레이), FR-19(`youtubeLink`·`spotifyLink` 값·fallback URL 프로젝션 — 분담)·SD-3(능력 3열 스키마) | AI | FDH-93 |
| SPEC-FDH-9-publish | AI | FR-13, FR-17(계약 ⑤·⑥ 표면 포함 — §6 D-16·D-17), FR-19(검수 표면분) (§5 계약·§4.4 논리 계약 구현) | 결정론 | FDH-94 |
| SPEC-FDH-9-harness | AI | FR-14 | AI | FDH-95 |
| SPEC-FDH-9-eval | AI | PRD §9 Eval 인프라(EV셋·회귀 게이트 — SC-3) | 결정론 | FDH-96 |
| **미커버 FR** | — | 없음 (FR-1~19 전량 매핑 — FR-18은 collect·materialize, FR-19는 process·materialize 분담) | — | — |

- **구현 순서 노트**: SC-1(1작품 E2E 관통)이 최우선이므로 Jira 그룹 A(코어 스파인)에 해당하는 orchestration→collect→extract→process→materialize의 스파인 경로를 먼저 뚫는다. subtitle(②′는 정합의 선행 입력)·publish는 스파인 관통 직후, harness·eval은 병행 구축.
- SPEC 유형: 결정론 = `spec-template` / AI = `ai-spec-template`. extract 슬라이스의 정합(FR-6)은 결정적 코드지만 재추출과 한 쌍(P2 비결정 흔들림의 수렴)이라 AI 슬라이스에 동거 — SPEC 내 결정적 검증 절이 담당.
