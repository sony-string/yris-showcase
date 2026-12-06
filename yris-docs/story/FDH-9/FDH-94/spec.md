# Spec: 게시 — 상태머신·승인승계·어드민 계약 (publish 슬라이스)

> 결정론 슬라이스. 게시 상태 머신·승인 판정 라우팅·어드민 연동 계약 표면(contract 스키마)의 구현 명세다. 계약의 **형태·소유권**은 ARCH가 확정했고(§4.3·§4.4·§5·§6 D-2·D-3), 이 SPEC은 **구현 수준**(뷰 컬럼·전이 가드 SQL·트랜잭션 경계·오류 신호·테스트)만 더한다 — 재서술하지 않고 `ARCH §n`으로 참조한다.

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-9-publish |
| 도메인 | BE (파이프라인 소유 계약 표면 — `yris-guide-generator` `contracts/`·게시 상태 머신) |
| 목적 | 게시 상태 전이·승인 승계·어드민 연동 계약(뷰 25종·쓰기 함수 16종·명령 13종)·게시 승격 계약을 구현 수준으로 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-9, ARCH-FDH-9 |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-08-05 |

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: 게시 상태 머신(전이 규칙·가드), 어드민 연동 계약 표면(`contract` 스키마 읽기 뷰 **25종** + **쓰기 함수 16종** + `review_command` 어휘 **13종** — 목록·시그니처 정본 = 이 SPEC §3), 뷰 판(버전) 보관·게시 롤백·검수 판 선택(FR-20), 게시 승격 계약(PG 스테이징 → DynamoDB, 아웃박스), 승인 승계·반려 라우팅, 글로서리 검수·교정·철회 계약(FR-8분), **작품·회차 메타 조회·교정 계약(FR-17 ④분)·삽입곡 링크·곡 목록 검수 계약(FR-19 표면분)**.
- **도메인**: BE — 계약 표면 DDL·게시 상태 머신은 파이프라인 레포(`yris-guide-generator`) 소유. 이를 소비하는 admin-api 구현(RunTask 호출·크로스 DB 접근 수단·승격 워커)은 각 스토리(FDH-8·29·30) 몫으로 `[범위 밖]`.
- **연결**: PRD [FR-13, FR-17(④ 메타 포함), FR-19(검수 표면분), FR-20(판 보관·롤백·판 선택), FR-8 / QC-1, QC-6, FM-1·4·7·9 / US-1·3 / EV-6, EV-12, EV-17, EV-19] · Architecture [ARCH §4.3 상태 전이, §4.4 게시본 논리 계약, §5 인터페이스 계약(⑤·⑥ 포함), §6 D-2·D-3·D-5·D-13(등록형 — 등록 함수)·D-16(메타 표면)·D-17(링크 큐)]
 - **EV 분담 주석**: PRD EV-6(forward-bleed 검역)의 **플래그 산출은 FDH-91(subtitle)**, **게시 차단·사람 해제 상태 전이(사람층 평가)는 이 슬라이스**(케이스 2·3·4)가 소유. PRD EV-12(승인 승계)는 케이스 9~11.
- **역류·이연 경계**(이 SPEC이 정하지 않음):
 - 게시본 **물리 키·GSI**: `[범위 밖 — FDH-7 ARCH 합동]`(ARCH §4.4·decisions.md D-19 🔴). 이 SPEC은 논리 계약 **준수 확인**(published만 존재·격리분 배제)만 — **4튜플 정규화·payload 조립·400KB 검증 등 생산 시점 검증은 FDH-93 소관**(§2), publish는 그 결과를 승격·라우팅할 뿐 재검증하지 않는다.
 - 어드민 **크로스 DB 접근 수단·트랜잭션 경계**: `[범위 밖 — admin-api/백엔드 ARCH]`(decisions.md D-37 🔴). 이 SPEC은 파이프라인이 GRANT하는 계약 표면까지만.
 - **RunTask 파라미터 — 계약 vs 소비 경계**: 이 SPEC은 admin이 **무엇을 어떤 형식으로** 넘겨야 하는지의 **파라미터 계약**(§3)을 정의한다(계약 ①의 일부 — FDH-8 온보딩 폼이 소비). 그 파라미터를 argv/env로 **파싱해 잡을 구성**하는 실행부는 orchestration 슬라이스(FDH-88) 소관. AWS RunTask API 스키마(`overrides` 구조)는 AWS 고정, taskDefinition 등록은 `[범위 밖 — 인프라 FDH-10]`, RunTask 호출 코드는 `[범위 밖 — admin-api]`.
 - **enrich 자동 promote 임계 T 판정**: `[범위 밖 — FDH-91 subtitle 슬라이스]`. 이 슬라이스는 `enriched-auto` provenance를 위험 신호로만 소비(§5).
 - **링크 명령 소화·재검증·점수제 매칭**: `[범위 밖 — FDH-92 process]`(ARCH §6 D-17). 이 슬라이스는 큐 노출·명령 적재 계약까지 — `youtubeLink`·`spotifyLink` 값 프로젝션은 `[범위 밖 — FDH-93]`.
 - **`anime_meta` 테이블 DDL**: `[범위 밖 — FDH-89 collect]`(ARCH §6 D-16). 이 슬라이스는 그 위 계약 표면(`v_anime_meta` 뷰·④ 교정 함수)만 소유. 교정 파급(로스터 재유도·재물질화 해당분)의 감지·수행은 FDH-92/93.

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 뷰 상태 전이 게이트 (→FR-13)
- WHEN 물질화가 뷰를 산출하면, THE SYSTEM SHALL 초기 상태를 `draft`로 둔다.
- WHEN gate①·② 통과 AND forward-bleed 검역 무플래그이면, THE SYSTEM SHALL 그 뷰를 `validated`로 전이한다(파이프라인 전담, 결정적).
- IF forward-bleed 검역 플래그가 붙은 뷰이면, THEN THE SYSTEM SHALL `validated` 진입을 차단하고 `draft`에 격리 유지한다(사람 해제 전 게시 불가 — ARCH §4.3).
- WHILE 무자막 작품이면, THE SYSTEM SHALL 검역 대신 폴백 마커로 예외 처리한다(ai-pipeline §6.7).

### 요구사항: forward-bleed 검역 해제 (사람) (→FR-13, FR-17, QC-1)
- WHEN admin-api가 검역 해제 쓰기 계약을 호출하면, THE SYSTEM SHALL gate①·② 통과 기록을 결정적으로 **재확인**하고, 통과분에 한해 해제와 동시에 `validated`로 전이한다(파이프라인 재실행 없이 — ARCH §4.3).
- IF 게이트 통과 기록이 재확인에 실패하면(그 사이 입력 변경 등), THEN THE SYSTEM SHALL 전이를 거부하고 뷰를 `draft`에 유지한다.
- THE SYSTEM SHALL 해제자·해제 시각을 기록한다(위험 신호 ①의 사람-필수 해제 감사).

### 요구사항: 회차 단위 일괄 승인 (전체 원자) (→FR-13, FR-17, US-3)
- WHEN admin-api가 한 회차의 승인 쓰기 계약을 호출하면, THE SYSTEM SHALL 그 회차의 **전이 대상 뷰(언어×블록) 전체를 단일 트랜잭션**으로 `validated → approved` 전이한다.
- IF 대상 뷰 중 하나라도 `validated`가 아니면(그 사이 검역·반려·이미 승인 등), THEN THE SYSTEM SHALL 트랜잭션 전체를 롤백하고 성공 전이 0(빈 반환)으로 처리하며, **실패분은 admin이 `v_review_queue` 재조회로 식별**한다(부분 승인 상태 없음 — SPEC 결정: fail-safe로 부분 승인 상태를 원천 회피).
- THE SYSTEM SHALL 승인 대상에서 반려·격리 뷰를 제외하고 나머지만 대상으로 삼는다(ai-pipeline §6.7).

### 요구사항: 게시 승격 (approved → published) (→FR-13, FM-4)
- WHEN 뷰가 `approved`(및 승계 재게시 대기)이면, THE SYSTEM SHALL 그 뷰를 `v_promotion_queue`에 노출한다.
- WHEN admin-api 승격 워커가 뷰를 감지하면, THE SYSTEM SHALL payload를 **무변환 복사**로 DynamoDB에 PutItem하고 `published`로 마킹한다(ARCH §5).
- IF published 마킹 전 실패하면, THEN THE SYSTEM SHALL 뷰를 `v_promotion_queue`에 잔존시켜 재감지·멱등 PutItem으로 재수행한다(at-least-once, 무변환 복사라 덮어쓰기 무해 — ARCH §5).
- THE SYSTEM SHALL `published` 뷰만 DynamoDB에 존재하게 하고, 재물질화 중에도 직전 published 버전이 계속 서빙되게 한다(서빙 공백 없음).

### 요구사항: 뷰 판 보관·게시 롤백·검수 판 선택 (→FR-20)
- WHEN 재물질화·재생성이 같은 뷰를 다시 산출하면, THE SYSTEM SHALL 기존 산출을 덮지 않고 새 판(버전)으로 쌓고, 활성 포인터가 계약 표면의 모수를 정하게 한다(판 이력·판 본문은 `v_view_versions` 노출).
- WHEN admin-api가 게시 롤백을 호출하면, THE SYSTEM SHALL 활성 포인터를 지정 판으로 옮기고 그 판을 즉시 `published`로 마킹한다 — 대상은 과거 게시를 거친 판 한정이며, 억제 중 뷰·게시 이력 없는 판은 갈래별로 명시 거부한다.
- WHEN admin-api가 검수 판 선택을 호출하면, THE SYSTEM SHALL 포인터만 옮기고 어느 판의 상태도 바꾸지 않으며, 활성 판이 `published`인 뷰에서는 거부한다.
- THE SYSTEM SHALL 두 조작의 행위자·사유·원인 코드를 전이 이력에 남긴다.

