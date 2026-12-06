# yris-cowatch-api

Yris 같이보기 서버. 같이보기 방·영상 싱크·채팅을 담당한다. 자기 논리 DB(`yris_cowatch`)만 읽고 쓴다.

## 스택

- Spring Boot 4.1 / Java 25 / Gradle 9.9.1 (Wrapper 포함 — JDK 25만 있으면 됨)
- Spring MVC + Spring Data JPA + Flyway / PostgreSQL · Redis
- 베이스 패키지: `com.yris.cowatch`
- 스키마 권위는 **Flyway 단독**이다 (`ddl-auto: none`). `V1__create_room.sql`이 방(`room`)·참여(`room_participation`) 테이블을, `V2__create_room_host_handover.sql`이 방장 위임 기록(`room_host_handover`) 테이블을, `V3__create_cowatch_catalog.sql`이 같이보기 작품·회차 표(FDH-264)를 만든다.

## 사전 요구

- **JDK 25**
- **Docker 데몬** — 테스트와 로컬 실행이 모두 Testcontainers로 PostgreSQL·Redis·DynamoDB Local·RabbitMQ를 띄운다(브리지 장애 테스트는 Toxiproxy도). 임베디드 DB 폴백은 두지 않았다.

## 실행

```bash
./gradlew bootTestRun     # 로컬 실행 — Testcontainers가 PostgreSQL·Redis·DynamoDB Local·RabbitMQ를 띄운다 (compose 불필요, 서버 간 브리지가 그 브로커에 붙는다)
./gradlew bootTestRun --args='--spring.profiles.active=stub'   # 대체 구현(고정 방 R1·R2·R3, 가짜 작품 A1·A2, /stub/tokens) + 채팅 테스트 클라이언트(/stub/chat-test/) — 브로커에 붙지 않는다
./gradlew test            # 단위 · 슬라이스 · ArchUnit
./gradlew integrationTest # @SpringBootTest 통합 테스트 — 로컬은 JVM 3개로 나눠 돈다(-PitForks=N, CI는 1)
./gradlew spotlessApply   # 포맷 자동 정리 — 커밋 전 실행
```

`./gradlew bootTestRun`은 **Ctrl+C 전까지 떠 있다** — 진입점은
`src/test/java/com/yris/cowatch/TestYrisCowatchApplication.java`이고, 로컬 포트는 **8082**다
(core 8080·core 내부 포트 8081과 겹치지 않게). 컨테이너 포트는 qa·prod 프로파일의 8080이다.

## CI (`.github/workflows/pr-ci.yml`)

develop/main 대상 PR마다 아래 잡이 돈다. 1·2는 동시에 시작한다.

1. **lint-unit** — Spotless(포맷) · Checkstyle(전 소스셋) · `test`. develop/main push에서는 이 잡만 돌아 Gradle 캐시를 시드한다.
2. **integration-test** — `integrationTest`를 세 샤드(`bridge`·`realtime`·`rest`, matrix)로 나눠 러너 세 대에서 돈다. 샤드마다 JUnit XML을 아티팩트로 7일 남긴다.
3. **build-test** — 1·2가 모두 통과해야만 통과하는 관문 잡. 브랜치 보호의 필수 체크로 걸 것(이름을 바꾸지 않는다).
4. **ai-review** — `needs: build-test`라 **테스트를 통과한 PR에만** Claude(`claude-sonnet-5`)가 리뷰를 남긴다. 참고용(advisory)이라 필수 체크로 걸지 말 것. Gemini 리뷰는 워크플로에 주석 처리되어 있다.

샤드 경계는 `build.gradle`의 `itShard`가 소유한다 — `realtime`·`rest`는 제외로 정의돼 새 테스트 클래스도 반드시 한 샤드에서 돈다. 로컬에서 한 샤드만 돌리려면 `./gradlew integrationTest -PitShard=bridge`.

### 사용 준비 (레포 Settings)

