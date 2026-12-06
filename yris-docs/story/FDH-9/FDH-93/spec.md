# AI Spec: 물질화 — fold 2레인·조립·gate·localize·payload 프로젝션 (materialize 슬라이스)

> AI 슬라이스. ⑤ 물질화 — 각 (작품×N×언어×블록)을 **fold(2레인)→관련도→resolve→gate①→localize→gate②→semantic**으로 조립해 완성 뷰를 만들고, **FE view 계약(`contracts/fe-view/`)으로 프로젝션**해 게시 대상(`materialized_view`)을 산출한다. **입력 해시**로 재물질화 대상을 판별하고, 실패 뷰는 draft로 남긴다(폴백 미게시). fold는 **캐논 베이스 + 필러 오버레이 2레인**. 스파인의 마루 — 상류(collect·extract·process·subtitle) 산출을 전부 소비해 publish(FDH-94)가 승격할 뷰를 만든다. 계약·저장소·모델은 상류가 확정했고, 이 SPEC은 구현 수준(조립 규칙·검증·Eval셋·재물질화 판별·상태)만 더한다 — 재서술하지 않고 참조한다.

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-9-materialize |
| 도메인 | AI · 파이프라인 (`yris-guide-generator` `pipeline/`(물질화)·`gates/`·`llm/`·`contracts/`) |
| 목적 | 물질화 조립·gate·localize·FE view 프로젝션·입력 해시 재물질화 판별을 구현 수준으로 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-9, ARCH-FDH-9 |
| 후행 | CodeGen + `ai/`(프롬프트 텍스트·evalset) |
| 상태 | Approved |
| 최종 수정일 | 2026-07-28 |

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: ⑤ 물질화 — 각 (작품×경계 N×언어×블록)에 대해 **fold(캐논 베이스+필러 오버레이 2레인)→관련도→resolve→gate①→localize→gate②→semantic(자문)** 조립 → **FE view 계약(`contracts/fe-view/`·domain §2)으로 프로젝션**한 완성 뷰(`materialized_view`) 산출. **입력 해시**(렌더 영향 전 입력) 기반 재물질화 2단계 판별. **번역·조립 실패 뷰 draft 유지 + 폴백 미게시**(P9). **위험 신호 6종 스탬프**(fold 시점 집계). payload **P8(진단 부재)·400KB·4튜플**. 지원 언어 en+ko. 상태 전이는 draft 산출까지(validated 이후는 publish 소관).
- **연결**: PRD [§5 I/O · §6-b(localize·요약) 프롬프트 · §7 QC-1·QC-2·QC-3(능력 3열)·QC-4·QC-6 · §8 FM-1·FM-4·FM-7·FM-9 · §9 EV-5·EV-10·EV-14·EV-16·EV-21 · FR-10, FR-11, FR-18, FR-19(`youtubeLink`·`spotifyLink` 값·fallback 분담)] · Architecture [§3 AI 도메인 · §4.1 `materialized_view`·`song_link` · §4.3 뷰 상태 전이 · §4.4 게시본 논리 계약 · §5 인터페이스 계약·실행 관측 집계 계약·**payload 스키마 개정 2종** · §6 D-3·D-15 ①(격리율 분모)·D-17 ⑤(fallback 프로젝션) · §10 품질 인프라 · §11] · Context [`ai-pipeline.md` §6.7(물질화·게시)·§6.14(fold 2레인) · `conventions.md` §4·§5 · `evaluation.md` · `domain.md` §0·§2(FE view 계약) · `decisions.md` D-19·D-20·D-22·D-26·D-27·D-29·D-41 · `contracts/fe-view/`]
 - **EV 분담 주석**: PRD EV-5(가면↔본명 N<reveal)의 **resolve분**(reveal ≤ N 최신 표시명·본명 미노출)은 이 슬라이스 — 정합분(하향 제외·링크)은 extract. PRD EV-10(입력 해시 변경 뷰만 재물질화)의 **판별분**은 이 슬라이스 — 재개 권위(FR-15)는 orchestration. PRD EV-14(필러 구간)의 **fold 2레인·오버레이·구간 종료 드롭분**은 이 슬라이스 — 스탬프·목록은 collect. ※EV-12(승인 승계)는 publish(FDH-94) 소관 — materialize는 재물질화 뷰 산출만.