### 요구사항: 승인 승계 / 강등 (재물질화 뷰) (→FR-13, QC-1, FM-1)
- WHEN 재물질화된 뷰의 변경 원인이 **전부 사람이 이미 승인/해소한 항목**(직접 promote한 delta·해제한 검역·승인한 반려 수정·**소화된 사람 명령**(`review_command` 유래 — 링크 확정·기각, 글로서리·메타 교정 등)) AND 새 위험 신호가 0이면, THE SYSTEM SHALL `approved`를 자동 승계하고 재승인 없이 게시 승격 대상으로 둔다.
- IF 새 위험 신호가 1건이라도 발생하면, THEN THE SYSTEM SHALL 그 뷰를 `draft`로 강등해 재검토 대상으로 둔다.
- IF 변경 원인에 사람이 검토하지 않은 항목이 섞이면(프롬프트/모델 교체 등 전면 재물질화), THEN THE SYSTEM SHALL 승계를 불가로 처리하고 승인 모델로 재승인을 요구한다(릴리즈 이벤트).

### 요구사항: 반려 라우팅 (유형별) (→FR-13, FR-17)
- WHEN admin-api가 반려 판정을 쓰면, THE SYSTEM SHALL 뷰를 `draft`로 강등하고 유형(§3 `review_command` enum 13종 중 뷰 반려 라우팅 대상 — 블록 재생성/delta 교정/soft-hide/번역 재실행/이름·용어 교정/enrich 후보 promote)의 `review_command`를 적재한다(파이프라인이 후속 증분 잡에서 소화 — ARCH §4.3·§5).
- WHEN 스포일러 의심 반려이면, THE SYSTEM SHALL 즉시 `published → hidden`(soft-hide) 전이한다(decisions.md D-10).

### 요구사항: 온보딩 설정 등록 (등록 함수) (→FR-17)
- WHEN 어드민 온보딩 폼(FDH-8)이 등록 함수를 호출하면, THE SYSTEM SHALL 필수 재료(위키 진입점 · 블록 선택 집합 ≥ 1 · 블록 enum 10종 값)를 검증하고 통과 시 `onboarding_config`를 영속한다(결손 = 명시 거부 — 잡 실행 시점 검증(FDH-88 §2)의 앞단 방어).
- IF 같은 작품으로 재호출되면, THEN THE SYSTEM SHALL 설정 전체를 교체한다(**upsert — 2b 택일 확정**). 반영은 다음 잡부터(실행 중 잡은 시작 시점 config 사용 — FDH-88 §2 멱등 재개 규칙과 정합).
- THE SYSTEM SHALL ko.wikipedia 로스터 진입점을 입력받지 않는다(자동 유도 = `anime_meta` 작품 타이틀 **KO→romaji→english 후보 체인, 배선 확정** — 유도 수행 = FDH-92, 해소 기록은 `anime_meta`에 파이프라인이 산출, ARCH §6 D-13·D-16).

### 요구사항: 작품·회차 메타 조회·수기 교정 (→FR-17 ④, SD-4·SD-5)
- WHEN admin-api가 `v_anime_meta`를 조회하면, THE SYSTEM SHALL 작품 타이틀 3종+KO(provenance·KO 미확보 마커 포함)와 회차 목록·회차명(en/ko)을 노출한다(검수·코어 반입 참고용).
- WHEN admin-api가 메타 교정 함수(`correct_anime_meta`)를 호출하면, THE SYSTEM SHALL 대상 필드를 **즉시 UPDATE**하고 provenance=`manual`·교정 마커를 기록한다(잡 실행 불요 — 파급(로스터 재유도·재물질화 해당분)은 다음 증분 잡이 감지, ARCH §6 D-16).
- THE SYSTEM SHALL 수기(`manual`) 값이 재수집으로 덮이지 않음을 보장한다(보장 구현 = FDH-89 upsert 규칙 — 이 계약은 그 규칙의 소비 문면).

### 요구사항: 삽입곡 링크 검수 표면 (→FR-19, QC-6)
- WHEN admin-api가 `v_song_link`를 조회하면, THE SYSTEM SHALL 곡별 링크 전량(플랫폼·URL·매칭 점수·상태·재검증 상태)을 노출한다.
- WHEN admin-api가 링크 판정을 쓰면, THE SYSTEM SHALL `review_command`로 `song_link_confirm`(후보 승인 또는 수기 URL 입력)·`song_link_reject`를 적재한다(소화 = FDH-92 증분 잡 — 링크 상태 반영 + 해당 뷰 재물질화).
- THE SYSTEM SHALL 승인·수기(`approved|manual`) 링크만 게시 자산으로 취급되게 한다(fallback 검색 URL 생성은 FDH-93 프로젝션 — 이 표면은 후보·판정까지).

### 요구사항: 게시본 논리 계약 준수 (→FR-13, FM-4)
- WHEN 뷰를 게시 승격하면, THE SYSTEM SHALL 식별자 4튜플·스포일러-세이프 payload(진단 필드 부재 — P8)가 지켜진 뷰만 승격한다(ARCH §4.4). ※4튜플 정규화·payload 조립·**400KB 검증은 물질화(FDH-93) 산출** — publish는 그 계약이 지켜진 결과를 승격할 뿐 재검증하지 않는다.
- IF 뷰에 **격리 마커**(400KB 초과·물질화 실패·검역 등 이유 불문)가 있으면, THEN THE SYSTEM SHALL 그 뷰를 `v_promotion_queue`·게시 경로에서 배제한다(폴백 미게시 — P9).

## 3. 인터페이스 상세 (Interface Detail)

> ARCH §5 계약(어드민 연동)의 구현 구체화. 계약 형태·소유권은 ARCH §5·§6 D-2 참조(재서술 금지). 이 절이 고정하는 것은 **표면의 목록·행 단위·쓰기 시그니처·의미론**이다. 뷰별 컬럼 사전(컬럼·타입·null·의미 주석)은 기계 정본 두 곳이 1:1로 나른다 — SQL 원문 = `yris-guide-generator/migrations/`(뷰·함수 전문, 파일↔소유 표는 `yris-guide-generator/migrations/README.md`) · 파이썬 표현 = `yris-guide-generator/contracts/store.py`(뷰별 레코드 dataclass — 컬럼·타입·null이 뷰와 1:1). 이 문서가 컬럼을 재열거하면 세 벌째 사본이 생겨 갈린다.
>
> **번호 축 정리**: ARCH §5의 ①~⑥은 **계약 묶음**(트리거/검수 큐/판정·회수/글로서리/메타/곡 링크) 번호다. 종전 이 문서가 쓰기 함수에 붙였던 ①~⑥ 개별 번호는 묶음 번호와 충돌해 폐지한다 — 쓰기 함수는 이름으로 부른다.

**공통 타입 규약** (전 표면 공통):
- `anime_id BIGINT` — `yris_core.anime` PK 논리 참조(어드민 발급 — decisions.md D-37 4항). 최종 타입은 core 소관 `[미정 — yris_core.anime PK 타입 확정 종속]`.
- `boundary_n INTEGER` — **스포일러 경계 회차**(as-of-N): "N회차의 내용"이 아니라 "N화까지 본 사용자에게 보여줄 뷰"의 경계다(N=12 뷰에 1~12화 내용이 담긴다). 값은 통산화(P11).
- `lang TEXT CHECK (lang IN ('en','ko'))` — 지원 언어(decisions.md D-26) · `block_type TEXT CHECK (…)` — 블록 enum 10종([domain.md](../../../context/domain.md) §2 정본) · `entity_id TEXT` — 작품 네임스페이스 slug(ARCH §4.1).
- 열거형은 `TEXT + CHECK` 관행(PG enum 미사용 — 확장 용이) + 코드 레이어 검증 병행.
- **행위자 축 = `actor_name TEXT`(어드민 이름)** — 전 쓰기 함수 파라미터·전 감사 컬럼 공통. 계정 표가 없어 숫자 식별자를 이름으로 풀 통로가 없으므로 이름을 그대로 영속하고 화면은 조인 없이 렌더한다. 쓰기 함수는 행위자 누락·공백을 명시 거부한다. 종전의 `actor_id BIGINT` 계열 시그니처는 전부 DROP·폐기됐다.
- 기록 시각은 호출자가 넘기지 않는다 — PG 서버 시계가 찍는다.

**신호 등급 3종** — 각 표면이 나르는 신호의 성격(아래 표의 「등급」 열):
- **차단**: 사람이 처리하기 전 게시 또는 잡 진행이 멈춘다(검역 해제·자막 매핑 확정·자막 부재 확정).
- **작업**: 어드민 판정·쓰기의 대상 목록. 비차단 — 미처리여도 파이프라인·게시는 진행한다.
- **참고**: 처리 대상이 아니라 알아 둘 사실·감사 축(비차단).

**(BE) 읽기 뷰 25종** — admin-api 계정에 `contract` 스키마만 GRANT, raw 테이블 미GRANT(ARCH §6 D-2).

