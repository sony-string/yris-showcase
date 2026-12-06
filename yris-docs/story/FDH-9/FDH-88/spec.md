# Spec: 가이드 생성 파이프라인 — DAG 러너·잡 오케스트레이션 (orchestration 슬라이스)

> 결정론 슬라이스. 하이브리드 오케스트레이션(decisions.md D-21·ai-pipeline §6.12)의 **톱레벨 절반** — 자체 결정적 DAG 러너·잡 라이프사이클(파싱→구성→디스패치→종료)·`pipeline_step_state`·종료 조건 **집행**·동시성·재개를 구현 수준으로 명세한다. LLM-밀집 내부(LangGraph 서브그래프)는 각 노드 소유 SPEC 몫이고, 러너는 노드를 결정적 인터페이스로만 안다(엣지 무LLM — P6). 동작 정본 = ai-pipeline §6.12, 구조·데이터 = ARCH §4.1·§4.3·§6 D-1·D-5·D-7 — 재서술하지 않고 참조한다.

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-9-orchestration |
| 도메인 | AI · 파이프라인 (`yris-guide-generator` `orchestration/`(러너·잡/단계 상태)·`observability/`(run trace·경보 배선분)) |
| 목적 | DAG 러너·잡 라이프사이클·종료 조건 집행·동시성·재개를 구현 수준으로 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-9, ARCH-FDH-9 |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-07-28 |

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: ① **잡 라이프사이클** — CLI 단일 엔트리(ARCH §6 D-1, RunTask/로컬 공용)가 argv/env 파라미터를 파싱·검증(계약 = FDH-94 §3, 실행부가 이 슬라이스)해 `pipeline_job` 행 구성 → DAG 실행 → 종료 마킹. ② **DAG 러너 코어** — 노드 순서·병렬 구간·종료 조건 판정 함수 호출·판정값/격리율 영속(`pipeline_step_state`)·차단/격리-진행/차단 전환 집행(ai-pipeline §6.12 표·성격 문장의 집행자). ③ **동시성·생존성** — 작품당 활성 잡 1(ARCH §6 D-7)·SIGTERM graceful 취소·좀비 자기 치유(2b Q1). ④ **멱등·재개** — 재제출 잡의 완료 단위 스킵 = **2단 검증**(step_state 기록 + 산출물 content-addressed 존재 — 2b Q2, PRD EV-10 재개 권위분). ⑤ **증분 실행 모드** — 시작점 자동 산출(실효 구간 = **성공 단위 기준**, ARCH §6 D-15 ②)·`review_command` 소화 디스패치(`mapping_correct` 선행 소화 예외 포함 — FDH-94 §3 확정 수거)·소화 시점 = 잡 유효성 확인 뒤·완료 마킹 = **파급 완결 기준**(ARCH §6 D-15 ③ + 2b 정밀화). ⑥ **잡 설정 주입** — config 활성 프로파일(모델 배정·운영 임계·T)을 잡 시작 시 로드·`pipeline_job` 스냅샷(decisions.md D-41·SPEC-FDH-9-subtitle §5 동형). ⑦ run-level trace_id 발급·관통(NFR-2).
- **연결**: PRD [FR-15, FR-16, NFR-1, NFR-2 · §8 FM-4 · §9 **PRD EV-10(재개 권위분** — 판별분은 FDH-93 §1 분담 주석) · SC-5] · Architecture [§3(`orchestration/` 책임) · §4.1(`pipeline_job`·`pipeline_step_state` — 컬럼 상세는 이 SPEC 재량) · §4.3(잡 상태 전이·불변식 3) · §5(어드민 연동 계약 ① 트리거분 소비 · "단계 간 데이터 계약"의 트리거·재실행 단위) · §6 D-1·D-5·D-7·D-13(온보딩 설정 소유·등록형)·D-15(실행·관측 계약 보정) · §7(rate limit 런 사망·로컬 실행 경계) · §8(NFR-1·2 대응 방안)] · Context [`ai-pipeline.md` §6.12(동작 정본 — DAG 표·종료 조건 성격·잡 타입 2종) · `decisions.md` D-21·D-41 · `glossary.md` "AI Job 오케스트레이션"]
- **역류·이연 경계**(이 SPEC이 정하지 않음):
 - **RunTask 파라미터 계약**(wire 형식·의미 타입·필수 여부): `[범위 밖 — FDH-94 §3]` — 이 슬라이스는 그 계약의 **파싱·검증·잡 구성 실행부**다(FDH-94 §3 "경계" 문단이 명시 이연). AWS RunTask 호출·`overrides` 매핑 = `[범위 밖 — admin-api]`, taskDefinition = `[범위 밖 — 인프라 FDH-10]`.
 - **anime_id의 `yris_core` 실존 검증**: `[범위 밖 — admin-api]` — 파이프라인은 `yris_core`에 접근하지 않으므로(ARCH §3 구성 — 스테이징 `yris_guide_gen`만 소유·접근, NFR-3) 발급자(admin, decisions.md D-37 4항)가 RunTask 전에 보증한다. 파이프라인은 자기 DB 근거로 검증 가능한 것만 검증한다 — incremental의 `onboarding_config` 부재 = 거부(§2), FDH-94 §3 "없는 작품이면 거부"의 파이프라인측 실행 범위는 여기까지다.
 - **`onboarding_config` 생성**(위키 진입점·블록 선택 집합·소스 토글·필러 구간 그룹·시즌 매핑 폴백 — ARCH §4.1): `[범위 밖 — 온보딩 계약(FDH-8)]` — **유입 경로 확정(구 "역류 후보" 문면 해소)**: **등록형** — 어드민 온보딩 폼(FDH-8)이 작품 등록 시 **쓰기 계약 ③ 등록 함수**로 저장하고 잡은 읽기·검증만 한다(SD-1·ARCH §6 D-13, 함수 시그니처 정본 = FDH-94 §3). **RunTask 파라미터는 불변**(진입점·블록 선택 채널 추가 없음 — SD-1). **테이블 소유는 이 슬라이스**(읽기·검증 주체와 소유 일치 — DDL 마이그레이션 추가 의무, §5). 이 슬라이스 몫 = config의 **존재·필수 재료 검증(결손 = 명시 거부·빈 실행 금지 P9)·소비·DDL 소유**(§2·§5). ※ FDH-89 §6 문면도 이 경계와 일치(config = 온보딩 계약 유입·FDH-88은 `episode_range` 구성만).
 - **FDH-94 정합(반영 완료)**: ① §3 검증 규칙·§4 케이스 18 — anime_id 누락 = 행 없이 경보+비0 종료 / job_type 누락(유효 anime_id) = `failed` 행(`v_job_status.anime_id` NOT NULL 정합) ② §3 `v_job_status.current_stage` — `publish` 값 없음(러너는 `materialize`→`done` 직행, §3).
 - **각 노드의 내부 구현·종료 조건 판정 재료 산출**: 각 소유 SPEC(FDH-89~93) — 러너는 노드 인터페이스(§3)로 판정 함수를 호출하고 결과를 영속·집행만 한다. ②′ 진입 전 매핑 검증의 **검증 로직·교정 큐 적재는 FDH-91 §3**, 러너는 그 단계의 배선(선행 소화 → 검증 → 차단/진행 — 잡 유형 불문)만.
 - **LangGraph 서브그래프 내부**(추출×리뷰×수리 사이클): `[범위 밖 — FDH-90]` — 러너는 톱레벨 노드로 감싸며 ai-pipeline §6.12 계약 ⓐ(체크포인터는 편의 장치 — 이중 상태 금지)만 강제.
 - **게시 상한 회차 메타의 산출·승격**(ARCH §4.4 작품 메타 아이템): `[범위 밖 — FDH-94]`(2b Q3 확정 — 값의 출처 = published 뷰 최대 N이라 publish 소유가 정합). 이 슬라이스는 잡 이력(`pipeline_job` 실효 구간)을 근거 데이터로 제공만. 작품 메타 아이템 산출(게시 상한 = published 최대 N 자체 산출·총 화수·완결 여부는 `yris_core.anime` 소비 — 승격 워커 admin-api의 자기 접근 권한, decisions.md D-37)·승격 경로는 FDH-94 §3 게시 승격 계약에 확정.
 - **Eval 러너·회귀 게이트**: `[범위 밖 — FDH-96]`(ARCH §6 D-8). 이 슬라이스 케이스는 결정적 테스트(`tests/`)다.
 - **격리율 전환 임계 값**: 운영 보류 🔴(ai-pipeline §9 "운영 임계") — 위치·주입 채널만 이 SPEC(§5), 값은 운영 튜닝.

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 잡 제출 — 파싱·검증·구성 (→FR-16)
- WHEN CLI 엔트리가 argv/env를 받으면, THE SYSTEM SHALL FDH-94 §3 계약대로 파싱·검증(필수 `job_type`·`anime_id` · `episode_range` 형식 · `job_type`별 정합)하고, 통과 시 `pipeline_job` 행(`queued`)을 구성해 실행을 시작한다.
- IF `job_type=incremental`인데 그 작품의 `onboarding_config`가 없으면, THEN THE SYSTEM SHALL 거부한다("온보딩 안 된 작품" — 자기 DB 근거 검증, §1 경계).
- IF `anime_id`가 형식상 유효(파싱 가능)한데 그 외 검증이 실패하면, THEN THE SYSTEM SHALL `pipeline_job`에 `failed` 행 + 실패 사유를 기록하고 실행하지 않는다(2b Q4 — `v_job_status`로 어드민 가시, 빈 실행 금지 P9).
- IF `anime_id` 자체가 무효(누락·비정수)면, THEN THE SYSTEM SHALL 행 없이 관측 경보 + 비0 종료 코드로 끝낸다(2b Q4 — `v_job_status.anime_id` NOT NULL 계약 불변, 경보는 P9 집계 채널).
- WHEN `job_type=onboarding`이면, THE SYSTEM SHALL 그 작품 `onboarding_config`의 존재와 필수 재료(위키 진입점·블록 선택 집합)를 검증하고, 결손이면 명시 거부한다(`failed` 행+사유 — 생성 = 등록 함수 경유(§1 등록형·SD-1), 빈 실행 금지 P9). config가 갖춰진 재제출은 **멱등 재개**다(기존 config 재사용·완료 단위 스킵 — P4, SPEC-FDH-9-subtitle §3 매핑 차단 재개와 동형).

