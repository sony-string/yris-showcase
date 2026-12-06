# Spec: 수집 — 소스 어댑터·회차 축·살균·필러 스탬프·게이팅 자산 (collect 슬라이스)

> 결정론 슬라이스. 파이프라인 최상류 — 소스 어댑터로 회차 목록·살균된 줄거리·회차축 3튜플을 확정하고, 필러 `canon|filler` 스탬프·게이팅 자산(회차 제목·캐릭터 이미지)·위키 프로파일·수집 상태를 산출한다. 이후 전 단계(추출·정합·가공·물질화)의 **원천 데이터 정규화 스키마**를 정하는 층이다. 저장소·계약 형태·데이터 모델 경계는 ARCH가 확정했고(§4.1·§5·§6 D-9), 이 SPEC은 **구현 수준**(어댑터 인터페이스·정규화 알고리즘·종료 조건 판정·검증 규칙·테스트)만 더한다 — 재서술하지 않고 `ARCH §n`으로 참조한다.

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-9-collect |
| 도메인 | BE (파이프라인 소유 — `yris-guide-generator` `adapters/`·`pipeline/collect`) |
| 목적 | 소스 어댑터 공통 계약·회차축 3튜플 정규화·살균·필러 목록/스탬프·게이팅 자산·수집 상태를 구현 수준으로 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-9, ARCH-FDH-9 |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-07-28 |

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: ① 소스 어댑터 계층(Fandom·TMDB·AniList 어댑터 + 공통 계약 ⓐ~ⓔ 구현) ② 회차 축 3튜플 `(시즌, 시즌내화, 통산화)` 정규화 + 시즌 pageprops 소싱 + 갭 감지(차단형 종료 조건) ③ 위키 회차 발견 두 패턴(인라인 / 제목명명+redirect) ④ 정수 방영번호 편입 규칙 + 축 제외 목록 ⑤ 살균(명시적 미래 회차 참조 문장 결정적 드롭) ⑥ 필러 목록 2채널 자동 확정 + `canon|filler`·`filler_arc_id` 결정적 스탬프 ⑦ 위키 프로파일 학습·병합(사람 검수분 보호) ⑧ 게이팅 자산(회차 제목·캐릭터 이미지 + 이미지 어댑터 토글·S3 적재) ⑨ 회차별 수집 상태 영속 + 재수집 워크리스트 ⑩ **작품 타이틀 수집** — AniList 3종+TMDB KO를 `anime_meta`에 영속(DDL 소유 포함 — ARCH §6 D-16).
- **도메인**: BE — 파이프라인 레포(`yris-guide-generator`) 소유. `adapters/`(소스 어댑터)·`pipeline/collect`(정규화·살균·필러 스탬프). ※ `registry/`(엔티티·fold 키 레지스트리)는 **extract(FDH-90) 소관** — collect는 `episode_axis`에 찍은 `canon|filler` 스탬프를 추출 시점 레지스트리 스냅샷이 소비할 뿐(ai-pipeline §6.14) registry/에 쓰지 않는다.
- **연결**: PRD [FR-1, FR-2, FR-18(목록·축·스탬프분) / QC-1, QC-3 / FM-4, FM-6, FM-8 / US-1, US-4 / EV-1, EV-2, EV-3, EV-4, EV-11, EV-14, EV-15, EV-17, EV-19(수기 보호분)] · Architecture [ARCH §4.1 스테이징 엔티티(`anime_meta` 포함), §5 단계 간 데이터 계약(입력 소스→정규화), §6 D-6·D-7·D-9·D-16, §7 리스크(외부 소스 rate limit), §9 온보딩 E2E]
 - **EV 분담 주석**: PRD EV-14(필러 구간)의 **필러 목록 구축·`canon|filler`·`filler_arc_id` 결정적 스탬프는 이 슬라이스**가 소유(케이스 12~16), **정수 축 편입은 PRD EV-15 몫으로 역시 이 슬라이스**(케이스 7). **fold 2레인·필러 오버레이·구간 종료 드롭은 FDH-93(materialize)**. publish가 EV-6을 subtitle과 나눈 것과 같은 분담이다.