| 뷰 | 행 단위(모수) | 등급 | 쓰임 · 연결 쓰기 |
|---|---|---|---|
| `v_job_status` | 잡 1행(전 이력) | 작업 | 잡 상태·단계 상태 맵·요청자·취소 요청 상태 + 무판정 스칼라(요청·실효 구간과 공집합 표식 2종·소스 토글·트레이스·발주 시각) — FDH-29 소비. → `request_job_cancel` |
| `v_anime_job_progress` | 작품 1행(잡 이력 있는 작품만) | 참고 | 실행 진행 요약 — 이력 건수·진행 중 건수·요청 구간 합성(min~max)·진행 회차 총합·증분 시작 프리필·최신 잡 상태. 작품 카드·상세 히어로·잡 발주 폼이 같은 집계를 화면마다 재구현하지 않게 하는 응답 DTO 성격 표면 |
| `v_review_queue` | 활성 판 뷰 1행(**게시 대상 전체** — "문제 뷰만"이 아님) | 작업 (신호 ① 검역만 **차단**) | 검수 작업대: 상태·위험 신호 6종·게시본 전문·마스킹 실측 2열·검역 감사 4열·품질 판정 3열·신호 사유 3종(코드+상세)·자문 사유 1종(코드+상세 — 비차단·짝 신호 열 없음)·원어 형제 판정 3열·누출 근거 사실 번역 1열·사람 수정 판 표시·산출 런 trace·본문 길이·판 번호. → `promote_views`·`confirm_quarantine_hold`·`enqueue_review_command` |
| `v_review_card_target` | 활성 판 뷰의 카드 1행 | 작업 | 카드별 값 교정 지목 — 뷰 경로·접기 키·사실 경로·회차·고칠 수 있는 필드 목록 + 그 카드를 이룬 회차 사실 목록(`sources` — 누적 카드는 여러 회차 사실이 접힌 것이라 근원 교정은 고칠 회차 사실을 여기서 고른다, 출처 미상이면 NULL). 뷰 본문에 접기 키를 실을 수 없어(FE 렌더 계약이 미선언 필드를 거부한다) 본문 밖에서 대응을 낸다. 화면은 이 값을 그대로 명령에 되돌려 싣는다. → `enqueue_review_command`(`delta_correct`) |
| `v_promotion_queue` | approved·승계 재게시 대기 뷰 1행 | 작업(기계) | 승격 워커 소비 — 무변환 payload·입력 해시·승계 여부. 억제·철회 작품 배제 |
| `v_view_versions` | 뷰가 지나온 판 1행(**전 판**) | 작업 | 판 번호·활성 여부·상태·입력 해시·게시 이력·되돌림 기록·판 본문 전문(비교 판단용). 판 축 조작의 입구 → `rollback_view`·`select_view_version` |
| `v_view_transition` | 뷰 상태 전이 1행(추가 전용) | 참고 | 자동 전이 포함 전이 이력 — actor(`pipeline`\|어드민 이름)·원인 코드. 활동 화면이 명령 장부와 병합 소비 |
| `v_view_suppression` | 억제 중 뷰 1행(해제분 제외) | 작업 | soft-hide 내림의 영속 장부 — 억제자·사유·시각. → `release_suppression` |
| `v_admin_activity` | 어드민 명령 1행(적재~소화·취소 전 생애) | 참고 | 전 값(`prior`)·후 값(`correction`)·수리 지침·갈래(`open`\|`fulfilled`\|`canceled`). 미소화 명령 취소의 입구 → `cancel_review_command` |
| `v_glossary` | KO 표기 등재 1행(**전체** — 대기 목록 아님) | 작업 | 인물·비인물 전 등재 + `needs_review` 산출 열·첫 등장 통산 회차·정본 모순·철회 상태·이전 표기 이력(교정으로 밀려난 옛 표기 목록). → `enqueue_review_command(glossary_correct)`·`withdraw_glossary_entry` |
| `v_glossary_manual_term` | 비인물 수기 사전 등재 1행(철회분 포함) | 작업 · **화면 연결 대기** | 교정 = 같은 표면 재등록의 선행 조회(무엇을 덮는지 보여 준다). → `register_manual_term`·`withdraw_manual_term` |
| `v_canon_review_queue` | 정본 관측 있는 뷰 1행 | 참고 | 현지화 정본 표기·문체 관측(미스·모호·존댓말 종결·모순) — 게시 판정 무관·비차단 |
| `v_enrichment_queue` | 미통과 enrich 후보 1행(비차단) | 작업 | 수용 조건 5종 판정 + 후보 본문·구조 payload·인용 줄 앵커(원문 발췌 없음 — 영속 금지)·임계값·하네스 지적. → `enqueue_review_command(enrich_promote\|enrich_reject)` |
| `v_anime_meta` | 회차 행 + 작품 대표 행 | 작업 | 타이틀 3종+KO·회차명 en/ko·provenance·KO 미확보 마커. → `correct_anime_meta` |
| `v_anime_season_axis` | 시즌 1행 | 참고 | 시즌별 처리 회차 수·시즌 내 번호 구간·통산 구간·본편/필러 내역. 모수는 **처리된 회차**다(수집 축 전량이 아니다 — 그대로 내면 3화까지 돌린 작품이 위키가 아는 전 화수로 보인다). |
| `v_source_mapping` | 회차 제목 소스 매핑 1행(상태 **전체**) | 작업 | `mapping_state`(`auto_mapped`\|`review_required`)·소스측 제목·방영일 스냅샷·확정 채널. → `enqueue_review_command(source_mapping_correct)` |
| `v_subtitle_mapping` | 자막 파일↔회차 매핑 1행(상태 **전체**) | **차단**(미해소분 — 생성 구간 잡 차단) | 엔트리·파일·파서 후보·진입 링크. → `enqueue_review_command(mapping_correct)` — 선행 소화 |
| `v_subtitle_absence_queue` | 자막 부재 후보 회차 1행(미확정만) | **차단**(확정 전 위키-only 진행 불가) | 후보 파일 수·소스 진입 엔트리·링크. → `enqueue_review_command(subtitle_absence_confirm)` |
| `v_subtitle_derive_signal` | 봐 둘 것 있는 회차 1행 | 참고 | 무자막 폴백·산출량 참고 신호(비차단 배지)·격리 회차 |
| `v_song_review_queue` | 곡 1행 + 카탈로그 미해석 줄 1행 | 작업 | 곡 목록(재등재 호출 인자 전부)·미해석 사유·등재자. → `register_song` |
| `v_song_link` | 곡×플랫폼 링크 1행(**전량**) | 작업 | 후보·매칭 점수·상태 6값·재검증 상태(산출 — `now ≥ verify_due_at`). → `enqueue_review_command(song_link_confirm\|song_link_reject)` |
| `v_summary_isolation` | 폐기된 요약 1행 | 참고 | 폐기 갈래(`leak`\|`over-length`\|`card-shape`)·누출 이름 — 편집 품질과 스포일러 문제를 가른다 |
| `v_onboarding_registration` | 작품 등록 설정 1행 | 작업 | 재등록 프리필 전 항목(진입점·블록 선택·외부 식별자·토글) + 철회 스탬프. → `register_onboarding_config`·`withdraw_onboarding_config` |
| `v_entity_suspicion_queue` | 정합 의심 엔티티 1행 | 참고 · **화면 연결 대기** | 의심 사유·표시 이름. 해소 명령 없음 — 원인 교정 후 재정합이 행을 지운다 |
| `v_semantic_review_queue` | 누수 의심·실패 자문 1행 | 참고 · **화면 연결 대기** | 의미 누수 자문(비차단)·프롬프트 버전 |

> **`v_review_queue.payload_preview`는 절단 없는 게시본 전문이다** — 이름의 preview는 "게시 전 검수"라는 뜻이지 발췌가 아니다(스포일러-세이프 필드만인 것은 payload 자체의 성질 — P8). 검수 판정은 전문 위에서 내린다.
>
> **위험 신호 6종의 성격**: "자동 반영됐다"가 아니라 "**사람이 봐야 할 신호가 있나**"의 플래그다. 승인을 실제로 막는 신호는 `signal_forward_bleed`(forward-bleed 검역 — 사람-필수 해제) 하나뿐이고, 나머지 5종(하네스·enriched-auto·이름 자동·마스킹 폴백·격리 이력)은 어드민이 걸러 볼 필터·사후 확인 재료다(전수 검수 없음 — decisions.md D-23 신호 기반 모델). 6종 전부 false = clean(회차 일괄 승인 대상). 신호가 켜진 「왜」는 신호 사유 3종·품질 판정 3종·마스킹 실측 2열이 답한다.
>
> **`v_job_status` 의미론**: `job_type`은 4값(`onboarding`\|`incremental`\|`fact_apply`\|`invalid` — `fact_apply`는 「사실만 반영」 잡(SPEC-FDH-138-pipeline §2), `invalid`는 퇴화 행의 read-side 센티넬, 소비자 FDH-29 전파 필요). `stage_states` = `{stage: {status, isolated_count, unit_count, succeeded_count}}` — 격리는 상태가 아니라 계수다(`status=done, isolated_count>0` = "단계 완료, N건 검수 필요"). 격리율 > 임계면 `failed` 승격(임계 = 잡 설정, 값은 운영 튜닝 🔴). `current_stage`에 `publish` 값 없음(승격은 잡 종료 후 워커 소관). 취소 요청 2열은 요청 사실만 나른다 — 종료 문자는 러너가 정한다. 구간 축은 값과 표식이 한 쌍이다 — `requested_is_empty`/`effective_is_empty`가 참인 잡(신규 회차 0 — 명령 소화 전용)은 구간을 말하지 않는 잡이라 NULL 구간과 뜻이 다르고, 구간 합성·진행 총합 모수에서 빠진다. 증분 시작 프리필은 이 뷰를 화면이 집계하는 것이 아니라 `v_anime_job_progress`가 담당한다(성공 잡 비공집합 실효 끝 최댓값+1 — 파이프라인 자동 산출과 동형, 성공 이력 없으면 NULL = 온보딩 미완이라 값을 지어내지 않는다).
>
> **화면 연결 대기 3종**(`v_glossary_manual_term`·`v_entity_suspicion_queue`·`v_semantic_review_queue`): 계약 표면·GRANT는 완결이나 어드민 화면이 아직 붙지 않았다(붙일지 자체가 결정 대기). 존치 근거: 화면을 붙이는 결정만으로 마이그레이션 없이 소비 가능하다.

**(BE) 쓰기 함수 16종** — 시그니처는 SQL 원문 그대로가 계약이다(전이 가드·형태 검증 내장 — 불법 입력은 예외로 명시 거부). BOOLEAN 반환의 의미는 **상태 단언**이다("이 대상은 그 상태다") — 재호출은 최초 스탬프를 유지한 채 같은 값을 돌려준다(멱등).