### 요구사항: 동시성·생존성 (→FR-15, FR-16)
- WHEN 잡을 `running`으로 전환할 때, THE SYSTEM SHALL 작품당 활성 잡 1 부분 유니크 제약(ARCH §6 D-7)에 걸리면 명시 에러로 거부한다.
- IF 그 작품의 기존 `running` 잡이 **stale**(무갱신 시간 > 임계 — 기준 시각 = **max(마지막 `pipeline_step_state` 갱신, 잡 `started_at`)**, 단계 기록 0건인 초기 사망 창 포함. 단계 갱신이 heartbeat 겸용, 임계 = 운영 임계·config)이면, THEN THE SYSTEM SHALL 그 잡을 `failed`로 전환(전환 사유 기록 + P9 경보)한 뒤 새 잡을 진행한다(2b Q1 자기 치유 — 감지 시점은 제출 시). **고아 `queued` 행**(`running` 전이 전 사망)도 동일 임계로 `failed` 전환한다(기준 시각 = 잡 행 생성 시각 — 유령 잡 잔존 방지, P9).
- WHILE 기존 `running` 잡이 stale이 아니면(정상 장기 실행), THE SYSTEM SHALL 거부를 유지한다(오판 방지 — 임계는 최장 단일 단위 실행 시간보다 크게).
- WHEN 러너가 SIGTERM을 받으면, THE SYSTEM SHALL 진행 중 단위를 중단하고 `canceled`를 마킹한 뒤 종료한다(graceful — SIGKILL·OOM 잔존분은 위 자기 치유가 백스톱). stale 전환 + 새 잡 `running` 전환은 단일 트랜잭션으로 묶어 동시 제출 레이스를 DB 제약이 결정하게 한다.
- WHILE 잡이 실행 중이면, THE SYSTEM SHALL **단위 디스패치 경계마다 자기 `pipeline_job` 행이 여전히 `running`인지 재확인**하고, 아니면(자기 치유로 `failed` 전환·취소됨) 즉시 중단한다(**fencing** — stale 오판으로 치유된 구 프로세스가 깨어나 새 잡과 이중 기록자가 되는 것을 차단. 장시간 정지 후 재개하는 로컬 실행(ARCH §7 B7 랩톱 슬립)·DB 커넥션 단절 복구가 현실 시나리오). `pipeline_step_state` 완료 기록도 잡 상태 가드 조건부 쓰기로 한다.