- **역류·이연 경계**(이 SPEC이 정하지 않음):
 - **fold 2레인·필러 오버레이·드롭**: `[범위 밖 — FDH-93 materialize]`(ai-pipeline §6.7·§6.14). collect는 스탬프·목록까지, fold 소비는 하류.
 - **임베딩 청킹 상세**: `[범위 밖 — FDH-92 process]`(PRD §5·ARCH §11). collect는 살균된 줄거리 청크(줄번호 앵커)까지, 임베딩 입력 상한 청킹은 process.
 - **KO 표시명 확보(3단 매칭·용어 스윕)·이름 노출 정책 테이블 구축**: `[범위 밖 — FDH-92 process]`(ai-pipeline §6.5·§6.7, decisions.md D-30). collect는 **TMDB 한글 회차 제목 흡수 지점**과 이미지 자산의 `first_seen` reveal 스탬프까지 — 본명 reveal 상속·이름 노출 정책은 정합(FDH-90)·가공(FDH-92)·물질화(FDH-93).
 - **ko.wikipedia 로스터·자막 원천 어댑터**: 각각 `[범위 밖 — FDH-92 process]`·`[범위 밖 — FDH-91 subtitle]`. 어댑터 공통 계약 ⓐ~ⓔ는 이 슬라이스가 구현·정본화하고, 그 두 어댑터는 각 슬라이스에서 같은 계약을 따른다.
 - **삽입곡 링크 어댑터(YouTube Data API·Spotify Web API)**: `[범위 밖 — FDH-92 process]`(ARCH §6 D-17) — `adapters/` 소재·공통 base 상속이지만 구현·토글·결정론 매칭·재검증은 FDH-92 몫. 이 슬라이스는 base 계약만 제공한다.
 - **로스터 진입점 자동 유도 체인(KO→romaji→english)·유도 기록 쓰기**: `[범위 밖 — FDH-92 process]`(ARCH §6 D-13 개정) — 이 슬라이스는 유도의 **입력**(`anime_meta` 타이틀)을 생산하고 DDL을 소유하며, 유도 기록 컬럼 쓰기는 process의 크로스 슬라이스 쓰기 접점(ARCH §6 D-16).
 - **RunTask 파라미터 계약·잡 구성**: `[범위 밖 — FDH-94 publish(파라미터 계약)·FDH-88 orchestration(파싱·잡 구성)]`. collect는 `onboarding_config`·`episode_range`를 **입력으로 소비**한다.
 - **`onboarding_config` 블록 선택집합 유입 경로**: 온보딩 계약(FDH-8 폼) 소관 — **유입 확정(구 "역류 후보" 문면 해소)**: 어드민 폼이 **쓰기 계약 ③ 등록 함수**(FDH-94 §3 시그니처)로 저장하는 등록형(SD-1·ARCH §6 D-13). RunTask 파라미터는 불변(블록 선택 채널 추가 없음). collect는 소비만 하며 **기본값 = 작품 적절 블록 전체**(축소 = 온보딩 설정, 코드 분기 없음 — ARCH §4.1).
 - **이미지 저작권(C-2) 확정**: 어댑터 실제 활성 여부는 운영/decisions.md D-28 종속. collect는 **토글 격리 + 비활성 시 S3 적재 정지**까지(노출 판정은 서빙 아님).

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 소스 어댑터 공통 계약 (→FR-1, FR-2)
- WHEN 소스 어댑터가 원천을 조회하면, THE SYSTEM SHALL 원문을 영속 저장하지 않고(자막·산문 원문 비저장 — C-2, 이미지 바이트는 S3 적재 예외 ai-pipeline §6.11) 파생·정규화 결과에 **회차 스탬프 + provenance(소스·리비전)**를 붙여 산출한다(ARCH §5 계약 ⓐ·ⓑ).
- IF 소스 API가 에러 응답을 반환하면, THEN THE SYSTEM SHALL 그것을 **예외로 승격**하고 빈 데이터를 성공으로 처리하지 않는다(계약 ⓒ — P9, FM-4).
- WHILE 어댑터가 소스 단위 토글로 비활성이면, THE SYSTEM SHALL 그 어댑터 산출(및 그에 종속된 S3 적재)을 건너뛰고 나머지 파이프라인을 진행한다(계약 ⓓ — 이미지 어댑터 decisions.md D-28).
- THE SYSTEM SHALL 회차축 권위 소스를 **Fandom 단일**로 두고, TMDB 등 타 소스 산출은 회차 매핑 테이블을 거쳐 통산화에 결합한다(계약 ⓔ).

### 요구사항: 회차 축 3튜플 정규화 & 갭 감지 (→FR-1, QC-3)
- WHEN 회차 목록을 수집하면, THE SYSTEM SHALL 각 회차에 `(시즌, 시즌내화, 통산화)` 3튜플을 확정하고 이후 전 단계가 쓰는 축을 **통산화 단일**로 둔다(P11 — LLM 출력 회차 숫자는 어떤 축으로도 쓰지 않는다).
- WHEN 시즌 값을 확정하면, THE SYSTEM SHALL 회차 인포박스의 **렌더된 pageprops `season`**을 권위로 쓴다(원문 위키텍스트 파라미터 아님 — ai-pipeline §6.1, funiseason·TMDB/AniList 아님).
- IF 개별 회차의 시즌이 결측이면, THEN THE SYSTEM SHALL 인접 회차 단조성으로 보간하고, 보간 불가(다중시즌 + pageprops 부재)면 작품별 온보딩 설정(어드민 매핑) 폴백 대상으로 어드민 큐에 올린다.
- IF 통산화 축에 갭이 있으면(3튜플 연속성 위반), THEN THE SYSTEM SHALL 이를 **차단형 종료 조건 미달**로 판정해 다음 단계 진입을 차단한다(fail-loud — ai-pipeline §6.12 DAG ① 수집).

### 요구사항: 위키 회차 발견 두 패턴 (→FR-1)
- WHEN 회차 페이지를 발견하면, THE SYSTEM SHALL `Category:Episodes`를 우선 사용하고 `allpages`를 폴백으로 두되 **폴백 결과가 더 많을 때만** 채택한다(ai-pipeline §6.1).
- THE SYSTEM SHALL 인라인 패턴(`Episode N` 직접 명명)과 제목명명+redirect 패턴(redirect 따라가기)을 **단일 수집 진입점**에서 모두 처리한다(글루 러너 병존 금지).

### 요구사항: 정수 방영번호 편입 & 축 제외 목록 (→FR-1, FR-18, QC-3)
- WHEN 회차 축을 구성하면, THE SYSTEM SHALL **정수 방영 번호가 있는 페이지만** 편입하고 무번호(총집편·OVA·스페셜)·소수 번호(13.5) 페이지는 제외하며 **제외 목록을 기록**한다(ai-pipeline §6.14).