```sql
-- 상태 전이·검역
promote_views(view_keys JSONB, target_status TEXT, actor_name TEXT, reason TEXT DEFAULT NULL)
    RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
confirm_quarantine_hold(view_keys JSONB, actor_name TEXT)
    RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
-- 명령 적재·취소 · 잡 취소 요청
enqueue_review_command(command_type TEXT, target_key JSONB, correction JSONB DEFAULT NULL,
    reason TEXT DEFAULT NULL, actor_name TEXT DEFAULT NULL, instruction TEXT DEFAULT NULL) RETURNS UUID
cancel_review_command(command_id UUID, reason TEXT DEFAULT NULL, actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
request_job_cancel(job_id UUID, actor_name TEXT DEFAULT NULL, reason TEXT DEFAULT NULL) RETURNS BOOLEAN
-- 판(버전) 축
rollback_view(view_key JSONB, target_version INT, actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL) RETURNS BOOLEAN
select_view_version(view_key JSONB, target_version INT, actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL) RETURNS BOOLEAN
-- 게시 억제 해제
release_suppression(view_key JSONB, actor_name TEXT DEFAULT NULL, reason TEXT DEFAULT NULL) RETURNS BOOLEAN
-- 등록·교정·철회(즉시 쓰기 계열)
register_onboarding_config(anime_id BIGINT, wiki_entrypoint TEXT, block_selection TEXT[],
    anilist_media_ids JSONB, tmdb_series_id BIGINT DEFAULT NULL, source_toggles JSONB DEFAULT NULL,
    music_source TEXT DEFAULT 'none', actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
withdraw_onboarding_config(anime_id BIGINT, reason TEXT DEFAULT NULL, actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
correct_anime_meta(anime_id BIGINT, field TEXT, value TEXT, episode_ordinal INTEGER DEFAULT NULL,
    actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
register_manual_term(anime_id BIGINT, surface_en TEXT, display_ko TEXT, actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
withdraw_manual_term(anime_id BIGINT, surface_en TEXT, actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL) RETURNS BOOLEAN
withdraw_glossary_entry(anime_id BIGINT, entity_id TEXT, actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL) RETURNS BOOLEAN
map_subtitle_file(anime_id BIGINT, episode_ordinal INT, file_url TEXT,
                  source_key TEXT DEFAULT NULL, actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
register_song(anime_id BIGINT, title TEXT, artist TEXT, kind TEXT, episode_range TEXT,
    actor_name TEXT DEFAULT NULL) RETURNS BOOLEAN
```

함수별 성질·핵심 규칙(상세 의미론 주석 정본 = `yris-guide-generator/contracts/store.py` 프로토콜 docstring):

| 함수 | 성질 | 핵심 규칙 |
|---|---|---|
| `promote_views` | 조건부 전이 UPDATE | target별 WHERE 가드(불법 전이 = 0행 거부). `approved` 일괄 승인 = **전체 원자**(요청 수 ≠ 전이 수 → 롤백·빈 반환 — 실패분은 `v_review_queue` 재조회로 식별). 검역 해제(`validated`)는 게이트 통과 기록 재확인과 동시 전이. `hidden` 내림은 **억제 장부에 기록**(재물질화·재승인이 못 뒤집는 영속 — 해제는 명시 명령만) |
| `confirm_quarantine_hold` | 상태 전이 없음 | 격리 유지 + 확인자 기록 — 검역 정탐 라벨의 명시 수확 채널 |
| `enqueue_review_command` | 명령 적재 INSERT | `command_type` 13종·target_key/correction 형태 검증(아래 표). `instruction` = **재생성형(`block_regen`·`retranslate`) 전용 수리 지침** — 감사 사유(`reason`)와 분리된 슬롯이고 그 재생성 1회에만 적용(해시 비각인). 적재 시점 현재값을 `prior`로 스냅샷(감사 전용 — 소화는 안 읽는다) |
| `cancel_review_command` | 조건부 스탬프 | **미소화 명령 한정** 취소(물리 삭제 아님). 소화분 회수는 역방향 명령(교정 재적재)의 몫 — 취소 ≠ 롤백 |
| `request_job_cancel` | 요청 스탬프 | **상태 전이가 아니다** — 잡 행에 요청만 적고 러너가 단위 경계에서 읽어 스스로 멈춘다(`canceled` 종단). `status`의 쓰기 주체는 러너 하나(요청자가 직접 옮기면 도는 러너가 fencing으로 떨어진다). 종단 잡·대상 부재는 명시 거부 |
| `rollback_view` | 판 포인터 이동 + 즉시 게시 | 활성 포인터를 지정 판으로 옮기고 그 판을 **즉시 published**로 마킹(재승인 없음). 대상 = **과거 게시를 거친 판 한정**(안 나간 판을 내보내면 승인 절차 우회 — 차단), 억제 중 뷰 거부. 거부는 갈래별 예외(뷰·판 부재/이미 활성/억제 중/게시 이력 없음) |
| `select_view_version` | 판 포인터 이동만 | 검수 대상 판 선택 — **어느 판의 상태도 바꾸지 않는다**(고른 판이 든 검수 상태 그대로 활성). **게시 중 뷰 거부**(활성 판 published — 포인터를 떼면 사용자에게 열려 있던 회차가 닫힌다). 이력에 원인 `select`로 남는다 |
| `release_suppression` | 해제 + 명령 기록 | 장부 해제 + `soft_hide_release` 명령 적재 **단일 트랜잭션**. 억제 중이 아니었으면 false(위장 성공 금지) — 판정 기록으로 명령은 그래도 남긴다 |
| `register_onboarding_config` | 즉시 upsert(입력) | 생성 모수(진입점·블록 선택)와 외부 식별자(AniList (시즌, 미디어 id) 쌍 목록·TMDB 시리즈)의 **유일한 유입 경로**. 재등록 = 전체 교체 + 철회 해제. 필수 재료 결손 = 명시 거부. 반영은 다음 잡부터 |
| `withdraw_onboarding_config` | soft 철회 | 설정 행은 표시만(보존·재등록 = 복원) · 게시본 전량 제거는 승격 워커 집행 · 스테이징 생성물 보존. 실행 중 잡 보유 시 거부(자동 잡 취소 없음 — 별도 판단) |
| `correct_anime_meta` | 즉시 UPDATE(입력) | `field` enum = `title_ko`\|`episode_title_ko`\|`episode_title_en`(episode_*는 `episode_ordinal` 필수). provenance=`manual`·교정 마커 기록 — 파급(로스터 재유도·재물질화 해당분)은 다음 증분 잡이 감지. 수기 값은 재수집이 못 덮는다 |
| `register_manual_term` | 즉시 upsert(입력) | 비인물 수기 사전 — (작품, 정규화 표면) 키라 표기 분열 비누적. 교정 = 같은 표면 재등록 = 철회 해제. 파급 = 다음 글로서리 실행(사전이 완결도 해시 성분이라 등재가 재실행을 발화) |
| `withdraw_manual_term` | soft 철회 | 철회분은 파이프라인 소비 맵에서 제외·읽기 표면엔 스탬프와 함께 잔존. 미등재 표면 철회는 명시 거부(위장 성공 금지) |
| `withdraw_glossary_entry` | soft 철회 | 대상 지목 = `entity_id`(행 키 — 표면 지목이면 무관 행까지 물린다). **등재 자체가 잘못된 행**(고쳐 쓸 표기가 없는 부류 — 무명 지칭 서술구 음차 등)의 유일한 구제 수단. 철회분은 소비 4채널(강제 주입·표기 교체·마스킹 표면·자막 연결)에서 빠져 일반 번역으로 흐르고, **기계 재산출이 철회를 풀지 못한다**(해제 = 표기 재등재뿐). 행을 지우지 않는 이유: 완결도 판정이 행 존재를 세므로 지우면 같은 표기가 다음 잡에 되살아난다 |
| `map_subtitle_file` | 즉시 upsert(입력) | 자막 파일 주소를 회차에 직접 매핑. `mapping_correct`(소스가 나열한 파일의 회차 번호 교정)로는 못 붙이는 **목록 미등재 파일**의 유일한 통로다 — 목록 조회를 거치지 않고 주소를 매핑 행에 남겨 어댑터가 그대로 가져간다. 사람이 매단 주소가 목록보다 앞선다(회차 확정과 같은 규율). 그 회차의 미확정 부재 후보 동반 해소, 확정분은 불변. 파급 = 다음 잡 |
| `register_song` | 즉시 upsert(입력) | 곡 목록 원천 2채널 중 수기 채널(카탈로그 없는 작품·극중 삽입곡). 교정 = 같은 곡명 재등록(행이 `manual`로 고정 — 재수집 비덮어쓰기). 파급 = 다음 수집 잡 |

**`review_command` 어휘 13종** — 적재 형태 계약(형태 위반은 적재 시점 명시 거부). 소화 = 후속 증분 잡의 명령 소화 모드(예외는 명기). `reason`(자유 서식)은 감사 전용 — 소화는 `correction`·`instruction`만 읽는다.