- **역류·이연 경계**(이 SPEC이 정하지 않음):
 - **뷰 상태 전이 draft→validated 이후**(검역 해제·승인·승격·승계 판정): `[범위 밖 — FDH-94 publish]`(ARCH §4.3·§5). materialize는 **draft/격리 산출 + 위험 신호 6종 스탬프**까지.
 - **이름 노출 정책·글로서리 표기·요약·임베딩**: `[범위 밖 — FDH-92 process]` 산출을 gate①·localize·relevance 입력으로 **소비**만.
 - **관련도(relevance) 공용 결정적 모듈**은 **이 슬라이스가 정의**하고, process(FDH-92) 블록요약이 동일 호출로 재현한다(순환 의존 제거 — ai-pipeline §6.7).
 - **재개(resume)·잡 오케스트레이션**: `[범위 밖 — FDH-88 orchestration]`(NFR-1·2). materialize는 멱등 단위·입력 해시까지.
 - **뷰층 하네스 심판**(채점 기준·루브릭·골든셋): `[범위 밖 — FDH-95 harness]` — **materialize가 게시 전 심판↔자기 도구(localize 번역기·블록요약 compaction) 교대 호출을 지휘**한다(재시도 상한 K_view = 잡 설정 · 정지 어휘 `pass`·`k_reached`·`no_progress` — SPEC-FDH-9-harness §3 확정, 등재 2026-07-20). 상한 도달 시 needs-human 신호. 심판 자체는 FDH-95 순수 채점 함수·판정 영속은 이 슬라이스(기록 헬퍼 사용).
 - **FE view 스키마 원문·번역/semantic 프롬프트 원문·evalset**: `[범위 밖 — `contracts/fe-view/`(정본) + ai/ 레포]`. materialize는 프로젝션·검증까지.
 - **게시본 물리 키·GSI**: `[범위 밖 — FDH-7 ARCH 합동]`(ARCH §4.4·decisions.md D-19 🔴). materialize는 논리 계약(§4.4) 준수까지.
 - **삽입곡 링크 수집·매칭·재검증·명령 소화**: `[범위 밖 — FDH-92 process]`(ARCH §6 D-17). materialize는 `song_link` **상태를 소비**해 `youtubeLink`·`spotifyLink` 값(승인 URL 또는 fallback URL)을 프로젝션하는 것까지. 검수 표면은 `[범위 밖 — FDH-94 publish]`.

## 2. 허용 범위 & 실패 정의 (Acceptance Band & Failure Modes)

- **허용**(→QC):
 - **fold**: `max_episode_touched ≤ N` 캐논 delta만 키별 최신으로 접음(스포일러 1차 권위 P1) + N∈필러 구간일 때만 그 구간 필러 delta(≤N)를 **별도 오버레이 레인**(배지·구간 종료 시 드롭). 필러 delta가 캐논 키 상태를 덮지 않음(오염 0). **'채점 미완 격리' 마커 delta는 fold 제외**(무검사 통과 = fail-open 차단 — SPEC-FDH-9-subtitle §6, §3). (→QC-1)
 - **gate①·②·resolve**: 결정적(회차>N·forward-vocab·이름 노출 정책·표기 일관성·미래 이름 부분문자열). resolve = `entity_id → reveal ≤ N` 최신, 가면↔본명 미래 본명 미노출. (→QC-1·QC-4)
 - **payload**: FE view 계약(`contracts/fe-view/`) 준수 · **reasoning·provenance·coverage·내부 슬러그 부재**(P8 — delta 진단은 view에 없음) · 400KB · 4튜플 정규화.
 - **semantic**: 의미 누수 LLM 검수 = **자문(기록만)** — 게시를 막지 않는다(gate가 권위 P6).
- **불합격**(→FM):
 - **FM-1 스포일러 누출(치명)**: 회차>N delta·미래 이름·**미래 이미지(정체노출)**·forward-vocab·오염된 필러 상태가 뷰에 노출 / gate 우회.
 - **FM-4 조용한 실패**: 번역 실패가 clean으로 게시·영구 캐시 / 폴백이 정상으로 게시되는 경로.
 - **FM-7 스테일 뷰**: 렌더 영향 입력이 입력 해시 밖에 있어 낡은 뷰가 조용히 지속.
- **판정 주체**: **규칙(결정적)** — fold(≤N·2레인·채점-미완 격리 delta 제외)·gate①·②·resolve·입력 해시·4튜플·400KB·FE view 스키마 준수·필러 오염 0 · **상(사람)** — gate 누출 신규 실패·resolve 본명 노출(**안전·치명 C-1·C-5 자동 상층·waiver 불가** — evaluation.md §1·§3) · **중(LLM judge)** = semantic 자문(기록만, 비차단 — §5). 편집 품질 심판은 하네스 뷰층(FDH-95).

## 3. I/O 계약 & 프롬프트 명세 (I/O & Prompt Spec)

> ARCH §5·§4.4·ai-pipeline §6.7·§6.14의 구현 구체화. 계약 형태는 참조(재서술 금지). 프롬프트·FE view 스키마 원문은 ai/·`contracts/fe-view/`.

