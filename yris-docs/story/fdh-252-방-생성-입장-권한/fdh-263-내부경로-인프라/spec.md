# Spec: 같이보기 방 생성·입장·권한 — 내부 경로 인프라 (infra)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-infra |
| 도메인 | 인프라 (`yris-infra`) |
| 목적 | cowatch가 core 내부 API를 사설 경로로만 부르게 하는 A 몫 인프라(사설 DNS·core 내부 포트 8081·보안그룹·서명 키·DB·시크릿·cowatch 에셋 주소) 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-09-30 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n` = [prd.md](../prd.md) · `SD-n`·갱신 제안 = [decision.md](../decision.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../fdh-222-공개방-기반-서버/spec.md) · 「262 §n」 = [SPEC-FDH-252-core-profiles](../fdh-262-내부-프로필-조회/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 코드 사실은 `yris-infra` develop 기준이다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-infra` PR 두 단계와 운영 수동 절차
  - 1단계(지금): Cloud Map 사설 DNS 네임스페이스와 core-api 등록 · core 컨테이너 포트 매핑에 내부 포트 8081 · `<redacted>` 시크릿 컨테이너 · `yris_cowatch`·`cowatch_api` 부트스트랩 · README
  - 2단계(공통 작업의 cowatch-api 모듈 호출이 머지된 뒤): 보안그룹 cowatch → core 8081·cowatch → RDS 5432 · cowatch 태스크 주입값(DB 자격증명·액세스 토큰 서명 키·core 내부 주소·에셋 주소). 공통 PR에 합류하거나 바로 뒤 PR로 낸다
- 도메인: 인프라
- 연결: PRD [FR-4, FR-9, FR-10, FR-11, FR-12] / Architecture [§3 인프라, §5.3, §6 D-13, §7, §8, §11] / 장부 [SD-15, 갱신 제안 D-18·D-37 1항]
- 순서: 1단계 → 공통 작업 → 2단계·§3.4 → cowatch 첫 태그 배포(0대라 태스크 없이 서비스가 새 태스크 정의를 문다) → `cowatch_api_live` 켜기. 서비스가 태스크 정의 변경을 무시하므로, 2단계 apply와 같은 때 스위치를 켜면 시크릿 없는 옛 정의·없는 이미지 태그로 태스크가 떠 실패를 되풀이한다. FDH-262(내부 API와 포트 가드)는 이 순서와 독립이다(262 §1). 공통 작업은 2단계와 §3.4가 끝날 때까지 cowatch를 0대(`cowatch_api_live` 꺼 둠)로 두고 첫 태그 배포를 하지 않는다(§6).
- 이 슬라이스 밖: core 포트 가드(FDH-262) · 공통 작업(§6) · 253의 MQ·브리지 · `context/infrastructure.md`·`auth.md` 개정(`/update-context`)

## 2. 동작 명세 (Behavior Spec — EARS)

### 공개 입구 (→SD-15, ARCH §5.3)
- THE SYSTEM SHALL core의 ALB 대상 그룹과, core 서비스 보안그룹에서 ALB 보안그룹을 참조하는 인그레스를 8080 하나로 두고, 8081로 가는 대상 그룹이나 ALB 보안그룹 참조 규칙을 만들지 않는다.
- THE SYSTEM SHALL 공개 ALB에 내부 경로 차단 규칙을 두지 않는다 — 8080으로 온 내부 호출은 core 포트 가드가 없는 경로와 같은 404로 끊는다(262 §3.6).

### 사설 DNS (→FR-9, ARCH §3 인프라)
- WHEN VPC 안에서 `<redacted>`을 풀면, THE SYSTEM SHALL 실행 중인 core 태스크 IP를 A 레코드(TTL 10초)로 돌려준다.
- WHEN core 태스크가 뜨거나 내려가면, THE SYSTEM SHALL ECS가 그 태스크를 네임스페이스에 등록·해제한다.
- WHILE 새 core 태스크의 앱이 준비되기 전이면(컨테이너 상태 점검이 아직 HEALTHY가 아니면), THE SYSTEM SHALL 그 태스크 IP를 `<redacted>` 응답에 넣지 않는다. 컨테이너 상태 점검이 없으면 ECS는 태스크가 RUNNING이 되는 순간 등록해, 기동 중(8081이 아직 닫힌 70~137초) IP를 cowatch가 골라 연결 거부가 이어진다.
- THE SYSTEM SHALL core-api만 등록한다(admin-api·guide-generator·cowatch-api는 등록하지 않는다).