| command_type | target_key | correction | 소화·의미 |
|---|---|---|---|
| `block_regen` | 뷰 4튜플 | NULL(`instruction` 허용) | 블록 재생성 — 대상 회차를 잡 계획에 낱개 편입(아래 「재생성 복원 범위」) |
| `retranslate` | 뷰 4튜플 | NULL(`instruction` 허용) | 번역 재실행 |
| `delta_correct` | 뷰 4튜플 | 교정 대상·필드(내부 형태 = 소화 슬라이스 몫 — 근원 사실 교정이면 접기 키 + 고칠 필드 + 선택적 사실 경로·회차, 뷰 직접 교정이면 뷰 경로 + 고칠 필드) | **델타 교정 → 재투영** 또는 **게시본 직접 교정**(아래 「교정 모델」) |
| `soft_hide` | 뷰 4튜플 | NULL | 즉시 `published→hidden` + 억제 장부 기록(집행은 상태 전이 계약이 즉시, 명령은 판정 기록) |
| `soft_hide_release` | 뷰 4튜플 | NULL | 적재 주체 = `release_suppression`(해제 집행과 단일 트랜잭션 — 판정 기록) |
| `glossary_correct` | `{entity_id, lang}` | `{display_ko}` | 표기 반영 권위 = gate② 결정적 교체 → 부분 재물질화. provenance=`manual` 전환(재산출 보호) |
| `enrich_promote` | `{candidate_id}` | NULL | 늦은 promote 절차(`enriched-manual` delta append → 부분 재물질화 → 승계 재게시) |
| `enrich_reject` | `{candidate_id}` | NULL | 후보 `rejected` 전이 + 신뢰도 축 라벨 수확 |
| `mapping_correct` | `{anime_id, source, entry, file}` | `{ordinal}` | 자막 매핑 확정. **예외: 잡 유형 불문, 매핑 검증 진입 전 선행 소화(무LLM — `subtitle_absence_confirm`도 동일)** — 차단 반복 방지·멱등 재개 |
| `source_mapping_correct` | `{anime_id, source, source_key}` | `{ordinal}` | 회차 제목 소스 매핑 확정(소스측 식별이 1값이라 자막 축과 형태가 다르다). 소화 = 수집 경로·provenance=`manual` |
| `subtitle_absence_confirm` | `{anime_id, source, episode_ordinal}` | NULL | 회차 자막 **부재 확정** — 확정 후에만 위키-only 생성 진행(확정 대상이 파일이 아니라 회차). **선행 소화 예외는 `mapping_correct`와 같다** |
| `song_link_confirm` | `{link_id}`(후보 승인) 또는 `{anime_id, song_key, platform}`(수기 신규) | 승인 = NULL / 수기 = `{url}` 필수 | 링크 상태 반영 + 해당 뷰 재물질화. 승인 소화는 같은 곡·플랫폼의 기존 승인을 자동 기각 후 단일 승인 확정 |
| `song_link_reject` | `{link_id}` | NULL | 후보 기각(이력 유지) |

**의미론 — 판 축·이력·교정 모델**:
- **판(버전) 보관**: 재물질화·재생성은 산출을 덮지 않고 **판으로 쌓는다**(판 누적 + 활성 포인터 — 백킹 소유 FDH-93). 다른 계약 뷰는 전부 **활성 판만** 모수로 삼으므로, 판이 쌓였다는 사실은 `v_view_versions`에서만 보인다. 승인·게시·억제 등 게시 생애는 활성 판 위에서 돈다. 단 **산출이 활성 판과 같으면 판을 쌓지 않는다** — 같음의 기준은 게시·검수가 보는 값(본문·검수 신호·게이트 통과·가림 토큰 수·카드 대응·사람 수정본 표시)이고, 그때는 활성 판의 제조 기록(입력 해시·지문·제조법·심판 입력·가림 표면)만 그 자리에서 갱신하며 상태·승계 판정은 건드리지 않는다. 바뀐 것 없는 뷰가 새 판이 되면 승계가 다시 돌고 대표 판이 바뀌어, 어드민이 같은 내용을 다시 승인하게 된다. 가림 표면은 「왜 가렸나」의 기록이라 본문·토큰 수가 같으면 게시본이 같다. 어드민이 검역을 해제한 판은 입력 해시가 같으면(같은 검역 사실) 재조립이 검역 신호를 다시 켜도 같은 산출로 보고 해제 상태를 유지한다 — 입력이 바뀌어 새 검역 사실이 끼면 종전처럼 새 판·draft다. 새 판이 없어도 직전 상태가 draft면 클린 전이(승인 대기 복귀 — 게이트·검역 재확인)는 다시 받는다 — 승인 취소 → 재생성 동선과 강등·끊긴 잡이 남긴 draft가 같은 산출 때문에 갇히지 않게. 번역 판은 원어 형제가 승인 계열 밖인데 자기가 승인 계열이고, 새 판이면 승계가 그 번역을 승인 계열 밖으로 내릴 때 같은 산출이어도 새 판을 쌓아 재검수로 온다(번역 승인이 원어를 함께 올리는 동반 승인 동선 유지). 이때도 교정본 유지는 그대로다(그 경우 원어는 원어 쪽에서 직접 승인한다). 내린(hidden) 뷰에 어드민이 직접 건 재생성은 같은 산출이어도 새 판으로 착지한다 — 억제 해제 뒤 재게시는 새 판의 draft 착지로만 열린다.
- **게시 롤백 vs 검수 판 선택**: 롤백은 즉시 게시가 의미론이라 대상이 「나갔던 판」으로 좁다(재승인 없음 — 나가는 것이 과거에 승인·게시를 거친 그 산출이라서). 판 선택은 아직 나가지 않은 판 사이의 검수 대상 선택이라 게시 상태를 만들지 않고, 게시 중 뷰에서는 거부한다. 두 연산을 합치면 한쪽의 자격 조건이 다른 쪽 사용을 막는다 — 함수가 갈리는 이유다.
- **전이 이력 2축**: `v_admin_activity` = 사람이 적재한 **명령**의 생애(0행 전이로 끝난 명령도 남는다) · `v_view_transition` = 뷰에 실제 일어난 **전이**(명령 없는 자동 전이도 남는다 — actor=`pipeline`·원인 코드). 모수가 달라 한 표면으로 합칠 수 없고, 화면이 둘을 병합해 읽는다.
- **교정 모델(2기전)**: 값 교정은 `delta_correct` 한 유형 안에서 교정값의 형태로 갈린다. 접기 키가 오면 **근원 사실을 고치고 뷰가 재투영**된다 — 같은 사실이 실린 모든 경계 회차·양 언어 뷰가 한 번에 바로잡히는 대신, 뷰가 다시 만들어지므로 번역·심판이 다시 돈다(LLM 호출과 대기). 뷰 경로가 오면 **게시본 payload의 그 자리를 사람이 쓴 값으로 직접 덮는다** — 어드민이 이미 답을 알고 있는 문장 하나에 재물질화 비용을 치르지 않는 경로이고, 그 대신 반경이 지목한 뷰 한 장이라 근원은 그대로 남아 다른 경계·반대 언어·다음 회차 뷰에는 옛 값이 남는다. 화면에서 하는 일이 같아(카드를 고르고 값을 고친다) 한 유형 안에 두고, 두 축이 함께 오거나 둘 다 없으면 어느 기전인지 알 수 없으므로 명시 거부한다.
- **뷰 직접 교정의 보존**: 대표 판이 사람 수정본이면, 명령 없는 재조립(원어 재물질화·번역 재조립)이 **다른 산출**을 내도 그 산출은 **새 판으로만 쌓고 대표 자리는 교정본에 남긴다**. 새 판은 승인을 이어받지 않고 승인 대기(새 신호·게이트 실패면 draft)로 착지하며, 검수자는 판 이력에서 대표 판보다 새로 쌓인 판을 보고 비교한 뒤 고른다 — 비게시 뷰는 판 선택으로, 게시 중 뷰는 판 선택이 막혀 있으므로 블록 재생성으로. 입력(초상·이름 공개 회차·표기 등)이 바뀔 때마다 사람 문장이 기계 문장으로 조용히 바뀌면 고친 내용이 사라진 것을 검수자가 알 수 없고, 그 기계 판이 승인을 이어받아 그대로 게시될 수 있기 때문이다. 근원이 개선된 경우도 새 판으로 쌓이므로 개선이 가려지지 않는다 — 대표로 올리는 주체가 사람일 뿐이다. 같은 산출의 새 판이 이미 쌓여 있으면 또 쌓지 않는다(잡마다 같은 판이 늘지 않게). 산출이 교정의 바탕 판(교정 직전의 마지막 파이프라인 판)과 같으면 새 판 없이 교정본을 그대로 둔다. 어드민이 그 뷰에 직접 건 재생성·재번역은 교정을 대체한다(대표 자리까지 옮긴다 — 사람이 다시 뽑으라고 한 뷰에서 교정을 지키면 명령이 헛돈다). 번역의 원천은 원어 판의 기계 스냅샷이라 원어 교정은 번역에 실리지 않는다 — 원어·번역을 함께 고쳐야 하고, 번역 쪽 교정도 같은 규칙으로 보존된다. 교정 전/후는 판 축이 든다 — 교정본은 새 판으로 쌓이고 그 판에 사람 수정본 표시가 붙는다(판 축·비승계). 되돌리기는 판 축의 기존 통로(롤백 — 교정 전 판이 게시된 적 있을 때·판 선택 — 교정본이 게시 중이 아닐 때·블록 재생성)를 그대로 쓴다.
- **뷰 직접 교정의 검증 경계**: 이 경로는 게이트(미공개 이름 마스킹)와 FE 계약 검증을 지나지 않는다 — 사람이 쓴 값이 그대로 나가는 것이 목적이기 때문이고, 그래서 어드민이 아직 안 밝혀진 이름을 쓰면 마스킹 없이 게시된다. 반대로 **지목한 자리가 payload에 없으면 명시 거부**다: 그것은 계약 검증이 아니라 형태 검증이고, 조용히 성공으로 닫으면 화면에는 교정이 반영된 것처럼 보인다.
- **교정 대상 지목**: 명령의 대상 키는 뷰 4튜플이라 「어느 사실인가」를 담지 못한다(한 뷰는 여러 사실이 접힌 결과다). 그래서 교정값이 대상 사실의 접기 키를 함께 싣고, **사실 하나가 카드 여럿을 싣는 블록**(회차 요약은 사실 하나가 요약 카드 네댓 장을 들고, 추론 보드는 대상 한 명의 네 열 전부가 사실 하나다)에서는 사실 안 경로를 더해 카드 한 장만 고친다. 경로가 없으면 고칠 수 있는 단위가 배열 통째뿐이고, 안 고칠 카드까지 다시 적어 보내는 그 재입력이 오기 경로가 된다. 접기 키와 경로는 어드민이 만드는 값이 아니라 `v_review_card_target`이 준 값을 되돌려 싣는 것이다 — 블록마다 카드 구조가 달라 화면이 그 구조를 알기 시작하면 계약이 바뀔 때마다 화면을 다시 짜야 한다. 회차는 생략이 기본이다(생략하면 그 뷰가 실제로 접은 회차를 파이프라인이 찾는다 — 명시하면 화면에 없는 사실이 바뀔 수 있다). 뷰 직접 교정도 같은 표면이 준 값을 되돌려 싣는데 축이 하나 다르다: 근원 사실을 고칠 때는 접기 키와 사실 안 경로를, 게시본을 고칠 때는 **뷰 안 경로**를 쓴다. 두 경로가 다른 값인 이유는 병합이 여러 사실의 배열을 이어 붙이기 때문이다 — 뷰의 세 번째 카드가 어떤 사실의 첫 항목일 수 있다.
- **재생성 복원 범위**: `block_regen`·`retranslate` 소화는 대상 회차를 그 잡의 계획에 **낱개 편입**한다(잡 실효 구간·증분 시작점 불변). 대상 회차의 델타 자체가 소실된 경우엔 그 회차가 잡 회차 범위에 들어야 재추출된다 — 전 단계 멱등이라 그 회차를 포함한 재실행이 소실분만 재추출한다.
- **즉시 쓰기와 명령 큐의 2계열**: 등록·교정류(작품 등록·메타 교정·수기 사전·곡 등재)는 명령 큐를 경유하지 않는 **입력**이다 — 저장 시점에 소화할 파급이 없고, 파급은 다음 잡이 해시·마커로 감지한다. 판정류(반려·교정·확정·기각·재생성)는 **명령**으로 적재되고 잡이 소화한다.
- **호환 조항**: 기존 뷰의 키·컬럼과 쓰기 시그니처는 불변이다 — 확장은 컬럼 말미 추가·신규 표면 추가로만 한다(마이그레이션 파일은 불변 장부라 뷰·함수 개정은 신규 연번의 전문 교체·DROP 재생성). 소비자는 컬럼 순서가 아니라 이름으로 결합한다.