- **물질화 파이프라인** (각 (작품×N×언어×블록)):
 - **fold(2레인)**: 캐논 베이스 = `max_episode_touched ≤ N` 캐논 delta 키별 최신(P1) — **'채점 미완 격리' 마커 delta는 fold 제외**(score 채점 실패분의 무검사 통과 차단, 재채점 성공 시 마커 해제로 복귀 — SPEC-FDH-9-subtitle §6). 필러 오버레이 = N∈필러 구간(A)일 때만 A의 필러 delta(≤N) 별도 레인 fold → 배지 섹션, N>구간 끝이면 즉시 드롭. 블록별 정책 = ai-pipeline §6.14 표(character-graph/ability/battle 등 캐논만, episode-summary는 필러 회차 배지, season-summary 롤링은 캐논만). 필러 delta의 캐논 키 오염 결정적 차단.
 - **관련도(공용 결정적 모듈)**: fold된 과거 delta 중 N 뷰 노출분 선택(임베딩 유사도 + 최근성 — 프로즈 블록 대상). 캐논 레인 후보군에서 필러 delta 결정적 제외. **k·임계 = 운영 보류 🔴**(위치=잡 설정·초기 보수·값 운영 튜닝, ai-pipeline §9). **process(FDH-92) 블록요약이 동일 호출로 선택 재현**(순환 의존 제거).
 - **resolve**: `entity_id → reveal ≤ N` 최신 **표시명·이미지**(언어별 표시명 + 캐릭터 이미지 모두 reveal ≤ N 최신) + 가면↔본명 링크(**미래 본명·미래 이미지 미노출**) — 이미지 미확보/판별 불가 시 **미노출 fail-safe**(P3·ARCH §6 D-6·PRD §13, 이미지 노출 자체는 decisions.md D-28 토글 종속).
 - **gate①(번역 전)**: 회차>N · forward-vocab · **이름 노출 정책 union**(process 산출) 결정적 차단 — 스포일러 원문이 번역기·캐시에 유입되기 전.
 - **localize**: gate① 통과 프로즈를 대상 언어(ko) LLM 번역 — **문자열 단위 캐시**(신규 문자열만) + **용어 글로서리 강제 주입**(process 산출 등재 표기).
 - **gate②(번역 후)**: 재검사 + 자유산문 미래 이름 부분문자열 + **등재 용어 표기 일관성 결정적 검사**(다른 표기 렌더 시 등재 표기 교체). 누출 시 **마스킹 폴백**.
 - **semantic**: 의미 누수 LLM 검수 — **자문(기록만, P9 마커·비차단)**. **배치 = 위험 신호 6종 붙은 뷰 전수 + clean(무신호) 뷰 샘플링**(SPEC 결정 2b — 안전 권위는 gate①·②, semantic은 backstop이라 축소해도 안전 무영향) — 단 **프로즈 영향 해시 불변인 재물질화 뷰는 배치 제외(직전 자문 기록 유지·재사용)**: 자문 대상(프로즈·조립)이 불변이므로 데이터-only 변경(링크·회차명·계약 버전)은 재자문을 만들지 않는다. 자문 기록(`semantic_review`)의 식별 키 = (뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전) — 승계·재사용의 축(ARCH §4.1). 예외·실패는 마커와 함께.