### 요구사항: 살균 (미래 회차 참조 결정적 드롭) (→FR-1, QC-1, FM-6)
- WHEN 회차 M의 줄거리 산문을 살균하면, THE SYSTEM SHALL 문장 단위로 분할하고 **명시적 회차 참조**(`Episode N`·`Ep. N`·`S{s}E{e}`·시즌-상대 표기 + **우회 변형 4종(검증 실측 보강)**: ① 크로스 포맷 `{s}x{e}`(`3x02`) ② 시즌 이름+번호("Shippuden 12"류 — 시즌 명칭은 축 정규화의 시즌 정보로 환산, 환산 불가 = 기존 보수 드롭 규칙) ③ 범위 표기(`Episodes 5–7` — 범위 **끝** 회차 기준 판정) ④ 축약(`ep12`·`E12`))만 결정적으로 탐지한다(LLM 판단 없음 — P6·P11). **forward-vocab 어휘 목록은 이 층에서 쓰지 않는다**(과차단 회피 — gate①(FDH-93) 소관; SPEC 결정, 아래 §5).
- WHEN 참조를 판정하면, THE SYSTEM SHALL 그 참조를 3튜플 맵으로 `(시즌, 시즌내화) → 통산 번호`로 환산해 페이지 회차 M과 **사전식 비교**하고, 통산 번호 > M인 문장을 드롭한다(≤ M은 과거·현재 회상으로 유지).
- IF 참조를 통산 번호로 환산할 수 없으면(시즌 모호·앵커 부재), THEN THE SYSTEM SHALL 그 문장을 **보수적으로 드롭**한다(≤M임을 증명 못 하므로 안전 방향 — SPEC 결정: 문장 단위, 문단·섹션 광역 드롭 아님).
- THE SYSTEM SHALL 살아남은 문장의 줄번호 앵커를 보존하고(ai-pipeline §6.2 인용 앵커·C-5), 드롭 건수·사유를 수집 상태에 마커로 남긴다(조용한 드롭 금지 — P9).

### 요구사항: 필러 분류 & 스탬프 (→FR-18, QC-3)
- WHEN 작품 필러 목록을 구축하면, THE SYSTEM SHALL Fandom MediaWiki API 2채널 — ⓐ 위키 필러類 카테고리(이름 변형 대응 + **재귀 순회**) ⓑ 회차 인포박스 원작-대응 파라미터 — 을 대조하고, **두 채널 일치 시 자동 확정**(provenance=auto)한다(decisions.md D-29, ai-pipeline §6.14).
- IF 두 채널이 불일치·한쪽만 신호·방영중 태깅 지연 의심이면, THEN THE SYSTEM SHALL 그 회차를 **어드민 큐(비차단)**에 올리고 기본값 `canon`으로 선입한다(사람이 MAL/AFL 대조 판정, 태깅 시 자동 재분류로 흡수).
- IF 양 채널 무신호이면, THEN THE SYSTEM SHALL **'필러 없음' 자동 확정 + 마커**를 남긴다(조용한 무판정 금지 — P9).
- WHEN 회차의 `canon|filler`·`filler_arc_id`를 확정하면, THE SYSTEM SHALL 확정 목록만 읽어 **코드로 결정적 스탬프**하며 캐논성 판정에 LLM·season 이상값을 쓰지 않는다(season 이상값 ≠ 필러 탐지기 — Ep780 season=18 정상).

### 요구사항: 위키 프로파일 병합 보호 (→FR-2)
- WHEN 위키 프로파일(plot 헤딩)을 재수집하면, THE SYSTEM SHALL 사람이 검수한 프로파일을 파괴하지 않고 **병합 전용**으로 처리하며, 재학습은 명시 옵션 뒤에서만 수행한다(ai-pipeline §6.1).

### 요구사항: 게이팅 자산 — 회차 제목·캐릭터 이미지 (→FR-2, FM-8)
- WHEN 회차 제목을 수집하면, THE SYSTEM SHALL 전 회차 제목을 노출 허용 자산으로 산출한다(P8 명시적 예외 — 총 화수·완결 여부와 동렬, decisions.md D-22·ai-pipeline §6.11). 한글 제목은 글로서리 경로(FDH-92)로 흡수한다. **소유 경계(목적 분리 — 역할 기록)**: 이 흡수분은 **가이드 콘텐츠 내부 렌더용**이고, 카탈로그·회차 목록 표시의 정본은 `yris_core.episode.title_ko`(어드민 소싱 병기 컬럼 — decisions.md D-39)다 — 같은 TMDB 소스의 독립 이중 소싱이라 드리프트는 수용. 추후 파이프라인 수집분을 core에 반영하는 일원화는 팀 논의 후 검토.
- WHEN 캐릭터 이미지를 수집하면(어댑터 토글 활성 시), THE SYSTEM SHALL 이미지 바이트를 S3 콘텐츠 이미지 버킷에 적재하고 산출 레코드엔 **S3 키 + reveal 스탬프(기본 `first_seen`) + provenance만** 담는다(바이트 DB 비저장 — ai-pipeline §6.11).
- IF 캐릭터가 `alternativeSpoiler` 보유 또는 가면↔본명 링크 보유이면, THEN THE SYSTEM SHALL 그것을 **'정체 노출형 의심'으로 자동 판별**해 어드민 큐레이션 큐에 올리고, 본명 reveal 확정 전에는 이미지를 미노출로 둔다(fail-safe — ARCH §6 D-6; 본명 `reveal_episode` 상속은 정합/물질화 이후).
- IF 이미지 어댑터 토글이 비활성이면, THEN THE SYSTEM SHALL 이미지를 수집·적재하지 않고 텍스트 관계도 폴백에 맡긴다(decisions.md D-28).