> 함수형 시그니처는 계약 표면을 함수로 노출하는 형태(뷰=읽기, 함수=쓰기) — admin은 raw 테이블이 아니라 이 함수에만 EXECUTE 권한. ※ **PG 각주(구조 E2E 실측 — ARCH §4.1)**: 계약 함수는 search_path 고정으로 **접속 DB 안에서 해소**된다 — 같은 DB 내 스키마 분리로는 격리가 성립하지 않으므로, 테스트·다중 환경은 **DB 단위로 격리**한다(스키마 접두 우회 금지).

**(BE) 게시 승격 계약** — admin-api 워커 소비: `v_promotion_queue` 폴링 → payload 무변환 PutItem → `promote_views`로 published 마킹. 멱등: 마킹 실패 시 큐 잔존→재감지→덮어쓰기(ARCH §5). 승격 직전 억제 장부 최종 대조(억제 중 뷰는 애초에 큐 밖 — 같은 술어 공유). 철회 작품의 게시본 전량 제거도 이 워커가 집행한다(철회 표시는 계약 함수, 제거는 게시본 자격 증명을 쥔 워커 — 둘의 자격 증명이 다르다). DynamoDB 자격 증명은 파이프라인 부재(NFR-3).

- **작품 메타 아이템 산출·승격**(ARCH §4.4 — 총 화수·완결 여부·게시 상한 회차): **게시 상한 = 그 작품 `published` 뷰의 최대 N**(뷰 승격·soft-hide 반영 시 재계산 — 게시 상태가 값의 출처라 이 슬라이스 소유). 총 화수·완결 여부 = `yris_core.anime`(작품 원본 정본) 소비 — 승격 워커 = admin-api라 자기 접근 권한 안이다(decisions.md D-37 2항). 승격 워커가 뷰 아이템과 같은 채널로 작품 메타 아이템을 PutItem(재계산형 값이라 멱등 덮어쓰기 무해).

**(BE) RunTask 파라미터 계약** (생성 트리거분) — admin(FDH-8 온보딩·FDH-29 재실행)이 잡 트리거 시 넘기는 파라미터. **wire 형식은 argv/env라 전부 문자열**이고, 파이프라인이 파싱한 뒤의 **의미 타입·필수 여부·검증**을 계약으로 고정한다. admin이 이를 AWS RunTask `overrides`로 싸는 방식·잡 파싱·구성은 각각 `[범위 밖 — admin-api]`·orchestration 슬라이스(FDH-88):

| 파라미터 | 필수 | 파싱 후 타입 | 검증·의미 |
|---|---|---|---|
| `job_type` | 필수 | enum `onboarding`\|`incremental`\|`fact_apply` | 3종(ARCH §6 D-5 + ARCH-FDH-138 D-8). `onboarding`=`onboarding_config` 생성(FDH-8 진입) / `incremental`=기존 작품 이어붙이기·명령 소화(FDH-29 진입) / `fact_apply`=원천 사실 명령만 소화·채점·임베딩·다시 만들어질 뷰 기록, 회차 구간·명령 범위 없음(SPEC-FDH-138-pipeline §2) |
| `anime_id` | 필수 | BIGINT※ | 어드민 발급 PK(`yris_core.anime`, decisions.md D-37 4항) 논리 참조. 작품 네임스페이스로 사용(ARCH §4.1). 없는 작품이면 거부. ※타입은 core 소관 종속 |
| `episode_range` | 선택 | `INT-INT` 또는 생략 | `시작-끝` 정수 구간, 생략=전체. 온보딩 기본=전체·끝점 명시 가능 / 증분 생략 시 DB 상태로 시작점 자동 산출(ARCH §6 D-5). 역순·비정수 거부 |
| `source_toggles` | 선택 | `TEXT[]`(어댑터명 on/off) | 소스 어댑터 on/off(이미지 어댑터 저작권 토글 등, decisions.md D-28). 미지정 시 작품 `onboarding_config` 기본 |
| `command_scope` | 선택 | UUID[] 또는 생략 | (증분 잡) 소화할 `review_command` id 목록. **미지정 시 그 작품의 미소화 명령 전부**를 소화(아래 검수 반영 흐름) |
| `requested_by` | 선택 | TEXT | 잡 요청자(어드민 이름 — 행위자 축 정합). `pipeline_job` 영속·`v_job_status` 노출 — 잡 축 운영 책임 추적 |