### 요구사항: DAG 실행·종료 조건 집행 (→FR-16, NFR-2)
- WHEN 잡이 시작되면, THE SYSTEM SHALL run-level trace_id를 발급해 전 노드·`llm_call_log`·Langfuse에 관통시킨다(1 런 = 1 트레이스, ai-pipeline §6.12 계약 ⓒ).
- WHEN 노드를 실행하면, THE SYSTEM SHALL ai-pipeline §6.12 DAG 표의 선행 관계를 준수하고(② 추출과 ②′ derive는 ① 이후 병렬 가능, ③ 정합은 ②·②′ 완료 후), 병렬 가능 구간(회차별 derive·뷰별 물질화)은 단위 수준으로 병렬 실행한다.
- WHEN 노드(또는 그 단위 집합)가 끝나면, THE SYSTEM SHALL 그 노드의 **종료 조건 판정 함수**(§3 인터페이스 — 결정적 코드, 판정 재료는 노드 소유 SPEC 산출)를 호출해 판정값·격리율을 `pipeline_step_state`에 영속한다.
- IF **차단형** 종료 조건 미달(① 수집 갭·③ 정합 — ai-pipeline §6.12 성격 문장 + **②′ 진입 전 매핑 검증**(무LLM·생성 구간 회차 한정 — SPEC-FDH-9-subtitle §3·§6)), THEN THE SYSTEM SHALL 런을 정지(fail-loud)하고 잡을 `failed`로 마킹 + 경보한다(조용한 통과 0 — P9).
- IF **격리-진행형** 노드의 격리율(②′는 강등률 — 모수는 생성 구간 회차만·버퍼 제외, SPEC-FDH-9-subtitle §5)이 전환 임계를 초과하면, THEN THE SYSTEM SHALL 그 단계를 차단형으로 전환한다 — 집행은 차단형 정지와 동일: **런 정지·잡 `failed` 마킹·후속 노드 실행 0·경보**(`stage_states.status=failed` 승격·`isolated_count` 유지 — FDH-94 §3 `v_job_status` 정의와 정합, ai-pipeline §6.12 "차단형으로 전환"의 구현).
- THE SYSTEM SHALL DAG 엣지(순서·분기·종료 판정)에 LLM 호출을 두지 않는다(P6 — 러너 코드 경로에 `llm/` 의존 0).
- THE SYSTEM SHALL 러너 수준 자동 재시도를 두지 않는다 — FR-16의 "재시도"는 ⓐ 어댑터·LLM 클라이언트 백오프(노드 소관 — ARCH §7) ⓑ 잡 재제출 멱등 재개(아래 멱등·재개 절)로 분담 이행된다.