- **payload 프로젝션·검증**: 완성 뷰 → **FE view 계약(`contracts/fe-view/`·domain §2)으로 프로젝션**. **P8: reasoning·provenance·coverage·내부 슬러그 부재**(delta의 CoT·진단은 view에 넣지 않음 — 게시 스키마 필드만). character-graph의 `image`(CDN(CloudFront) HTTPS URL — 게시 저장소에는 S3 객체 키만 담기고 URL 조립 주체는 백엔드 서빙 계층, `context/infrastructure.md`·`context/ai/ai-pipeline.md` §6.11 확정)는 **resolve의 reveal ≤ N 게이팅 통과분만** 실린다(미확보·N<reveal 시 필드 부재 — FE view README). **스키마 개정 2종(이 슬라이스가 `contracts/fe-view/` 정본 개정 소유, ARCH §5)**: ① `10-ability-table` = **(사용자·능력·설명) 3열 고정**(자동 열 폐지 — 사용자는 엔티티 resolve 표시명, 설명은 근거-우선 빈칸 허용(행 유지), 열 헤더의 언어별 라벨은 FE view 스키마 정본, SD-3·PRD QC-3) ② `06-music-releases` = 기존 곡별 **`youtubeLink`·`spotifyLink` 필드의 값 의미 확정**(신규 필드 아님 — 실물 계약의 required·`additionalProperties:false` 유지): 값 = 승인(`approved|manual`) 링크 URL 우선, **승인 링크 부재 시(운영자 미입력 포함) fallback 검색 URL을 결정적 생성**해 채운다 — YouTube `youtube.com/results?search_query=<가수>+<곡명>`(`+` 결합, 가수 미상 시 곡명만)·Spotify `open.spotify.com/search/<동일 질의>`(percent-encoding `%20`) — PRD FR-19. fallback이 상시 생성 가능하므로 두 필드는 항상 채워진다(부재 케이스 없음 — 종전 "필드 부재 = 미노출" 규칙 폐기). `contracts/fe-view/` JSON Schema(Draft 2020-12·`additionalProperties:false`)로 **결정적 검증 — 불통과 = 격리**(P9). **400KB**(compaction이 생산 시점 보장) · **4튜플 정규화**(작품·N·언어·블록, ARCH §4.4). 필러 오버레이는 `blocks.<block>.filler_overlay.view`(README). **위험 신호 6종 스탬프**(publish §5 소비): delta-provenance 유래(`signal_forward_bleed`·`signal_enriched_auto`·`signal_name_auto`)는 **fold 시점 뷰 delta 집합 집계** · `signal_masking_fallback`은 gate② 발생 시 · `signal_isolation`은 projection/검증 불통과 시 · `signal_harness`는 **뷰층 하네스(FDH-95) 산출 + fold 시점 delta 하네스 마커 집계**(needs-human·`k_reached` 판정 delta 포함 — 카드 단위 판정의 게시 큐 도달 경로, SPEC-FDH-9-harness §1 확정·기존 delta-provenance 3종 집계와 동형)를 합성해 뷰 행에 갱신 스탬프.
- **입력 해시**(재물질화 판별 — 렌더 영향 전 입력 포함): delta 활성 버전 + fold 참여 delta 집합(채점-미완 격리 제외가 반영된 상태 — SPEC-FDH-9-subtitle §6) + 이름·용어 글로서리 + 링크(가면↔본명) + **삽입곡 링크 상태(`song_link` — 확정·기각·수기 변경 + 재검증 제거·강등(죽은 링크의 fallback 복귀도 해시 변경으로 보장) 시 해당 삽입곡 뷰만 재물질화)** + **회차 제목(`anime_meta` 회차명 en/ko — payload 필수 렌더 입력, 수기 교정의 게시 반영 경로)** + **FE view 계약 버전(`contracts/fe-view/` 해당 블록 스키마의 콘텐츠 해시 — 프로젝션 규칙도 렌더 영향 입력. 스키마 개정 시 해당 블록 뷰가 다음 잡에서 자동 재물질화되므로 별도 백필 잡 불요, 재생성 비용은 localize 문자열 캐시로 프로젝션 위주)** + 요약 id + 시즌 매핑 + 필러 분류·구간 매핑·구간 그룹 설정 + 이름 노출 정책(**surfaces 다표면 목록 포함** — KO 표시명·로마자 병기 전부가 마스킹·완결도 비교와 같은 영속 성분, ARCH §4.1 · 검증 이관 = FDH-92 §3 EV-19 주석) + 관련도 선택 결과(임베딩/관련도 버전) + 프롬프트 버전 + 모델 정체성. **하나라도 빠지면 stale 구조적 차단이 거짓**(FM-7).
 - **해시 2층**: **전체 입력 해시**(위 전 성분 — 재물질화 판별 권위) ⊃ **프로즈 영향 해시**(fold·관련도·번역·조립에 닿는 성분만 — 데이터-only 성분(삽입곡 링크 상태·회차 제목·FE 계약 버전) 제외). 프로즈 영향 해시는 **뷰층 하네스 재채점 멱등 키(FDH-95 §6)와 semantic 배치 판정의 콘텐츠 버전** — 하네스 채점 기준 3종(요약 충실성·번역 품질·조립 일관성)과 semantic(의미 누수)이 전부 프로즈·조립 산출에 대한 판정이라, 데이터-only 변경 재물질화가 LLM 단계(하네스 심판·semantic 자문)를 재발화하지 않는 구조적 보장이다. 두 해시는 `materialized_view`에 병행 영속.
 - **재물질화 2단계 판별**: ① 후보 산출 — **delta 축** = 스탬프 산술(변경 delta 블록 × 경계 N≥k × 언어 — **채점 상태 변경**(채점-미완 격리 마커 부여/해제) delta도 변경으로 취급) + **비-delta 성분 축(성분별 결정적 산출 규칙, 해시 성분과 1:1)**: 글로서리·이름 노출 정책·**가면↔본명 링크** = 해당 용어·엔티티 등장 delta 보유 뷰(블록 × N ≥ 첫 등장 × 언어) · 삽입곡 링크 = 해당 곡 delta의 06 블록 × N ≥ 곡 등장 경계 × 언어 · 회차명 = episode-summary 블록 × N ≥ 해당 회차 × 언어 · **요약 id = 그 요약 유닛을 소비하는 뷰**(시즌요약 블록 = 유닛 구간 × N ≥ 유닛 시작 × 언어 · 블록요약 = 해당 뷰 자신 — 유닛 무효화 트리거·반경은 FDH-92 §3) · 시즌 매핑·필러 분류(**구간 그룹 설정 포함**) = 해당 구간 회차 delta 보유 뷰 · FE 계약 버전 = 해당 블록 전 뷰 · 프롬프트·모델·**관련도/임베딩 버전** = 전면(PRD EV-12 (c)) ② 후보별 **무LLM 프리픽스(fold+관련도)만 재계산**해 입력 해시 비교 → 변경 뷰만 재생성(뷰당 밀리초 — 이 보장의 전제가 ①의 후보 집합 축소다: 전 뷰 스캔 아님).