- **모델 배정은 RunTask 파라미터가 아니다**: 용도별 모델은 **파이프라인 config(잡 설정)**에서 온다(decisions.md D-41·ai-pipeline §6.12 "잡 설정으로 주입"). admin이 매번 넘기지 않으며, "코드 기본값 금지"는 config에 활성 프로파일이 명시돼야 한다는 뜻이다(하드코딩 상수 금지). A/B·특정 작품 오버라이드가 실제로 필요해지면 그때 파라미터로 추가(현재 범위 밖).
- **검수 반영 흐름**(FDH-30 판정 → 반영): 어드민이 검수 큐에서 반려·교정하면 `review_command`가 쌓일 뿐 자동 반영되지 않는다. 반영 = **`job_type=incremental` 잡 실행**(FDH-29 "반영 실행"). `command_scope` 미지정이면 그 작품의 미소화 명령을 전부 소화하므로, 통상은 **incremental 실행만으로 충분**하고 `command_scope`는 특정 명령만 반영할 때의 선택적 좁히기다. 단 **즉시 쓰기 계열(등록·메타 교정·수기 사전·곡 등재)은 명령이 아니라 잡 없이 저장이 끝난다** — 잡은 그 파급(재유도·재번역·재물질화)만 나른다.
- **검증 규칙**: `job_type`·`anime_id`만 필수 — 누락 시 잡 미시작(빈 실행 금지, P9). 실패 기록의 형태: `anime_id`가 유효하면 `pipeline_job` `failed` 행 + 사유(`v_job_status` 가시) / **`anime_id` 자체가 무효·누락이면 행 없이 관측 경보 + 비0 종료 코드**(`v_job_status.anime_id` NOT NULL 정합 — SPEC-FDH-9-orchestration §2 확정). 없는 `anime_id`·형식 위반 `episode_range` 거부.
- **경계**: 이 계약은 "파이프라인이 받는 값"까지다 — AWS RunTask API의 `overrides.containerOverrides[].command/environment` 매핑은 admin-api 구현, 값을 파싱해 `pipeline_job` 행으로 구성하는 것은 orchestration(FDH-88).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> `#` 열은 이 문서 로컬 번호. 상류 PRD Eval 인용은 연결 열에 `PRD EV-n` 수식형. **치명(C-1) 케이스는 결정론 슬라이스라 평가층 열이 없으므로 연결 열에 "사람 승인 필수" 보존 표기**(authoring-checks §5).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | gate 통과+검역 무플래그 → validated | 정상 뷰 | `draft→validated` 자동 전이 | →FR-13, QC-1 |
| 2 | 검역 플래그 뷰 → validated 차단 | forward-bleed 플래그 delta 포함 뷰 | `validated` 진입 거부, `draft` 격리 유지 | →FR-13, QC-1, **PRD EV-6 · FM-1 · 사람 해제 필수** |
| 3 | 검역 해제 동시 전이 | admin 검역 해제 + 게이트 통과 기록 유효 | 해제와 동시 `validated`, 재실행 없음, 해제자 기록 | →FR-13·17, QC-1, **PRD EV-6(사람층) · 사람 승인 필수** |
| 4 | 검역 해제 재확인 실패 | 해제 시도인데 게이트 통과 기록 무효 | 전이 거부, `draft` 유지 | →FR-13, QC-1, **PRD EV-6 · FM-1 · 사람 해제 필수** |
| 5 | 일괄 승인 전체 원자 성공 | 회차 전 뷰 `validated` | 단일 트랜잭션 전원 `approved` | →FR-13·17, US-3 |
| 6 | 일괄 승인 원자 롤백 | 회차 뷰 중 1개가 그 사이 검역됨 | 전체 롤백(성공 0·빈 반환), 부분 승인 없음, 실패분은 `v_review_queue` 재조회로 식별 | →FR-13, **FM-1 · 사람 승인 필수** |
| 7 | 게시 승격 멱등 | 승격 워커가 같은 뷰 2회 PutItem | 덮어쓰기 무해, 중복 아이템 0, published 1회 | →FR-13, NFR-1 |
| 8 | 승격 마킹 실패 후 재수행 | PutItem 성공, published 마킹 전 중단 | 큐 잔존→재감지→멱등 재수행, 최종 published | →FR-13, FM-4 |
| 9 | 승인 승계 — 무신호 자동 재게시 | 재물질화 뷰, 변경 원인 전부 사람 해소분, 새 신호 0 | `approved` 자동 승계, 재승인 없이 재게시 | →FR-13, QC-1, **PRD EV-12(a) · 사람 미검토분 게시 0** |
| 10 | 승인 승계 — 새 신호 승계 거부 | 재물질화 뷰, 새 위험 신호 1건 | `draft` 강등, 재검토 큐 | →FR-13, QC-1, **PRD EV-12(b) · 사람 승인 필수** |
| 11 | 승인 승계 — 전면 재물질화 불가 | 프롬프트/모델 교체발 재물질화 | 승계 불가, 재승인 요구(릴리즈 이벤트) | →FR-13, QC-1, **PRD EV-12(c) · 사람 승인 필수** |
| 12 | 반려 유형별 라우팅 | admin 반려(유형=번역 재실행) | `draft` 강등 + `review_command` 적재, 후속 잡이 소화 | →FR-13·17 |
| 13 | 스포일러 반려 즉시 soft-hide | published 뷰 스포일러 의심 | 즉시 `published→hidden` | →FR-13, **FM-1 · 사람 승인 필수** |
| 14 | 격리 마커 뷰 게시 배제 | 격리 마커(400KB 초과·물질화 실패 등) 붙은 뷰 | `v_promotion_queue` 미노출·게시 안 됨(격리 이유 불문 — 400KB 검증·격리 자체는 FDH-93) | →FR-13, FM-4, P9 |
| 15 | 게시본 논리 계약 — 진단 필드 부재 | 승격된 DynamoDB 아이템 | payload에 스포일러-세이프 필드만, 진단 필드 0 | →FR-13, P8 |
| 16 | 글로서리 교정 계약 | admin이 `v_glossary`에서 표기 교정 INSERT | `review_command`(이름·용어 교정) 적재 → 부분 재물질화로 반영 | →FR-8, FR-17 |
| 17 | job 상태 조회 (잡 사후) | 완료·실패한 잡 | `v_job_status`로 이력·단계·실패 사유 조회 가능(잡 죽어도) | →FR-17 |
| 18 | RunTask 파라미터 필수 누락 거부 | `job_type` 또는 `anime_id` 없는 트리거 | 잡 미시작 — job_type 누락(유효 anime_id) = `failed` 행 기록 / anime_id 무효·누락 = 행 없이 관측 경보+비0 종료(빈 실행 금지) | →FR-17, FM-4, P9 |
| 19 | RunTask 파라미터 형식 위반 거부 | `episode_range` 역순·비정수 / 없는 `anime_id` | 거부 | →FR-17 |
| 20 | 검수 반영 — command_scope 미지정 | `incremental` 잡, command_scope 없음 | 그 작품 미소화 `review_command` 전부 소화 | →FR-13·17 |
| 21 | mapping_correct 선행 소화·멱등 재개 | 매핑 차단으로 정지된 온보딩 런 + `v_subtitle_mapping` 검수 대상 교정(`mapping_correct` 적재) 후 잡 재제출 | 잡 유형 불문 매핑 검증 진입 전 선행 소화(무LLM) → `episode_axis` 자막 원천 행 provenance=manual → 같은 차단 반복 0·멱등 재개, 매핑 해소(`review_required` 소멸·교정 채널 manual) | →FR-13·17, FM-4, P9 |
| 22 | enrich_reject 소화 | admin이 `v_enrichment_queue` 후보 기각(`enrich_reject` 적재) → 증분 잡 소화 | 후보 `rejected` 전이 + 신뢰도 축 라벨 수확(큐 재적재 0) | →FR-13·17 |
| 23 | 작품 메타 아이템 갱신 | 뷰 승격/soft-hide 발생 | 게시 상한 = published 최대 N 재계산 → 작품 메타 아이템 PutItem(멱등 덮어쓰기 무해) | →FR-13, NFR-1 |
| 24 | 등록 함수 신규 등록·검증 | FDH-8이 등록 호출(정상 재료 / 결손 재료 2갈래) | 정상 = config 영속·반환 true / 결손(빈 블록 집합·빈 진입점) = 명시 거부(영속 0). ※ 등록된 config의 잡 검증 통과는 FDH-88 케이스 27 소관 | →FR-17 (SD-1·ARCH §6 D-13) |
| 25 | 등록 함수 upsert 갱신 | 같은 작품 재호출(블록 선택 변경) | 설정 전체 교체·반환 false·실행 중 잡 무영향(반영은 다음 잡부터) | →FR-17 |
| 26 | job_type 3값 센티넬 | job_type 누락 `failed` 행(케이스 18 산출물) 조회 | `v_job_status.job_type = 'invalid'`(COALESCE — NOT NULL 유지·행 가시) | →FR-17 (ARCH §4.1) |
| 27 | 메타 조회 뷰 노출 | 타이틀 3종+KO(미확보 포함)·회차명 수집된 작품 | `v_anime_meta` — 작품 대표 행 + 회차 행, `title_ko_missing` 마커·provenance 노출 | →FR-17 ④, **PRD EV-17(표면분)** |
| 28 | 메타 교정 즉시 반영 | `correct_anime_meta(title_ko / episode_title_ko)` 호출 | 즉시 UPDATE·provenance=manual·교정 마커 기록(잡 없이 반영 — 파급은 다음 증분 잡), 뷰 재조회에 교정값 | →FR-17 ④, **PRD EV-19(표면분)** |
| 29 | 메타 교정 검증 거부 | 빈 값·enum 밖 field·episode_* 필드에 ordinal 누락 | 명시 거부(영속 0) | →FR-17 ④ |
| 30 | 링크 큐·명령 형태 | 후보 존재 곡 + 후보 없는 곡(수기) | `v_song_link` 노출(점수·재검증 상태), `song_link_confirm({link_id})`·`song_link_confirm({anime_id,song_key,platform}+correction.url)`·`song_link_reject` 적재(소화·상태 반영은 FDH-92 — 승인 소화는 같은 곡·플랫폼의 기존 승인을 자동 기각 후 단일 승인 확정, SD-10) | →FR-19, QC-6 |
| 31 | 승인 승계 — 사람 명령 소화분 | 링크 확정 소화발 재물질화 뷰(변경 원인 = `review_command` 유래 100%), 새 신호 0 | `approved` 자동 승계·재승인 큐 0(사람-해소분 축의 명령 성분) | →FR-13, FR-19, **PRD EV-12(a) 동형** |
| 32 | 판 보관 — 재생성 누적 | 같은 뷰 재생성 2회 | 판이 덮이지 않고 누적, 활성 포인터 = 최신 판, 타 계약 뷰는 활성 판만 노출, 전 판·본문은 `v_view_versions` | →FR-20 |
| 33 | 게시 롤백 즉시 게시 | 게시 이력 있는 과거 판으로 `rollback_view` | 포인터 이동 + 그 판 즉시 `published`(재승인 없음), 되돌림 장부·전이 이력 기록 | →FR-20, **사람 승인 필수** |
| 34 | 롤백 자격 가드 | 게시 이력 없는 판 / 억제 중 뷰에 롤백 시도 | 갈래별 명시 거부(승인 절차 우회·억제 우회 차단) | →FR-20, FM-1 |
| 35 | 판 선택 — 상태 불변·게시 중 거부 | 비게시 뷰에 `select_view_version` / 활성 판 `published`인 뷰에 시도 | 비게시 = 포인터만 이동·판 상태 그대로·이력 원인 `select` / 게시 중 = 거부(열려 있던 회차 닫힘 방지) | →FR-20 |
| 36 | 교정본 보존 — 새 판만 쌓기 | 대표 판이 사람 수정본(원어·번역 각각)인 뷰에 명령 없는 재조립이 다른 산출을 냄 | 새 판 적재·대표 포인터 불변(교정본 유지)·새 판 상태 승인 대기(신호·게이트 실패면 draft), 같은 산출의 판이 이미 있으면 적재 0 | →FR-13·20, **사람 미검토분 게시 0** |
| 37 | 교정본 보존 — 명시 재생성은 대체 | 같은 뷰에 어드민 `block_regen`·`retranslate` 소화 | 새 판이 대표가 됨(교정 대체), 사람 수정본 표시 꺼짐 | →FR-13·20 |
| 38 | 승계 — 교정 원인은 그 판에만·원인 미상은 승계 불가 | 같은 잡에서 뷰 A는 뷰 직접 교정, 뷰 B는 기록 원인 없이 산출이 바뀜(직전 approved) | A 교정 판 = approved 유지, B 새 판 = 승인 대기(사람 해소분으로 읽지 않음) | →FR-13, QC-1, **PRD EV-12 · 사람 미검토분 게시 0** |
| 39 | 승계 — 원어만 사람 수정본일 때 번역 | 원어 대표 판 = 사람 수정본(approved), 번역 대표 판 = 기계 판(approved), 명령 없는 재번역이 다른 산출을 냄 | 번역 새 판 = 대표가 되되 승인 대기(원천 상태 갈래 닫힘 — 원어 승인 상속 없음) | →FR-13, QC-1, **사람 미검토분 게시 0** |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- **엔티티/필드**: `materialized_view`(상태·위험 신호 6종·입력 해시·승계 이력·판 번호) + 활성 포인터·상태 전이 이력·억제 장부·되돌림 장부(판 축 부속 — 백킹 소유 FDH-93) · `review_command`(유형·대상·소화·취소 상태) · `pipeline_job`/`pipeline_step_state`(v_job_status 원천). 상세 소유는 ARCH §4.1·`yris-guide-generator/migrations/README.md`(재서술 금지).
- **위험 신호 6종의 도출**(뷰에 어떻게 박히나): 위험 신호는 delta별로 매겨지지 않는다 — **물질화(FDH-93)가 뷰를 fold할 때, 그 뷰에 들어간 delta 집합의 provenance·플래그를 집계해 뷰 행(`materialized_view`)에 스탬프**한다. `signal_enriched_auto` = fold한 delta 중 `enriched-auto` provenance가 하나라도 있음, `signal_forward_bleed` = 포함 delta에 forward-bleed 플래그 있음, 등. **delta provenance는 append-only 로그에 이미 존재**(§4.1 delta 테이블 provenance 4종)하므로 별도 뷰↔delta 매핑을 영구 저장하지 않고 물질화 시점 집계로 도출한다. 이 슬라이스는 그 스탬프된 신호를 `v_review_queue`로 **노출**만 한다(계산은 FDH-93).
- **상태 전이**: ARCH §4.3 상태 머신이 정본. 이 슬라이스 구현 세부 —
 - 전이는 전부 **쓰기 계약(조건부 UPDATE)의 WHERE 가드**로 강제. 불법 전이는 0 rows(롤백)로 거부.
 - **판 축**: 재물질화·재생성은 뷰 행을 덮지 않고 판을 쌓는다(산출이 활성 판과 같으면 쌓지 않고 제조 기록만 갱신 — §3 「판(버전) 보관」). 게시 생애·계약 표면 모수는 활성 판 기준이고, 게시 롤백·검수 판 선택은 포인터 조작이다(§3 의미론). 자동 전이 포함 전 전이가 이력 표에 남는다(추가 전용).
 - 승인 승계 판정: 재물질화 뷰의 **변경 원인 provenance**(delta provenance = `enriched-manual`·`corrected`·해제된 검역 + **소화된 `review_command`**(사람 명령 유래 성분 — 링크 확정·기각·글로서리·메타 교정) = 사람 해소분인가) + **위험 신호 6종 재평가**. 전부 사람 해소분 AND 신호 0 → 승계, 아니면 강등. 뷰 직접 교정의 원인은 **그 교정 판 하나에만** 붙는다 — 잡 전체 원인으로 넓히면 같은 잡에서 다른 이유로 다시 만들어진 뷰까지 「사람 해소분」으로 읽혀 사람이 본 적 없는 산출이 승인을 잇는다. 기록된 원인이 하나도 없는데 산출이 바뀐 재물질화(초상·공개 회차처럼 원인이 장부에 남지 않는 입력 변화)는 사람 해소분이 아니다(원인 미상 = 승계 불가). 직전 대표 판이 사람 수정본이면 기계 산출은 승계하지 않는다 — 번역의 원천 상태 갈래(원어가 승인 계열이면 기계 재번역도 승계)도 직전 번역 대표 판이 사람 수정본이거나 **원어 대표 판이 사람 수정본이면** 닫는다 — 번역은 원어의 기계 스냅샷을 옮긴 것이라, 원어 승인이 내려진 사람 문장과 내용이 다를 수 있다.