### 내부 포트·보안그룹 (→SD-15)
- THE SYSTEM SHALL core 태스크 정의의 컨테이너 포트 매핑에 8081을 더한다.
- WHILE 2단계가 적용돼 있으면, THE SYSTEM SHALL core 8081에는 cowatch-api 보안그룹만, 8080에는 ALB 보안그룹만 들이고, RDS 5432 허용 목록에 cowatch-api 보안그룹을 더한다.

### 작품 커버 주소 (→FR-4, FR-12, ARCH §3 인프라)
- WHILE 2단계가 적용돼 있으면, THE SYSTEM SHALL cowatch 태스크에 `YRIS_ASSET_BASE_URL`을 admin-api와 같은 식(DNS를 켠 환경은 `https://asset.yris.live`)으로 주입한다. cowatch가 B의 작품 조회(계약 6-1)가 준 커버 S3 키에 이 값을 붙여 `coverAssetUrl`을 만든다(room-core §3.3·§3.6).
- 운영 core-api의 같은 변수는 자리표시(`https://asset-cdn.invalid`)로 남아 있지만 같이보기 커버와 무관하다 — core 사용자 웹 커버의 일이라 이 슬라이스 밖이다.

### 서명 키·DB·시크릿 (→FR-10, FR-11, ARCH §6 D-13)
- THE SYSTEM SHALL cowatch 태스크에 `<redacted>`의 `access_signing_secret` 하나만 `YRIS_AUTH_ACCESS_SIGNING_SECRET`으로 주입하고, 리프레시·티켓 키는 매핑하지 않는다.
- THE SYSTEM SHALL `yris_cowatch`와 로그인 계정 `cowatch_api`를 §3.4 SQL로 만들고, 같은 이름·비밀번호를 `<redacted>`에 넣는다.
- THE SYSTEM SHALL cowatch prod 태스크의 프로파일을 `prod` 하나로 두어 `stub` 전용 부분(`/stub/**` 토큰·조작 API, 고정 닉네임 해소기 — room-core §3.7)이 켜지지 않게 한다. 켜지면 core와 같은 액세스 서명 키로 토큰을 발급해 core 인증까지 위조할 수 있다. 프로파일과 무관한 기본 빈은 room-core §3.7대로 253·B PR이 대체하거나 `stub` 프로파일로 옮긴다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 1단계 — Terraform

| 위치 | 변경 |
|---|---|
| `modules/ecs-service/variables.tf` | `service_discovery` — object `{namespace_id, namespace_name}`, 기본 null · `additional_container_ports` — list(number), 기본 `[]` · `container_health_check` — object `{command, interval, timeout, retries, start_period}`, 기본 null(앱 컨테이너 정의에 `healthCheck`를 싣지 않아 core 밖 서비스의 태스크 정의 JSON은 그대로) |
| `modules/ecs-service/main.tf` | `service_discovery`가 null이 아니면 `aws_service_discovery_service.main`(이름 = `service_name`, `dns_config`: 네임스페이스·라우팅 `MULTIVALUE`·A 레코드 TTL 10초, `health_check_custom_config { failure_threshold = 1 }` — ECS가 태스크 상태로 등록·해제, 값은 AWS가 1로 고정하는 것. 빈 블록은 provider 5.x가 보내지 않아 두 번째 plan부터 교체가 뜬다)을 만들고 서비스 블록 둘(`aws_ecs_service.main`·오토스케일용 `autoscaled` — 모듈이 두 블록 본문을 같게 두는 규칙)에 `dynamic "service_registries"`(`registry_arn`만 — A 레코드라 `container_name`·`container_port` 불필요)를 단다. 컨테이너 정의 `portMappings`에 `additional_container_ports`를 더한다 — 대상 그룹·`load_balancer`·ALB 인그레스는 `container_port` 하나 그대로 |
| `modules/ecs-service/outputs.tf` | `service_discovery_dns_name` = `<service_name>.<namespace_name>`, 등록이 없으면 null |
| `environments/prod/main.tf` | `aws_service_discovery_private_dns_namespace.internal`(`<redacted>`, `module.network.vpc_id`) · `module.core_api`에 `service_discovery`와 `additional_container_ports = [8081]`과 `container_health_check` = `["CMD-SHELL", "curl -fsS http://localhost:8080/actuator/health/readiness >/dev/null || exit 1"]`·간격 10초·제한 5초·재시도 6·시작 유예 180초(서비스 헬스 유예와 같은 값). readiness 그룹은 앱 준비 상태만 보고 DB·Redis를 보지 않는다(core `management.endpoint.health.probes.enabled`, 그룹 기본값) — DB·Redis가 잠깐 끊겨도 core 태스크가 한꺼번에 교체되지 않게 하려는 것이다. 이미지(`amazoncorretto:25-al2023-headless`)에 curl이 들어 있다. 경로가 `/actuator/health`로 시작해 Datadog 사이드카의 헬스 트레이스 무시 규칙(`^GET /actuator/health`)에 함께 걸린다 |
| `modules/secrets/main.tf` | `variable "secret_names"` 기본 목록에 `"<redacted>"` 한 줄(주석: cowatch-api 전용, yris_cowatch 한정)과 헤더 값 형식 목록에 `{"username","password"}` JSON. 환경 루트 호출에서 목록을 넘기면 기본 목록이 통째로 대체돼 plan이 멈추므로 넘기지 않는다 |
| `README.md` | 「처음 띄우는 순서」 3·4번에 cowatch 줄(시크릿 값·§3.4 SQL), 1단계 확인 절차(§3.2), 「8081은 ALB 대상 그룹·ALB 보안그룹에 더하지 않는다」 |