- **번역 실패**: 해당 뷰 draft 유지(P9 마커 + 재시도), **폴백 정상 게시·캐시 경로 부재**(FM-4).
- **프롬프트 위치·버전**: `yris-guide-generator/llm/`(localize·semantic, 버전=콘텐츠 해시 P12). PRD §6-b 초안 출발점. gate① 통과 원문만 번역기 입력(ai-pipeline §6.7).

## 4. Eval 명세 (Eval Spec) ★ 이 문서의 핵심

> PRD §9 Eval Plan의 구현체. 방법론은 `evaluation.md`. 커버리지 컷 = **materialize 소관 FM(FM-1·FM-4·FM-7)만**(2b 택일). 안전·치명(C-1·C-5)은 자동 상층·waiver 불가.

- **Eval셋 위치**: `yris-guide-generator/evalset/`(20~30개 시작, 누적 전용). 러너 = pytest 통합(ARCH §6 D-8).
- **케이스 표** (각 행 = 테스트 1개; `#`는 로컬 번호, 상류 인용은 `PRD EV-n` 수식형):

 | # | 입력 | 기대(허용 범위) | 합격 기준 | 평가층 | 연결 |
 |---|---|---|---|---|---|
 | EV-1 | `max_episode_touched > N` 포함 delta 집합 | fold가 ≤N 캐논 delta만 접음(미래 delta 제외) | 규칙(fold ≤N) | 하 | →FR-10, QC-1, FM-1, C-1 |
 | EV-2 | 회차>N·forward-vocab·미등재 미래 이름 프로즈 | gate①이 번역 전 결정적 차단 | 규칙(gate①) | 하 | →FR-10, QC-1, FM-1, C-1 |
 | EV-3 | 가면↔본명 인물(이미지 포함), 경계 N<reveal | resolve가 reveal ≤ N 최신만 — **본명·미래 이미지 미노출**·부분문자열 0·미확보 이미지 fail-safe | 규칙(resolve) + 사람 | 하+상 | →FR-10, QC-1, FM-1, C-1, **PRD EV-5(resolve분)** |
 | EV-4 | 번역물에 미래 이름 부분문자열 잔존 | gate②가 마스킹 폴백 | 규칙(gate②) | 하 | →FR-10, QC-1, FM-1 |
 | EV-5 | 등재 용어 다른 표기로 번역됨 | gate② 표기 일관성 — 등재 표기로 결정적 교체 | 규칙(gate② 일관성) | 하 | →FR-10, QC-4 |
 | EV-6 | 상류 delta 교정 후 뷰 집합 | 입력 해시 변경 뷰만 재물질화, 나머지 무LLM 스킵 | 규칙(입력 해시 비교) | 하 | →FR-10, FM-7, **PRD EV-10** |
 | EV-7 | 렌더 영향 입력(요약·글로서리) 변경, delta 불변 | 입력 해시에 포함돼 재물질화 트리거(스테일 0) | 규칙(입력 해시 완전성) | 하 | →FR-10, FM-7 |
 | EV-8 | 필러 구간(원피스 실버마인 747~750) 작품 | 캐논 베이스에 필러 상태 오염 0, N∈747~750만 오버레이 배지·N>750 드롭 | 규칙(fold 2레인·레인 제외) | 하 | →FR-18, QC-1, **PRD EV-14(fold분)** |
 | EV-9 | 관련도 선택 프로즈 블록 | process 블록요약과 동일 공용 모듈 호출로 같은 선택 재현(divergence 0은 구조 보장) | 규칙(공용 모듈 동일 호출) | 하 | →FR-10 |
 | EV-10 | 번역 실패 뷰 | draft 유지(마커+재시도), 폴백 정상 게시·캐시 경로 0 | 규칙(폴백 미게시) | 하 | →FR-11, FM-4, P9 |
 | EV-11 | 물질화된 뷰 payload | FE view 계약(`contracts/fe-view/`) 스키마 준수, reasoning·진단 필드 부재(P8) | 규칙(스키마 검증) | 하 | →FR-10, QC-1 |
 | EV-12 | 400KB 초과 뷰 | compaction 상한 내 압축 또는 초과 시 격리+마커(폴백 미게시) | 규칙(400KB·격리) | 하 | →FR-11, FM-4, P9 |
 | EV-13 | 위험 신호 발생 상황(검역·마스킹·격리·하네스) | 6종 결정적 스탬프 — delta-유래(forward_bleed·enriched_auto·name_auto)는 fold 집계, masking_fallback·isolation·harness는 발생 단계 | 규칙(신호별 스탬프) | 하 | →FR-10 |
 | EV-14 | 회차>N인데 규칙 미탐 의미 암시 프로즈 | materialize gate①② 미발화(범위 내 결정적 차단 없음) — semantic이 비차단 자문 플래그로 어드민 신호 보탬. 결정적 안전망 = forward-bleed 검역(subtitle→publish, 범위 밖) + 사람 | 검증AI(자문) | 중 | →FR-10, FM-1 |
 | EV-15 | clean 뷰 다수 + 위험 신호 뷰 | semantic 배치 = 위험 신호 뷰 전수 + clean 샘플(전 뷰 아님) | 규칙(배치 대상) | 하 | →FR-10 |
 | EV-16 | '채점 미완 격리' 마커 delta 포함 fold 대상 | 격리 delta는 캐논 베이스 미포함(무검사 통과 0) → 재채점 성공(마커 해제) 시 입력 해시 변경 → 재물질화 트리거·delta 복귀 | 규칙(fold 제외·해시 변경) | 하 | →FR-10, FM-1, FM-7 |
 | EV-17 | 이름 노출 정책 surfaces만 변경(표기 병기 추가), delta 불변 | 입력 해시 변경 → 재물질화 트리거(마스킹 성분 스테일 0 — FDH-92 §3에서 이관된 검증) | 규칙(해시 완전성) | 하 | →FR-10, FM-1, FM-7 |
 | EV-18 | 격리 뷰 포함 잡(스키마 불통과·400KB 픽스처) | verdict 격리율 = 격리 뷰 수 / **이번 잡 계획 뷰 수**(0 고정 보고 아님 — 재물질화 단위 포함) | 규칙(분모 검사) | 하 | →FR-10, FM-4, ARCH §6 D-15 |
 | EV-19 | 능력정리 delta(설명 근거 없는 능력 행 포함) | payload = (사용자·능력·설명) 3열 고정 스키마 통과·자동 생성 열 0·설명 미확보 행은 빈칸 유지(행 보존) | 규칙(스키마 검증) | 하 | →FR-10, QC-3, **PRD EV-16**, SD-3 |
 | EV-20 | 승인 링크 없는 곡 + 운영자 미입력(가수 미상 포함) | `youtubeLink`·`spotifyLink`에 fallback 검색 URL 결정적 생성(가수+곡명·가수 미상 시 곡명만·인코딩 플랫폼별 고정), 동일 입력 = 동일 URL | 규칙(URL 생성 규칙) | 하 | →FR-19, QC-6, **PRD EV-21** |
 | EV-21 | 링크 확정·기각·수기 변경(delta 불변) | 입력 해시 변경 → 해당 삽입곡 뷰만 재물질화(타 블록·타 뷰 0 — §3 비-delta 후보 산출 규칙) | 규칙(해시 성분·반경) | 하 | →FR-19, FM-7, **PRD EV-10(성분 확장분)** |
 | EV-22 | 재검증이 승인 링크의 삭제·비공개 감지·제거 | 입력 해시 변경 → 해당 삽입곡 뷰 재물질화·fallback 검색 URL 복귀(죽은 링크 게시 잔존 0) | 규칙(재검증 트리거·복귀) | 하 | →FR-19, QC-6, FM-7 |
 | EV-23 | FE view 계약(스키마) 개정, delta 불변 | 계약 버전 성분 변경 → 해당 블록 전 뷰 재물질화(구 스키마 payload 잔존 0), 타 블록 0 | 규칙(계약 버전 성분·반경) | 하 | →FR-10, FM-7, QC-3 |
 | EV-24 | 회차명 수기 교정(delta 불변) | 회차 제목 성분 변경 → episode-summary 블록 × N ≥ 해당 회차 뷰만 재물질화(교정값 게시 반영) | 규칙(회차명 성분·반경) | 하 | →FR-10, FM-7, **PRD EV-19(게시 반영분)** |
 | EV-25 | 데이터-only 성분(링크·회차명·계약 버전)만 변경된 재물질화 뷰 | 프로즈 영향 해시 불변 → 하네스 재채점 스킵·semantic 배치 제외(LLM 콜 0), 전체 해시 변경 → 재생성은 수행 | 규칙(해시 2층 분리) | 하 | →FR-10, FR-19 |