### 요구사항: 멱등·재개 (→FR-15, NFR-1)
- WHEN 재제출 잡이 단위(노드×(회차|블록|뷰) content-addressed — ARCH §5 단계 간 계약)를 만나면, THE SYSTEM SHALL **2단 검증**으로 스킵을 판정한다: ① 그 작품의 `pipeline_step_state`에 완료 기록 존재 ② 산출물 content-addressed 존재 확인 — 둘 다 참일 때만 스킵(2b Q2, **PRD EV-10 재개 권위분**).
- IF 기록은 완료인데 산출물이 없으면(드리프트), THEN THE SYSTEM SHALL 그 단위를 재실행하고 P9 드리프트 마커를 남긴다(이중 상태 금지 — ai-pipeline §6.12 계약 ⓐ의 구현). **드리프트 판정 대상은 `skippable` 선언 노드만**(ARCH §6 D-15 ④ — 매 잡 재실행이 정상인 노드는 §3 재실행 정책 자기 선언(`always_rerun`)으로 제외 · **입력 해시 불일치로 확인된 스테일 갱신은 드리프트가 아니라 "갱신 대상" 분류**로 별도 집계 — 흔적 없는 산출물 유실만 마커, 경보 소음화 방지).
- THE SYSTEM SHALL 노드 산출물을 먼저 쓰고 `pipeline_step_state`를 나중에 갱신한다(중간 사망 = "기록 없음·산출물 있음" → 재실행 시 content-addressed 멱등이 흡수, 원자 트랜잭션 불요 — 2b Q2 내포 확정).

### 요구사항: 증분 실행 모드·명령 소화 (→FR-16)
- WHEN `incremental` 잡의 시작점이 생략되면, THE SYSTEM SHALL **그 작품 `succeeded` 잡들의 실효 구간 끝 최댓값 + 1**로 산출한다(ARCH §6 D-5 "마지막 처리 회차+1"의 구현 확정 — 실효 구간은 잡 종료 시 `pipeline_job`에 기록하며 **기록 기준 = 성공 단위**(ARCH §6 D-15 ② — 실효 끝 = 요청 구간 시작부터 **연속 성공한 마지막 회차**. 계획 기준이면 구간 끝 수집 실패 회차가 완료로 기록돼 영구 스킵되는 결함; 실패 지점 이후의 성공분은 다음 잡에서 멱등 스킵이 흡수) · **신규 회차 0 잡(명령 소화 전용)은 공집합으로 기록해 산출 모수에서 제외**. 실패 잡의 미완 구간은 새 구간에 자연 포섭되고 완료분은 멱등 스킵이 이중 작업을 막는다). IF `succeeded` 잡이 0개면(온보딩 succeeded 이력 없음 — 중도 실패만 또는 온보딩 잡 미제출), THEN THE SYSTEM SHALL 증분 잡을 명시 거부한다("온보딩 미완 — 온보딩 잡 (재)제출로 재개". 증분 = 기존 작품 이어붙이기 의미론, ARCH §6 D-5).
- WHEN 증분 잡이 실행되면, THE SYSTEM SHALL `command_scope`(미지정 = 그 작품 미소화 전부 — FDH-94 §3)의 `review_command`를 유형별 소화기(각 노드 소유 SPEC)로 디스패치한다. 신규 회차 0이어도 명령 소화·부분 재물질화 실행 모드는 유효하다(ARCH §6 D-5).
- WHEN 증분 잡이 실행되면, THE SYSTEM SHALL **매 실행마다 그 작품의 due 링크 재검증(판정식 = FDH-92 §3)을 실행 모드로 포함**한다 — 별도 파라미터 채널 없음, 신규 회차 0·명령 0 잡(운영 스케줄 제출분)도 빈 잡이 아니다(ARCH §6 D-17 ④ 진입 채널 확정).
- THE SYSTEM SHALL 명령 소화를 **잡 유효성 확인(fencing 잡 상태 재확인·취소 검사) 뒤에만** 시작한다(ARCH §6 D-15 ③ — 취소·좀비 잡이 명령을 소비하는 경로 차단).
- THE SYSTEM SHALL 소화 완료 마킹을 **그 명령의 파급 작업이 그 잡 안에서 완결된 뒤**에 한다(2b 택일 확정 — ARCH §6 D-15 ③ "재물질화 완료 뒤"의 유형별 일반화): **재물질화 유발 명령** = 해당 재물질화 완료 뒤(D-15 ③ 그대로) · **재물질화 대상 0 판별 명령** = 파급 판별 완료 뒤 · **선행 소화 매핑 교정**(`mapping_correct`) = 매핑 기록 영속(provenance=manual) 뒤. 잡 후반 실패 시 파급 완결분은 마킹 유지(재소화 0 — 감사 이력 단일), 미완결분만 미소화 잔존(다음 잡 재시도).
- WHEN 잡 유형과 무관하게 ②′ 진입 전 매핑 검증 단계에 도달하면, THE SYSTEM SHALL 미소화 `mapping_correct` 명령을 **선행 소화**(무LLM)한 뒤 검증을 실행한다(FDH-94 §3 확정 예외 — 이 배선 없이는 매핑 차단으로 정지된 온보딩 재제출이 같은 차단을 반복).

### 요구사항: 잡 설정 주입 (→FR-16)
- WHEN 잡이 시작되면, THE SYSTEM SHALL 파이프라인 config의 활성 프로파일에서 용도별 모델 배정(decisions.md D-41)·운영 임계(전환 임계 등)·enrich 임계 T를 로드해 `pipeline_job`에 스냅샷 기록한다(감사 — SPEC-FDH-9-subtitle §5 T 스냅샷과 단일 채널).
- IF 활성 프로파일이 없거나 필수 배정이 비면, THEN THE SYSTEM SHALL 잡을 거부한다(코드 기본값 금지 — ai-pipeline §6.12, 조용한 품질 저하 차단 P9).