- admin-api 모듈 호출은 바꾸지 않는다(변수 기본값 — plan 변화 없음). guide-generator는 `ecs-batch` 모듈이라 무관하다. VPC는 DNS 지원·호스트 이름이 이미 켜져 있다.
- core-api 등록은 제자리 갱신이며 core 롤링 배포가 반드시 일어난다(같은 리비전으로 태스크 교체). 트래픽이 적은 시간에 적용하고, apply 뒤 `aws ecs wait services-stable`로 안정화를 기다려 배포 `rolloutState`가 `COMPLETED`인지 본다. 서킷 브레이커 롤백(`FAILED`)이면 멈추고 보고한다 — 다음 plan에 등록 드리프트가 보이는지도 본다. plan에서 `module.core_api.aws_ecs_service.main[0]`이 replace로 나오면(provider 동작이 바뀐 경우) apply하지 않는다.
- 포트 매핑 가산은 core 태스크 정의의 새 리비전만 만든다(`skip_destroy`, 서비스는 `ignore_changes`). 이 리비전의 이미지는 tfvars 값이라 서비스에 바로 물리지 않는다 — 다음 core 태그 배포에서 CD가 패밀리 최신 리비전에 이미지를 바꿔 올리며 8081이 반영된다.
- plan의 변경 주소는 허용 목록뿐이어야 한다: 네임스페이스 · `module.core_api.aws_service_discovery_service.main[0]` · `module.core_api.aws_ecs_service.main[0]`(제자리, `service_registries`만 — 서비스 블록이 `count`로 갈려 인덱스가 붙는다) · `module.core_api.aws_ecs_task_definition.main`(새 리비전, `portMappings`의 8081과 `healthCheck`만) · 시크릿 1건. 목록 밖 변경(미적용분·드리프트 — 예: guide-generator 태스크 정의가 옛 이미지로 재등록)이 있으면 전체 apply하지 않고 멈춰 보고한다.

### 3.2 1단계 확인 (README 절차, 결과를 PR 본문에)

- apply 뒤: core 대상 그룹(`aws elbv2 describe-target-groups`) 포트가 8080 하나이고, core 보안그룹 인그레스가 ALB SG → 8080 하나뿐(8081 규칙 없음)인지 본다.
- FDH-262 배포 뒤: `curl --path-as-is -sS -D - "https://api.yris.live/v1/internal/users/profiles?ids=00000000-0000-0000-0000-000000000000"`와 변형 `/v1/internal;x=1/users/profiles?ids=…`·`/v1/%69nternal/users/profiles?ids=…`가 모두 404이고, `Content-Type`이 `application/problem+json`, `title`이 `Not Found`, `instance`가 보낸 원문 경로이며 본문에 `items`나 닉네임이 없는지 필드 단위로 본다(본문 전체는 경로가 들어가 요청마다 다르다). 262 케이스 17을 운영에서 한 번 더 보는 확인이며 머지 게이트는 아니다.