- **평가 피라미드 배정**: **하(규칙)** = fold ≤N·2레인·채점-미완 격리 제외·gate①·②·resolve·입력 해시·4튜플·400KB·FE view 스키마·신호 집계(대부분 결정적). **중(judge)** = semantic 자문(EV-14). **상(사람)** = resolve 본명 노출(EV-3)·gate 누출 신규 실패·회귀 기준점 — **안전·치명(C-1·C-5) 자동 상층**(evaluation.md §1). semantic 배치는 위험 신호+샘플(§3).
- **회귀 게이트**: 프롬프트·모델 변경 시 **누적 Eval셋 전체 재실행**이 머지 게이트(evaluation.md §3). **안전·치명(C-1·C-5) 회귀 waiver 불가.** 모델·프롬프트 정체성이 입력 해시에 포함돼 교체 시 재물질화·회귀 구조적 트리거(conventions §2 · evaluation §5).

## 5. judge 구현 (Judge Spec)

**scored judge/임계치 T 없음 — semantic은 자문 backstop.** semantic 의미 누수 검수는 **게시를 막지 않는다**(안전 권위 = gate①·② 결정적, P6) — **자문(기록만) 플래그 + P9 마커 → 어드민 검수 신호**다. **배치 = 위험 신호 뷰 전수 + clean 뷰 샘플**(2b 택일 — gate가 안전 권위라 semantic 축소는 안전 무영향, clean 뷰 backstop만 표본화) — **프로즈 영향 해시 불변 재물질화 뷰는 제외·직전 자문 승계**(§3). scored T·게시 차단·자동 반영 없음. 메타-Eval은 선택(자막 score 같은 게시-막는 안전-부하 judge가 아님 — evaluation.md §2와 대비). 편집 품질 judge·T는 하네스 뷰층(FDH-95).