## 3. 인터페이스 상세 (Interface Detail)

> ARCH §5·§6 D-1의 구현 구체화. 어드민 쪽 계약 표면(`v_job_status`·RunTask 파라미터)은 FDH-94 §3이 정본 — 이 절은 그 계약을 **만족시키는 생산측 인터페이스**만 더한다.

**(BE — CLI) 단일 엔트리**: `run-job` 1종(RunTask command/로컬 실행 공용 — ARCH §6 D-1 "단일 엔트리"). 파라미터 wire 계약·파싱 후 의미 타입 = FDH-94 §3 표(재서술 금지). 종료 코드: 0 = `succeeded`·`canceled`(의도된 종료) / 비0 = `failed`·검증 실패(admin-api가 태스크 종료 코드로 1차 인지, 상세는 `v_job_status`).

**노드 인터페이스** (러너↔노드 계약 — 러너가 아는 전부):
- `plan(job, config) → unit[]` — 실행 단위 목록(결정적 — 회차·블록·뷰 키). 재개 시에도 전량 산출 후 스킵 판정(2단 검증)이 거른다.
- `run(unit, ctx) → outputs` — 단위 실행(내부에서 LLM·LangGraph 사용 여부는 노드 소관 — 러너 무관여). 산출물 쓰기는 노드가, 완료 기록은 러너가(§2 멱등·재개 순서).
- `exists(unit) → bool` — 산출물 content-addressed 존재 검사(2단 검증의 ② — 노드가 자기 산출물 키를 안다).
- `verdict(job) → {판정값, 격리 건수, 격리율 모수, 성격(차단형|격리-진행형)}` — 종료 조건 판정(결정적 코드 — 판정 기준은 ai-pipeline §6.12 표·각 소유 SPEC). 러너는 성격·임계 초과 여부로 집행만. **격리율 모수 = 이번 잡이 계획한 단위 수**(`plan(job, config)` 산출 기준 — 재물질화 단위 포함, **전 노드 공통** ARCH §6 D-15 ①. 저장 이력 전량을 분모로 쓰면 잡과 무관한 이력이 비율을 희석해 임계가 무뎌짐).
- `rerun_policy → skippable | always_rerun` — **노드 재실행 정책 자기 선언**(2b 택일 확정): `always_rerun` 노드(예: 정합 — 매 잡 독립 재실행이 설계상 정상)는 2단 스킵·드리프트 판정 대상에서 제외(ARCH §6 D-15 ④ "선언적 제외"의 구현 — 노드 성격 정보의 소유가 노드 소유 SPEC과 정렬, 신규 노드 추가 시 러너 수정 불요).
- **`pipeline_step_state` 기록 계약**: (job_id, node, unit_key, status, verdict JSONB, updated_at) 수준 — 컬럼·인덱스 상세는 구현 재량(ARCH §4.1 주석)이나, FDH-94 §3 `v_job_status.stage_states`(`{stage: {status, isolated_count}}` — 격리율 > 임계 시 `failed` 승격·`isolated_count` 유지)를 **집계 산출 가능해야 한다**(생산측 의무). `updated_at` 갱신이 생존성 heartbeat를 겸한다(§2). `current_stage`는 러너 데이터로 `collect`..`materialize`→`done`까지만 산출한다 — `publish` 값의 생산자는 러너가 아니다(승격 = 잡 종료 후 admin-api 워커 소관 — FDH-94 §3 확정).
- **trace_id**: 잡 시작 시 발급(job_id 유래·결정적), `llm_call_log`·Langfuse 이중 기록의 run-level 키(ARCH §10 관측 배선 — 이 슬라이스는 발급·전파 책임만, 마스킹은 NFR-5 `llm/` 미들웨어 소관).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> `#`는 이 문서 로컬 번호. 상류 PRD Eval 인용은 `PRD EV-n` 수식형. 결정론 슬라이스 — 전 케이스 결정적 테스트(`tests/`, 픽스처 노드 — §6 스텁). 치명 연결은 연결 열에 보존 표기(authoring-checks §5).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 온보딩 E2E 디스패치 순서 | 정상 온보딩 잡(픽스처 노드) | ①→(②′∥②)→③→③′→③″→④→⑤ 순서·선행 준수, 각 노드 판정 영속 | →FR-16, NFR-2 |
| 2 | 필수 파라미터 누락(유효 anime_id) | `episode_range` 위반 등 | `failed` 행+사유 기록, 실행 0 | →FR-16, FM-4, P9 |
| 3 | anime_id 무효 | 누락·비정수 | 행 없음, 관측 경보+비0 종료 | →FR-16, FM-4, P9 |
| 4 | 증분인데 미온보딩 작품 | config 부재 + `incremental` | 거부(`failed` 행 — "온보딩 안 된 작품") | →FR-16 |
| 5 | 동시성 — 활성 잡 중복 | living `running` 존재 + 제출 | 명시 거부(부분 유니크 — ARCH §6 D-7), 거부 기록 | →FR-15, FR-16 |
| 6 | 좀비 자기 치유 | stale `running`(무갱신>임계 — step_state 0건 변형·고아 `queued` 변형 포함) + 제출 | 기존 잡 `failed` 전환+사유+경보 → 새 잡 진행(전 변형 공통) | →FR-15, FM-4 |
| 7 | 장기 정상 잡 오판 없음 | 갱신 지속 `running` + 제출 | 거부 유지(치유 미발동) | →FR-15 |
| 8 | SIGTERM graceful | 실행 중 SIGTERM | 진행 단위 중단·`canceled` 마킹·정리 종료(코드 0) | →NFR-2 |
| 9 | 재개 2단 스킵 | 재제출 잡, 완료 단위(기록+산출물) | 스킵(LLM 재지출 0), 미완 단위만 실행 | →FR-15, NFR-1, **PRD EV-10(재개 권위분)** |
| 10 | 드리프트 재실행 | 기록 done·산출물 부재 픽스처 | 그 단위 재실행 + P9 드리프트 마커 | →FR-15, FM-4 |
| 11 | 산출물 먼저·기록 나중 | `run` 성공 직후 사망 시뮬 | 재제출 시 content-addressed가 흡수(이중 산출 0) | →FR-15, NFR-1 |
| 12 | 차단형 정지 | ① 수집 갭 판정 픽스처 | 런 정지·잡 `failed`·경보(후속 노드 실행 0) | →FR-16, FM-4, P9 |
| 13 | 격리-진행 → 차단 전환 | 격리율 > 임계 주입 | 런 정지·잡 `failed`(후속 노드 실행 0) + `stage_states.status=failed` 승격·`isolated_count` 유지·경보 | →FR-16, FM-4 |
| 14 | ②′ 매핑 검증 차단 배선 | 매핑 불가(생성 구간) 판정 픽스처 | ②′ 진입 전 정지(LLM 선지출 0)·버퍼 회차는 무차단 | →FR-16, **SPEC-FDH-9-subtitle §3·§6 정합** |
| 15 | `mapping_correct` 선행 소화 | 온보딩 재제출 + 미소화 `mapping_correct` | 잡 유형 불문 검증 전 소화 → 같은 차단 반복 0 | →FR-16 (FDH-94 §4 케이스 21 정합) |
| 16 | 증분 시작점 산출 | 마지막 succeeded 실효 구간 끝=120 | 시작점 121 자동 산출 | →FR-16 (ARCH §6 D-5) |
| 17 | 실패 구간 자연 포섭 | 선행 succeeded 구간 ~79 + 80~120 잡 failed(100까지 완료) 후 증분 제출 | 시작점 80 — 80~100 멱등 스킵·101~120 실행(이중 작업 0) | →FR-15, FR-16 |
| 18 | 신규 회차 0 증분 | 명령만 있는 증분 잡 | 명령 소화·부분 재물질화 실행(빈 잡 아님) | →FR-16 (ARCH §6 D-5) |
| 19 | command_scope 디스패치 | 미지정/지정 | 미지정 = 전부·지정 = 좁히기, 소화 상태 마킹 | →FR-16 (FDH-94 §4 케이스 20 정합) |
| 20 | 잡 설정 주입·스냅샷 | 정상 config | 모델·임계·T가 `pipeline_job` 스냅샷에 기록 | →FR-16 (decisions.md D-41) |
| 21 | config 부재 거부 | 활성 프로파일 없음 | 잡 거부(코드 기본값 사용 0) | →FR-16, FM-4, P9 |
| 22 | trace_id 관통 | 온보딩 잡 실행 | 전 노드·`llm_call_log`·Langfuse 동일 run trace_id | →NFR-2 |
| 23 | 엣지 무LLM | 러너 모듈 의존 검사 | `orchestration/` → `llm/` 정적 의존 0 | →FR-16 (P6) |
| 24 | 잡 상태 전이 가드 | 불법 전이 시도(`succeeded`→`running` 등) | 거부(ARCH §4.3 전이 + §5 치유 전이만 허용) | →FR-16 |
| 25 | 온보딩 재제출 멱등 재개 | config 기존 + `onboarding` 재제출 | 거부 아닌 재개(config 재사용·완료 단위 스킵) | →FR-15 (P4) |
| 26 | 동시 제출 레이스 | stale `running` + 동시 제출 2건 | 정확히 1건만 `running` 진입(치유+전환 단일 트랜잭션·부분 유니크), 나머지 명시 거부 | →FR-15, FR-16 |
| 27 | 온보딩 config 결손 거부 | `onboarding` 잡 + config 부재/필수 재료 결손 | 명시 거부(`failed` 행+사유)·실행 0 — 생성은 온보딩 계약 소관(§1) | →FR-16, FM-4, P9 |
| 28 | fencing — 구 프로세스 부활 | stale 치유로 `failed` 전환된 잡의 원 프로세스가 재개 | 다음 단위 경계에서 잡 상태 재확인 → 즉시 중단·후속 완료 기록 0(이중 기록자 차단) | →FR-15, FM-4 |
| 29 | succeeded 0 증분 거부 | 온보딩 succeeded 이력 없는 작품(중도 실패 또는 미제출) + `incremental` 제출 | 명시 거부("온보딩 미완 — 온보딩 (재)제출로 재개") | →FR-16 (ARCH §6 D-5) |
| 30 | verdict 격리율 분모 = 계획 단위 | 재물질화 단위 포함 잡 + 과거 이력이 더 많은 저장 상태 픽스처 | 분모 = 이번 잡 `plan` 산출 단위 수(저장 이력 무관 — 희석 0) | →FR-16 (ARCH §6 D-15 ①) |
| 31 | 실효 구간 = 성공 단위 | succeeded 잡, 구간 중간 회차 수집 실패(격리-진행) | 실효 끝 = 연속 성공 마지막 회차 — 다음 증분 시작점이 실패 회차부터(영구 스킵 0) | →FR-16, FM-4 (ARCH §6 D-15 ②) |
| 32 | 소화 시점 가드 | 치유로 `failed` 전환/취소된 잡의 소화 시도 픽스처 | 잡 유효성 확인 실패 → 소화 0·명령 잔존(좀비 소비 차단) | →FR-16, FM-4 (ARCH §6 D-15 ③) |
| 33 | 마킹 = 파급 완결(유형 3종) | 재물질화 유발·대상 0 판별·선행 매핑 교정 명령 + 잡 후반 실패 | 완결분만 마킹(재소화 0)·미완결분 미소화 잔존 | →FR-16 (ARCH §6 D-15 ③ 정밀화) |
| 34 | 드리프트 선언 제외·갱신 분류 | `always_rerun` 노드(산출물 부재 정상) + 입력 해시 불일치 스테일 픽스처 | 둘 다 드리프트 마커 0(선언 제외·"갱신 대상" 분류) — 흔적 없는 유실만 마커 | →FR-15, FM-4 (ARCH §6 D-15 ④) |
| 35 | 스케줄 재검증 잡(신규 회차 0·명령 0) | due 링크만 존재하는 작품의 증분 잡 제출 | due 재검증 실행(빈 잡 아님) — 디스패치 = FDH-92 §3, 실효 구간 공집합 기록 | →FR-16 (ARCH §6 D-17 ④) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- **엔티티/필드**(소유·상세 ARCH §4.1, 재서술 금지): **쓰기** — `pipeline_job`(타입·작품·요청 구간 + **실효 구간**(잡 종료 시 기록 — 증분 시작점 산출 근거 §2, 신규 회차 0 잡은 공집합)·잡 설정 스냅샷(모델·임계·T)·상태·시각·실패/전환 사유) · `pipeline_step_state`(노드×단위·상태·판정값·격리율·`updated_at` — heartbeat 겸용). **읽기** — `onboarding_config`(존재·필수 재료 검증·구간 기본값 — 생성은 §1 범위 밖·등록형) · `review_command`(소화 디스패치 대상) · config(활성 프로파일). 노드 산출물 테이블은 각 노드 소유 — 러너는 `exists(unit)` 인터페이스로만 접촉(§3).
- **DDL 소유**: `onboarding_config` 테이블 마이그레이션은 **이 슬라이스가 추가**한다(ARCH §6 D-13 — 읽기·검증 주체와 소유 일치, 코드 실측에서 DDL 부재 확인분의 해소). 컬럼 = ARCH §4.1 등재 항목(작품 논리 참조·위키 진입점·블록 선택 집합·소스 토글·필러 구간 그룹·시즌 매핑 폴백). **ko.wikipedia 해소 기록 컬럼은 이 테이블에 두지 않는다**(자동 유도 배선 확정에 따라 `anime_meta` 소재로 이동, ARCH §6 D-13·D-16. 종전 "선등재·미배선" 계획 폐지). 쓰기 주체 = 등록 함수(시그니처 정본 FDH-94 §3) — 이 슬라이스는 읽기·검증만(컬럼 상세 구현 재량).
- **상태 전이**: 잡 = ARCH §4.3 정본(`queued→running→succeeded|failed`+`canceled`). 이 슬라이스 구현 세부 — 전이는 조건부 UPDATE 가드(불법 전이 0행 거부), stale `failed` 전환+새 잡 `running` 전환은 단일 트랜잭션(§2 레이스), `canceled`는 SIGTERM 핸들러만 기록. **치유 전이 `queued→failed`**(고아 정리 전용 — §2)를 구현 전이로 추가한다(ARCH §4.3 잡 전이에 등재됨).
- **트랜잭션 경계**: 노드 산출물(노드 소관) ↔ `pipeline_step_state` 완료 기록(러너 소관)은 **묶지 않는다**(산출물 먼저·기록 나중 — 2b Q2). 잡 행 전이·명령 소화 마킹은 각각 단건 트랜잭션.
- **멱등 단위**: 노드×(회차|블록|뷰) content-addressed(ARCH §5) — 스킵 권위 = 2단 검증(§2). `pipeline_step_state` 조회는 작품 기준(과거 잡 행 포함 — ERD상 잡 종속이나 재개 잡이 작품×노드×단위 최신 완료 기록을 조회).
- **운영 임계 위치**: stale 무갱신 임계·격리율 전환 임계 = 파이프라인 config(잡 설정 — 값 `[미정 — 운영 튜닝, ai-pipeline §9]` 🔴 의도적 운영 보류)·잡 시작 시 스냅샷(§2 잡 설정 주입). **격리 임계×요약 폐기 상호작용 🔴**(ARCH §6 D-15 ⑤ — 마스킹 이름 포함 요약의 통째 폐기로 정상 작품이 전환 임계를 초과할 가능성, Phase B 실데이터 실측 후 분리 여부 결정 — 의도적 운영 보류. 러너는 현행 단일 임계 집행 유지).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **외부 의존**: AWS ECS RunTask로 **실행되는 쪽**(호출은 admin-api — `[범위 밖]`). SIGTERM/SIGKILL 계약(ECS 중지 유예)·종료 코드가 admin과의 프로세스 수준 인터페이스. 러너 자신은 LLM·외부 API 직접 호출 0(케이스 23).
- **슬라이스 간 의존**: **소비** — FDH-94 §3 RunTask 파라미터 계약(파싱·검증 실행부)·FDH-89~93 노드 구현(§3 인터페이스로 감쌈)·FDH-91 매핑 검증+`mapping_correct` 소화기(②′ 진입 전 배선). **제공** — `pipeline_job`·`pipeline_step_state`(FDH-94 `v_job_status`의 원천 — `stage_states` 집계 산출 의무 §3)·재개/멱등 실행 기반(전 노드 SPEC의 "재개 권위 = DB, 오케스트레이션은 FDH-88" 이연 이행)·run trace_id(전 노드·observability). **이연 이행 확인**: FDH-93 §1("재개·잡 오케스트레이션 `[범위 밖 — FDH-88]`")·FDH-89 §1(RunTask **파싱·`pipeline_job` 구성**분)·FDH-94 §3 경계 문단("값을 파싱해 `pipeline_job` 행으로 구성") — 이 범위를 §2~3이 소화한다. `onboarding_config` **생성**은 이연받은 적 없음(§1 — 온보딩 계약 소관, 유입 = 등록형 확정 SD-1·ARCH §6 D-13. 이 슬라이스는 DDL 소유·읽기 검증 — §5).
- **테스트 스텁**: 노드 = 픽스처 노드(§3 인터페이스 구현체 — 결정적 판정값·산출물 시뮬, 실 LLM 0) · 시계 주입(stale 임계 판정) · DB = 테스트 스키마. 러너 테스트는 실 노드 불요(인터페이스 계약 검증은 각 노드 SPEC 몫).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. CLI 엔트리 — 파라미터 파싱·검증(FDH-94 §3)·`pipeline_job` 구성·종료 코드 (→FR-16)
- [ ] 2. 동시성·생존성 — D-7 부분 유니크·stale 자기 치유(기준 max(갱신, 시작)·고아 queued 포함)·SIGTERM 핸들러·fencing(단위 경계 잡 상태 재확인) (→FR-15, FR-16)
- [ ] ✅ 체크포인트: 케이스 2~8·24·26·27 통과 — 빈 실행 금지·좀비 차단 해소·레이스 확인
- [ ] 3. DAG 러너 코어 — 노드 인터페이스(§3 — **verdict 분모 = 계획 단위·`rerun_policy` 선언 포함**)·순서/병렬·종료 조건 집행(차단/전환)·`pipeline_step_state` 영속 (→FR-16, NFR-2)
- [ ] 4. 멱등·재개 — 2단 스킵·드리프트 마커(**선언 제외·"갱신 대상" 분류** — ARCH §6 D-15 ④)·산출물 먼저/기록 나중 (→FR-15, NFR-1)
- [ ] ✅ 체크포인트: 케이스 1·9~14·28·30·34 통과 — PRD EV-10 재개 권위분·②′ 배선·fencing·분모·드리프트 분류 확인
- [ ] 5. 증분 실행 모드 — 시작점 산출·실효 구간 기록(**성공 단위**)·명령 소화 디스패치(**시점 가드·파급 완결 마킹**)·`mapping_correct` 선행 (→FR-16)
- [ ] 6. 잡 설정 주입·스냅샷 + trace_id 발급·전파 + P9 경보 배선(observability — **드리프트 마커와 별도로 "갱신 대상" 건수 집계 지표 포함**, ARCH §6 D-15 ④) (→FR-16, NFR-2)
- [ ] 7. `onboarding_config` DDL 마이그레이션 — 소유 이행(§5 컬럼 등재 — 해소 기록 컬럼 제외(`anime_meta` 소재), ARCH §6 D-13·D-16) (→FR-16)
- [ ] ✅ 체크포인트: 케이스 15~23·25·29·31~33 통과 — 증분·주입·관통·실효 구간·소화 시점/마킹 확인

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- **동시 제출 레이스**(둘 다 stale 감지 후 진입) → stale 전환+`running` 전환 단일 트랜잭션 — DB 부분 유니크가 한쪽만 통과(§2).
- **`episode_range` 끝 > 소스 최신** → 러너는 형식 검증만 — 실측 절단·갭 판정은 ① 수집 종료 조건(FDH-89) 몫(러너는 판정 결과 집행).
- **노드 unhandled 예외** → 그 단위 실패 기록 + 노드 종료 조건 판정으로 승격(격리-진행/차단) — 예외를 삼키고 진행하는 경로 없음(FM-4).
- **`canceled` 후 재제출** → 정상 재개(완료 단위 스킵 — 케이스 9와 동일 경로).
- **재제출 시 파라미터 변경**(다른 구간·토글) → 새 잡으로 정상 실행 — 멱등은 단위 수준이라 겹치는 단위만 스킵.
- **DB 연결 실패**(엔트리 시점) → 행 기록 불가 — 관측 경보+비0 종료(2b Q4의 무효 anime_id와 동일 채널).
- **명령 소화 중 일부 실패** → 실패 명령만 미소화 잔존(다음 증분 잡 재시도) + P9 마커 — 전체 잡 실패로 승격하지 않음(비차단).