### 3.3 2단계 — 공통 작업의 cowatch-api 모듈 호출에 얹는 것

| 항목 | 값 |
|---|---|
| `secrets` | `DB_USERNAME`·`DB_PASSWORD` ← `<redacted>`의 `:username::`·`:password::` · `YRIS_AUTH_ACCESS_SIGNING_SECRET` ← `<redacted>`의 `:access_signing_secret::` |
| `environment_variables` | `YRIS_CORE_INTERNAL_BASE_URL` = `"http://${module.core_api.service_discovery_dns_name}:8081"` · `YRIS_ASSET_BASE_URL` = admin-api와 같은 식 `var.enable_dns ? "https://${local.asset_domain}" : "https://${aws_cloudfront_distribution.content_images.domain_name}"` |
| 보안그룹(환경 루트, 기존 `rds_from_*` 형식) | `aws_vpc_security_group_ingress_rule.core_api_from_cowatch_api`(core SG ← cowatch SG, tcp 8081) · `rds_from_cowatch_api`(RDS SG ← cowatch SG, tcp 5432) |

- 넣지 않는 것: 리프레시·티켓 키 매핑 · `JAVA_TOOL_OPTIONS`(이미지의 같은 변수를 통째로 덮어 Datadog 에이전트가 빠진다 — JVM DNS 캐시 10초는 앱 코드가 정한다, room-core §3.6) · cowatch의 Cloud Map 등록.
- `DB_HOST`·`DB_PORT`·`REDIS_*`·`SPRING_PROFILES_ACTIVE`는 공통 작업이 `local.common_env`로 합친다.
- 2단계 plan에는 보안그룹 규칙 둘과 cowatch 태스크 정의 새 리비전에 더해 `module.cowatch_api.aws_iam_role_policy.execution_secrets[0]`의 제자리 변경(실행 역할이 읽을 시크릿 둘 추가)이 함께 나온다. `secrets`는 용도별 맵을 `merge`로 합친 모양이라 253 브로커 인프라가 맵 하나를 끝에 얹는다.
- ECS 서비스는 태스크 정의 변경을 무시하므로(`ignore_changes`) Terraform 적용만으로는 반영되지 않는다 — cowatch 레포 배포 워크플로를 태그 ref로 수동 실행해 새 리비전을 올린다.

### 3.4 DB 부트스트랩 (운영 수동)