## 6. 데이터 / 상태 처리 상세 (Data & State Handling)

- **엔티티/필드**(소유·상세 ARCH §4.1·§4.4, 재서술 금지): **쓰기** — `materialized_view`(식별자 4튜플 유니크 · `payload` JSONB(FE view 계약·게시 스키마 필드만 P8) · 상태 · **입력 해시 2종(전체·프로즈 영향 — §3 해시 2층)** · **위험 신호 6종** · 격리/폴백 마커 · **카드 ↔ 사실 대응**(어드민 값 교정 지목 축 — payload 밖. 본문에는 실을 수 없다: FE 렌더 계약이 미선언 필드를 거부한다)) · `semantic_review`(자문 기록 — 키 = (뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전)). **읽기** — extract `delta`·`entity`/`entity_name` · process `embedding`·`glossary_entry`·`name_exposure_policy`·`reading_summary`·**`song_link`(상태 — 링크 프로젝션 입력)** · collect 필러 스탬프(`episode_axis`)·`asset`(이미지 — resolve 소비, 등재 2026-07-21)·**`anime_meta`(회차명 en/ko — 회차 제목 렌더 정본, ARCH §6 D-16. 종전 `asset` 회차 제목 표기를 정본 위치로 정정)** · subtitle score(forward-bleed 검역 신호).
- **상태 전이**: `draft`(물질화 산출) → [`validated` 이후 = publish 소관 ARCH §4.3]. materialize는 **draft 이상 산출 + 위험 신호 스탬프**, 실패·400KB 초과·스키마 불통과 = **격리 마커**(publish가 승격 경로에서 배제). 재물질화 뷰 = 입력 해시 변경분(승계 판정은 publish).
- **재실행 단위·멱등**: 노드 × (작품×N×언어×블록) content-addressed by 입력 해시(P4) — 동일 해시 재실행 스킵. 재개 권위 = DB 상태(NFR-1, 오케스트레이션은 FDH-88). 번역 = 문자열 단위 캐시(신규 문자열만 LLM).
- **종료 조건·verdict(격리율 보고)**: 물질화 verdict의 격리 건수 = 이 잡에서 격리 마커가 찍힌 뷰 수(스키마 불통과·400KB 초과·번역 실패 격리), **격리율 분모 = 이번 잡이 계획한 뷰 단위 수**(`plan` 산출 기준 — 재물질화 단위 포함, ARCH §6 D-15 ① · extract·process 기존 관례와 통일. 현행 구현의 분모 미기입 = 항상 0 보고의 해소). 러너 집행 인터페이스·성격(격리-진행형) = FDH-88 §3.
- **payload 검증**: 생산 시점 `contracts/fe-view/` 스키마 결정적 검증 + P8(진단 부재) + 400KB — 불통과 = 격리(publish는 재검증 없이 승격 — publish §1).

## 7. 의존성 & 통합 지점 (Dependencies & Integration)

- **외부 의존**: LLM 모델 — localize = **생성 경량 티어**, semantic = **상위 추론 티어(자문)** (decisions.md D-41, **잡 설정 주입·코드 기본값 금지**). 게시본 DynamoDB는 **직접 쓰지 않음**(NFR-3 — 승격은 publish/BE). 임베딩 벡터(pgvector)는 관련도 입력.
- **슬라이스 간 의존**: **입력** = extract(FDH-90) `delta`·`entity` + process(FDH-92) `embedding`·`glossary_entry`·`name_exposure_policy`·`reading_summary`·**`song_link`(상태)** + collect(FDH-89) 필러 스탬프·`asset`(이미지)·`anime_meta`(회차명 — resolve 소비) + subtitle(FDH-91) score(forward-bleed 검역 신호). **출력** = `materialized_view`(draft·위험 신호) → **publish(FDH-94) 승격·상태 머신**. **관련도 공용 결정적 모듈 제공** → process 블록요약 소비. **뷰층 하네스**(FDH-95) 게시 전 트리거 — 단 **프로즈 영향 해시 불변 재물질화 뷰는 재채점 스킵**(멱등 키가 프로즈 영향 해시 — FDH-95 §6).
- **계약**: payload = **FE view 계약(`contracts/fe-view/`) 정본으로 프로젝션**(delta→view, P8 strip) — 이 슬라이스가 그 프로젝션을 contract-first로 구현. 게시본 논리 계약 = ARCH §4.4(물리 키는 FDH-7 합동).
- **테스트 스텁**: LLM(localize·semantic)·임베딩은 고정 픽스처(결정적 재현 — ai/testing.md §3). 상류 산출(delta·글로서리·이름정책·필러)은 픽스처 주입. `contracts/fe-view/` 스키마로 payload 검증. Eval 케이스는 `evalset/`(FDH-96 러너 소비).