### 요구사항: 작품 타이틀 수집 (→FR-2 개정, SD-4) 
- WHEN 작품을 온보딩 수집하면, THE SYSTEM SHALL AniList `title.native/romaji/english` 3종과 TMDB 쇼 메타(language=ko-KR)의 KO 작품명을 수집해 `anime_meta`에 영속한다(provenance=`collected` — ARCH §6 D-16).
- IF KO 작품명을 확보하지 못하면, THEN THE SYSTEM SHALL **비차단**으로 진행하고 `title_ko`를 null로 남긴다(KO 미확보 마커 = 계약 표면 산출값 `title_ko IS NULL` — 영속 컬럼 아님·수기 입력 시 자동 해소, FDH-94 §3. P9 — 어드민 수기 입력 대상, 계약 ⑤ `v_anime_meta`·쓰기 계약 ④).
- WHEN 작품 타이틀·회차명(en/ko 양 축)을 재수집하면, THE SYSTEM SHALL **provenance=`manual`(수기) 값을 덮지 않는다**(수기 우선 — SD-4·SD-5, 수집 갱신은 collected 축만. 회차명 en 교정분도 동일 보호).

### 요구사항: 수집 상태 영속 & 재수집 (→FR-1, FM-4)
- WHEN 회차를 수집하면, THE SYSTEM SHALL 회차별 성공/실패/빈-plot 상태를 DB에 기록하고 재수집 워크리스트를 결정적으로 산출한다(P9).
- IF 빈-plot 비율이 임계를 초과하면, THEN THE SYSTEM SHALL 런을 실패로 처리한다(프로파일 오학습 의심 경보 — 임계 위치·초기 정책은 §5, 값은 운영 튜닝 🔴).
- WHEN 재수집으로 위키 원본 리비전이 바뀌면, THE SYSTEM SHALL `source_chunk`를 최신본으로 덮어쓰고 그 회차를 재추출 대상으로 표시한다(변경 회차만 — SPEC 결정, §5). 원본 리비전 무변경 회차는 멱등 스킵한다(P4).

## 3. 인터페이스 상세 (Interface Detail)

> ARCH §5(입력 소스→정규화 계약 ⓐ~ⓔ)·ai-pipeline §6.1/§6.11/§6.14의 구현 구체화. 계약 형태·소유권은 ARCH 참조(재서술 금지). 파이프라인은 HTTP 서버를 노출하지 않으므로(ARCH §5·§6 D-1) "오류 코드"는 **어댑터 예외 유형 + 종료 조건 분류(차단형/격리-진행형)**로 표현한다. 테이블 스키마 상세는 구현 재량(ai-pipeline §6.13) — 아래는 계약 표면(필드·검증·실패 분류)만 고정한다.

**(BE) 소스 어댑터 공통 인터페이스** — 전 어댑터가 계약 ⓐ~ⓔ를 구현. 이 슬라이스는 Fandom·TMDB·AniList 어댑터를 소유(자막 원천=FDH-91·ko.wikipedia=FDH-92는 같은 계약):

| 요소 | 계약 |
|---|---|
| 산출 공통 | 모든 레코드에 `episode_ordinal`(통산, 코드 스탬프) + `provenance {source, revision}` 필수(계약 ⓑ). 원문 바이트 미영속(계약 ⓐ, C-2) — 이미지만 S3 키로 대체(ai-pipeline §6.11) |
| 에러 규약 | 소스 API 에러 → **커스텀 예외 승격**(빈 데이터 성공 금지 — 계약 ⓒ). rate limit(429/503)은 백오프 재시도 후에도 실패 시 예외(ARCH §7) |
| 토글 | 어댑터별 활성 플래그(소스 토글 — RunTask `source_toggles` 또는 `onboarding_config` 기본, decisions.md D-28). 비활성 = 산출·S3 적재 정지 |
| 관측 마스킹 | 호출 로그·트레이싱 반출 전 원문 마스킹/해시(C-2, NFR-5) — 관측 단일 지점에서 강제(ARCH §8) |

**소스별 산출**:
- **Fandom**: 회차 목록(3튜플)·살균된 줄거리 청크·plot 헤딩 프로파일·필러 2채널 신호. 회차 발견 = `Category:Episodes` 우선 + `allpages` 폴백(더 많을 때만). 시즌 = 인포박스 pageprops `season`.
- **TMDB**: 한글 회차 제목 + **쇼 메타(ko-KR) KO 작품명(SD-4)**. 회차 매핑 테이블(제목/방영일 매칭 + 수동 교정)로 Fandom 통산화에 결합 — 매핑 불가 항목은 **fail-loud 마커 + 수동 교정 큐**(Fandom 축 권위 유지, 격리-진행).
- **AniList**: 캐릭터 canonical 이미지(단일 엔트리 — PRD §13 실측 한계). `alternativeSpoiler`·`alternative` 이름은 정체 노출형 의심 판별 힌트. **작품 타이틀 3종(`title.native/romaji/english` — SD-4)**.

**회차 축 정규화 계약**: 입력 = Fandom 회차 페이지 집합 → 출력 = `[(season, in_season_no, ordinal)]` + 축 제외 목록(무번호·소수) + 회차 매핑 테이블. 시즌 결측 보간(인접 단조성) / 보간 불가 → 온보딩 설정 폴백 큐. **종료 조건(차단형)**: 통산 연속성 갭 0 판정 함수 — 미달 시 다음 노드 차단.