[비공개] 운영 DB에 서비스 계정·시크릿 값을 만드는 수동 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 공개 입구 모양 | 1단계 apply 뒤 core 대상 그룹·core 보안그룹 인그레스 | 대상 그룹 포트 8080 하나, ALB SG → 8080 규칙 하나, 8081 규칙 없음 | SD-15 |
| 2 | 공개 주소 내부 경로 | FDH-262 배포 뒤 §3.2 curl 세 개 | 전부 404, `application/problem+json`·`title` Not Found·`instance` = 보낸 원문 경로, `items`·닉네임 없음 | SD-15 |
| 3 | 기존 경로 회귀 | 적용 전후 같은 요청 세 개 — `GET https://api.yris.live/v1/anime`, core `/auth/*` 대표 1개, `admin-api.example.com` `/v1/*` 대표 1개 | 상태 코드가 적용 전과 같음 | ARCH §3 인프라 |
| 4 | plan 안전 | 1단계 plan / apply 뒤 두 번째 plan | 변경 주소가 §3.1 허용 목록뿐(core-api 서비스 replace 없음, 시크릿 추가 1건, 기존 시크릿 변경·삭제 없음) / 무변화 | ARCH §3 인프라 |
| 5 | 태스크 정의 포트 | apply 뒤 core 태스크 정의 최신 리비전 / 다음 core 태그 배포 뒤 서비스가 쓰는 리비전 | 포트 매핑 8080·8081 / 8081 포함 | SD-15 |
| 6 | Cloud Map 서비스 | `aws servicediscovery list-services`(`<redacted>`, 2단계 뒤에도) | 서비스 `core-api` 하나 | FR-9 |
| 7 | Cloud Map 등록 | apply가 일으킨 롤링 완료(`rolloutState` `COMPLETED`) 뒤 `aws servicediscovery list-instances` | 인스턴스 수·IP = 실행 중 core 태스크 | FR-9 |
| 8 | DNS 해석 | VPC 안(CloudShell `db-bootstrap`)에서 `dig <redacted>` | core 태스크 IP, TTL 10 이하 | FR-9 |
| 9 | 교체 반영 | (앞) 1단계 롤링 뒤 `dig`·`list-instances` / (뒤) 다음 core 태그 배포 전후 같은 조회 — 1단계 롤링 전에는 등록된 태스크가 없어 해제를 볼 수 없다 | 등록 IP = 실행 중 태스크 / 옛 태스크 IP 해제, 새 태스크 IP만 | FR-9 |
| 10 | SG 차단 | 1단계 뒤·2단계 뒤 CloudShell `db-bootstrap`에서 `<redacted>:8081`·`:8080` | 둘 다 연결 시간 초과 | SD-15 |
| 11 | 사설 경로 성공 | 2단계·FDH-262 배포 뒤 참여 중인 방의 `GET https://cowatch.yris.live/v1/rooms/{id}` | 방장 `nickname`이 null이 아님(cowatch → core 8081 내부 API 성공) | FR-9 |
| 12 | 주입값 | 2단계 뒤 `describe-task-definition` | `YRIS_AUTH_ACCESS_SIGNING_SECRET` ← `:access_signing_secret::` 하나, 리프레시·티켓 키 매핑 없음, `YRIS_CORE_INTERNAL_BASE_URL` = `http://<redacted>:8081`, `YRIS_ASSET_BASE_URL` = admin-api 태스크 정의의 같은 변수 값, `JAVA_TOOL_OPTIONS` 없음 | ARCH §6 D-13, FR-9, FR-4 |
| 13 | 토큰 스모크 | cowatch 첫 배포 뒤 `GET https://cowatch.yris.live/v1/participations`에 core가 발급한 액세스 토큰 / 리프레시 토큰 | 200 / 401 | FR-11, ARCH §6 D-13 |
| 14 | 프로파일 | cowatch prod 태스크 정의·기동 로그 / `POST https://cowatch.yris.live/stub/tokens` | `SPRING_PROFILES_ACTIVE` = `prod`, `SPRING_PROFILES_INCLUDE` 없음, 기동 로그의 활성 프로파일에 `stub` 없음 / ALB 기본 404 | room-core §3.7 |
| 15 | DB 부트스트랩 | §3.4 뒤 `\l yris_cowatch` / `\du cowatch_api` / `yris_cowatch`에서 `\dn+ public` | 접근 권한에 `cowatch_api=CTc` / 로그인만(슈퍼유저·DB 생성 권한 없음) / `cowatch_api=UC` | ARCH §3 인프라 |
| 16 | DB 격리 | cowatch 첫 기동 뒤 `cowatch_api`로 `yris_core` 표 조회 / `core_api`로 `yris_cowatch` 표 조회 | 둘 다 권한 거부 | ARCH §3 인프라 |
| 17 | Flyway | cowatch 첫 기동 | `yris_cowatch`에 `room`·`room_participation`·Flyway 이력 표 | FR-10 |
| 18 | 첫 기동 | §3.4 완료 확인(시크릿 버전 존재·케이스 15) 뒤 cowatch 첫 기동 | 기동 성공 | ARCH §3 인프라 |
| 19 | CI | 1단계 PR | fmt·validate·tflint·gitleaks·Checkov 그린 | ARCH §3 인프라 |
| 21 | 준비 전 미등록 | 로컬: core 이미지를 0.5 vCPU로 띄우고 컨테이너 안에서 `container_health_check` 명령을 1초 간격으로 실행 / 상태 점검이 든 태스크 정의로 core 태그 배포를 한 뒤(서비스가 태스크 정의 변경을 따라가지 않아 1단계 apply의 롤링은 옛 리비전으로 돈다 — 8081과 같은 시점): `aws ecs describe-tasks`의 core 컨테이너 `healthStatus`, 롤링 중 `aws servicediscovery list-instances`(core-api 서비스)와 VPC 안 `<redacted>` 응답 | 기동이 끝나기 전 종료 코드 1, readiness UP 뒤 0 / `HEALTHY`, 새 태스크 IP는 HEALTHY가 된 뒤에만 인스턴스·DNS 응답에 나온다 | ARCH §3 인프라, FR-9 |
| 20 | 작품 커버 주소 | B의 작품 조회 실구현 배포 뒤, 커버가 있는 작품으로 방을 만들고 `GET https://cowatch.yris.live/v1/visitors/rooms` | 그 방 `anime.coverAssetUrl`이 `https://asset.yris.live/`로 시작하고 그 URL이 200·`image/*` | FR-4, FR-12 |