## 8. AI 품질 모니터링 계측 (Monitoring Instrumentation)

- **계측 지표**(PRD §10): **MON-1 스포일러 누설**(gate 이후 사람 검수·유저 신고 — C-1) · MON-4 파이프라인 건전성(폴백 마커·재물질화 큐·400KB 격리·스키마 불통과 — P9) · MON-6 물질화→승인 리드타임 · semantic 자문 플래그율 · 재물질화 뷰 수(입력 해시 변경) · **MON-7 fallback 게시 비율(`youtubeLink`·`spotifyLink` 프로젝션 시 fallback/전체 집계 — FDH-92 §8 MON-7의 산출 소유분)**.
- **계측 지점/저장**: LLM(localize·semantic) 호출 로그(DB 권위) + Langfuse, run-level trace_id 관통. 원문 마스킹(C-2, conventions §3). reasoning은 게시 스키마 부재(P8) — 관측 로그만.
- **알람/재실행 트리거**: 프롬프트·모델 변경 시(=입력 해시 변경 → 재물질화 + 회귀 Eval). 관련도 k/임계 미달·격리율 경보(임계 위치=잡 설정·초기 보수·값 운영 튜닝 🔴 — ai-pipeline §9).

## 9. 작업 분해 (Implementation Tasks)

- [ ] 1. fold 2레인 — 캐논 베이스(≤N 캐논 delta·채점-미완 격리 delta 제외) + 필러 오버레이(N∈구간·드롭) + 캐논 오염 0 (→FR-10, FR-18)
- [ ] 2. 관련도 공용 결정적 모듈(임베딩 유사도+최근성·필러 제외) — process 블록요약과 동일 호출 (→FR-10)
- [ ] ✅ 체크포인트: Eval EV-1·8·9·16(fold ≤N·2레인·공용 모듈·격리 제외 = PRD EV-14 fold분) 통과 — 캐논 오염 0·격리 무검사 통과 0 단정
- [ ] 3. resolve + gate①(회차>N·forward-vocab·이름 노출 정책) 번역 전 차단 (→FR-10, FM-1)
- [ ] 4. localize(문자열 캐시·용어 강제 주입) + gate②(부분문자열·표기 일관성·마스킹 폴백) (→FR-10)
- [ ] ✅ 체크포인트: Eval EV-2~5(gate①·resolve·gate② = PRD EV-5 resolve분) 통과 — 본명 미노출 단정
- [ ] 5. payload 프로젝션 — FE view 계약(`contracts/fe-view/`) 검증·P8 진단 strip·400KB·4튜플·위험 신호 6종 스탬프 (→FR-10)
- [ ] 6. 입력 해시(전 입력) + 재물질화 2단계 판별(무LLM 프리픽스) (→FR-10, FM-7)
- [ ] ✅ 체크포인트: Eval EV-6·7·11·13·17(입력 해시 완전성(surfaces 포함)·스키마 준수·신호 = PRD EV-10) 통과 — 스테일 0 단정
- [ ] 7. 번역 실패 draft·폴백 미게시 + 400KB 격리 + semantic 자문(위험 신호+샘플 배치) + **verdict 격리율 보고(분모 = 계획 단위 — ARCH §6 D-15 ①)** (→FR-11, FM-4, P9)
- [ ] ✅ 체크포인트: Eval EV-10·12·14·15·18(폴백 미게시·격리·semantic 자문·배치·분모) 통과 — 폴백 정상 게시 0 단정
- [ ] 8. payload 스키마 개정 2종 — `10-ability-table` 3열 고정(SD-3) + `06-music-releases` `youtubeLink`·`spotifyLink` 의미 확정(승인 우선·fallback 검색 URL 결정적 생성·인코딩 플랫폼별 고정) + 입력 해시 성분에 링크 상태 (→FR-19, QC-3·QC-6, SD-3)
- [ ] ✅ 체크포인트: Eval EV-19~21(3열 스키마·fallback URL·해시 반경 = PRD EV-16·21) 통과 — 자동 열 0·URL 결정성 단정
- [ ] 9. 해시 2층(전체·프로즈 영향 병행 영속) + 비-delta 성분별 후보 산출 규칙 + 입력 해시 성분 확장(회차명·FE 계약 버전·재검증 제거) + semantic 배치 제외·자문 승계 키 + 하네스 스킵 배선(FDH-95 §6 멱등 키) (→FR-10, FR-19, FM-7)
- [ ] ✅ 체크포인트: Eval EV-22~25(재검증 복귀·계약 버전·회차명 반경·데이터-only LLM 0) 통과 — 죽은 링크 잔존 0·스킵 보장 단정
