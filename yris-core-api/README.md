# yris-core-api

Yris 인증/가이드 서버. 가이드 조회(게이팅)·검색·진행도·auth 통합을 담당한다. 자기 논리 DB(`yris_core`)만 읽고 쓴다.

## 스택

- Spring Boot 4.1 / Java 25 / Gradle 9.9.1 (Wrapper 포함 — JDK 25만 있으면 됨)
- Spring MVC + Spring Data JPA + Flyway / PostgreSQL
- 베이스 패키지: `com.yris.core`
- 스키마 권위는 **Flyway 단독**이다 (`ddl-auto: none`). 첫 마이그레이션은 FDH-99가 `V1`으로 넣는다.

## 사전 요구

- **JDK 25**
- **Docker 데몬** — 테스트 DB와 로컬 실행이 모두 Testcontainers로 PostgreSQL을 띄운다. 임베디드 DB 폴백은 두지 않았다.

## 실행

```bash
./gradlew bootTestRun     # 로컬 실행 — Testcontainers가 PostgreSQL을 띄운다 (compose 불필요)
./gradlew test            # 단위 · 슬라이스 · ArchUnit
./gradlew integrationTest # @SpringBootTest 통합 테스트
./gradlew spotlessApply   # 포맷 자동 정리 — 커밋 전 실행
```

`./gradlew bootTestRun`은 `bootRun`과 마찬가지로 **Ctrl+C 전까지 떠 있다** — 진입점은
`src/test/java/com/yris/core/TestYrisCoreApplication.java`이고, `TestcontainersConfiguration`이
붙은 채로 부팅해 컨테이너 PostgreSQL을 물고 8080에서 대기한다.

`./gradlew bootRun`으로 띄우려면 외부 PostgreSQL과 `SPRING_DATASOURCE_*` 환경변수가 필요하다 (키 목록은 `.env.example`).

## 시드 데이터

`bootTestRun`은 **빈 DB**로 뜬다. 화면을 채우려면 서버가 뜬 뒤 시드를 넣는다.

```bash
YRIS_ASSET_BASE_URL=https://cdn.yris.test ./gradlew bootTestRun   # 먼저 서버
scripts/seed-local.sh                                             # 별 터미널
```

`YRIS_ASSET_BASE_URL`은 기본값이 없다 — 비우면 커버가 상대 경로로 나간다. 위 값은 FE의 MSW 픽스처
(`yris-core-web/src/mocks/handlers.ts`)와 커버 URL이 **문자 단위로 같아지는** 값이다.

### 왜 `db/migration`이 아닌가

거기는 스키마 권위(Flyway 단독)의 자리다. 데모 데이터를 넣으면 **배포 환경까지 따라간다.**
그래서 손으로 돌리는 개발 편의 스크립트로 분리했다.

Testcontainers의 호스트 포트가 매 실행마다 바뀌므로 스크립트는 포트를 묻지 않는다 — 이미지
(`postgres:17-alpine`)로 컨테이너를 찾아 `docker exec psql`로 직접 넣는다. 같은 이미지 컨테이너가
2개 이상이면 어느 쪽이 이 서버의 DB인지 알 수 없어 **멈춘다**(엉뚱한 DB를 `TRUNCATE` 하지 않는다).

### 무엇이 들어가나

목 픽스처와 같은 **게시 섹션 3개**(`now-trending`·`beginner-friendly`·`long-running`)에 더해,
**응답에 도달하면 안 되는 2건**을 일부러 심었다. 화면에 안 보이는 것이 정상이자 확인 대상이다.

| 심은 것                             | 기대 동작                                                           |
| ----------------------------------- | ------------------------------------------------------------------- |
| `closed` 작품을 `now-trending`에 편성 | 카드로 안 나오고 `itemCount`도 **2로 유지**된다 (화이트리스트 조인)  |
| `draft-only` 섹션 (`curation_published`에 행 없음) | 부트스트랩에 slug가 안 내려가고, `/items`로 직접 쳐도 **404**  |

```bash
curl 'localhost:8080/v1/main?lang=ko'                              # 섹션 3개, draft-only 없음
curl 'localhost:8080/v1/curation-sections/now-trending/items?lang=ko'  # items 2개
curl 'localhost:8080/v1/curation-sections/draft-only/items?lang=ko'    # 404
```

시드 마지막 쿼리는 `orphan_translations`·`shared_translations`를 찍는다. **둘 다 0이 정상**이다 —
하나라도 0이 아니면 번역 GC 트리거나 1:1 규약이 샜다는 뜻이다.

## CI (`.github/workflows/pr-ci.yml`)

develop/main 대상 PR마다 두 잡이 돈다.

1. **build-test** — Spotless(포맷) · Checkstyle(전 소스셋) · `test` · `integrationTest`. 브랜치 보호의 필수 체크로 걸 것.
2. **ai-review** — `needs: build-test`라 **테스트를 통과한 PR에만** Claude(`claude-sonnet-5`)가 리뷰를 남긴다. 참고용(advisory)이라 필수 체크로 걸지 말 것. Gemini 리뷰는 워크플로에 주석 처리되어 있다.

### 사용 준비 (레포 Settings)

- Secret `CLAUDE_CODE_OAUTH_TOKEN` — `claude setup-token`으로 발급
- Variable `ENABLE_AI_REVIEW` = `true` — 없으면 ai-review는 조용히 스킵
- [Claude GitHub App](https://github.com/apps/claude) 설치
- 라벨 `dependencies`, `ci` 생성 (Dependabot용)
- `develop` 브랜치 생성 — Dependabot PR의 대상 브랜치다(2단 병합)
- 브랜치 보호에 `build-test`를 required status check로 등록 (`ai-review`는 등록하지 않는다)

## 문서

설계·컨벤션의 정본은 `yris-docs/context/`다. 레포 로컬 실행 사실은 [CLAUDE.md](./CLAUDE.md)에 있다.