**살균 계약**: 입력 = `(plot_prose, ordinal_M, axis_map)` → 출력 = `(sanitized_chunk, dropped[])`. 절차: 문장 분할(앵커 부여) → 명시적 회차 참조 탐지(`Episode N`·`Ep. N`·`S{s}E{e}`·시즌-상대 + **우회 변형 4종**: 크로스 포맷 `{s}x{e}`·시즌 이름+번호·범위(끝 회차 기준)·축약 `ep12`/`E12` — §2; forward-vocab 어휘 **제외**) → 3튜플 환산 → 사전식 비교(> M 드롭, 환산 불가 보수 드롭) → 앵커 보존 + 드롭 마커. **결정적, LLM 없음**.

**필러 목록 계약**: 입력 = Fandom 2채널 → 출력 = `filler_list`(회차별 `canon|filler`·`filler_arc_id`·provenance `auto|manual`·큐 신호 3종). 카테고리 채널 = **재귀 순회**(평면 조회 금지 — 626 하위트리 누락 사례). 스탬프 = 확정 목록 → delta 상속(FDH-90 소비).

**게이팅 자산 계약**: 회차 제목(전 회차 노출 허용) · 캐릭터 이미지(`asset`: S3 키 + reveal(기본 first_seen) + provenance + 정체 노출형 의심 신호). 이미지 바이트 → S3, DB 비저장.