- Secret `CLAUDE_CODE_OAUTH_TOKEN` — `claude setup-token`으로 발급
- Variable `ENABLE_AI_REVIEW` = `true` — 없으면 ai-review는 조용히 스킵
- [Claude GitHub App](https://github.com/apps/claude) 설치
- 라벨 `dependencies`, `ci` 생성 (Dependabot용)
- 브랜치 보호에 `build-test`를 required status check로 등록 (`ai-review`는 등록하지 않는다)

## 배포 (`.github/workflows/deploy.yml`)

`vX.Y.Z` 태그 push → 테스트 → 이미지 빌드 → ECR `<redacted>` push → SSM Run Command(`<redacted>`)로 서버가 컨테이너를 무중단 교체.
재배포·롤백은 `workflow_dispatch`에 기존 이미지 태그(옛 태그)를 넣는다.

- Variable `AWS_DEPLOY_ROLE_ARN` — yris-infra `environments/shared`의 `deploy_role_arns` 출력값

> ⚠ **첫 태그 배포 전 조건.** yris-infra가 cowatch 주입값(DB 자격증명·액세스 토큰 서명 키·core 내부 주소·에셋 주소·브로커 주소와 계정 `RABBITMQ_ADDRESSES`·`RABBITMQ_VIRTUAL_HOST`·`RABBITMQ_USERNAME`·`RABBITMQ_PASSWORD` — 브로커 값이 빠지면 기동에 실패한다)을
> 서버에 깔고 계정·DB를 만든 뒤(server-sync `start=yes`)에 민다. 그전에 밀면 새 컨테이너가 준비되지 못해 배포가 실패한다.
> 조건의 정본은 yris-docs SPEC-FDH-252-infra §6(넘겨받을 조건)이다.

## 이용 사건 줄 (로거 `yris.event`)

같이보기 이용 사건을 운영 로그와 따로 로거 `yris.event`의 구조화 로그 한 줄로 남긴다(`message` = `cowatch.<category>`). 운영 로그(`room.create`·`room.join`·`chat.flood.rejected` 등)와 Slack 알림은 그대로다.

| 사건 | 언제 | 사건별 칸 |
|---|---|---|
| `room_create` | 방 생성 성공 | `cowatch_title_id` · `anime_id` · `visibility` · `system_account` |
| `room_join` | 서비스에 닿은 입장 판정(성공·실패) | `outcome` · `system_account` |
| `connect` | 받아들인 STOMP CONNECT | `system_account` |
| `chat_send` | 채팅 새 항목 저장 | `system_account` |

- 공통 칸: `event_id` · `action` · `category` · `visitor_id` · `visitor_source`(`header`·`opted_out`·null) · `logged_in` · `client`(`web`·`extension`·null). 회원 번호·방 번호·IP·본문은 싣지 않는다.
- `system_account`(boolean): 사건을 낸 계정이 봇 시스템 계정인지(액세스 토큰 `kind`가 `SYSTEM`). 네 사건 모두 늘 실리고, 기록 거부여도 싣는다. 공통 칸이 아니라 사건별 칸이다(FDH-336).
- 읽는 헤더: REST(`POST /v1/rooms`·`POST /v1/rooms/{roomId}/join`)는 `X-Yris-Visitor-Id`·`X-Yris-No-Track`·`Sec-GPC`·`Origin`. 실시간은 핸드셰이크의 `Origin`·`Sec-GPC`와 CONNECT 네이티브 헤더 `X-Yris-Visitor-Id`·`X-Yris-No-Track`(철자 그대로)를 세션 속성에 둔다. 거부 신호(`1`)가 있으면 번호 없이 `opted_out`으로 남긴다. CORS 허용 헤더에 `X-Yris-Visitor-Id`·`X-Yris-No-Track`이 있다.
- 켜기: `yris.usage-events.enabled` = 환경 변수 `YRIS_USAGE_EVENTS_ENABLED`, 기본 `false`(꺼져 있어도 헤더 읽기·요청 처리는 같다). 켤 때는 yris-infra `environments/prod`의 `module "cowatch_api"` `environment_variables`에 `YRIS_USAGE_EVENTS_ENABLED = "true"`를 넣고 `-target=module.cowatch_api`로 apply한 뒤 `workflow_dispatch`로 다시 배포한다. 끌 때는 값을 지우고 같은 절차다. 웹·확장의 기록 거부 표시가 운영에 나간 뒤에 켠다.

## 채팅 표 만료 칸 백필 (한 번)

채팅 항목은 저장 때 `expiresAt`(유닉스 초, 저장 시각 + 90일)을 싣고, 채팅 표의 TTL이 이 칸으로 지운다. 이 칸이 생기기 전에 쌓인 항목은 아래 도구로 한 번 채운다 — `expiresAt` = messageId(UUID v7)의 작성 시각 + 90일. 앱 태스크 권한(PutItem·Query)으로는 표를 훑지 못해 운영 자격으로 로컬에서 돌린다. 필요한 권한은 그 표의 `dynamodb:Scan`·`dynamodb:UpdateItem`이다.

```bash
./gradlew chatTtlBackfill -PbackfillArgs="--table <표 이름>"                      # 드라이런 — 세기만 한다
./gradlew chatTtlBackfill -PbackfillArgs="--table <표 이름> --execute --rate 25"  # 실제 실행
```

- 드라이런은 쓰지 않는다. 만료 칸 없는 항목 수와 그중 작성 90일이 지나 채우는 즉시 TTL이 지울 항목 수를 찍는다.
- 실제 실행은 조건부 갱신이라 이미 `expiresAt`이 있는 항목(실행 중 앱이 새로 쓴 것 포함)은 건드리지 않는다. 다시 돌려도 결과가 같다.
- 쪽마다 다음 시작 키를 `chat-ttl-backfill.checkpoint.json`(레포 루트, `--checkpoint`로 바꿈)에 남겨, 멈췄다 다시 돌리면 거기서 잇는다. 끝까지 돌면 파일을 지운다.
- `--rate`는 초당 갱신 상한(기본 25), `--page-size`는 훑기 한 쪽 크기(기본 500), `--endpoint`는 DynamoDB Local 주소다. 인자 전체는 `ChatMessageTtlBackfillMain` 설명에 있다.

## 문서

설계·컨벤션의 정본은 `yris-docs/context/`다. 레포 로컬 실행 사실은 [CLAUDE.md](./CLAUDE.md)에 있다.