- **트랜잭션 경계**:
 - **일괄 승인** = 한 회차의 전이 대상 뷰 전체가 단일 트랜잭션(전체 원자 — SPEC 결정, fail-safe 부분 승인 회피). 부분 승인 상태 불가.
 - **게시 승격** = PG published 마킹과 DynamoDB PutItem은 **다른 스토어라 단일 트랜잭션 불가** — `v_promotion_queue` 아웃박스 + 멱등 PutItem으로 at-least-once(ARCH §5). 별도 브로커·아웃박스 테이블 불요.
 - **반려** = `draft` 강등 UPDATE + `review_command` INSERT를 단일 트랜잭션(판정 유실 방지).
- **enrich 자동 promote 임계 T**: 판정·설정 위치는 **FDH-91(subtitle) 소관**(위치 = 파이프라인 레포 config(잡 설정) + `pipeline_job` T 스냅샷 · 초기 정책 = 단계적 개방(SC-1 잠금→실측 1차 T→샘플링 감사) — SPEC-FDH-9-subtitle §5. 튜닝 최종값 `[미정 — 운영 실측]` decisions.md D-10 🔴 유지). 이 슬라이스는 `enriched-auto` provenance를 위험 신호 6종의 ③으로 **소비만** 한다(사람 검토 대상 표시).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **외부 의존**: DynamoDB 게시본(쓰기 = admin-api 승격 워커, 물리 키는 FDH-7 합동 `[범위 밖]`). AWS ECS RunTask(트리거 — admin-api가 AWS SDK로 호출, `[범위 밖 — admin-api/인프라]`).
- **통합 지점(계약 소비자 — FR-17 계약 4종)**: FDH-8(온보딩 — RunTask 파라미터 계약 + 등록 함수 + `v_anime_meta`·메타 교정 함수) · FDH-29(파이프라인 조회 — `v_job_status`·잡 취소 요청, **job_type 3값 전파 필요**) · FDH-30(검수 — §3 읽기 뷰 25종의 검수·작업 표면 전반 + 쓰기 함수·명령 계약). 이 계약들이 **조기 확정 대상**(FDH-9 티켓 "계약 3종 조기 확정"). ※ **FDH-31(블록 구성·게시 세팅)은 이 슬라이스 계약을 소비하지 않는다** — 블록 선택은 `onboarding_config`(FDH-8 온보딩) 소관이라 `[범위 밖]`.
- **슬라이스 간 의존**: 물질화(FDH-93)가 `materialized_view`·위험 신호·입력 해시를 산출(이 슬라이스는 그 위 상태 머신) · subtitle(FDH-91)이 검역 플래그·enriched-auto 산출 · orchestration(FDH-88)이 RunTask 파라미터를 받아 잡 구성.
- **테스트 스텁**: DynamoDB는 로컬 DynamoDB Local(dev-environment §3)로 승격 계약 검증. admin-api 쪽 소비는 계약 뷰/쓰기 시그니처 픽스처로 스텁.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `contract` 스키마 DDL — 읽기 뷰·쓰기 함수(§3 목록 — 뷰 25종·함수 16종) 정의 + admin-api 계정 GRANT(계약 표면만) (→FR-17, FR-19)
- [ ] 2. 게시 상태 머신 — 전이 함수 + 쓰기 계약(조건부 UPDATE 가드·RETURNING) (→FR-13)
- [ ] ✅ 체크포인트: 상태 전이 전수 테스트(케이스 1~6·12~13) 통과 — 불법 전이 SQL 거부 확인
- [ ] 3. 일괄 승인 전체 원자 트랜잭션 + 실패 뷰 반환 (→FR-13, US-3)
- [ ] 4. 승인 승계 판정 — provenance + 위험 신호 재평가 (→FR-13)
- [ ] ✅ 체크포인트: 승계 케이스(9~11 = PRD EV-12 a/b/c) 통과 — 사람 미검토분 게시 0 단정
- [ ] 5. 게시 승격 계약 — v_promotion_queue + 멱등 PutItem(아웃박스) + 작품 메타 아이템(게시 상한 = published 최대 N) 산출·승격 (→FR-13, NFR-1)
- [ ] ✅ 체크포인트: 승격 멱등·재수행 테스트(7~8) 통과
- [ ] 6. 게시본 논리 계약 준수 — 격리 마커 뷰 게시 배제·published만 존재(4튜플·400KB 검증은 FDH-93) (→FR-13, P8)
- [ ] 7. 반려 라우팅 + review_command · 글로서리 교정 계약 (→FR-13, FR-8, FR-17)
- [ ] ✅ 체크포인트: 명령 소화 케이스(12·16·20~22) 통과 — mapping_correct 선행 소화·멱등 재개, enrich_reject 소화 확인
- [ ] 8. `v_job_status` 이력 조회(잡 사후 포함) (→FR-17)
- [ ] 9. RunTask 파라미터 계약 검증 — 필수·형식 검증(파싱·잡 구성은 FDH-88) (→FR-17)
- [ ] ✅ 체크포인트: 파라미터 검증·등록·센티넬 케이스(18~19·24~26) 통과 — upsert·3값 노출 확인
- [ ] 10. 메타·링크 계약 표면 — `v_anime_meta`·`correct_anime_meta`(교정 마커)·`v_song_link`·링크 명령 2종 target_key/correction (→FR-17 ④, FR-19)
- [ ] ✅ 체크포인트: 메타·링크 케이스(27~30 = PRD EV-17·19 표면분) 통과 — 즉시 반영·거부·명령 형태 확인

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- **일괄 승인 중 경합**(그 사이 한 뷰 검역/반려) → 전체 원자 롤백(성공 0·빈 반환), admin이 `v_review_queue` 재조회로 실패분·사유 파악.
- **게시 승격 부분 실패**(PutItem 성공·마킹 전 중단) → 큐 잔존→재감지→멱등 재수행(at-least-once, 무변환 복사라 중복 무해).
- **승계 조건 경계**(변경 원인 일부만 사람 해소분) → 승계 불가로 안전 착지(강등 재검토 — 실패 방향 항상 과차단, D-23).
- **검역 해제 레이스**(해제 직전 입력 변경으로 게이트 기록 무효화) → 재확인 실패 시 전이 거부, `draft` 유지(FM-1 방어).
- **격리 마커 뷰**(400KB 초과·물질화 실패·검역) → `v_promotion_queue`·게시 경로 배제(격리 이유 불문). 400KB 검증·격리 자체는 생산 시점(FDH-93) — publish는 라우팅 배제만(승격이 무변환 복사라 자를 수 없으므로 격리분은 애초에 안 옴).
- **soft-hide 후 재검증** → 재물질화·재승인 후 재게시(published 교체, 서빙 공백 없음).
- **정적 페이지·검색 사본 등 서빙 파생물 전파** → `[범위 밖 — 서빙 ARCH]`(decisions.md D-17 파생 🔴).