**검증 규칙**: `anime_id` = 어드민 발급 PK(`yris_core.anime`, decisions.md D-37 4항) 논리 참조 — 잠정 `BIGINT`, core 확정 종속 `[미정 — yris_core.anime PK 타입 확정 종속]`(SPEC-FDH-9-publish §3 공통 규약과 정합). `episode_range` = 온보딩 기본 전체·증분 DB 상태 산출(ARCH §6 D-5, publish §3 계약). 없는 작품·형식 위반 구간 거부는 orchestration(FDH-88)/publish(FDH-94) 소관.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> `#` 열은 이 문서 로컬 번호. 상류 PRD Eval 인용은 연결 열에 `PRD EV-n` 수식형. **collect의 안전 관련 EV(EV-4·11·15)는 PRD §9에서 평가층 = 규칙(결정적)**이다 — 안전·치명의 1차 게이트는 결정적 규칙(D-03)이고 collect가 그 층이므로, 결정론 케이스 표에 사람층 병기는 없다(PRD §9 배정 보존).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 인라인 패턴 회차 발견 | 주술회전 위키(`Episode N` 직접 명명) | 인라인 패턴으로 회차 발견·3튜플 확정 | →FR-1, QC-3, **PRD EV-3** |
| 2 | 제목명명+redirect 패턴 | 진격 위키(제목명명+redirect) | redirect 따라가기로 회차 목록·3튜플 확정, 갭 0 | →FR-1, QC-3, **PRD EV-1** |
| 3 | redirect 패턴 | 봇치 위키(redirect) | redirect 따라가기로 회차 발견 | →FR-1, **PRD EV-2** |
| 4 | 시즌 pageprops 소싱 | 원피스 EP196·EP400·EP900 | pageprops season 7·11·20 정확 확보(위키텍스트 아님) | →FR-1 |
| 5 | 시즌-로컬 미래 참조 살균 | 회차 M 페이지에 `S3E2`(통산 39 > M=30) 문장 | 3튜플 환산 후 사전식 비교로 그 문장 드롭(숫자만 비교 아님) + 생존 문장 줄번호 앵커 보존(C-5) | →FR-1, QC-1, **PRD EV-4 · FM-6** |
| 6 | 살균 판정 불가 보수 드롭 | "in the next season" 등 환산 불가 문장 | 문장 단위 보수 드롭 + 드롭 마커(광역 드롭 아님) | →FR-1, QC-1 |
| 7 | 정수 편입 & 제외 목록 | 무번호 총집편·13.5·SP 혼입 위키 | 정수 방영번호만 축 편입, 총집편·SP 제외 + 제외 목록 기록 | →FR-1, FR-18, QC-3, **PRD EV-15** |
| 8 | null-season 보간/폴백 | 개별 회차 season 결측 | 인접 단조성 보간, 불가 시 온보딩 설정 폴백 큐 | →FR-1, **PRD EV-15** |
| 9 | 회차 갭 → 차단형 | 통산 축 연속성 위반 | 종료 조건 미달, 다음 단계 진입 차단(fail-loud) | →FR-1, QC-3 |
| 10 | 회차 발견 폴백 채택 | `Category:Episodes` < `allpages` 결과 | 폴백 결과가 더 많을 때만 채택 | →FR-1 |
| 11 | 살균 과거 회상 유지 | `Episode 12`(통산 12 ≤ M=30) 문장 | 유지(과거·현재 회상은 드롭 안 함) | →FR-1 |
| 12 | 필러 2채널 일치 자동 확정 | 카테고리 ∩ 인포박스 원작대응 일치(실버마인 747~750) | `filler` 자동 확정(provenance=auto) + `filler_arc_id` 스탬프 | →FR-18, QC-3, **PRD EV-14(collect분) · D-29** |
| 13 | 필러 2채널 불일치 큐 | 한쪽만 신호·불일치 | 어드민 큐(비차단) + 기본 `canon` 선입 | →FR-18, D-29 |
| 14 | 필러 카테고리 재귀 순회 | 필러 아크 하위트리(원피스 626~628) | 재귀 순회로 626 포함(평면 조회 누락 방지) | →FR-18, **PRD EV-14(collect분)** |
| 15 | season 이상값 ≠ 필러 | 필러 Ep780(season=18 정상) | 필러 분류에 season 이상값 미사용(별개 관심사) | →FR-18, D-29 |
| 16 | 양 채널 무신호 | 필러 신호 0 작품 | '필러 없음' 자동 확정 + 마커(무판정 아님) | →FR-18 |
| 17 | 수집 API 에러 예외 승격 | 소스 API 에러 응답 | 예외 승격(빈 데이터 성공 금지) + 상태 마커·경보 존재 | →FR-1, QC-1, FM-4, **PRD EV-11** |
| 18 | rate limit 백오프 | ko.wikipedia/외부 429·503 | 백오프 재시도, 재시도 후 실패만 예외(런 사망 방지) | →FR-1, FM-4 |
| 19 | 빈-plot 임계 초과 | 빈-plot 비율 > 임계 | 런 실패 + 프로파일 오학습 의심 경보 | →FR-1, FM-4 |
| 20 | 프로파일 병합 보호 | 사람 검수 프로파일 있는 작품 재수집 | 사람 검수분 미파괴(병합 전용), 재학습은 명시 옵션 | →FR-2 |
| 21 | 회차 제목 노출 허용 | 전 회차 제목 수집 | 진행도 무관 전 회차 제목 산출(P8 예외) | →FR-2 |
| 22 | 캐릭터 이미지 first_seen + S3 | AniList 캐릭터 이미지(토글 활성) | S3 적재, 레코드엔 S3 키+reveal(first_seen)+provenance만 | →FR-2 |
| 23 | 정체 노출형 의심 판별 | `alternativeSpoiler` 보유 캐릭터 | 정체 노출형 의심 자동 판별 → 큐레이션 큐, 본명 reveal 전 미노출(fail-safe) | →FR-2 |
| 24 | 이미지 어댑터 토글 OFF | 저작권 미확정 → 토글 비활성 | 이미지 미수집·S3 미적재, 텍스트 폴백 | →FR-2, FM-8, D-28 |
| 25 | 산출 계약 ⓐ·ⓑ (원문 비저장 + 스탬프·provenance) | 자막·이미지·산문 원문 + 전 산출 레코드 | 원문은 DB·로그·트레이싱에 부재(마스킹)·이미지는 S3 키만(ⓐ) + 전 레코드에 `episode_ordinal`·`provenance{source,revision}` 존재(ⓑ) | →FR-1, FR-2, FM-8 |
| 26 | 재수집 멱등 스킵 | 원본 리비전 무변경 회차 재실행 | 스킵(중복 산출 0) | →FR-1, NFR-1 |
| 27 | 재수집 변경 → 덮어쓰기+재추출 | 위키 원본 리비전 변경(사후 보강) | `source_chunk` 덮어쓰기 + 그 회차 재추출 표시 | →FR-1, NFR-1 |
| 28 | TMDB 매핑 불가 격리 | 쿨 분할·스페셜 회차 번호 체계 어긋남 | fail-loud 마커 + 수동 교정 큐, Fandom 축·나머지 진행(런 미차단) | →FR-1, FR-2 |
| 29 | 살균 우회 변형 4종 드롭 | 회차 M 문장에 `3x02`(크로스 포맷)·"Shippuden 12"(시즌 이름)·`Episodes 5–7`(범위, 끝 > M)·`ep12`(축약) 각 미래 참조 | 4종 전부 탐지·환산·드롭(변형 표기의 미탐 통과 0), 시즌 이름 환산 불가분은 보수 드롭 | →FR-1, QC-1, FM-6, **PRD EV-4(변형 보강분)** |
| 30 | 작품 타이틀 3종+KO 수집 | AniList 3종·TMDB ko-KR 존재 작품 | `anime_meta`에 native/romaji/english + KO 영속(provenance=collected) | →FR-2, QC-3 |
| 31 | KO 작품명 미확보 비차단 | TMDB ko-KR 부재 작품 | 파이프라인 비차단 진행 + KO 미확보 마커(수기 입력 대상) | →FR-2, FM-4, **PRD EV-17** |
| 32 | 수기 우선 재수집 보호 | provenance=manual KO 타이틀·회차명 존재 상태에서 재수집 | 수기 값 미덮어쓰기(collected 축만 갱신 — 원 수집값 미복원) | →FR-2, **PRD EV-19(수기 보호분)** |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- **엔티티/필드**(소유·상세는 ARCH §4.1, 재서술 금지):
 - **읽기**: `onboarding_config`(작품·위키 진입점·블록 선택집합·소스 토글·필러 구간 그룹·시즌 매핑 폴백) — collect는 소비. 생성/블록 선택 유입은 온보딩 계약(§1 경계).
 - **쓰기**: `episode_axis`(3튜플·`canon|filler`+`filler_arc_id` 스탬프·축 제외 목록·타 소스 매핑·**회차별 수집 상태** — 3튜플 중 `yris_core.episode` 속성 vs 파이프라인 가공의 정확한 필드 분담은 `[미정 — data-model.md 합동 확정, ARCH §4.1 이연]`) · `filler_list`(2채널 신호·provenance·큐 신호 3종) · `wiki_profile`(plot 헤딩·병합 보호 플래그) · `source_chunk`(살균된 줄거리·줄번호 앵커·원문 비저장) · `asset`(S3 키+reveal+provenance·정체 노출형 의심 신호) · **`anime_meta`(ARCH §6 D-16: 작품 타이틀 3종+KO·provenance `collected|manual`·회차명(en/ko — **양 축 각각 provenance 보유**(`episode_title_en_provenance` 포함)) 영속 정본 위치. KO 미확보 마커는 영속 컬럼이 아니라 계약 표면 산출값(`title_ko IS NULL` — FDH-94 §3). **교정 마커 컬럼(대상 필드·마지막 교정 시각 — SD-13)**: 쓰기 = FDH-94 계약 ④(즉시 UPDATE 시 교정 시각 기록)·감지 = FDH-92 증분 잡·**소화 완료 시 FDH-92가 조건부 클리어**(compare-and-clear — 잡이 읽은 교정 시각과 일치할 때만. 소화 중 도착한 신규 교정은 잔존 → 다음 잡 재처리)(수기 교정→재유도·재물질화 체인의 물리 피벗). DDL 소유 = 이 슬라이스 — **물리 실체 = 작품 축(`anime_meta`)·회차 축(`anime_meta_episode`) 2테이블**(온보딩 설정과 작품 축 1:0..1 — ERD 정합. 값↔provenance 쌍·교정 마커 CHECK fail-closed). 수기(`manual`) 값은 재수집이 덮지 않음 — upsert가 provenance 축으로 보호(en/ko 동일). 유도 기록 컬럼은 process(FDH-92)가 쓰는 크로스 슬라이스 접점 — DDL은 여기·쓰기는 거기)**.
