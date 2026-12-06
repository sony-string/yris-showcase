# Backend CI 전략 & 적용 가이드

> **SSOT**: 백엔드 CI의 정본은 이 문서 하나다 — 상단은 **전략**(확정/미결/제안), [적용 가이드](#적용-가이드) 이하는 **구현 how-to**(워크플로 해부·적용 체크리스트·설정 전문 부록). `backend` 레포 `CLAUDE.md`·워크플로 파일에는 요약·링크만 둔다.

PR 파이프라인의 잡·스텝 구성, 테스트 계층 ↔ Gradle 태스크 ↔ CI 스텝 매핑, 머지 게이트, 그리고 이 구성을 서비스 레포에 적용하는 절차를 다룬다. 아래는 이 문서 소관이 아니다 — 링크로 위임하고 재서술하지 않는다.

- 테스트 계층 기준 자체 → [testing.md](./testing.md)
- ArchUnit 룰셋 내용 → [backend-module.md](./backend-module.md) §3
- git·브랜치 전략·공통 CI 원칙(테스트 통과 후 AI 리뷰 등) → 루트 [conventions.md](../conventions.md) · D-13

## 확정

| 항목 | 내용 | 근거 |
|---|---|---|
| 파이프라인 골격 | PR → `build-test`(포맷·컨벤션·테스트, **필수 체크**) → 통과 시에만 `ai-review`(Claude+Gemini, **advisory** — 필수 체크 금지) | D-13(테스트 통과 후 AI PR 리뷰). 구현은 아래 [적용 가이드](#적용-가이드) |
| 테스트 스텝 분리 | `build-test`의 테스트는 **2스텝** — `./gradlew test`(단위·슬라이스) + `./gradlew integrationTest`(`@SpringBootTest` 통합, 별도 태스크). 단일 `test` 호출로 합치지 않는다 | [testing.md](./testing.md) 4계층 "통합은 별도 Gradle 태스크 분리"(확정), 루트 [conventions.md](../conventions.md) 테스트 절(분리 운영), 스텝 분할 = 실패 원인 가독성(기존 CI 설계 원칙과 동일 논리). 2026-07-07 합의 |
| ArchUnit 룰 CI 포함 | 구조 룰(→ [backend-module.md](./backend-module.md) §3)은 plain JUnit 테스트로 **`test` 태스크 소속** — `build-test` 필수 체크에 자동 포함. **스캐폴딩 첫 PR부터**. 별도 CI 스텝·태스크는 두지 않는다 — 룰 위반은 test 스텝 실패 + 리포트의 `*ArchTest` 클래스명으로 식별(기계장치 최소화, 단일 모듈 표준 취지). 분리 필요성이 실증되면 그때 `archTest` 태스크 검토 | [testing.md](./testing.md)·[backend-module.md](./backend-module.md) §7 "스캐폴딩 첫 PR부터 CI 포함"(확정). 2026-07-07 합의 |
| 테스트 DB — PostgreSQL 단일 엔진(Testcontainers) | **전 계층 PostgreSQL — 공급 = Testcontainers**(JVM당 static 싱글턴). 로컬·CI가 같은 경로를 타므로 **CI에 `services: postgres`를 두지 않고**, 테스트용 docker-compose도 없다. H2 의존은 클래스패스에서 제거 | [testing.md](./testing.md) 테스트 DB 절(정본 — 구 D-46), D-08 |
| 크로스 레포 계약 테스트 — `yris_core` 스키마 동기화 (구 D-70) | 크로스 DB 쓰기의 스키마 소유 문제(D-37 — `yris_core` 스키마는 core 소유(Flyway)인데 어드민이 그 테이블에 쓴다)를 **계약 테스트 CI 게이트**로 닫는다. **양방향**: ① **admin CI** — `yris-core-api` 레포를 추가 체크아웃(같은 org — `actions/checkout` 2회)해 Testcontainers/PostgreSQL에 core의 `db/migration` **원본 `.sql`을 파일명 순서로 실행**해(⚠️ 2026-08-14 정정 — 구현은 Flyway를 쓰지 않는다. 남의 DB에 이력 테이블을 만들지 않기 위함 · 배선 정본 [cross-database.md](./cross-database.md) §7) 적용한 뒤 어드민의 `yris_core` 접근 리포지토리 테스트를 실행 ② **core CI**(더 빠른 피드백) — core-api PR에 마이그레이션 파일 변경이 감지되면 admin의 계약 테스트 스위트를 트리거(`repository_dispatch` 또는 체크아웃 후 직접 실행) — 깨짐이 원인(스키마 변경) PR 단계에서 드러난다. 마이그레이션/릴리스 순서 규약 등 세부는 CI 구현에서 확정 | D-37의 대가(스키마 = 서비스 간 계약)를 상쇄. 구속: `yris-core-api`(변경 감지·트리거) · `yris-admin-api`(스위트 소유) |
| 통합 테스트 실행·게이팅 시점 | `integrationTest`는 **develop·main 대상 PR 모두** 실행·게이팅한다. 구현은 `build-test` 잡 내 조건부 스텝(`github.event_name == 'pull_request'`) — push 트리거(캐시 시드)에서만 스킵. required check는 `build-test` 하나로 develop/main 모두 커버 | 2026-07-07 합의 |
| 머지 게이트 | required status check = **`build-test` 잡 단위** 하나. 스텝이 늘어도 잡 이름 불변 → 브랜치 보호 설정 무변경. `ai-review`는 **필수 체크 금지**(advisory 설계) | D-13, 아래 [적용 가이드](#적용-가이드) 체크리스트 ⑦. 2026-07-07 합의 |
| 워크플로 배포 방식 — 템플릿 복사 | 서비스 레포(D-14: `yris-core-api`·`yris-admin-api`·`yris-cowatch-api`)마다 이 구성을 **복사 적용**한다 — 초기 동일성은 `yris-spring-api-template`이 보장, 이후 레포별 자체 진화. org-level **reusable workflow는 두지 않는다** — 레포 3개 규모에 중앙 레포·버전 태깅 기계장치는 과투자(시크릿·Variables는 어차피 레포별). 드리프트가 실제 문제로 실증되면 그때 전환 재평가 | 2026-07-07 합의 |
| 브랜치 흐름 · Dependabot 대상 | 병합 방향은 **2단**: 작업 브랜치 ─PR→ `develop` ─PR→ `main` ─태그→ 배포(D-13) — 두 단 모두 동일 게이트(단위·슬라이스+통합). Dependabot PR도 **develop 대상**(`target-branch: "develop"` — gradle·actions 두 항목 모두) — 기본 브랜치(main) 직행이면 develop 미경유 의존성 변경이 생긴다. Dependabot PR도 develop 대상 PR로서 통합 테스트까지 게이팅된다. **선행 조건: develop 브랜치 생성** — 없는 브랜치를 대상으로 지정하면 Dependabot이 PR을 못 연다 | D-13, 2026-07-07 합의 |

**테스트 계층 → 태스크 → CI 스텝 매핑** ([testing.md](./testing.md) 4계층 기준):

| 계층 | Gradle 태스크 | CI 스텝 |
|---|---|---|
| plain JUnit — entity 불변식·순수 클래스 | `test` | 단위·슬라이스 테스트 |
| Mockito 단위 — service | `test` | 단위·슬라이스 테스트 |
| `@WebMvcTest` 슬라이스 — controller | `test` | 단위·슬라이스 테스트 |
| `@SpringBootTest` 통합 | `integrationTest` | 통합 테스트 — develop·main 대상 PR 모두 |
| ArchUnit 구조 룰 | `test` | 단위·슬라이스 테스트 |

> **DB**: DB를 두드리는 계층(`@DataJpaTest` 슬라이스·`@SpringBootTest` 통합)은 전부 **PostgreSQL — Testcontainers가 자체 기동**한다([testing.md](./testing.md) 테스트 DB 절, 구 D-46). service/controller/ArchUnit 계층은 DB 무접근.

## 🔴 미결

- **통합 태스크 분리 구현 방식** — **`src/integrationTest` 소스셋으로 확정**(구 D-46 3항 — `@Tag` 방식 비채택).
- 🔴 **게이팅 관련 ArchUnit 룰** (backend-module 미결정 3) — 룰이 확정돼도 같은 자리(`test` 태스크)에 추가되므로 **CI 변경 불요**. CI 관점 후속 조치 없음 — 추적만.
- 🔴 **Testcontainers 세부** — 테스트 DB 공급이 Testcontainers로 확정([testing.md](./testing.md))이라 `services: postgres`는 불요. 남는 세부(이미지 버전·pgvector 필요 여부·마이그레이션 시딩 방식)는 스캐폴딩 시 확정.
- 🔴 **계약 테스트 세부** — 확정 표의 크로스 레포 계약 테스트(구 D-70)의 트리거 방식(`repository_dispatch` vs 직접 실행)·마이그레이션/릴리스 순서 규약은 CI 구현에서 확정.
- 🔴 **레포별 머지 게이트 매트릭스** — 루트 [conventions.md](../conventions.md) CI/CD 절 소관(현재 공백 — 갭 랭킹 1번). 이 문서는 backend 행(위 머지 게이트 확정)만 공급 — 루트 절 확장 시 반영.
- 🔴 **CD(태그 기반 배포 워크플로) 미설계** — 현 CI는 PR 검증만, 배포 잡 없음. D-13 "태그 기반 배포"의 워크플로 실체는 배포 ARCH(S10 런북 계열)에서 확정 — 이 문서는 PR 검증 CI만 소관.

## 제안 (팀 미합의 — 채택 시 본문 승격)

- **통합 테스트를 샤드로 나눠 병렬 잡으로 돌리고, `build-test`는 모든 잡의 통과를 확인하는 잡으로 둔다** — 적용 대상: `yris-cowatch-api`
  - 근거: 통합 테스트를 `build-test` 잡 안에서 순서대로 돌리면 PR 워크플로가 18~21분 걸린다. private 레포의 GitHub 호스팅 러너는 2 vCPU라 한 잡 안에서 테스트 JVM을 늘려도 빨라지지 않는다. 잡을 나누면 잡마다 러너가 따로 배정돼 동시에 돈다.
  - 잡 구성:
    1. `lint-unit` — Spotless · Checkstyle · `./gradlew test`
    2. `integration-test` — GitHub Actions matrix로 같은 잡을 샤드(통합 테스트를 나눈 묶음) 수만큼 띄워, 샤드마다 `./gradlew integrationTest -PitShard=<샤드 이름>`을 돈다. `yris-cowatch-api`는 샤드 3개
    3. `build-test` — 1과 2가 모두 통과해야 통과한다
    4. `ai-review` — `build-test`가 통과한 뒤에만 돈다

    1과 2는 동시에 시작한다.
  - 그대로 지키는 것: 브랜치 보호의 required status check는 여전히 `build-test` 하나라 설정을 바꾸지 않는다. develop·main에 push될 때(Gradle 캐시를 채우려고 도는 실행)는 통합 테스트 없이 1만 돈다.
  - 샤드 나누는 법: 샤드 경계는 레포의 `build.gradle`(`itShard` 속성)에 둔다. 앞 샤드들은 포함할 테스트 클래스 패턴으로 정하고, 마지막 샤드는 "앞 샤드에 들지 않은 모든 클래스"로 정한다. 그래서 새 테스트 클래스를 추가해도 어느 샤드에서도 빠지지 않는다. 샤드별 실행 시간이 비슷해지게 나눈다.
  - 재시도 상한: 실패한 테스트를 다시 돌리는 상한(test-retry 플러그인의 `maxFailures`)은 샤드마다 따로 센다. 그래서 전체에 허용할 값을 샤드 수로 나눠 잡는다. `yris-cowatch-api`는 샤드마다 3이다.
  - 예상 효과: 로컬 측정에서 가장 오래 걸린 샤드가 약 5분이다. 러너 준비와 컴파일 1~1.5분을 더하면 PR 워크플로는 약 6~6.5분이 된다.
  - 확정 표와 달라지는 곳: 확정 표의 "테스트 스텝 분리"와 "통합 테스트 실행·게이팅 시점" 행은 통합 테스트를 `build-test` 잡 안의 스텝으로 둔다. 이 제안은 통합 테스트를 별도 잡으로 옮긴다.
  - 승격 조건: 첫 PR CI에서 샤드별 실행 시간을 확인하고 팀이 합의하면, 위 두 행과 루트 [conventions.md](../conventions.md)의 「레포별 머지 게이트 매트릭스」 표에서 `yris-cowatch-api` 행을 이 구성으로 고친다.

---

## 적용 가이드

이 CI 구성을 **서비스 레포에 그대로 옮겨 적용**할 수 있도록 정리한 how-to다. PR을 열면 ① 포맷·컨벤션·테스트 검증(`build-test`)이 돌고, ② 통과한 PR에 한해 Claude + Gemini가 자동으로 코드 리뷰 코멘트를 남긴다(`ai-review`).

> backend 서비스 레포 분리(D-14: `yris-core-api` · `yris-admin-api` · `yris-cowatch-api`) 후에는 레포마다 이 구성을 동일하게 적용한다. 조직 템플릿 레포 `yris-spring-api-template`이 생기면 아래 체크리스트의 "파일 복사" 단계는 템플릿이 대체한다.

```
PR 생성/재오픈/리뷰준비 (develop·main 대상)
        │
        ▼
┌───────────────────────────────┐   실패 ──▶ 머지 차단 (AI 리뷰도 실행 안 됨)
│ build-test (필수)              │
│  Spotless 포맷 검사             │
│  Checkstyle 컨벤션              │
│  ./gradlew test               │ ← 단위·슬라이스 (plain JUnit·Mockito·@WebMvcTest·ArchUnit)
│  ./gradlew integrationTest    │ ← @SpringBootTest 통합 — develop·main 대상 PR 모두
└─────────┬─────────────────────┘
          │ 성공 + ENABLE_AI_REVIEW=true + PR 첫 오픈류 이벤트
          ▼
┌─────────────────────┐   실패해도 ──▶ CI는 통과 (advisory)
│ ai-review (참고용)    │
│  Claude 인라인 리뷰   │
│  Gemini 구조화 리뷰   │
└─────────────────────┘
```

### 1. 구성 파일 한눈에 보기

| 파일 | 역할 |
| --- | --- |
| `.github/workflows/pr-ci.yml` | CI 본체. `build-test` + `ai-review` 두 잡 |
| `.github/dependabot.yml` | Gradle 의존성·Actions 버전 주간 자동 업데이트 PR |
| `.gemini/commands/gemini-review.toml` | Gemini 리뷰용 한국어 커스텀 명령 (`/gemini-review`) |
| `yris/build.gradle` | Spotless(포맷) + Checkstyle(컨벤션) 플러그인 설정 |
| `yris/config/checkstyle/checkstyle.xml` | Checkstyle 규칙 (네이밍·import·구조만) |
| `yris/gradle.properties` | Gradle 빌드 캐시·병렬 빌드 옵션 |

> **경로 주의**: 현 backend 레포는 Gradle 프로젝트가 루트가 아닌 `yris/` 하위에 있다. 워크플로의 `working-directory`, Dependabot의 `directory`가 모두 이 구조를 전제하므로, 프로젝트가 레포 루트에 있는 레포는 [5단계 체크리스트](#5-새-레포에-적용하기-체크리스트)의 경로 수정을 반드시 반영해야 한다.

### 2. CI 본체: `pr-ci.yml` 해부

#### 2.1 언제 실행되나 (트리거)

```yaml
on:
  pull_request:
    types: [opened, reopened, ready_for_review, synchronize]
    branches: [develop, main]   # develop / main 으로 가는 PR에서만
  push:
    branches: [develop, main]   # 머지 시 Gradle 캐시 시드(이후 PR이 복원해 콜드빌드 방지)
```

- **`pull_request`**: develop/main을 대상으로 하는 PR에서 열림·재오픈·draft 해제·커밋 추가(synchronize) 시마다 실행.
- **`push`**: PR이 머지되어 develop/main에 push가 발생할 때도 실행된다. 검증 목적보다는 **Gradle 캐시를 저장(시드)하는 역할**이 크다. `setup-gradle` 액션은 캐시 오염 방지를 위해 PR에서는 캐시를 읽기만 하므로, push 트리거가 없으면 캐시를 채우는 주체가 없어 모든 PR이 콜드 빌드가 된다.
- `paths-ignore`는 **의도적으로 쓰지 않는다**. 문서만 고친 PR에서 워크플로가 아예 실행되지 않으면, `build-test`를 필수 체크로 걸어둔 경우 체크가 영원히 "대기 중"으로 남아 머지가 막히는 GitHub Actions의 대표적인 함정이 있기 때문이다.

#### 2.2 중복 실행 취소 (concurrency)

```yaml
concurrency:
  group: ${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true
```

같은 PR에 커밋을 연달아 푸시하면 이전 실행을 자동 취소하고 최신 커밋만 검증한다. 러너 시간 절약용.

#### 2.3 `build-test` 잡 — 포맷 · 컨벤션 · 테스트

| 스텝 | 하는 일 |
| --- | --- |
| `actions/checkout@v7` | 코드 체크아웃 |
| `actions/setup-java@v5` | JDK 25 (Amazon Corretto) 설치 |
| `gradle/actions/setup-gradle@v6` | Gradle 의존성·빌드 캐시 복원/저장 |
| `./gradlew spotlessCheck` | **포맷 검사** — google-java-format 규칙 위반 시 실패 |
| `./gradlew checkstyleMain checkstyleTest` | **컨벤션 검사** — 네이밍·import·구조 (경고 0개 요구) |
| `./gradlew test` | **단위·슬라이스 테스트** — plain JUnit·Mockito·`@WebMvcTest`·ArchUnit 구조 룰 |
| `./gradlew integrationTest` | **통합 테스트**(`@SpringBootTest`) — develop·main 대상 PR에서 실행(push 캐시 시드에선 스킵) |

설계 포인트:

- **`defaults.run.working-directory: ./yris`** — 모든 `run` 스텝이 `gradlew`가 있는 `yris/`에서 실행된다.
- **캐시 전략**: `cache-read-only: ${{ github.event_name == 'pull_request' }}` — PR에서는 캐시를 읽기만 하고(오염 방지), develop/main에 push될 때만 캐시를 저장한다. `setup-gradle`은 `~/.gradle`(Gradle User Home)을 통째로 캐시하므로 프로젝트가 하위 폴더에 있어도 무관하다.
- **Gradle 태스크를 스텝별로 나눠 호출**하는 것은 의도적이다. `build` 한 방이 더 빠르지만, 실패 시 GitHub UI에서 "포맷 때문인지 / 컨벤션 때문인지 / 어느 테스트 계층 때문인지"가 스텝 이름으로 바로 구분된다.
- **통합 테스트는 조건부 스텝** — `if: github.event_name == 'pull_request'`. develop·main 대상 PR에서 모두 실행되고, push(캐시 시드)에서만 스킵된다. 근거·게이팅 규칙은 상단 [확정](#확정) 절.
- **테스트 DB는 Testcontainers가 자체 기동** — DB를 두드리는 테스트는 계층 무관 실 PostgreSQL을 Testcontainers 싱글턴으로 띄운다(GitHub 호스티드 러너에 도커 기본 탑재). `services: postgres`·docker-compose 배선이 CI에 없다([testing.md](./testing.md) 테스트 DB 절 — 구 D-46).
- **`timeout-minutes: 15`** — 행(hang) 상태로 러너 시간을 무한정 소모하지 않게 한다.
- **포맷 vs 컨벤션 역할 분담**: 들여쓰기·공백·줄바꿈 같은 "포맷"은 Spotless(google-java-format)가 전담하고, Checkstyle은 포맷터가 못 잡는 네이밍·import·구조만 검사한다. 두 도구가 같은 항목을 두고 싸우지 않도록 Checkstyle에서 포맷 전용 모듈을 뺐다.

#### 2.4 `ai-review` 잡 — Claude + Gemini 자동 리뷰

실행 조건이 3중으로 걸려 있다:

```yaml
ai-review:
  needs: build-test          # ① build-test 통과해야만 (깨진 PR엔 리뷰 안 함)
  if: >-
    ${{ vars.ENABLE_AI_REVIEW == 'true'                 # ② 레포 Variable로 on/off
        && github.event_name == 'pull_request'
        && contains(fromJSON('["opened","reopened","ready_for_review"]'),
                    github.event.action) }}             # ③ 커밋 추가(synchronize)마다는 실행 안 함
```

- ① **깨진 PR엔 리뷰하지 않는다** — 어차피 고쳐야 할 코드에 토큰을 쓰지 않는다.
- ② **`ENABLE_AI_REVIEW` 레포 Variable**이 `'true'`일 때만 동작한다. 끄고 싶으면 값만 바꾸면 된다(워크플로 수정 불필요).
- ③ PR을 **처음 열 때 / 다시 열 때 / draft 해제할 때만** 리뷰한다. 커밋을 푸시할 때마다(synchronize) 리뷰하면 토큰·무료 쿼터가 빠르게 소진된다.

두 리뷰 스텝 모두 `continue-on-error: true`다. **AI 리뷰는 참고용(advisory)** 이며, 리뷰 실패(쿼터 소진, API 장애 등)가 CI를 깨뜨리지 않는다. 그래서 `ai-review`를 브랜치 보호의 필수 체크로 걸면 안 된다.

##### Claude 리뷰 (`anthropics/claude-code-action@v1`)

- 인증: `claude_code_oauth_token` 시크릿 (Claude Pro/Max 구독의 OAuth 토큰 — 발급법은 5단계 참고). API 키 과금 없이 구독 요금제로 실행된다.
- `track_progress: true` — PR에 진행 상황 트래킹 코멘트를 만들고 PR 컨텍스트를 자동 주입한다.
- 프롬프트로 리뷰 관점을 지정한다: 버그·동시성/트랜잭션·입력 검증·예외 처리·API 하위 호환성·Spring 관례.
- **핵심 설정 두 가지** (이게 없으면 리뷰 결과가 코멘트로 안 달린다):
  - `claude_args`의 `--allowedTools`에 `mcp__github_inline_comment__create_inline_comment`를 명시적으로 허용해야 실제 인라인 코멘트가 게시된다.
  - 프롬프트에서 해당 도구를 `confirmed: true` 옵션과 함께 쓰도록 지시해 버퍼링 없이 바로 게시하게 한다.

##### Gemini 리뷰 (`google-github-actions/run-gemini-cli@v0.1.22`)

- 인증: `GEMINI_API_KEY` 시크릿 (Google AI Studio 무료 키 가능).
- 코멘트 게시 경로: 워크플로의 `GITHUB_TOKEN`을 **github MCP 서버**(Docker 이미지 `ghcr.io/github/github-mcp-server`)에 넘겨, PR 읽기·리뷰 코멘트 작성 도구만(`includeTools`) Gemini에게 제공한다.
- 리뷰 로직: 공식 [code-review 확장](https://github.com/gemini-cli-extensions/code-review)을 `extensions`로 로드하고, 그 위에 얹은 **한국어 커스텀 명령** `.gemini/commands/gemini-review.toml`을 `prompt: '/gemini-review'`로 실행한다. 출력 구조(파일별 `## File:` / 라인별 `### L<n>: [SEVERITY]` / Suggested change 블록)는 확장의 규칙을 따르되 서술은 전부 한국어다.
- `GEMINI_CLI_TRUST_WORKSPACE: "true"` — CI 같은 비대화형 환경에서 trusted-folder 확인 프롬프트에 막히지 않게 한다.

### 3. Dependabot: 의존성 자동 업데이트

매주 Gradle 의존성과 GitHub Actions 버전을 확인해 업데이트 PR을 연다. 소규모 팀의 PR 피로를 줄이려고 **minor/patch는 하나의 PR로 그룹핑**한다 (major는 개별 PR).

```yaml
# 경로: .github/dependabot.yml
version: 2
updates:
  # Gradle 프로젝트는 레포 루트가 아닌 /yris 하위에 있다.
  - package-ecosystem: gradle
    directory: /yris
    target-branch: "develop"   # 통합 브랜치 대상 (확정 절). develop 생성 전엔 이 줄 제외 — 없는 브랜치면 PR 못 염
    schedule:
      interval: weekly
    open-pull-requests-limit: 5
    groups:
      gradle-minor-patch:
        update-types:
          - minor
          - patch
    labels:
      - dependencies

  # GitHub Actions 워크플로(.github/workflows)
  - package-ecosystem: github-actions
    directory: /
    target-branch: "develop"   # 통합 브랜치 대상 (확정 절). develop 생성 전엔 이 줄 제외
    schedule:
      interval: weekly
    open-pull-requests-limit: 5
    groups:
      actions-minor-patch:
        update-types:
          - minor
          - patch
    labels:
      - dependencies
      - ci
```

알아둘 것:

- Dependabot PR도 develop/main 대상이면 위의 CI를 그대로 통과해야 머지된다.
- `labels`에 적은 라벨(`dependencies`, `ci`)이 **레포에 미리 만들어져 있어야** 붙는다 (5단계 참고).
- Dependabot은 기본적으로 **레포의 기본 브랜치**로 PR을 연다. YRIS backend는 통합 브랜치가 `develop`이므로 두 항목 모두 `target-branch: "develop"`을 명시한다(확정 절). Dependabot PR도 develop 대상 PR로서 통합 테스트까지 게이팅된다.
- `build.gradle` 안의 문자열 버전(`googleJavaFormat('1.27.0')`, checkstyle `toolVersion`)은 Dependabot이 추적하지 못한다 → 수동 업데이트 대상.

### 4. Gradle 쪽 준비물 (Spotless + Checkstyle)

CI의 `spotlessCheck`/`checkstyleMain` 스텝이 동작하려면 빌드 스크립트에 아래 설정이 있어야 한다.

#### 4.1 `build.gradle` — 플러그인 + 설정 블록

```groovy
plugins {
    id 'java'
    id 'org.springframework.boot' version '4.1.0'
    id 'io.spring.dependency-management' version '1.1.7'
    id 'com.diffplug.spotless' version '7.0.2'   // 포맷
    id 'checkstyle'                               // 컨벤션
}

// 포맷: Spotless(google-java-format)가 전담한다. `./gradlew spotlessApply`로 정리.
// 참고: palantir-java-format은 JDK 25 런타임에서 실행되지 않아(javac 내부 API 변경) google-java-format을 사용한다.
spotless {
    java {
        target 'src/**/*.java'
        googleJavaFormat('1.27.0')
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// 컨벤션: Checkstyle(Google Java Style 기반)이 네이밍·import·구조만 검사한다.
// 들여쓰기 등 포맷은 Spotless가 소유하므로 포맷 전용 모듈은 제외했다.
checkstyle {
    toolVersion = '10.21.4'
    configFile = file("${rootDir}/config/checkstyle/checkstyle.xml")
    maxWarnings = 0      // 경고도 빌드 실패로 취급
    ignoreFailures = false
}
```

> `integrationTest` 태스크는 아직 없다 — 스캐폴딩 시 신설한다(분리 구현 방식은 상단 [미결](#-미결) 절).

#### 4.2 `config/checkstyle/checkstyle.xml`

Google Java Style 기반으로 **네이밍 컨벤션 / import 위생(별표 import 금지 등) / 구조·베스트 프랙티스(NeedBraces, EqualsHashCode, MissingOverride 등) / 줄 길이 120자**만 검사한다. 전문은 [부록 C](#부록-c-configcheckstylecheckstylexml-전문) 참고 — 파일을 그대로 복사하면 된다.

`maxWarnings = 0` 무관용 정책이므로, 정당한 예외를 억제(suppress)할 수단이 아직 없다는 점은 알아둘 것. 필요해지면 `SuppressWarningsFilter` 또는 `suppressions.xml` 도입을 검토한다.

#### 4.3 `gradle.properties` — 빌드 속도

```properties
# build-cache: 태스크 출력 캐시. setup-gradle가 ~/.gradle를 캐시하므로 CI 실행 간 FROM-CACHE 복원됨.
org.gradle.caching=true
# parallel: 멀티모듈 대비(현재 단일 모듈이라 효과는 작음).
org.gradle.parallel=true
```

#### 4.4 로컬에서 CI와 같은 검사 돌려보기

PR 올리기 전에 로컬에서 미리 확인하면 CI 왕복을 아낀다. (`yris/`에서 실행)

```bash
./gradlew spotlessApply                    # 포맷 자동 수정 (spotlessCheck 실패 시 이걸로 해결)
./gradlew spotlessCheck checkstyleMain checkstyleTest test   # PR 공통 검사 (통합 제외)
./gradlew integrationTest                  # develop·main 대상 PR 공통 (태스크 신설 후)
```

### 5. 새 레포에 적용하기 (체크리스트)

#### ① 파일 복사

- [ ] `.github/workflows/pr-ci.yml`
- [ ] `.github/dependabot.yml`
- [ ] `.gemini/commands/gemini-review.toml`
- [ ] `config/checkstyle/checkstyle.xml` (Gradle 프로젝트 루트 기준 위치)
- [ ] `build.gradle`에 4.1의 `spotless`/`checkstyle` 플러그인·설정 블록 추가
- [ ] `gradle.properties`에 4.3 옵션 추가
- [ ] `integrationTest` 태스크 구성 (스캐폴딩 시 신설 — 상단 미결 절)

#### ② 경로·브랜치 수정 (자기 레포 구조에 맞게)

- [ ] `pr-ci.yml`의 `defaults.run.working-directory: ./yris` → 자기 Gradle 프로젝트 경로로. **레포 루트에 프로젝트가 있으면 `defaults` 블록 자체를 삭제**
- [ ] `dependabot.yml`의 `directory: /yris` → 같은 기준으로 수정 (루트면 `/`)
- [ ] `pr-ci.yml`의 대상 브랜치 `[develop, main]` → 팀 브랜치 전략에 맞게 (두 군데: `pull_request.branches`, `push.branches`)
- [ ] `develop` 브랜치 생성 확인 — `dependabot.yml`의 `target-branch: "develop"`은 브랜치가 있어야 동작 (없으면 그 줄 제외)
- [ ] JDK 버전·배포판(`java-version: "25"`, `corretto`)이 프로젝트와 맞는지 확인

#### ③ 시크릿 등록 — 레포 Settings → Secrets and variables → Actions → **Secrets** 탭

- [ ] `CLAUDE_CODE_OAUTH_TOKEN` — 로컬 터미널에서 `claude setup-token` 실행(Claude Pro/Max 구독 필요) → 브라우저 인증 → 출력된 토큰을 등록
- [ ] `GEMINI_API_KEY` — [Google AI Studio](https://aistudio.google.com/apikey)에서 발급 (무료 쿼터로 시작 가능)
- [ ] `WORKSPACE_REPO_TOKEN` — **`yris-admin-api` 전용**(다른 백엔드 레포엔 등록하지 않는다). 어드민 통합 테스트가 형제 레포 `yris-core-api`(private)의 마이그레이션 원본을 읽어 CI가 그 레포를 추가 체크아웃한다 — 기본 `GITHUB_TOKEN`으로는 받지 못한다. 발급 권한·등록 절차·만료 시 증상은 [cross-database.md](./cross-database.md) §8

#### ④ 변수 등록 — 같은 화면의 **Variables** 탭 (Secrets 탭 아님!)

- [ ] `ENABLE_AI_REVIEW` = `true` — 이 변수가 없거나 `true`가 아니면 `ai-review` 잡은 조용히 스킵된다

#### ⑤ Claude GitHub App 설치

- [ ] [github.com/apps/claude](https://github.com/apps/claude)에서 대상 레포에 앱 설치 (또는 로컬 Claude Code에서 `/install-github-app` 실행). claude-code-action이 PR에 코멘트를 달 때 필요하다

#### ⑥ 라벨 생성 — 레포 Issues → Labels

- [ ] `dependencies`, `ci` 라벨 생성 (없으면 Dependabot PR에 라벨이 붙지 않는다)

#### ⑦ 브랜치 보호 (권장) — Settings → Branches (또는 Rulesets)

- [ ] develop/main에 `build-test`를 **required status check**로 등록 → 검사 통과 없이 머지 불가
- [ ] develop/main에 **Require a pull request before merging → Require approvals ≥ 1**(사람 승인 리뷰 필수)를 설정 → 루트 [conventions.md](../conventions.md)의 「최소 1명 이상 사람 리뷰 통과 시 머지」 정책의 강제 수단. `build-test`(자동 상태 체크)와 사람 승인 리뷰는 **별개 게이트이며 둘 다 필수**다
- [ ] `ai-review`는 **필수 체크로 걸지 말 것** — advisory 설계라 실패해도 머지 가능해야 한다

#### ⑧ 동작 확인

- [ ] 아무 브랜치에서 소스 파일을 하나 고쳐 develop(또는 main) 대상 PR 생성
- [ ] Actions 탭에서 `BE CI` 실행 확인: `build-test` 통과 → `ai-review` 실행
- [ ] develop·main 대상 PR 모두에서 통합 테스트 스텝이 실행되는지 확인 (push 캐시 시드에선 스킵)
- [ ] PR에 Claude 트래킹 코멘트 + 인라인 코멘트, Gemini 구조화 리뷰 코멘트가 달리는지 확인
- [ ] 첫 머지 후 push 트리거로 캐시가 시드되고, **그다음 PR부터** 빌드가 빨라지는지 확인

### 6. FAQ · 트러블슈팅

**Q. AI 리뷰가 아예 실행되지 않아요 (잡이 스킵됨)**
순서대로 확인: ① `ENABLE_AI_REVIEW` 변수가 **Variables 탭**에 `true`로 있는지 (Secrets 탭에 넣으면 인식 안 됨) ② 이벤트가 opened/reopened/ready_for_review인지 — **커밋 추가(synchronize)로는 실행되지 않는 게 정상**이다. 다시 리뷰받고 싶으면 PR을 닫았다 다시 열면 된다 ③ `build-test`가 통과했는지.

**Q. 통합 테스트 스텝이 스킵돼요**
develop·main 대상 PR에서는 항상 돌아야 정상이다. 스킵이 정상인 경우는 push 트리거(머지 후 캐시 시드)뿐 — PR에서 스킵되면 `if: github.event_name == 'pull_request'` 조건과 태스크 존재 여부를 확인하라.

**Q. Claude/Gemini 리뷰 스텝이 실패했는데 CI는 초록불이에요**
정상이다. 두 스텝 모두 `continue-on-error: true`(advisory)라 리뷰 실패가 머지를 막지 않는다. Gemini는 무료 쿼터 소진(429)으로 실패하는 경우가 흔하다.

**Q. Claude가 리뷰는 했는데 인라인 코멘트가 안 달려요**
`claude_args`의 `--allowedTools`에 `mcp__github_inline_comment__create_inline_comment`가 있는지, 프롬프트에 `confirmed: true`로 게시하라는 지시가 있는지 확인. 이 두 가지가 빠지면 리뷰 내용이 로그에만 남는다.

**Q. `spotlessCheck`에서 떨어졌어요**
로컬에서 `./gradlew spotlessApply` 실행 후 커밋하면 된다. 포맷은 손으로 고치는 게 아니라 포맷터가 고친다.

**Q. 빌드가 계속 느려요 (캐시 미적용)**
캐시는 develop/main에 **push가 발생해야(=첫 머지 이후)** 시드된다. 적용 직후 첫 PR이 콜드 빌드인 것은 정상.

**Q. 포크에서 온 PR엔 AI 리뷰가 안 붙어요**
정상이다. `pull_request` 이벤트는 포크 PR에 시크릿을 노출하지 않는다. 같은 레포의 브랜치에서 PR을 여는 내부 팀 워크플로를 전제한 구성이다.

**Q. AI 리뷰를 잠시 끄고 싶어요**
레포 Variables에서 `ENABLE_AI_REVIEW`를 `false`로 바꾸면 된다. 워크플로 파일은 건드릴 필요 없다.

**Q. 문서(.md)만 고친 PR에도 CI가 도는 게 맞나요?**
맞다. `paths-ignore`를 일부러 뺐다 — 필수 체크와 조합하면 문서-only PR이 영원히 머지 불가가 되는 함정이 있어서다 (2.1 참고). 문서 PR의 빌드는 캐시 덕에 부담이 작다.

### 부록 A. `.github/workflows/pr-ci.yml` 전문

```yaml
# 경로: .github/workflows/pr-ci.yml
# 포맷 · 컨벤션 · 테스트 + AI 리뷰(build-test 통과 후에만).
name: BE CI

on:
  pull_request:
    types: [opened, reopened, ready_for_review, synchronize]
    branches: [develop, main]   # develop / main 으로 가는 PR에서만
  push:
    branches: [develop, main]   # 머지 시 Gradle 캐시 시드(이후 PR이 복원해 콜드빌드 방지)

# 같은 PR에 연속 푸시하면 이전 실행 자동 취소
concurrency:
  group: ${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true

permissions:
  contents: read

defaults:
  run:
    working-directory: ./yris   # gradlew가 들어있는 폴더

jobs:
  build-test:
    runs-on: ubuntu-latest
    timeout-minutes: 15
    # 테스트 DB는 Testcontainers가 자체 기동(전 계층 PostgreSQL — testing.md 테스트 DB 절, 구 D-46).
    # GitHub 호스티드 러너에 도커가 기본 탑재라 services: postgres 배선이 필요 없다.
    # 이미지 버전·pgvector 필요 여부는 스캐폴딩 시 확정(미결 절).
    steps:
      - name: 코드 가져오기
        uses: actions/checkout@v7

      - name: JDK 25 설치
        uses: actions/setup-java@v5
        with:
          distribution: corretto
          java-version: "25"

      - name: Gradle 설정 (의존성·빌드 캐시)
        # v6는 build-root-directory 입력이 없다. 캐시는 ~/.gradle(Gradle User Home)을
        # 전역 캐시하므로 프로젝트 위치와 무관하다. gradlew는 working-directory(./yris)에서 실행됨.
        uses: gradle/actions/setup-gradle@v6
        with:
          # push(develop·main)에선 캐시 저장(시드), PR에선 읽기 전용(캐시 오염 방지)
          cache-read-only: ${{ github.event_name == 'pull_request' }}

      - name: 포맷 검사 (Spotless)
        run: ./gradlew spotlessCheck

      - name: 컨벤션 검사 (Checkstyle)
        run: ./gradlew checkstyleMain checkstyleTest

      # 테스트 DB = 전 계층 PostgreSQL(Testcontainers 싱글턴 — 태스크가 스스로 컨테이너를 띄운다).
      - name: 테스트 (단위·슬라이스)
        run: ./gradlew test

      # 통합 테스트 — develop·main 대상 PR 모두 실행·게이팅, push(캐시 시드)에선 스킵 (전략 확정 절).
      # integrationTest 태스크 = src/integrationTest 소스셋 (스캐폴딩 시 신설 — 확정 절).
      # DB는 Testcontainers가 기동·주입 — datasource 환경변수 배선이 필요 없다.
      - name: 통합 테스트
        if: ${{ github.event_name == 'pull_request' }}
        run: ./gradlew integrationTest

  # AI 코드 리뷰 — build-test가 통과해야만 실행(needs). 깨진 PR엔 리뷰 안 함.
  # 토글: 리포지토리 Variable `ENABLE_AI_REVIEW`를 'true'로 두면 동작한다.
  # 필요한 Secret: CLAUDE_CODE_OAUTH_TOKEN(구독 OAuth), GEMINI_API_KEY(무료 API 키)
  ai-review:
    needs: build-test
    # PR 열 때/다시 열 때/리뷰 준비 시에만 (매 push(synchronize) 제외 → 토큰·쿼터 절약)
    if: >-
      ${{ vars.ENABLE_AI_REVIEW == 'true'
          && github.event_name == 'pull_request'
          && contains(fromJSON('["opened","reopened","ready_for_review"]'), github.event.action) }}
    runs-on: ubuntu-latest
    timeout-minutes: 20
    permissions:
      contents: read
      pull-requests: write   # 리뷰 코멘트 작성
      issues: read
      id-token: write        # Claude OAuth
    steps:
      - name: 코드 가져오기
        uses: actions/checkout@v7
        with:
          fetch-depth: 0

      - name: Claude 리뷰
        uses: anthropics/claude-code-action@v1
        continue-on-error: true   # 리뷰 실패가 CI를 깨뜨리지 않게(advisory)
        with:
          claude_code_oauth_token: ${{ secrets.CLAUDE_CODE_OAUTH_TOKEN }}
          track_progress: true     # 트래킹 코멘트 생성 + PR 컨텍스트 주입
          prompt: |
            REPO: ${{ github.repository }}
            PR NUMBER: ${{ github.event.pull_request.number }}

            이 PR의 변경 diff를 리뷰해줘. 다음을 중점으로 본다.
            - 버그 가능성, 동시성/트랜잭션 처리 문제
            - 입력 검증 누락, 예외 처리 누락
            - API 하위 호환성(OpenAPI 응답 스펙을 깨는 변경)
            - Spring 관례(레이어 분리, DI, 트랜잭션 경계) 준수

            구체적 이슈는 mcp__github_inline_comment__create_inline_comment 도구를 반드시
            confirmed: true 옵션과 함께 사용해 인라인 코멘트로 남기고(버퍼링/분류 없이 바로 게시),
            전반적 총평은 top-level 코멘트로 남겨라.
          # 인라인 코멘트 게시 도구를 명시적으로 허용해야 실제로 코멘트가 달린다
          claude_args: |
            --allowedTools "mcp__github_inline_comment__create_inline_comment,Bash(gh pr comment:*),Bash(gh pr diff:*),Bash(gh pr view:*)"

      - name: Gemini 리뷰
        uses: google-github-actions/run-gemini-cli@v0.1.22
        continue-on-error: true   # 무료 쿼터 소진(429) 등으로 실패해도 CI는 깨지지 않게(advisory)
        env:
          GEMINI_CLI_TRUST_WORKSPACE: "true"            # CI(비대화형)에서 trusted-folder 차단 해제
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}      # github MCP가 PR 코멘트 작성에 사용
          GEMINI_API_KEY: ${{ secrets.GEMINI_API_KEY }}
        with:
          gemini_api_key: ${{ secrets.GEMINI_API_KEY }}
          github_pr_number: ${{ github.event.pull_request.number }}
          # github MCP 서버로 "PR 리뷰 코멘트 작성" 도구를 Gemini에 제공한다
          settings: |-
            {
              "mcpServers": {
                "github": {
                  "command": "docker",
                  "args": [
                    "run", "-i", "--rm",
                    "-e", "GITHUB_PERSONAL_ACCESS_TOKEN",
                    "ghcr.io/github/github-mcp-server:v0.27.0"
                  ],
                  "includeTools": [
                    "pull_request_read",
                    "add_comment_to_pending_review",
                    "pull_request_review_write"
                  ],
                  "env": {
                    "GITHUB_PERSONAL_ACCESS_TOKEN": "${GITHUB_TOKEN}"
                  }
                }
              }
            }
          # code-review 확장 로드 (리뷰 로직 + 코멘트 게시 + code-review-commons 스킬)
          extensions: |-
            ["https://github.com/gemini-cli-extensions/code-review"]
          # 한국어 커스텀 명령 (.gemini/commands/gemini-review.toml). code-review 확장 기반.
          prompt: '/gemini-review'
```

### 부록 B. `.gemini/commands/gemini-review.toml` 전문

````toml
description = "현재 브랜치의 코드 변경을 리뷰한다 (출력 한국어)"
prompt = """
<CONTEXT>
**Code Changes**: call the `git diff -U5 --merge-base origin/HEAD` tool to retrieve the changes.
</CONTEXT>
<PROTOCOL>
Activate the `code-review-commons` skill for persona, objective, instructions and critical constraints. Then follow the exact structure and rules in the `<OUTPUT>` section.

**LANGUAGE**: 모든 서술형 텍스트(Change summary, 이슈 요약/설명, 일반 피드백)는 반드시 **한국어**로 작성하라. 단 구조 마커(`# Change summary:`, `## File:`, `### L<line>:`, `[<SEVERITY>]`)와 코드/식별자/파일경로/diff/`Suggested change` 블록은 원문 형식 그대로 유지하라.
</PROTOCOL>
<OUTPUT>
The output **MUST** be clean, concise, and structured exactly as follows.

**If no issues are found:**
# Change summary: [변경 전반을 한 문장으로 설명].
No issues found. Code looks clean and ready to merge.

**If issues are found:**
# Change summary: [변경 전반을 한 문장으로 설명].

[전체 변경에 대한 선택적 일반 피드백 — 예: 다른 PR로 분리해야 할 무관한 변경, 더 나은 일반적 접근 등. 한국어로.]

## File: path/to/file/one
### L<LINE_NUMBER>: [<SEVERITY>] 이슈를 한 문장으로 요약(한국어).
이슈에 대한 자세한 설명과 그것이 왜 문제인지(예: "null 포인터 예외로 이어질 수 있음"). 한국어로.

Suggested change:
```
while (condition) {
unchanged line;
-     remove this;
+     replace it with this;
+     and this;
but keep this the same;
}
```

### L<LINE_NUMBER_2>: [MEDIUM] 다음 문제의 요약(한국어).
이 문제에 대한 자세한 설명. 다른 위치에도 있으면 함께 언급(예: "이 파일의 L45, L67에서도 발견됨"). 한국어로.

## File: path/to/file/two
### L<LINE_NUMBER_3>: [HIGH] 다음 파일의 이슈 요약(한국어).
자세한 설명...
</OUTPUT>
"""
````

### 부록 C. `config/checkstyle/checkstyle.xml` 전문

```xml
<?xml version="1.0"?>
<!DOCTYPE module PUBLIC
        "-//Checkstyle//DTD Checkstyle Configuration 1.3//EN"
        "https://checkstyle.org/dtds/configuration_1_3.dtd">

<!--
  YRIS 백엔드 Checkstyle 설정.

  Google Java Style을 기반으로 하되, 들여쓰기/공백/줄바꿈 등 "포맷"은 Spotless(google-java-format)가
  전담하므로 여기서는 네이밍·import·구조 등 포맷터가 다루지 않는 컨벤션만 검사한다.
  들여쓰기 등 포맷은 Spotless가 소유하므로 포맷 전용 모듈은 두지 않는다.

  경고(warning)도 빌드 실패로 취급한다 — build.gradle의 maxWarnings = 0.
-->
<module name="Checker">
    <property name="charset" value="UTF-8"/>
    <property name="severity" value="warning"/>
    <property name="fileExtensions" value="java, properties, xml"/>

    <module name="LineLength">
        <property name="max" value="120"/>
        <property name="ignorePattern" value="^package.*|^import.*|a href|href|http://|https://|ftp://"/>
    </module>

    <module name="TreeWalker">
        <!-- 네이밍 컨벤션 (Google) -->
        <module name="PackageName"/>
        <module name="TypeName"/>
        <module name="MemberName"/>
        <module name="MethodName"/>
        <module name="ParameterName"/>
        <module name="LocalVariableName"/>
        <module name="ConstantName"/>
        <module name="StaticVariableName"/>
        <module name="ClassTypeParameterName"/>
        <module name="MethodTypeParameterName"/>
        <module name="InterfaceTypeParameterName"/>

        <!-- import 위생 -->
        <module name="AvoidStarImport"/>
        <module name="RedundantImport"/>
        <module name="UnusedImports">
            <property name="processJavadoc" value="true"/>
        </module>

        <!-- 구조/베스트 프랙티스 -->
        <module name="OneTopLevelClass"/>
        <module name="OuterTypeFilename"/>
        <module name="UpperEll"/>
        <module name="ArrayTypeStyle"/>
        <module name="ModifierOrder"/>
        <module name="EqualsHashCode"/>
        <module name="SimplifyBooleanExpression"/>
        <module name="SimplifyBooleanReturn"/>
        <module name="MissingOverride"/>
        <module name="FallThrough"/>
        <module name="NeedBraces"/>
        <module name="EmptyBlock">
            <property name="option" value="TEXT"/>
            <property name="tokens"
                      value="LITERAL_TRY, LITERAL_FINALLY, LITERAL_IF, LITERAL_ELSE, LITERAL_SWITCH"/>
        </module>
    </module>
</module>
```