테스트 층: 모두 운영 실측이다(인프라 CI에는 plan·AWS 자격증명이 없다). 1·3·4·5(앞)·6~8·9(앞)·10·15·19는 1단계, 2는 FDH-262 배포 뒤, 5(뒤)·9(뒤)는 다음 core 태그 배포 뒤, 11~14·16~18은 2단계·cowatch 첫 배포 뒤, 20은 B의 작품 조회 실구현 배포 뒤다(6·10은 2단계 뒤 한 번 더). 결과는 각 PR 본문에 남긴다.

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 앱 데이터 없음. Terraform state는 TFC `yris-prod`(apply는 로컬 실행).
- DB 객체(`yris_cowatch`·`cowatch_api`)와 시크릿 값은 Terraform 밖 수동이다 — 다시 만들지 않는다. 시크릿은 `prevent_destroy`라 이름 제거는 plan 오류다.
- Cloud Map 인스턴스는 ECS가 관리한다 — 수동 등록·해제하지 않는다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 공통 작업(cowatch 서버 배포 — 팀원 담당, 슬라이스 밖): cowatch-api ecs-service 모듈 호출(헬스 유예 300초·종료 대기(stopTimeout) 90초 — 웹 요청 마무리·253 연결 나눠 닫기·브리지 발행 비우기·접속 정리·기록 드레인의 최악 합 약 73초를 덮는 값, room-core §3.6·오토스케일 가산), ECR `yris/cowatch-api`, 배포 역할(OIDC), cowatch 레포 Dockerfile(core처럼 Datadog 자바 에이전트)·배포 워크플로, Route53 `cowatch.yris.live`, ALB 호스트 규칙(`/v1/*`·`/ws`), SG cowatch → Redis 6379, ALB 입구는 공통 허용 목록(`allowed_cidrs`)을 따른다. 2단계가 이것에 묶인다. 넘겨받을 조건: 2단계 apply와 §3.4가 끝나기 전까지 cowatch 0대(`cowatch_api_live` 스위치 꺼 둠 — 켜면 오토스케일 최소 1대가 뜬다), 첫 태그 배포 금지(자격증명·보안그룹·서명 키·에셋 주소 없이 뜨면 기동 실패와 롤백을 되풀이한다).
- FDH-262: core가 8081 커넥터와 포트 가드를 연다(262 §3.6). 순서 의존은 없다 — 1단계 포트 매핑은 262 배포 전에 있어도 무해하고, 262가 먼저 배포돼도 8081은 2단계 보안그룹 전까지 닿는 곳이 없다. 케이스 2·11은 262 배포 뒤에만 된다.
- FDH-222 room-core: 이 슬라이스가 주입하는 이름(room-core §3.6 — `YRIS_AUTH_ACCESS_SIGNING_SECRET`·`YRIS_CORE_INTERNAL_BASE_URL`·`YRIS_ASSET_BASE_URL`·`DB_USERNAME`·`DB_PASSWORD`)과 JVM DNS 캐시 10초(앱 코드)를 room-core가 정한다.
- FDH-103: core 서명 키 분리가 적용돼 있다. cowatch는 액세스 키만 쓴다. core 키를 회전하면 cowatch도 재배포한다(같은 시크릿이라 값은 따라오지만 태스크 재기동이 필요하다).
- FDH-253: MQ·브리지·SG cowatch → MQ는 253 몫이다(FDH-268 — `modules/secrets` 기본 목록에 `mq/*`를 같은 방식으로 더한다. 두 PR 중 나중에 머지하는 쪽이 되베이스한다). 이 네임스페이스를 재사용할 수 있다.
- 작품 커버(FDH-260): 에셋 주소는 2단계 주입값이라 cowatch 첫 기동부터 실값이다. 커버 키 자체는 B의 작품 조회 실구현이 준다(케이스 20).
- 비용: 사설 호스팅 영역 1개(월 $0.5 수준)와 등록 인스턴스 과금(태스크 수만큼, 소액).
- 문서: README는 이 PR이 고친다. `context/infrastructure.md`·`auth.md`는 `/update-context` 대상이다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `modules/ecs-service` — 등록 변수·리소스·출력, `additional_container_ports`  (→FR-9, SD-15)
- [ ] 2. 환경 루트 — 네임스페이스·core 등록·core 포트 8081, `modules/secrets` 목록에 `<redacted>`  (→SD-15, FR-10)
- [ ] 3. README·시크릿 헤더 주석  (→SD-15)
- [ ] ✅ 체크포인트: 케이스 19 → plan 검토(케이스 4 허용 목록) → 케이스 3(전) 기록 → apply(별도 승인) → 롤링 안정화 확인(§3.1) → 두 번째 plan(케이스 4) → 케이스 1·3(후)·5(앞)·6~8·9(앞)·10, 결과를 PR 본문에
- [ ] 4. 운영 — §3.4 시크릿 값·SQL, 케이스 15  (→FR-10)
- [ ] 5. 2단계 — cowatch 모듈 호출에 §3.3 주입값, SG 규칙 두 개  (→FR-9, FR-10, FR-11, FR-4)
- [ ] ✅ 체크포인트: plan 검토 → apply·배포(각각 승인) → 케이스 6·10~14·16~18(케이스 2·5(뒤)·9(뒤)는 FDH-262·다음 core 배포 뒤 아무 때나, 20은 B의 작품 조회 실구현 배포 뒤)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- core-api 등록 plan이 replace이거나 롤링이 롤백되면 멈추고 보고한다(§3.1). provider를 6.x로 올릴 때는 `failure_threshold` 폐기 경고와 Cloud Map 서비스 교체 여부를 다시 본다.
- `<redacted>` 값이 비어 있으면 cowatch 태스크가 기동하지 못한다(README) — §3.4를 첫 기동 전에 끝낸다(§6 넘겨받을 조건).
- 8081을 ALB 대상 그룹이나 ALB 보안그룹 규칙에 더하면 포트 분리가 무너진다 — 케이스 1이 잡고, README에 금지를 적는다.
- 8080으로 오는 내부 호출을 막는 것은 core 포트 가드 한 겹이다(ALB는 `/v1/internal;x=1/…`을 `/v1/*`로 넘긴다). 가드 회귀는 262 케이스 17이 잡고, 운영에서는 케이스 2로 다시 본다.
- 실행 역할은 JSON 키가 아니라 시크릿 단위로 읽기 권한을 받는다. 그래서 cowatch 실행 역할(ECS 에이전트)은 리프레시·티켓 키까지 읽을 수 있다 — ECS 구조상 불가피해 수용한다. 앱이 쓰는 태스크 역할과 컨테이너 환경에는 액세스 키만 들어간다. 줄이려면 시크릿을 쪼개야 하는데, 그러면 core와 같은 값을 두 곳에서 관리해 회전이 어긋날 수 있다.
- core 컨테이너 상태 점검이 연속 6번(약 60초) 실패하면 ECS가 그 태스크를 교체한다. readiness만 보므로 DB·Redis 순간 장애로는 교체되지 않고, 앱이 응답하지 못할 때만 교체된다(ALB 대상 헬스 90초와 따로 돈다). 나중에 core가 readiness 그룹에 DB·Redis를 넣으면 이 점검이 공용 저장소 장애 때 core 전체를 교체하게 되므로, 그때 이 명령을 liveness로 바꾸거나 재시도를 늘린다.
- core 재배포 중에는 Cloud Map 해제 반영·레코드 TTL 10초·JVM 캐시 10초 사이에 옛 IP로 갈 수 있다 — 연결 거부 때 1회 재시도(합쳐 300ms 이하)가 받고, 그래도 실패한 호출의 사용자만 이전 값이나 null이다. 거부 한 번으로는 차단하지 않고 같은 인스턴스에서 연속 3번 실패해야 30초 차단한다(room-core) — 재시도가 캐시된 옛 IP로 다시 가 실패하는 일이 재배포 때 흔해서다. 닉네임이 잠깐 null일 수 있다(수용).
- RDS 연결 예산: db.t4g.micro 연결 상한 안에서 네 서비스의 합(최대 태스크 수 × 풀 크기)을 공통 작업이 오토스케일 최대치를 정할 때 확인한다.