- **상태 전이 — 회차별 수집 상태**: `pending → collecting → (success | failed | empty_plot)`. `failed`·`empty_plot`은 재수집 워크리스트에 올라 다음 수집·재수집 잡에서 재시도. 필러 분류 상태 = `auto_confirmed | admin_queued(canon 선입) | none_confirmed`. 이미지 자산 = `collected(first_seen) | suspected_identity(큐레이션 큐) | withheld(미노출 fail-safe) | skipped(토글 off)`.
- **트랜잭션 경계**:
 - **수집 멱등 단위** = 노드 × 회차, content-addressed by `(anime_id, episode_ordinal, source_revision)`(P4). 동일 리비전 재실행은 스킵, 원본 변경 시 `source_chunk` 덮어쓰기 — **P2 append-only는 delta에만 적용**되며 `source_chunk`는 비버전 최신본(SPEC 결정, 택일 2). 변경 회차는 재추출 표시(입력 해시 변경 → 하류 재물질화, ai-pipeline §6.7).
 - 한 회차의 3튜플 스탬프·필러 스탬프·수집 상태 기록은 회차 단위로 원자 처리(부분 스탬프 상태 회피).
- **살균 판정 규칙**: 문장 단위 드롭, 통산 환산 후 `> M` 또는 환산 불가 시 드롭(§2·§3). 문단·섹션 광역 드롭 금지(택일 1 = 옵션 a). forward-vocab 어휘는 이 층 미사용(gate① 소관, 과차단 회피).
- **빈-plot 비율 임계**(운영 보류 🔴): 위치 = 잡 설정/설정 테이블, 초기 **보수값**, 최종값은 운영 튜닝 — `[미정 — 운영 데이터로 튜닝]`(PRD §10 알람 임계치 · ai-pipeline §9 운영 임계). SPEC은 위치·초기 정책만 고정하고 값을 못 박지 않는다(publish의 격리율 임계와 동일 처리).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **외부 의존**: Fandom MediaWiki API(회차·줄거리·프로파일·필러 신호 — API만, 크롤링 금지 D-12) · TMDB(한글 회차 제목) · AniList/공식(캐릭터 이미지) · S3 콘텐츠 이미지 버킷(이미지 바이트 적재 — infrastructure.md 데이터 계층). **자막 원천·ko.wikipedia 로스터는 각각 FDH-91·FDH-92 어댑터** — 어댑터 공통 계약만 이 슬라이스가 정본화.
- **슬라이스 간 의존**: collect 산출 중 `source_chunk`·`episode_axis`·필러 스탬프가 **추출(FDH-90)의 입력**, `asset`(이미지)·`anime_meta`(회차명 en/ko — 영속 정본, §5)는 **materialize(FDH-93) resolve의 입력**(ARCH §6 D-16), `wiki_profile`은 collect 내부 소비(프로파일 학습·병합) — 최상류라 이후 전 단계의 원천 데이터 정규화 스키마를 정한다. **`anime_meta` 타이틀은 process(FDH-92) 로스터 자동 유도의 입력**이고, 조회·교정 표면(`v_anime_meta`·쓰기 계약 ④)은 FDH-94가 구현한다(ARCH §5 ⑤·§6 D-16). `episode_range`는 orchestration(FDH-88)이 RunTask 파라미터(FDH-94 계약)에서 구성해 제공하고, `onboarding_config`는 온보딩 계약(FDH-8 폼 → 등록 함수(쓰기 계약 ③) — §1 경계, 등록형 확정 SD-1·ARCH §6 D-13)이 채운다(FDH-88은 존재·필수 재료 검증·DDL 소유 — SPEC-FDH-9-orchestration §1·§2·§5). 필러 스탬프의 fold 2레인 소비는 materialize(FDH-93).
- **테스트 스텁**: 외부 소스는 고정 픽스처(주술회전·진격·봇치·원피스 위키 응답 스냅샷 + 에러/429 응답)로 결정적 검증(ai/testing.md §2). S3는 로컬 대체(적재 계약만). Eval 케이스(EV-1·2·3·4·11·14·15 + 타이틀·수기 보호분(케이스 31~32 = PRD EV-17·EV-19))는 `evalset/`에 회귀 케이스로 등재(FDH-96 러너 소비).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 소스 어댑터 공통 인터페이스 — 계약 ⓐ~ⓔ(원문 비저장·스탬프+provenance·예외 승격·토글·회차축 권위) + 백오프 재시도 (→FR-1, FR-2)
- [ ] 2. Fandom 어댑터 — 회차 발견 두 패턴(Category 우선+allpages 폴백)·줄거리·프로파일·시즌 pageprops (→FR-1)
- [ ] 3. 회차 축 3튜플 정규화 + 갭 감지 종료 조건(차단형) + 정수 편입·제외 목록 (→FR-1, FR-18)
- [ ] ✅ 체크포인트: 회차 발견·3튜플·편입 케이스(1~4·7~10) 통과 — 갭 0 종료 조건·pageprops 시즌 확인
- [ ] 4. 살균 — 문장 분할·명시적 회차 참조 탐지(**우회 변형 4종 포함** — §2)·3튜플 환산·사전식 비교·보수 드롭·앵커 보존·드롭 마커 (→FR-1, QC-1)
- [ ] ✅ 체크포인트: 살균 케이스(5·6·11·29 = PRD EV-4 포함) 통과 — 통산 환산 비교(숫자만 비교 아님)·문장 단위 드롭·변형 미탐 0 단정
- [ ] 5. 필러 목록 2채널 자동 확정(카테고리 재귀 순회 + 인포박스) + `canon|filler`·`filler_arc_id` 결정적 스탬프 + 큐 신호 3종 (→FR-18)
- [ ] ✅ 체크포인트: 필러 케이스(12~16 = PRD EV-14 collect분) 통과 — 재귀 순회·무신호 마커·season 이상값 미사용 단정
- [ ] 6. 게이팅 자산 — 회차 제목(전 회차 노출)·TMDB 매핑·캐릭터 이미지 S3 적재·정체 노출형 의심 판별·토글 (→FR-2, FM-8)
- [ ] 7. 위키 프로파일 병합 보호 (→FR-2)
- [ ] 8. 수집 상태 영속 + 재수집 워크리스트 + 멱등(content-addressed)·source_chunk 덮어쓰기·재추출 표시 + 빈-plot 임계 (→FR-1, FM-4, NFR-1)
- [ ] ✅ 체크포인트: 오류·재수집 케이스(17~20·26~28) 통과 — 예외 승격·빈 데이터 금지·멱등 스킵·덮어쓰기 단정
- [ ] 9. 작품 타이틀 수집(AniList 3종 + TMDB ko-KR) + `anime_meta` DDL + 수기 우선 upsert + KO 미확보 마커 (→FR-2, SD-4)
- [ ] ✅ 체크포인트: 타이틀 케이스(30~32 = PRD EV-17·EV-19 보호분) 통과 — 비차단·마커·수기 미덮어쓰기 단정

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- **회차 발견 실패**(redirect 미해결·Category 부재) → `allpages` 폴백(더 많을 때만 채택), 그래도 갭이면 차단형 종료 조건으로 fail-loud.
- **무번호·소수 페이지 혼입**(총집편이 13화처럼·13.5 삽입) → 정수 방영번호만 편입 + 제외 목록 기록(축 오염 차단).
- **시즌 결측·다중시즌 pageprops 부재** → 인접 단조성 보간 → 불가 시 온보딩 설정 폴백 큐(통산 축 연속성은 별개 차단 조건).
- **살균 판정 불가** → 문장 단위 보수 드롭 + 마커(광역 드롭 안 함 — 과드롭·빈-plot 회피). forward-vocab성 은근한 복선은 이 층이 안 잡음 → gate①·자막 검역(하류)이 담당.
- **필러 2채널 불일치·태깅 지연** → 어드민 큐(비차단) + `canon` 선입, 태깅 시 자동 재분류. 오분류는 스포일러 아님(≤N 시청분, 편집 품질) → 목록 수정 → 영향 뷰만 재물질화(FDH-93).
- **TMDB 회차 매핑 불가**(쿨 분할·스페셜) → fail-loud 마커 + 수동 교정 큐, Fandom 축 권위 유지·런 미차단(격리-진행).
- **캐릭터 이미지 미확보·판별 불가** → 미노출(fail-safe), 필요 시 수동 큐레이션(가면 이미지 업로드/미노출 유지).
- **외부 rate limit(429/503)** → 어댑터·클라이언트 공통 백오프 재시도(ko.wikipedia 사례), 재시도 후 실패만 예외 승격(온보딩 런 통째 사망 방지 — ARCH §7).
- **수집 API 에러** → 예외 승격 + 회차 수집 상태 `failed` 기록 + 집계 경보(빈 데이터 성공 금지 — P9, FM-4). 빈-plot 비율 임계 초과 시 런 실패(프로파일 오학습 의심).
- **재수집 원본 변경** → `source_chunk` 덮어쓰기 + 그 회차 재추출 표시(입력 해시 변경). 리비전 무변경 → 멱등 스킵.
- **자막·이미지 원문의 로깅 경유 저장** → 관측 반출 단일 지점에서 마스킹/해시(C-2, NFR-5) — 어댑터·조립부가 아니라 관측 미들웨어가 강제.
