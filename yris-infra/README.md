# yris-infra

> 공개용 사본에는 인프라 코드(Terraform 등)를 담지 않았고 이 문서만 남겼다.

Yris 프로젝트의 AWS 인프라를 Terraform으로 정의하는 레포. **1차 마일스톤(가이드 출시)** 범위를 담는다.

- 설계 원본(SSOT): [`yris-docs/context/infrastructure.md`](../yris-docs/context/infrastructure.md) — 이 레포는 그 문서의 "페이즈별 도입 계획" 1차 행을 구현한다. 문서와 코드가 어긋나면 **docs-first**.
- **환경 전략(결정 #7): 로컬 + prod + QA(온디맨드) 3계층이다.** 1차(~8월)는 로컬 + prod 2계층이었고, QA는 2026-11부터 운영과 같은 사양의 온디맨드 미러로 둔다 — 아래 "QA 환경".
- 워크스페이스 규칙: git 작업은 이 레포 기준(`git -C yris-infra ...`).

## 서버 한 대

운영은 서버 한 대에 앱 5개와 PostgreSQL·Redis·RabbitMQ·Caddy·Datadog 에이전트를 docker compose로 함께 돌린다. ALB·RDS·ElastiCache·Amazon MQ·ECS 서비스·NAT는 없다. 가이드 생성 잡만 Fargate RunTask로 남는다. 아래 ALB·RDS·ECS 서비스를 전제로 한 절은 이 절과 어긋나면 이 절이 맞다.

| 무엇 | 어디 |
|---|---|
| 서버·데이터 볼륨(`/data`, 매일 스냅샷 7일)·인스턴스 역할 | `modules/single-server` |
| 주입값·시크릿 매핑·로그 그룹·서버 버킷·SSM 문서 | `environments/prod/server.tf` |
| compose·Caddyfile·서버 스크립트·systemd 타이머 | `server/` → apply가 `s3://<redacted>/config/`에 올린다 |
| 경보(상태 점검·서비스 점검·CPU·메모리·디스크·백업) | `environments/prod/alarms.tf` |

서버 안(`/opt/yris`):
- `.env`, `env/<서비스>.env`: `host/render-env.sh`가 Parameter Store `<redacted>`과 Secrets Manager에서 만든다(mode 600).
- `versions.env`: 지금 도는 앱 태그다. `host/deploy.sh`만 고치고, 같은 값이 `<redacted>`에도 남는다.

### 처음 띄우는 순서

```bash
# 1. shared → prod apply (서버·볼륨·버킷·SSM 문서가 생긴다. 앱은 아직 없다)
# 2. 시크릿 값 주입 — <redacted> {"password"} 와 서비스별 db/*·<redacted> {"username","password"}, <redacted>, 그 밖은 아래 기존 절과 같다.
# 3. 서버 깔기 + 저장소·프록시 띄우기 (계정·논리 DB까지 만든다. 태그가 없는 앱은 띄우지 않는다)
aws ssm send-command --document-name yris-prod-server-sync --parameters start=yes \
  --targets Key=tag:YrisDeployTarget,Values=yris-prod
# 4. [비공개] 옛 DB의 덤프를 떠서 새 서버에 넣는 운영 DB 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.
# 5. 앱 첫 배포 — 앱 레포마다 태그를 밀거나 워크플로를 다시 돌린다. 도는 컨테이너가 없으면 deploy.sh가 그냥 띄운다
# 6. 전환 — 옛 배포에서 도메인을 떼고 attach_domains=true로 apply한 뒤, 등록처에서 네임서버를 새 존으로 바꾼다.
#    바꾼 직후 서버에서 Caddy를 다시 띄운다. 도메인이 서버를 가리키기 전에는 인증서 발급이 실패하고, 실패가 쌓이면
#    Caddy가 다시 시도하는 간격을 몇 시간까지 늘린다 — 다시 띄우면 바로 발급을 시도한다(그래도 안 되면 몇 분 뒤 한 번 더).
cd /opt/yris && docker compose --env-file .env --env-file limits.env --env-file versions.env restart caddy
#    서비스 점검(대시보드 ServiceUp)이 모두 1로 돌아오면 alarms_enabled=true로 apply한다.
```

### 운영

- **접속**: `aws ssm start-session --target <terraform output server.instance_id>`. SSH는 열지 않는다. 상태는 `cd /opt/yris && docker compose --env-file .env --env-file limits.env --env-file versions.env ps`로 본다.
- **설정 반영**: Terraform이 주입값과 `server/` 파일을 바꾼 뒤 `yris-prod-server-sync`를 보낸다.
  - `start=no`(기본)는 파일과 env만 새로 깐다. 앱은 다음 배포 때 새 값을 받는다.
  - `start=yes`는 바뀐 컨테이너를 바로 다시 만든다. 그 앱은 잠깐 끊긴다.
- **배포**: 앱 레포의 태그 배포가 `yris-prod-deploy-<서비스>`를 보낸다(SSM Run Command, 배포 역할은 자기 문서만 보낼 수 있다). 서버는 다음 순서로 진행한다.
  - 새 컨테이너를 옆에 띄워 healthy를 기다린다.
  - 60초 동안 함께 요청을 받게 한 뒤 옛 컨테이너를 내린다(`host/rollout.sh`, 손잡이는 `host/rollout.env`).
  - 새 컨테이너가 준비되지 않으면 그것만 내리고 옛 버전으로 계속 돈다.
  - 봇은 멈춘 뒤 띄운다.
- **일회성 명령**(chatbot-api 마이그레이션 `alembic upgrade head`·자막 색인 배치 등): 서버에서 도는 앱과 같은 이미지·env 파일로 명령만 바꿔 돌린다 — `cd /opt/yris && docker compose --env-file .env --env-file limits.env --env-file versions.env run --rm --no-deps chatbot-api alembic upgrade head`. 마이그레이션은 그 버전을 배포하기 전에 돌린다.
- **DB 직접 보기**: [비공개] 운영 DB 접속 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.
- **되돌리기**: 옛 태그로 배포 문서를 다시 보낸다(`aws ssm send-command --document-name yris-prod-deploy-<서비스> --parameters tag=vX.Y.Z --targets Key=tag:YrisDeployTarget,Values=yris-prod`).
- **백업**: 데이터 볼륨 스냅샷(매일 03:00 KST, 7일 보관)과 DB 덤프(매일 04:00 KST, `s3://<redacted>/dumps/<날짜>/`, 30일 보관) 두 겹이다. 덤프가 26시간 없으면 일반 경보가 운다.
- **서버 교체**(이미지 갱신·고장): 아래 순서로 한다. 같은 사설 주소·탄력적 IP로 다시 뜨고, 데이터 볼륨을 다시 붙인다.
  1. `disable_api_termination`을 false로 apply한다.
  2. `terraform apply -replace=module.server.aws_instance.server`를 돌린다. apply가 서버를 먼저 멈춘 뒤 볼륨을 뗀다(`stop_instance_before_detaching`) — 그동안 서비스가 멈춘다.
  3. `yris-prod-server-sync start=yes`를 보낸다. `versions.env`는 Parameter Store의 배포 기록으로 되살아난다.
- **데이터 볼륨 늘리기**: `server_data_volume_gb`를 올려 apply한 뒤 서버에서 `xfs_growfs /data`를 돌린다.

## 1차 범위 (구현됨)

| 계층 | 리소스 | 비고 |
|---|---|---|
| 네트워크 | VPC(2 AZ) · public/앱/데이터 서브넷 · IGW · **단일 NAT** · S3/DynamoDB **Gateway Endpoint**(무료, NAT 우회) | `modules/network` |
| 진입점 | ALB(호스트+경로 라우팅: `admin-api.example.com` + `/auth/*`·`/v1/*` + 출발지 팀 IP(`admin_allowed_cidrs`) → admin, `api.yris.live` + `/v1/episode-recall/*`·`/v1/chat/*` → chatbot(우선순위 50), `api.yris.live` + `/auth/*`·`/v1/*` → core, `cowatch.yris.live` + `/v1/*`·`/ws` → cowatch) | 도메인 연결 전엔 HTTP 80 |
| 내부 경로 | 사설 DNS 네임스페이스 `<redacted>`(Cloud Map) — `<redacted>`이 실행 중인 core 태스크 IP로 풀린다(A 레코드, TTL 10초) · core 컨테이너의 내부 API 전용 포트 **8081** | 같이보기·어드민 서버가 core 내부 API를 공개 ALB 밖에서 부르는 길. **8081은 ALB 대상 그룹·ALB 보안그룹에 더하지 않는다** — 아래 "같이보기 내부 경로". 챗봇 서버는 같은 이름으로 core의 공개 API 포트 8080을 부른다 — 아래 "가이드 챗봇" |
| 앱 | ECS Fargate 상시 3개: **core-api** + **admin-api** + **chatbot-api**(회차 추론 챗봇 FDH-112 · 가이드 챗봇 FDH-12 — 한 프로세스) (+ Datadog Agent 사이드카, D-25) · 같이보기 **cowatch-api**는 골격만(2 vCPU·4GB 온디맨드, 오토스케일 2~4대 — `cowatch_api_live=false` 동안 0대) | `desired_count=0` 시작. 헬스체크는 core·admin·cowatch `/actuator/health`, chatbot `/health` 200. cowatch는 주입값·보안그룹까지 배선돼 있고, 켜는 순서(DB 부트스트랩 → 첫 태그 배포 → 스위치)는 아래 "같이보기 내부 경로 — cowatch 켜기". 같이보기 시계 봇 서버 **cowatch-bot**(1 vCPU·2GB 온디맨드 1대, ALB 없음 — 사설 DNS로 admin-api만 부른다)은 아래 "같이보기 시계 봇 서버" |
| 배치 | **guide-generator** — 가이드 생성 파이프라인, 온디맨드 **RunTask**(서비스·ALB 없음, 잡 끝나면 종료) | `modules/ecs-batch`. 발주는 어드민 서버(ecs:RunTask), 수동 절차는 아래 Runbook |
| 데이터 | RDS PostgreSQL 16(+pgvector) 단일 AZ · ElastiCache Redis 단일 노드(core-api·cowatch-api·chatbot-api 공유) · DynamoDB 가이드 테이블(PITR) · **S3 콘텐츠 이미지 버킷**(비공개 — 파이프라인 수집 이미지, 서빙 배선은 D-17 확정 후) | 논리 DB 3분할(결정 #8·D-37: core/admin/guide_gen)은 SQL로. 같이보기 `yris_cowatch` · 가이드 챗봇 `yris_chatbot`도 SQL로 더한다 |
| 브로커 | Amazon MQ for RabbitMQ 4.3 — `mq.m7g.medium` **단일 인스턴스**, 데이터 서브넷 2a, 공개 접근 없음. 같이보기 서버 사이 브리지용 | `modules/mq`. 브로커 사용자·시크릿 값은 apply 뒤 부트스트랩으로 — 아래 "같이보기 브로커" |
| 정적 웹 | S3(비공개·OAC) + CloudFront ×2 (guide-web / admin-web), SPA 폴백. 가이드 웹은 `/sitemap.xml`만 `api.yris.live/v1/sitemap.xml`로 넘긴다(캐시 없음 — 네이버 서치어드바이저가 등록한 사이트 주소 아래 sitemap만 받는다) | CSR 확정(결정 #11) |
| DNS | Route53 존 2개(`yris.live`·`yris.moe`) — **shared 소유**(`enable_dns_zones=false`) / ACM 3장 + **moe→live 301**(경로·쿼리 보존) + ALIAS 레코드 + apex TXT(Google Search Console 소유 확인 — 인증 뒤에도 유지) — **prod 소유**(`enable_dns=false`) | 결정 #10. 둘 다 기본 꺼짐 — 존이 먼저다 |
| 경보 | CloudWatch 경보 40개 + 이벤트 알림 2개(ECS 배포 실패·RDS 인스턴스 이벤트) → SNS → AWS Chatbot → Slack 2채널(`#yris-alert-p0`·`#yris-alert`) · P0는 문자도 | `environments/prod/alarms.tf` · `modules/chat-alerts`. 등급·목록·문자 구독은 아래 "운영 경보" |
| 로그 | core-api·cowatch-api·chatbot-api·cowatch-bot의 한 줄 JSON 로그 → CloudWatch 구독 필터 → Firehose(서비스마다 하나) → Datadog Logs(us5). 챗봇 `/health` 접근 로그는 뺀다 | `environments/prod/logs_datadog.tf`. 아래 "로그 → Datadog" |
| 이용 통계 | 세 서버의 이용 사건 줄(`logger = "yris.event"`)만 두 번째 구독 필터 → Firehose(칸 걸러 내기 Lambda) → S3 13개월(KST 날짜 폴더, 390일 뒤 삭제) · Glue 테이블(파티션 투영)·Athena 작업 그룹(조회당 10GB)·저장된 조회 4개 · 매일 01:30 KST 집계 Lambda → S3 `aggregates/` + Datadog 지표 `yris.usage.daily.*` · 경보 8개(일반) | `environments/prod/logs_events.tf` · `lambda/`. 로그 그룹 구독 필터 2/2. 아래 "이용 사건 → S3·일별 집계" |
| 공통 | ECR · GitHub OIDC 배포 역할(BE+FE) · **TFC OIDC 실행 역할** · Route53 존 | `environments/shared` — 환경보다 오래 사는 것들 |
| 시크릿 | Secrets Manager (컨테이너만 생성 — **값은 수동 주입**) | prod 소유. 값은 코드·State 어디에도 없다 |

**의도적으로 뺀 것(1차 아님/미결):** 브로커 이중화(단일 인스턴스로 시작 — 장애·정비 중 실시간 중단을 받아들였다), Multi-AZ RDS·NAT 이중화(1차 비권장 — 비용). ※ 파이프라인은 "1차 로컬 실행" 유예를 끝내고 **RunTask 이관 확정** — 이 레포에 반영됨(위 배치 행).

**잠정 구현 2건(문서 미확정 — 확정 시 조정):** ① moe→live 301은 CloudFront Function 방식(문서: "CloudFront Function 또는 리다이렉트 전용 S3", ARCH-FDH-10에서 확정) ② 서브도메인 배치 `api.yris.live`(auth.md 잠정 예시)·`admin.example.com`(미확정) — `variables.tf`의 `api_subdomain`/`admin_web_subdomain`으로 조정 가능.

## 구조

```
modules/          공통 로직 (환경이 값만 바꿔 재사용 — 문서 결정 #9)
environments/
├── shared/       계정 자산: ECR + OIDC 자격(GitHub 배포·TFC 실행) + Route53 존 (환경보다 오래 산다)
├── prod/         운영 (10.0.0.0/16, 상시)
└── qa/           QA — 운영과 같은 사양의 온디맨드 미러 (10.10.0.0/16, 쓸 때만 띄우고 지운다)
scripts/qa/       QA 시드 만들기·띄우기·지우기 + VPC 안 작업 태스크 스크립트 ("QA 환경")
```

**State 분리가 곧 방어선이다.** `environments/shared`에 있는 것들의 공통점은 **환경(prod)보다 오래 산다**는 것이다 — prod를 통째로 destroy해도 이것들은 plan에 등장조차 하지 않으므로, 재구축에 필요한 아티팩트(ECR)·CD 파이프라인(OIDC)·도메인(존)이 살아남는다. 그 위에 `prevent_destroy`도 걸어 shared 자체의 destroy도 막았다("destroy 방어" 참고).

**환경 단위로 만들어지는 모듈은 전부 `environment`를 인자로 받는다**(network·alb·rds·redis·dynamodb·secrets·ecs-*·static-site) — QA(`environments/qa`)가 이 모듈들을 다른 값으로 호출한다(아래 "QA 환경").

**존과 인증서는 분리돼 있다**: `dns-zone`(존 — shared 소유, 계정 자산) / `acm-certs`(인증서 — prod 소유, ALB·CloudFront가 소비하는 환경 자산. 무료 + 자동 재발급이라 보호 불요). prod는 존을 `data "aws_route53_zone"`으로 이름 조회만 하므로 두 state가 `terraform_remote_state`로 결합되지 않는다 — ECR을 URL 조립으로 참조하는 것과 같은 패턴.

## 처음 띄우는 순서

```bash
# 0. 사전 조건
#    · aws configure 완료 (aws sts get-caller-identity 확인) — 부트스트랩(1번) 한정으로 쓰인다
#    · State는 Terraform Cloud(org: fact-is-development-gets-healthy) — 최초 1회:
terraform login
#    · ⚠ 워크스페이스 실행 모드를 **local**로 두고 시작한다 (아래 "Terraform Cloud remote 실행 전환")
#      remote인 채로 apply하면 TFC 서버엔 AWS 자격증명이 없어 provider 초기화에서 죽는다

# 1. shared 먼저 (prod가 ECR 이미지 주소를 참조하므로)
#    워크스페이스(yris-shared)는 init 시 자동 생성된다
cd environments/shared && terraform init && terraform apply

# 2. prod 기동 — 서비스 골격까지 뜬다 (태스크 0개, NAT 꺼짐 — tfvars 기본)
#    ⚠ ALB·RDS·Redis 시간당 과금은 이 순간부터 시작된다 (NAT만 유예되는 것)
cd ../prod && terraform init && terraform apply

# 3. 시크릿 값 주입 (없으면 태스크가 기동 실패한다 — Datadog 키도 태스크 단위 주입이라 동일)
#    db/* 값 포맷은 {"username","password"} JSON 고정 — ECS가 키를 뽑아 DB_USERNAME/DB_PASSWORD로 주입
aws secretsmanager put-secret-value --secret-id <redacted>  --secret-string '{"username":"core_api","password":"..."}'
aws secretsmanager put-secret-value --secret-id <redacted> --secret-string '{"username":"admin_api","password":"..."}'
# Google Cloud Console의 승인된 리디렉션 URI에도 아래 운영 callback을 먼저 등록한다:
# https://api.yris.live/auth/oauth/google/callback
# core-api 인증 시크릿은 JSON 키를 개별 환경변수로 주입한다:
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string '{"client_id":"...","client_secret":"..."}'
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string '{"access_signing_secret":"...","refresh_signing_secret":"...","ticket_secret":"..."}'
# Datadog 키 값은 API 키 문자열 그대로:
aws secretsmanager put-secret-value --secret-id <redacted> --secret-string '<DD_API_KEY>'
# 로그 전달 Firehose용은 같은 키를 {"api_key":...} JSON으로 — 아래 "로그 → Datadog"
# 고객센터 문의 알림 Slack Incoming Webhook — 채널마다 웹훅 하나. 가이드 오류 신고는 신고 채널, 나머지는 default 채널.
# core-api가 두 키를 모두 읽는다 — 하나라도 비면 core-api 태스크가 못 뜬다:
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string '{"default":"https://hooks.slack.com/services/...","guide-error-report":"https://hooks.slack.com/services/..."}'
# 사용 현황 Slack 알림(FDH-300) Incoming Webhook 두 개 — 채널이 달라 따로다. 둘 다 URL 문자열 그대로.
# cowatch-webhook은 cowatch-api(같이보기 채팅·방 생성·종료·참여)가, signup-webhook은 core-api(회원가입)가 읽고, 비면 그 서버 태스크가 못 뜬다.
# 보내기 시작하는 것은 이 값이 아니라 어드민 「운영 › Slack 알림」의 스위치다(둘 다 처음엔 꺼짐).
# ⚠ 이미 떠 있는 환경에 처음 더할 때: apply는 시크릿과 태스크 정의 새 리비전만 만들고 도는 서비스는 그대로다(ignore_changes).
#   그 리비전은 다음 배포(태그·workflow_dispatch)가 집으므로, 그 서버의 배포 전에 값을 넣는다 — 값이 없으면 그 배포의
#   새 태스크가 못 뜨고 서킷 브레이커가 되돌린다. 웹훅이 아직 없으면 임시 문자열(예: pending)을 넣어도 앱은 뜬다:
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string 'https://hooks.slack.com/services/...'
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string 'https://hooks.slack.com/services/...'
# 같이보기 DB 계정(<redacted>, 같은 {"username","password"} JSON)은 여기서 손으로 넣지 않는다 —
# 비밀번호 생성·시크릿 주입·계정 생성을 한 블록으로 묶은 절차가 아래 "같이보기 내부 경로 — DB 부트스트랩"에 있다.
# 브로커 계정(<redacted> · <redacted>)도 같다 — 아래 "같이보기 브로커 — 부트스트랩"이 넣는다.

# 4. 논리 DB 구성 (결정 #8·D-37: 3분할) — 마스터 자격증명은 output의 rds_master_secret_arn 위치에 있음
#    ⚠ 마스터 시크릿은 RDS가 7일 주기로 자동 로테이션 — 부트스트랩 직전에 읽을 것
#    ① DB 생성: CREATE DATABASE yris_admin; CREATE DATABASE yris_guide_gen;
#       (yris_core는 RDS db_name으로 초기 생성됨)
#    ② 계정 3개 (3번에서 주입한 값과 동일한 이름·비밀번호로 CREATE ROLE ... LOGIN PASSWORD):
#       core_api   → yris_core 한정 GRANT
#       admin_api  → 3개 DB 전부 GRANT (D-37 5항 — 어드민만 크로스 DB 접근.
#                    수단(다중 DataSource 등)은 🔴 ARCH 미결이나 GRANT는 지금 열어둔다)
#       guide_gen  → yris_guide_gen 한정 GRANT (guide-generator RunTask 태스크가 사용 —
#                    자격증명은 <redacted>에 DSN 문자열 통짜로 주입, 아래 Runbook)
#    ③ pgvector: yris_guide_gen에서만 CREATE EXTENSION vector; (D-37 1항 — 스테이징+임베딩 소관)
#    ④ 같이보기: yris_cowatch DB + cowatch_api 계정(yris_cowatch 한정 GRANT) —
#       아래 "같이보기 내부 경로 — DB 부트스트랩" 블록을 그대로 실행한다 (cowatch 첫 기동 전에 끝낼 것)
#    ⑤ 같이보기 브로커: DB는 아니지만 같은 자리(CloudShell VPC 환경)에서 한다 — 관리자 비밀번호 교체 ·
#       앱 사용자 cowatch_api와 권한 · 시크릿 값. 아래 "같이보기 브로커 — 부트스트랩"
#       (브리지가 든 cowatch 이미지를 배포하기 전에 끝낼 것)
#    ⚠ Flyway 마이그레이션 소유는 DB별 단일 서비스 유지 (쓰기 공유 ≠ 스키마 소유 — D-37 5항)
#    ⚠ RDS는 private 서브넷 — 접속 경로(ECS Exec/임시 터널)는 ARCH-FDH-10에서 확정

# 5. 첫 이미지 배포 — 앱 레포에서 (아래 "배포 — 태그 기반 CD" 참고)
#    ① shared output의 deploy_role_arns를 각 앱 레포 Variable AWS_DEPLOY_ROLE_ARN에 입력
#    ② 앱 레포에서 v* 태그 push → deploy.yml이 ECR push + 태스크 정의 갱신 (태스크 0개라 즉시 완료)

# 6. 기동 세트 — 한 apply로 함께 켠다:
#    terraform.tfvars: enable_nat = true + core_api_desired_count = 1 + admin_api_desired_count = 1
#    (+ 정식 트래픽이면 enable_dns = true — 아래 "도메인 켜기")
#    ⚠ NAT 없이 태스크만 올리면 ECR pull·시크릿 주입·로그가 막혀 기동 실패 루프에 빠진다
#    ⚠ 하드 가드: enable_dns=false + allowed_cidrs에 0.0.0.0/0 상태로는 desired_count를 못 올린다
#      (자격증명 평문 노출 차단 — 스모크 목적이면 allowed_cidrs를 팀 IP로 제한할 것)
terraform apply

# 7. 스모크 — core는 /actuator/health가 ALB 경로 규칙(/auth/*·/v1/*)에 안 걸려 밖에서 안 보인다(의도).
#    타깃 헬스로 판정하고, 살아있는 응답은 라우팅되는 경로로 확인 (D-36: 리소스 API는 /v1):
aws elbv2 describe-target-health --target-group-arn $(terraform output -raw core_api_target_group_arn)
curl http://$(terraform output -raw alb_dns_name)/v1/ping

# 8. [비공개] 어드민 계정 등록 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.
```

## Terraform Cloud remote 실행 전환

**실행 모드(local / remote)는 state를 어디 두느냐와 다른 축이다.** state는 어느 쪽이든 TFC에 저장된다 — 갈리는 건 **apply가 어디서 도느냐**다.

| | apply가 도는 곳 | AWS 자격증명 출처 |
|---|---|---|
| **local** | 내 노트북 | 노트북의 `aws configure` |
| **remote** | TFC 서버 | **TFC 워크스페이스 설정** — 노트북 자격증명은 안 쓰인다 |

remote로 두고 아무 준비 없이 apply하면 `No valid credential sources found for AWS Provider`로 죽는다. TFC에 AWS 액세스 키를 환경변수로 넣는 방법도 있지만, 그건 GitHub Actions에서 OIDC로 애써 없앤 **영구 키**다. 그래서 `modules/tfc-oidc`로 **동적 자격증명**(github-oidc와 같은 원리, 신뢰 상대만 TFC)을 쓴다.

**⚠ 닭-달걀**: 그 역할을 만드는 게 Terraform인데, Terraform이 AWS에 붙으려면 그 역할이 있어야 한다. 그래서 **로컬 실행은 부트스트랩 1회용**이다:

```bash
# ① 실행 모드 local — TFC 웹: Workspace → Settings → General → Execution Mode: Local
#    (yris-shared / yris-prod 둘 다)

# ② shared apply — OIDC 프로바이더 + 실행 역할 2개가 AWS에 깔린다 (ECR·GitHub OIDC도 함께)
cd environments/shared && terraform init && terraform apply
terraform output tfc_run_role_arns     # → { "yris-shared" = "arn:...", "yris-prod" = "arn:..." }

# ③ TFC 워크스페이스에 환경변수 2개 입력 (Variables → Environment variable)
#    ⚠ Terraform variable이 아니라 **Environment variable**이다
#      yris-shared 워크스페이스:  TFC_AWS_PROVIDER_AUTH = true
#                                 TFC_AWS_RUN_ROLE_ARN  = <output의 yris-shared ARN>
#      yris-prod   워크스페이스:  TFC_AWS_PROVIDER_AUTH = true
#                                 TFC_AWS_RUN_ROLE_ARN  = <output의 yris-prod ARN>

# ④ 실행 모드를 remote로 되돌린다 (둘 다)
#    이후 apply는 TFC 서버에서 돌고, TFC가 OIDC로 AWS에 붙는다.
#    노트북에 AWS 자격증명이 없어도 된다 — `terraform login`만 되어 있으면 팀원 누구나 apply 가능.
```

`prod`는 **로컬로 apply할 필요가 없다.** shared만 한 번 로컬로 돌려 OIDC를 깔면, prod의 첫 apply부터 바로 remote로 간다.

**⚠ 실측(2026-07-16): CLI 방식 remote 실행은 이 레포 구조에서 실패한다.** remote 실행은 TFC 서버가 CLI가 업로드한 config를 돌리는데, 업로드 범위가 실행 디렉토리(`environments/<env>`) 기준이라 **두 단계 위의 `../../modules`가 서버에 없어 `Unreadable module directory`로 init이 죽는다.** remote를 제대로 쓰려면 **VCS-driven**(TFC 워크스페이스에 GitHub 레포 연결 + working directory 지정 — 레포 루트가 통째로 올라감)으로 가야 한다. 그래서 **당분간 실행 모드는 local이 정본**이고(state는 여전히 TFC 공유), 위 OIDC 부트스트랩 산출물(실행 역할·워크스페이스 환경변수)은 VCS 연동 때 그대로 쓴다.

**⚠ 발밑의 사다리** — shared state가 *자기를 실행시키는 역할*을 관리한다. 그 역할을 destroy하면 TFC가 AWS에 못 붙어 스스로를 고칠 수 없다(복구하려면 다시 local 모드로). 그래서 `modules/tfc-oidc`의 역할·프로바이더에는 `prevent_destroy`가 걸려 있다.

**신뢰 조건은 워크스페이스 단위로 못박혀 있다:**
```
organization:fact-is-development-gets-healthy:project:Default Project:workspace:yris-prod:run_phase:*
```
`yris-prod` 워크스페이스의 실행만 prod 역할을 빌릴 수 있다. `run_phase`를 `*`로 연 것은 **plan도 AWS를 읽어야** 하기 때문이다(plan·apply 두 단계 모두 자격 필요). ⚠ TFC 프로젝트 이름이 `Default Project`가 아니게 바뀌면 sub가 어긋나 assume이 실패한다 — `modules/tfc-oidc`의 `tfc_project` 변수를 함께 고칠 것.

## destroy 방어

**네 가지 결과는 전혀 다르다.** 뭉뚱그리면 안 된다:

| | 뜻 | 해당 |
|---|---|---|
| ① **plan에서 하드 차단** | `prevent_destroy` — **아무것도 안 지워진다** | ECR · Secrets · Route53 존 · RDS · DynamoDB · 브로커 (rds·dynamodb·secrets·mq는 `protect = true`일 때 — 아래 "QA 재도입") |
| ② **State 밖** | 애초에 destroy 대상이 아니다 | shared의 것들 (prod destroy 기준) |
| ③ 런 도중 AWS가 거부 → 에러 | 그건 살지만 **나머지는 이미 지워진 뒤** | S3(비어있지 않을 때) |
| ④ 저항 없이 삭제 | | Redis · CloudWatch 로그 · ACM · ALB · ECS · NAT |

**③은 보호가 아니다.** destroy는 plan을 정상 출력하고 실행을 시작한 뒤 병렬로 파괴하다가 그 리소스에서만 죽는다 → "데이터는 남았는데 환경은 반파". AWS측 `deletion_protection`(RDS·DynamoDB)이 정확히 이렇게 동작한다. 그래서 그 위에 `prevent_destroy`를 얹어 **plan 단계에서 멈추게** 했다. 둘은 보완재다 — `deletion_protection`은 Terraform 밖(콘솔·CLI) 삭제까지 막고, `prevent_destroy`는 Terraform이 시작조차 못 하게 한다.

**보호의 2겹 구조:**
1. **State 분리** — `environments/shared`(ECR · OIDC · Route53 존)는 prod destroy의 **plan에 등장조차 하지 않는다.** prod를 통째로 날려도 재구축에 필요한 아티팩트·CD 파이프라인·도메인이 살아남는다.
2. **`prevent_destroy`** — 계정 자산(ECR · 존)과 재현 불가 자산(시크릿 값)과 데이터 계층(RDS · DynamoDB)에 건다. `-var`·tfvars·환경변수 어느 것으로도 못 뚫는다. **코드를 고쳐야만 뚫린다 — 그게 목적이다** (진짜 파기할 땐 의도가 커밋에 남는다).

**복구 불가 순위** (destroy가 실제로 성사된다면):
1. **Route53 존** — 재생성하면 NS 4개가 새로 배정된다. 등록기관에 위임을 **손으로** 다시 걸어야 하고 그전까지 ACM 검증이 막혀 HTTPS가 복구되지 않는다. **`terraform apply`로 되돌아오지 않는 유일한 자산.**
2. **Secrets 값** — 코드에도 State에도 재현 소스가 없다(값은 수동 주입). 30일 복구창이 지나면 영구 소멸.
3. **ECR 이미지** — 재빌드는 되지만 digest가 달라져 D-13의 아티팩트 동일성이 깨진다. 이미지가 없으면 태스크 재시작 시 `CannotPullContainerError`.

**정말 파기해야 할 때** (순서대로):
1. 해당 모듈의 `lifecycle { prevent_destroy = true }` 블록을 **지우고 커밋** (ECR·secrets·dns-zone·rds·dynamodb 중 필요한 것)
2. tfvars `rds_deletion_protection = false` → **apply 먼저** (destroy만으로는 서버 측 보호가 안 풀린다)
3. DynamoDB는 `aws dynamodb update-table --table-name yris-guide-blocks --no-deletion-protection-enabled`로 대역외 해제
4. FE 배포 이력이 있으면 버킷 비우기: `aws s3 rm s3://<bucket> --recursive` (prod는 `force_destroy=false`)
5. 30일 내 재구축하려면 `<redacted>` 시크릿을 `aws secretsmanager delete-secret --force-delete-without-recovery`로 즉시 삭제해야 **이름 충돌이 없다** (그냥 destroy하면 이름이 30일간 점유돼 재구축 apply가 막힌다). 재구축 후 값 재주입 필요.

## 도메인 켜기

**존은 shared, 인증서는 prod다.** 도메인은 '환경'이 아니라 '계정의 자산'이라 존을 prod에 두면 prod destroy 한 번에 날아간다(그리고 `enable_dns`를 false로 되돌리는 **평범한 apply** 한 번에도 날아갔다 — count 게이트였으므로). 지금은 존이 `environments/shared`에 `prevent_destroy`와 함께 있고, prod는 `data "aws_route53_zone"`으로 **이름 조회만** 한다.

**순서가 강제된다 — 존이 먼저다** (NS를 알아야 등록기관에 위임을 걸 수 있다):

```bash
# 1. 존 생성 (shared) — 도메인 등록 전에 해도 무해하다. 오히려 이게 먼저다.
cd environments/shared
#    terraform.tfvars: enable_dns_zones = true
terraform apply
terraform output dns_name_servers      # 도메인별 NS 4개

# 2. 등록기관(**Namecheap** — 두 도메인 모두 등록 완료)에 위임 설정
#    Domain List → Manage → Nameservers를 "Custom DNS"로 바꾸고 위 NS 4개 입력.
#    yris.live · yris.moe **각각** 해줘야 한다 (존이 2개니 NS 세트도 2개, 서로 다르다).
#    전파 확인: dig NS yris.live +short

# 3. 인증서·레코드·HTTPS (prod) — 위임이 전파된 뒤에 켠다
cd ../prod
#    terraform.tfvars: enable_dns = true
terraform apply
```

- **3번을 위임 전에 켜면** ACM DNS 검증이 대기하다 **75분 뒤 timeout으로 실패**한다.
- **존 없이 3번을 켜면** prod의 `data "aws_route53_zone"`이 `no matching zone found`로 **plan에서 즉시 실패**한다 — 순서 위반이 75분 대기 대신 바로 드러난다(의도).
- 완료되면: `yris.live`(가이드 웹) · `admin.example.com`(어드민 웹) · `api.yris.live`(ALB HTTPS + 80→443 리다이렉트, in-place 전환) · `yris.moe/*` → `https://yris.live/*` 301.
- ⚠ **`enable_dns_zones`는 단방향 스위치다** — 존의 `prevent_destroy` 때문에 true로 켠 뒤 false로 되돌리면 plan이 하드 실패한다. 이건 버그가 아니라 방어다.
- ⚠ TLS 전에는 실트래픽을 받지 말 것 — `enable_dns=false` + 전세계 개방 + `desired_count>0` 조합은 하드 가드가 apply를 거부하고, 팀 IP 제한 스모크도 `check` 블록이 경고한다.

## 배포 — 태그 기반 CD (D-13)

배포는 각 앱 레포의 `.github/workflows/deploy.yml`이 소유한다. Terraform은 태스크 정의의 초기 골격만 만들고 이후엔 서비스의 `task_definition` 포인터를 무시한다(`ecs-service` 모듈의 `ignore_changes`).

- **정식 배포(BE)**: 앱 레포에 `vX.Y.Z` 태그 push → 테스트 → bootJar → 이미지 빌드 → ECR push → 패밀리 최신 태스크 정의에 새 이미지만 반영해 새 리비전 등록 → 서비스 갱신 → 안정화 대기.
- **정식 배포(FE)**: 태그 push → 빌드 → `guide_web_bucket`/`admin_web_bucket`에 S3 sync → `*_distribution_id`로 CloudFront invalidation.
- **자격**: 장기 키 없음 — `environments/shared`의 `github-oidc` 모듈이 만든 레포별 역할(BE 5 + FE 2 + 배치 1)을 OIDC로 assume. shared output `deploy_role_arns` 값을 각 레포의 Repository Variable `AWS_DEPLOY_ROLE_ARN`에 넣는다. **신뢰 정책은 태그 ref만 허용**(D-13: 태그가 유일한 배포 트리거 — main 브랜치로는 assume 불가).
- **레포별 주입값** — 인프라가 만들고 앱 레포가 받아 쓰는 계약이다. Terraform은 이 값을 GitHub에 밀어 넣지 않는다(레포 설정은 IaC 밖).

  | 앱 레포 | Repository Variable | 출처 |
  |---|---|---|
  | `yris-core-api` · `yris-admin-api` · `yris-cowatch-api` · `yris-chatbot-api` · `yris-cowatch-bot` | `AWS_DEPLOY_ROLE_ARN` | shared output `deploy_role_arns` — `yris-cowatch-bot`은 Node 레포라 bootJar 자리에 타입 검사·테스트가 돈다(아래 "같이보기 시계 봇 서버") |
  | `yris-core-web` · `yris-admin-web` | `AWS_DEPLOY_ROLE_ARN` | 〃 — ⚠ FE 역할 이름은 레포명이 아니라 **사이트명** 기준이다(`<redacted>` · `<redacted>`) |
  | `yris-core-web` · `yris-admin-web` | `CLOUDFRONT_DISTRIBUTION_ID` | prod output `guide_web_distribution_id` · `admin_web_distribution_id` — 배포 역할에 `cloudfront:ListDistributions`가 없어 런타임 조회가 불가하므로 값 주입이 계약이다 |
  | `yris-core-web` · `yris-admin-web` | `S3_BUCKET` | prod output `guide_web_bucket` · `admin_web_bucket` — 버킷 이름에 계정 ID가 들어가 계정마다 다르다 |
  | `yris-guide-generator` | `AWS_DEPLOY_ROLE_ARN` | shared output `deploy_role_arns` — 배치형 역할(`<redacted>`, 서비스 갱신 권한 없음). 나머지 절차는 아래 Runbook |

- **⚠ `yris-admin-api`만 Secret `WORKSPACE_REPO_TOKEN`도 필요하다** — 그 레포 테스트가 `yris-core-api`·`yris-guide-generator`의 마이그레이션 **원본**을 읽어 테스트 DB를 만들어서, 배포 워크플로가 두 형제 레포를 함께 체크아웃한다(둘 다 private). 그 대가로 **어드민 BE 배포는 형제 레포의 `develop` 상태에 묶인다** — 같은 태그를 재배포해도 테스트 결과가 달라질 수 있다(아티팩트 동일성은 이미지에만 성립한다). 깨지기 시작하면 그 워크플로의 `ref`를 커밋 SHA로 고정할 것.
- **어드민 태스크 기동은 CD와 별개다** — `admin_api_desired_count`는 아직 0이다. 앱의 헬스 프로브(FDH-152)와 ALB 타깃 그룹 matcher(FDH-154)가 **함께** 들어가야 태스크가 healthy가 되므로, 기동은 그 두 건이 머지·apply된 뒤다. **그 전에도 CD는 정상 동작한다** — ECR에 이미지가 쌓이고 태스크 정의 리비전이 등록되며, 서비스 갱신은 태스크 0개라 즉시 완료된다.
- **역할 분담**: 이미지·리비전 = CD 소유 / `desired_count`·cpu·memory·env var·사이드카 = Terraform 소유.
- **ECR은 IMMUTABLE** — 같은 태그 재푸시가 거부된다(아티팩트 동일성, D-13). 실패 릴리스는 태그를 범프해 다시 배포. ⚠ 그래서 **`latest` 태그를 쓰면 안 된다** — 두 번째 push부터 `ImageTagAlreadyExistsException`으로 막힌다. 첫 수동 push부터 버전 태그(`v0.1.0`)를 쓸 것 (`*_image_tag` 기본값도 그렇게 맞춰 뒀다).
- **⚠ Terraform발 태스크 정의 변경**(env var 추가 등)은 apply 시 **새 리비전만 생기고 서비스에는 반영되지 않는다** — 앱 레포에서 `deploy.yml`을 `workflow_dispatch`로 재배포해야 반영된다. 이때 **대상 ref는 재배포할 이미지의 태그**로 실행한다(신뢰 정책이 태그 ref만 허용 + 그 태그 커밋에 `deploy.yml`이 존재해야 함). CD가 항상 패밀리 최신 리비전 기준으로 렌더하므로 변경분이 합류된다.
- tfvars의 `*_image_tag`는 **초기 골격용**으로만 남는다 — 첫 apply 후에는 CD가 가리키는 태그가 실물.
- **QA 관문은 선택이다** — 정식 배포는 태그 배포 전 로컬 검증 + 배포 직후 스모크로 하고, 운영 전에 QA에서 확인할 코드만 rc 태그(`vX.Y.Z-rc.N`)로 거친다. QA는 `scripts/qa/qa-up.sh --tag <서비스>=<rc 태그>`로 그 이미지를 띄운다. rc 태그를 빌드만 하고 운영에 배포하지 않게 하는 앱 레포 `deploy.yml` 손질은 후속이다 — 그 전까지 rc 태그를 push하면 지금 트리거(`v*.*.*`)에 걸려 운영에 배포된다.
- **⚠ 봇 서버(cowatch-bot) 배포는 운영 중인 봇을 모두 끝낸다** — 옛 태스크를 먼저 멈추는 1대 서비스이고 봇 상태는 감독 메모리에만 있다. 태그 전에 어드민 「봇 방」에서 운영 중인 수를 본다(아래 "같이보기 시계 봇 서버").
- **배치(guide-generator)는 서비스 갱신 단계가 없다** — 태그 push → 테스트 → 이미지 빌드 → ECR push → 태스크 정의 새 리비전 등록에서 끝난다. 발주(RunTask)가 패밀리 최신 리비전을 집어가므로 등록이 곧 배포다. 배포 역할도 서비스 갱신 권한이 없는 별도 타깃 유형(`batch_deploy_targets`)이다.

## 파이프라인 배치 실행 (guide-generator) — Runbook

가이드 생성 파이프라인은 상시 서비스가 아니라 **온디맨드 RunTask 배치**다. 정상 경로는 어드민 서버의 발주이고(설정값은 `terraform output pipeline_run_task` — 어드민 배포 설정 키 `admin.pipeline.run-task.*`에 주입), 아래 수동 절차는 최초 배선·검증·장애 대응용이다.

### 최초 배선 순서

```bash
# 1. shared apply — ECR yris/guide-generator + 배포 역할 생성
#    output deploy_role_arns의 yris-guide-generator 값을 그 레포 Variable AWS_DEPLOY_ROLE_ARN에 입력
# 2. prod apply — 태스크 정의·IAM·SG·로그 그룹·시크릿 컨테이너 생성
#    ⚠ tfvars guide_generator_environment의 TODO(GOOGLE_CLOUD_PROJECT 등)를 먼저 실값으로
# 3. 시크릿 값 주입 — 11개 전부. 하나라도 비어 있으면 태스크 기동 자체가 실패한다.
#    ⚠ DSN은 <redacted>류와 달리 JSON이 아니라 문자열 통짜다:
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string 'postgresql://guide_gen:<비밀번호>@<rds_endpoint>:5432/yris_guide_gen'
aws secretsmanager put-secret-value --secret-id <redacted> --secret-string '<GOOGLE_API_KEY 값>'
#    같은 방식으로: openai-api-key · anthropic-api-key · subs-api-key · tmdb-api-key · youtube-api-key ·
#                  spotify-client-id · spotify-client-secret · langfuse-secret-key · langfuse-public-key
# 4. DB 부트스트랩 — "처음 띄우는 순서" 4번의 guide_gen 계정·pgvector 생성이 선행돼야 한다.
#    스키마 적용은 별도 절차가 없다: 태스크가 시작할 때 yoyo-migrations로 미적용분을 스스로 적용한다.
# 5. 첫 이미지 배포 — guide-generator 레포에 v* 태그 push (위 "배포" 절의 배치 항목)
```

**⚠ RDS 엔드포인트가 바뀌면(인스턴스 재생성 등) `<redacted>`의 DSN을 손으로 갱신해야 한다** — 호스트가 DSN 문자열 안에 박혀 있어 Terraform이 자동 반영하지 못한다. RDS 관련 apply 후에는 `terraform output rds_endpoint`와 DSN의 호스트가 일치하는지 확인할 것.

### 수동 실행

```bash
# 값들은 terraform output pipeline_run_task 에서 — subnets/securityGroups를 그대로 복사
aws ecs run-task \
  --cluster yris-prod \
  --task-definition yris-prod-guide-generator \
  --launch-type FARGATE \
  --network-configuration 'awsvpcConfiguration={subnets=[subnet-...,subnet-...],securityGroups=[sg-...],assignPublicIp=DISABLED}' \
  --overrides '{"containerOverrides":[{"name":"guide-generator","environment":[
    {"name":"YRIS_JOB_TYPE","value":"onboarding"},
    {"name":"YRIS_ANIME_ID","value":"<작품ID>"},
    {"name":"YRIS_REQUESTED_BY","value":"<발주자>"}]}]}'
# 선택 파라미터: YRIS_EPISODE_RANGE("1-12") · YRIS_SOURCE_TOGGLES · YRIS_COMMAND_SCOPE
# public IP 없음(assignPublicIp=DISABLED) — 아웃바운드는 NAT·Gateway Endpoint 경유
```

### 확인·실패 대응

- **로그**: CloudWatch `/ecs/yris-prod-guide-generator` (스트림 프리픽스 `app`). 필수 파라미터 누락·조립 거부는 마지막 줄에 원인이 명시된다.
- **종료 코드**: 0 = 정상 완료 또는 협조 취소 완료 / 비0 = 실패·파라미터 거부 (`aws ecs describe-tasks`의 `stoppedReason`·`exitCode`).
- **잡 상태**: `yris_guide_gen`의 `pipeline_job` 테이블이 정본 — succeeded / failed / canceled.
- **취소**: `aws ecs stop-task --cluster yris-prod --task <task-arn>` → 컨테이너에 SIGTERM → 협조적 취소(진행 단위 마무리 후 canceled 기록). SIGKILL까지 유예는 120초(stopTimeout — Fargate 최대치).
- **재실행**: 같은 파라미터로 다시 run-task — 완료된 단위는 건너뛰는 멱등 재개가 파이프라인에 내장돼 있다.

### Terraform발 태스크 정의 변경 주의

상시 서비스처럼 apply는 **새 리비전만 등록**한다. 발주가 패밀리 최신 리비전을 쓰므로 다음 발주부터 자동 반영되지만, ⚠ **그 리비전의 이미지는 apply 시점 tfvars의 `guide_generator_image_tag`다** — CD가 더 새 이미지를 배포한 뒤라면 apply가 패밀리 최신을 옛 이미지로 되돌린다. 이때는 guide-generator 레포에서 `deploy.yml`을 `workflow_dispatch`(대상 ref = 최신 이미지 태그)로 실행해 재등록·합류시킬 것.

### OpenAI 대체 프로파일 전환·복귀

OpenAI를 못 쓸 때(크레딧 소진 등) tfvars의 `YRIS_PIPELINE_PROFILE`을 `claude_fallback`으로 바꾼다. 채점 칸(심판·자막 채점·수리 번역 등)이 Claude Sonnet 5로 가고, 자막 추출·줄거리·임베딩·보강은 건너뛴다(OpenAI 호출 0). 그래서 **이미 만든 회차의 반영 실행과 뷰층 명령(뷰 값 교정·재생성·재번역)만** 돈다 — 온보딩과 진행 회차를 넘는 구간은 failed 행으로 거부되고, 사실 단위 값 교정·카드 삭제·보강 승격은 미소화로 남아 복귀 뒤 첫 잡이 소화한다.

1. **apply는 이 리소스만**: `terraform apply -target=module.guide_generator.aws_ecs_task_definition.main`. 새 리비전의 이미지는 `guide_generator_image_tag`(옛 이미지)다(위 절). **여기서부터 2가 끝날 때까지 발주하지 않는다.**
2. **곧바로 guide-generator 태그 배포**: 이 프로파일이 든 릴리스를 `v*` 태그로 배포한다. CD가 패밀리 최신 리비전(1의 환경변수)을 기준으로 이미지만 바꿔 새 리비전을 등록한다. 프로파일이 없는 이미지에서 이 값을 고르면 모든 발주가 조립 전에 거부된다.
3. **확인**: 패밀리 최신 리비전의 이미지 태그와 `YRIS_PIPELINE_PROFILE` 값, 그리고 다음 잡의 `pipeline_job.config_snapshot`에 `"profile": "claude_fallback"`·`"review_only": true`가 실린 것.

복귀는 값을 `"default"`로 되돌려 1을 apply한 뒤, 새 릴리스가 없으면 `deploy.yml`을 `workflow_dispatch`(대상 ref = 최신 이미지 태그)로 실행해 최신 이미지를 다시 합류시킨다(2 대신). 잡 하나만 대체 프로파일로 돌릴 때는 tfvars를 건드리지 않고 수동 실행의 `containerOverrides` 환경변수에 `YRIS_PIPELINE_PROFILE=claude_fallback`을 더한다(어드민 발주는 환경변수를 바꾸지 못한다).

## 같이보기 내부 경로 (사설 DNS · core 8081) — Runbook

같이보기 서버(cowatch-api)는 core의 내부 API(참여자 닉네임 조회 등)를 **공개 ALB를 거치지 않고** 부른다. 그 길은 이름 하나와 포트 하나로 이뤄진다.

| | 무엇 | 코드 |
|---|---|---|
| 이름 | `<redacted>` — VPC 안에서만 풀리고, 실행 중인 core 태스크 IP가 A 레코드(TTL 10초)로 나온다 | 네임스페이스는 `environments/prod`, 등록은 `ecs-service` 모듈의 `service_discovery` |
| 포트 | core 컨테이너의 **8081** — 내부 API 전용. 공개 입구는 종전대로 ALB → 8080 하나다 | `module.core_api`의 `additional_container_ports` |

- **⚠ 8081은 ALB 대상 그룹·ALB 보안그룹에 더하지 않는다.** 더하는 순간 내부 API가 인터넷에 열린다. 공개 ALB에 내부 경로 차단 규칙도 두지 않는다 — ALB는 `/v1/internal;x=1/…` 같은 변형을 `/v1/*`로 넘기므로 경로 규칙으로는 막을 수 없고, 8080으로 들어온 내부 경로 요청은 core의 포트 가드가 없는 경로와 같은 404로 끊는다.
- **준비가 끝난 태스크만 이름에 나온다.** core 앱 컨테이너에 상태 점검(`curl …/actuator/health/readiness`, 10초 간격·시작 유예 180초)이 걸려 있어, ECS가 HEALTHY가 된 태스크만 등록한다 — 점검이 없으면 앱이 뜨기 1~2분 전에 IP가 먼저 나온다. readiness는 앱 준비 상태만 보고 DB·Redis는 보지 않는다(이 점검이 UNHEALTHY면 ECS가 태스크를 교체하기 때문이다).
- 등록하는 서비스는 core-api와 cowatch-bot 둘이다(admin-api·guide-generator·cowatch-api·chatbot-api는 등록하지 않는다). cowatch-bot은 ALB가 없어 admin-api가 `<redacted>:8090`으로만 부른다 — 아래 "같이보기 시계 봇 서버". Cloud Map 인스턴스는 ECS가 태스크를 띄우고 내릴 때 넣고 뺀다 — 손으로 등록·해제하지 않는다.
- 보안그룹: core 8081에는 cowatch-api·admin-api 보안그룹만, 8080에는 ALB 보안그룹과 공개 API를 사설 DNS로 부르는 chatbot-api·cowatch-bot 보안그룹을 들인다(8080은 ALB가 내놓는 포트와 같아 새로 드러나는 경로가 없다). 내부 API에는 인증이 없어 막는 것은 포트 분리와 이 규칙이 전부다 — 8081 규칙의 출발지를 ALB 보안그룹이나 CIDR로 넓히지 않는다.

### 적용할 때

core-api 서비스에 사설 DNS 등록을 붙이는 apply는 **core 롤링 배포를 일으킨다**(같은 리비전으로 태스크 교체). 트래픽이 적은 시간에 한다.

- plan의 변경 주소가 아래 다섯뿐인지 본다. 다른 주소가 섞여 있으면(미적용분·드리프트 — 예: guide-generator 태스크 정의가 옛 이미지로 재등록) 전체 apply하지 않고 멈춘다.
  - `aws_service_discovery_private_dns_namespace.internal` — 생성
  - `module.core_api.aws_service_discovery_service.main[0]` — 생성
  - `module.core_api.aws_ecs_service.main[0]` — 제자리 변경, `service_registries`만
  - `module.core_api.aws_ecs_task_definition.main` — 새 리비전, `portMappings`에 8081과 앱 컨테이너 `healthCheck`만
  - `module.secrets.aws_secretsmanager_secret.main["<redacted>"]` — 생성
- ⚠ `module.core_api.aws_ecs_service.main[0]`이 **replace**로 나오면 apply하지 않는다 — 서비스가 다시 만들어지면 core가 내려간다.
- apply 뒤 안정화를 기다리고 배포가 끝까지 갔는지 본다. `rolloutState`가 `FAILED`(서킷 브레이커 롤백)면 멈춘다.

  ```bash
  aws ecs wait services-stable --cluster yris-prod --services core-api
  aws ecs describe-services --cluster yris-prod --services core-api \
    --query 'services[0].deployments[].{status:status,rollout:rolloutState,taskDefinition:taskDefinition}'
  ```

- 곧바로 plan을 한 번 더 돌려 무변화인지 본다. 등록 드리프트나 Cloud Map 서비스 교체가 뜨면 멈춘다.
- 포트 8081과 컨테이너 상태 점검은 이 apply로 서비스에 실리지 않는다. 태스크 정의 새 리비전만 생기고(이미지는 tfvars 태그), **다음 core 태그 배포**에서 CD가 패밀리 최신 리비전에 이미지를 바꿔 올리며 반영된다. 그래서 이 apply가 일으키는 롤링에서는 태스크가 준비 전에 등록된다 — 그때는 8081을 부르는 쪽이 아직 없어 무해하다. 같이보기 서버를 켜기 전에 core 태그 배포가 한 번 있어야 한다.

### 확인

```bash
# ① 공개 입구는 8080 하나 — 대상 그룹 포트, core 보안그룹 인그레스
#    (ALB 보안그룹 → 8080 하나, cowatch-api·admin-api 보안그룹 → 8081 둘. cowatch 배선 전이면 cowatch-api 줄은 없다)
aws elbv2 describe-target-groups --names yris-prod-core-api --query 'TargetGroups[].Port'
CORE_SG=$(aws ec2 describe-security-groups --filters Name=group-name,Values=yris-prod-core-api \
  --query 'SecurityGroups[0].GroupId' --output text)
aws ec2 describe-security-group-rules --filters Name=group-id,Values=$CORE_SG \
  --query 'SecurityGroupRules[?!IsEgress].{from:FromPort,to:ToPort,source:ReferencedGroupInfo.GroupId}'

# ② 태스크 정의 최신 리비전의 포트 매핑 — 8080·8081
#    (서비스가 실제로 쓰는 리비전에 8081이 실리는 것은 다음 core 태그 배포 뒤다)
aws ecs describe-task-definition --task-definition yris-prod-core-api \
  --query 'taskDefinition.containerDefinitions[?name==`core-api`].portMappings[]'

# ③ Cloud Map — 서비스는 core-api·cowatch-bot 둘, core-api 인스턴스 IP = 실행 중인 core 태스크 IP
#    서비스가 둘이라 Services[0]이 아니라 이름으로 고른다(cowatch-bot은 이름만 바꿔 같은 명령)
NS=$(aws servicediscovery list-namespaces --query 'Namespaces[?Name==`<redacted>`].Id' --output text)
aws servicediscovery list-services --filters Name=NAMESPACE_ID,Values=$NS --query 'Services[].Name'
SVC=$(aws servicediscovery list-services --filters Name=NAMESPACE_ID,Values=$NS --query 'Services[?Name==`core-api`].Id' --output text)
aws servicediscovery list-instances --service-id $SVC --query 'Instances[].Attributes.AWS_INSTANCE_IPV4'

# ④ VPC 안(CloudShell VPC 환경 db-bootstrap)에서 — 이름은 풀리고 포트는 닿지 않는다
dig +noall +answer <redacted>        # core 태스크 IP, TTL 10 이하
curl -m 5 http://<redacted>:8081/    # 시간 초과가 정상 (보안그룹이 막는다)
curl -m 5 http://<redacted>:8080/    # 시간 초과가 정상 (8080은 ALB 보안그룹만 들인다)
```

- **기존 경로 회귀**: apply 전후에 같은 요청 셋의 상태 코드가 같은지 본다 — `GET https://api.yris.live/v1/anime`, core `/auth/*` 대표 하나, `https://admin-api.example.com`의 `/v1/*` 대표 하나.
- **core 태그 배포 전후**: ③·④의 IP가 옛 태스크에서 새 태스크로 바뀌는지 본다(옛 IP 해제, 새 IP만).
- **준비 전 미등록**(상태 점검이 실린 core 태그 배포 뒤): 실행 중 태스크의 core 컨테이너가 `HEALTHY`이고, 롤링 중 새 태스크 IP는 `HEALTHY`가 된 뒤에만 인스턴스 목록과 DNS 응답에 나온다.

  ```bash
  TASKS=$(aws ecs list-tasks --cluster yris-prod --service-name core-api --query 'taskArns' --output text)
  aws ecs describe-tasks --cluster yris-prod --tasks $TASKS \
    --query 'tasks[].{started:startedAt,ip:attachments[0].details[?name==`privateIPv4Address`]|[0].value,health:containers[?name==`core-api`]|[0].healthStatus}'
  # 롤링 중에 되풀이해 본다 — 위에서 health가 아직 UNKNOWN인 새 태스크의 IP는 여기 없어야 한다
  aws servicediscovery list-instances --service-id $SVC --query 'Instances[].Attributes.AWS_INSTANCE_IPV4'
  dig +short <redacted>   # VPC 안(CloudShell db-bootstrap)에서
  ```
- **core에 내부 API(포트 가드)가 배포된 뒤**: 공개 주소로 내부 경로를 부르면 변형까지 전부 404여야 한다.

  ```bash
  for p in '/v1/internal/users/profiles' '/v1/internal;x=1/users/profiles' '/v1/%69nternal/users/profiles'; do
    curl --path-as-is -sS -D - "https://api.yris.live${p}?ids=00000000-0000-0000-0000-000000000000"; echo
  done
  # 셋 다: 404 · Content-Type application/problem+json · title "Not Found" · instance = 보낸 원문 경로 ·
  #        본문에 items·닉네임 없음 (본문 전체는 경로가 들어가 요청마다 다르므로 필드 단위로 본다)
  ```

### DB 부트스트랩 (yris_cowatch · cowatch_api)

[비공개] 운영 DB에 같이보기 DB·계정을 만들고 시크릿 값을 넣는 수동 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.
```

- 표는 여기서 만들지 않는다 — cowatch 첫 기동이 Flyway로 만든다(DB별 마이그레이션 소유는 그 서비스 하나).
- 기존 세 DB와 같은 모양이다(`REVOKE CONNECT … FROM PUBLIC` 없음). 다른 서비스 계정은 접속은 되지만 `cowatch_api` 소유 표를 읽지 못한다. `admin_api` 권한은 이 블록에서 주지 않는다 — cowatch-api의 작품 표 마이그레이션(`V3__create_cowatch_catalog.sql`, FDH-230)이 `admin_api` 역할이 있을 때만 작품·회차 표 셋(`cowatch_title`·`cowatch_netflix_title`·`cowatch_episode`)에 SELECT·INSERT·UPDATE를 준다(DELETE와 방 표 권한은 없다). 역할이 없으면 NOTICE 한 줄만 남고 권한이 빠지므로 `admin_api`(위 ②)가 cowatch 첫 기동 **전에** 있어야 한다. 확인: 첫 기동 뒤 `yris_cowatch`에서 `\dp cowatch_title`에 `admin_api=arw`.
- 확인: `\l yris_cowatch`의 접근 권한에 `cowatch_api=CTc` · `\du cowatch_api`가 로그인만(슈퍼유저·DB 생성 권한 없음) · `yris_cowatch`에서 `\dn+ public`에 `cowatch_api=UC`.
- [비공개] 중간 실패 때의 되돌리기 절차(운영 런북)는 공개 저장소에서 제외했습니다.
- ⚠ 비밀번호·시크릿 값은 채팅·문서·PR에 남기지 않는다. 시크릿 값이 비어 있으면 cowatch 태스크가 기동하지 못하므로 **cowatch 첫 기동 전에** 끝낸다.

### cowatch-api 배선 (주입값 · 보안그룹)

| 종류 | 이름 | 값 |
|---|---|---|
| 시크릿 | `DB_USERNAME` · `DB_PASSWORD` | `<redacted>`의 `username` · `password` |
| 시크릿 | `YRIS_AUTH_ACCESS_SIGNING_SECRET` | `<redacted>`의 `access_signing_secret` **하나만** — 리프레시·티켓 키는 매핑하지 않는다 |
| 환경변수 | `YRIS_CORE_INTERNAL_BASE_URL` | `http://<redacted>:8081` |
| 환경변수 | `YRIS_ASSET_BASE_URL` | admin-api와 같은 값(`https://asset.yris.live`) — 작품 커버 URL의 base |
| 환경변수 | `RABBITMQ_ADDRESSES` · `RABBITMQ_VIRTUAL_HOST` | 브로커 주소(`terraform output mq_amqps_endpoint`, `amqps://…:5671`) · `/`(고정) |
| 시크릿 | `RABBITMQ_USERNAME` · `RABBITMQ_PASSWORD` | `<redacted>`의 `username` · `password` — `<redacted>`은 매핑하지 않는다 |
| 보안그룹 | cowatch-api → core-api | tcp 8081 |
| 보안그룹 | cowatch-api → RDS | tcp 5432 |
| 보안그룹 | cowatch-api → 브로커 | tcp 5671 |

- `DB_HOST`·`DB_PORT`·`REDIS_*`·`SPRING_PROFILES_ACTIVE`는 공통 환경변수로 이미 들어간다. 프로파일은 `prod` 하나다 — `stub` 프로파일이 켜지면 그 프로파일의 토큰 발급 API가 core와 같은 서명 키로 토큰을 만들어 core 인증까지 위조할 수 있다.
- `JAVA_TOOL_OPTIONS`는 주입하지 않는다 — 이미지가 같은 변수로 Datadog 자바 에이전트를 붙이는데, 태스크 정의에서 주면 통째로 덮여 에이전트가 빠진다.
- core가 액세스 서명 키를 회전하면 cowatch도 재배포한다(값은 같은 시크릿이라 따라오지만 태스크 재기동이 필요하다).
- 실행 역할은 JSON 키가 아니라 시크릿 단위로 읽기 권한을 받는다. 그래서 cowatch 실행 역할(ECS 에이전트)은 `<redacted>` 전체를 읽을 수 있다 — 컨테이너 환경에 들어가는 것은 액세스 키 하나다.
- plan에는 보안그룹 규칙 둘(생성), cowatch 태스크 정의 새 리비전, `module.cowatch_api.aws_iam_role_policy.execution_secrets[0]` 제자리 변경(읽을 시크릿 둘 추가)이 나온다.

### cowatch 켜기 — 순서가 있다

1. 위 배선을 apply한다. 서비스는 태스크 정의 변경을 따라가지 않으므로 새 리비전만 생기고 0대 그대로다.
2. DB 부트스트랩(위)을 끝낸다 — 시크릿 값과 `yris_cowatch`·`cowatch_api`.
3. cowatch 레포에서 첫 태그 배포를 한다(그 레포 Variable `AWS_DEPLOY_ROLE_ARN`이 선행). 0대라 즉시 끝나고, 서비스가 주입값이 든 리비전과 실제 이미지를 물게 된다.
4. **그 뒤에** `environments/prod/main.tf`의 `local.cowatch_api_live`를 `true`로 바꾸는 변경을 따로 내서 apply한다. 오토스케일 최소·최대가 2·4로 열려 태스크가 뜨고 과금이 시작된다(2 vCPU·4GB 온디맨드).

⚠ 3보다 4를 먼저 하면 서비스가 아직 골격 리비전(주입값 없음, 초기 이미지 태그)을 가리키고 있어 기동 실패와 롤백을 되풀이한다. 1·2가 끝나기 전에는 3도 하지 않는다.

core 쪽 선행: 4보다 먼저 **내부 API가 든 core 태그 배포**가 한 번 끝나 있어야 한다. core의 8081 포트 매핑과 컨테이너 상태 점검은 그 배포에서 서비스에 실린다 — 그 전에는 cowatch가 core 내부 API에 닿지 못해 닉네임이 비어 나온다.

켠 뒤 확인:

```bash
# 주입값 — 서명 키는 :access_signing_secret:: 하나(리프레시·티켓 키 없음), YRIS_CORE_INTERNAL_BASE_URL,
#          YRIS_ASSET_BASE_URL(admin-api 태스크 정의의 같은 변수와 같은 값), SPRING_PROFILES_ACTIVE=prod,
#          JAVA_TOOL_OPTIONS·SPRING_PROFILES_INCLUDE 없음
aws ecs describe-task-definition --task-definition yris-prod-cowatch-api \
  --query 'taskDefinition.containerDefinitions[?name==`cowatch-api`].{env:environment,secrets:secrets}'

# 토큰 — core가 발급한 액세스 토큰은 200, 리프레시 토큰은 401
curl -s -o /dev/null -w '%{http_code}\n' -H 'Authorization: Bearer <토큰>' https://cowatch.yris.live/v1/participations
```

- 프로파일: 기동 로그의 활성 프로파일에 `stub`이 없어야 한다. `POST https://cowatch.yris.live/stub/tokens`는 ALB 규칙(`/v1/*`·`/ws`)에 걸리지 않아 ALB 기본 404다.
- 사설 경로: core에 내부 API가 배포된 뒤, 참여 중인 방의 `GET https://cowatch.yris.live/v1/rooms/{id}`에서 방장 `nickname`이 null이 아니면 cowatch → core 8081 호출이 된 것이다.
- DB: 첫 기동 뒤 `yris_cowatch`에 `room`·`room_participation`·Flyway 이력 표가 생긴다. `cowatch_api`로 `yris_core` 표를 읽거나 `core_api`로 `yris_cowatch` 표를 읽으면 둘 다 권한 거부여야 한다.
- 위 "확인"의 ③·④를 한 번 더 본다 — Cloud Map 서비스는 여전히 `core-api` 하나이고, CloudShell에서는 8081·8080 둘 다 여전히 시간 초과다(CloudShell은 cowatch-api·admin-api 보안그룹이 아니다).
- 작품 커버: 작품 조회 실구현이 배포된 뒤, 커버가 있는 작품으로 만든 방의 `anime.coverAssetUrl`이 `https://asset.yris.live/`로 시작하고 그 URL이 200·`image/*`인지 본다.

## 같이보기 브로커 (Amazon MQ for RabbitMQ) — Runbook

같이보기 서버가 여러 대일 때 방 안 실시간 메시지와 제어 명령(강퇴·방 종료)을 서버끼리 전하는 통로다. 큐·익스체인지·바인딩은 앱(브리지)이 런타임에 선언한다 — 인프라는 브로커와 접근 경로만 만든다.

| 항목 | 값 |
|---|---|
| 브로커 | `yris-prod-cowatch` — RabbitMQ 4.3 · `mq.m7g.medium` · 단일 인스턴스 · 데이터 서브넷 2a · 공개 접근 없음 · 저장 암호화는 AWS 소유 키 |
| 보안그룹 | `yris-prod-mq` — 인그레스는 cowatch-api 보안그룹 → tcp 5671(AMQPS) **하나뿐**이다. **관리 API·콘솔 포트 443은 평소 닫아 둔다**(평문 5672·관리 15671 규칙도 두지 않는다) |
| 사용자 | 관리자 `yris_admin`(값은 `<redacted>` — 운영 보관용, 태스크에 주입하지 않는다) · 앱 `cowatch_api`(값은 `<redacted>` — 태그 없음, 기본 vhost `/`에서 configure·write·read 모두 `^cowatch\.`) |
| 버전 | 패치는 정비 창에 자동으로 받는다. 메이저·마이너는 4.3 고정 — `engine_version`이 바뀌는 plan은 apply 전에 멈춘다 |
| 정비 창 | 매주 수요일 05:00 KST 시작, 최대 2시간(07:00 전에 끝난다) |
| 로그 | 일반 로그 → CloudWatch Logs `/aws/amazonmq/broker/<브로커 ID>/general`, 보존 14일 |
| 한도 | 노드당 연결 100 · 채널 500 · 큐 500. 서버 한 대가 연결 2·채널 최대 16·큐 3을 쓰므로 cowatch 오토스케일 최대 태스크 수는 **31대를 넘기지 않는다**(지금 최대 4) |

**받아들인 것**: 단일 인스턴스라 브로커 장애나 정비 중에는 방 안 실시간 전부와 종료 알림이 멈추고 강퇴 API가 5xx가 된다. 접속과 방 자체는 유지되고, 끝난 방·강퇴자의 구독 정리는 각 서버가 Redis 기준으로 계속한다. 앱은 브로커를 헬스에 넣지 않으므로 태스크가 교체되지 않는다.

### 만들 때

- ⚠ **apply 순간부터 과금이다** — 시간당 $0.1682(월 약 $123) + EBS 200GB(월 약 $23). 브리지를 배포하기 전 빈 가동 기간에도 나간다. 생성은 최대 30분 걸린다.
- plan의 변경 주소가 아래 다섯뿐인지 본다. 다른 주소가 섞여 있으면 apply하지 않고 멈춘다.
  - `module.mq.aws_security_group.mq` · `module.mq.random_password.admin` · `module.mq.aws_mq_broker.main`
  - `module.secrets.aws_secretsmanager_secret.main["<redacted>"]` · `["<redacted>"]`
- 로그 게시에 CloudWatch Logs 리소스 정책이 필요하다는 오류로 apply가 실패하면, 그때 `aws_cloudwatch_log_resource_policy`를 더한다(지금은 없다).
- apply 뒤 확인과 로그 보존:

  ```bash
  ID=$(aws mq list-brokers --query "BrokerSummaries[?BrokerName=='yris-prod-cowatch'].BrokerId" --output text)
  aws mq describe-broker --broker-id "$ID" --query '{engine:EngineType,version:EngineVersion,type:HostInstanceType,
    mode:DeploymentMode,public:PubliclyAccessible,subnets:SubnetIds,securityGroups:SecurityGroups,
    autoMinor:AutoMinorVersionUpgrade,window:MaintenanceWindowStartTime,generalLog:Logs.General,
    awsOwnedKey:EncryptionOptions.UseAwsOwnedKey}'
  terraform output mq_amqps_endpoint     # amqps://…:5671
  terraform output mq_console_url        # https://…
  # 자리표시 비밀번호는 값을 찍지 않고 모양만 본다 — 32자 영숫자면 1
  terraform output -raw mq_admin_initial_password | grep -cE '^[A-Za-z0-9]{32}$'
  # 로그 그룹은 Amazon MQ가 만든다 — 보존 기간만 건다
  aws logs put-retention-policy --log-group-name "/aws/amazonmq/broker/$ID/general" --retention-in-days 14
  ```

- cowatch 쪽 배선(보안그룹 5671 · `RABBITMQ_*` 주입값)은 위 "cowatch-api 배선" 표에 있다. 그 apply도 태스크 정의 새 리비전만 만든다 — cowatch를 태그 ref로 재배포해야 태스크에 실린다. ⚠ **브리지가 든 cowatch 이미지는 그 배선의 apply와 아래 부트스트랩이 끝난 뒤에만 배포한다**(그 전에는 브로커에 못 붙는다).
- 배선 뒤 확인:

  ```bash
  # 브로커 보안그룹 인그레스 — 정확히 1개(cowatch-api 보안그룹 · tcp 5671). 443·15671·5672 없음
  aws ec2 describe-security-groups --group-ids "$(terraform output -raw mq_security_group_id)" \
    --query 'SecurityGroups[0].IpPermissions[].{from:FromPort,to:ToPort,source:UserIdGroupPairs[].GroupId}'
  # CloudShell db-bootstrap에서 — 다른 출발지는 닿지 않는다(둘 다 시간 초과가 정상)
  timeout 5 bash -c '</dev/tcp/<브로커 호스트>/5671'; timeout 5 bash -c '</dev/tcp/<브로커 호스트>/443'
  ```

- 브리지가 든 서버가 뜬 뒤에는 관리 API(`GET /api/connections`·`/api/queues`·`/api/channels` — 규칙 열고 닫는 순서는 부트스트랩과 같다)로 본다: `cowatch_api` 연결이 서버당 2개, 서버마다 `cowatch.bridge.{instanceId}.realtime`·`.control`·`.dropped` 큐(셋 다 classic·배타), 익스체인지 `cowatch.bridge.dropped`. 태스크를 전부 교체한 뒤에도 큐 수가 `3 × 실행 중 태스크`여야 한다 — 옛 서버 이름의 큐가 남으면 재배포마다 쌓여 큐 한도에 닿는다.
- **브로커는 다시 만들지 않는다.** 부트스트랩으로 넣은 사용자·권한이 전부 사라지기 때문에 `prevent_destroy`가 걸려 있다 — 서브넷·이름·엔진 종류처럼 교체를 부르는 변경은 plan이 오류로 멈춘다. 불가피하게 교체하면 아래 부트스트랩을 처음부터 다시 돌고 cowatch를 재배포한다.

### 부트스트랩 (관리자 비밀번호 교체 · 앱 사용자 · 시크릿 값)

[비공개] 운영 브로커 관리자·앱 사용자 자격 증명과 임시 접근 규칙을 다루는 수동 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.

### 브로커 끊김 경보

경보 `yris-prod-cowatch-mq-no-connections` — 브로커 지표 `ConnectionCount`(네임스페이스 `AWS/AmazonMQ`)의 1분 최솟값이 2분 연속 1 미만이거나 **지표가 비면** 울린다. **P0 경보**다 — `#yris-alert-p0` 채널과 문자로 오고, 해소는 같은 채널로만 온다(아래 「운영 경보」). 평소 값은 `2 × cowatch 태스크 수`다(서버당 발행·소비 연결 하나씩).

- **수요일 05:00~07:00 KST에 온 경보**: 예정 정비일 수 있다. 정비 창에도 경보를 끄지 않는다 — 끄는 장치가 켜기에 실패하면 실제 장애도 조용해지기 때문이다. **07:00 뒤에도 해소가 없으면 장애로 본다.**
- **그 밖의 시간**: 브로커가 멈췄거나 cowatch 서버가 전부 브로커에서 떨어진 것이다. 순서대로 본다.
  1. 브로커 상태 — `aws mq describe-broker --broker-id "$ID" --query BrokerState` (`RUNNING`이 아니면 브로커 쪽)
  2. cowatch 태스크 수와 앱 로그(`/ecs/yris-prod-cowatch-api`) — 0대면 아래 "일부러 0대" 항목, 떠 있으면 브리지 재연결 로그
  3. 브로커 일반 로그(`/aws/amazonmq/broker/<브로커 ID>/general`) — 연결 종료·수립·인증 실패 줄
- **울리지 않는 경우**: 서버 한 대만 브로커에 못 붙으면(자격증명·보안그룹·재연결 실패) 다른 서버의 연결이 남아 울리지 않는다. 앱 지표를 밖으로 내지 않는 동안의 한계다.
- **cowatch를 일부러 0대로 둘 때**: 연결이 0이라 경보가 계속 운다. 그 기간에는 동작을 끄고, 다시 띄운 뒤 켠다.

  ```bash
  aws cloudwatch disable-alarm-actions --alarm-names yris-prod-cowatch-mq-no-connections
  aws cloudwatch enable-alarm-actions  --alarm-names yris-prod-cowatch-mq-no-connections
  ```

알림 통로·적용·수신 확인은 아래 「운영 경보」를 따른다. 브로커 경보만 따로 보는 것:

- 선행: 브리지가 든 cowatch 서버가 배포돼 있을 것 — 그 전에 적용하면 연결이 0이라 경보가 계속 운다.
- 평소 값 — 10분 동안 1분 값이 매분 있고 `2 × 태스크 수`인지. 다르면 경보 문턱을 그대로 두고 멈춰 원인을 본다.

  ```bash
  # (아래 date는 macOS 형식이다. Linux·CloudShell에서는 date -u -d '-10 min' +%FT%TZ)
  aws cloudwatch get-metric-statistics --namespace AWS/AmazonMQ --metric-name ConnectionCount \
    --dimensions Name=Broker,Value=yris-prod-cowatch --statistics Minimum --period 60 \
    --start-time "$(date -u -v-10M +%FT%TZ)" --end-time "$(date -u +%FT%TZ)" --query 'sort_by(Datapoints,&Timestamp)[].Minimum'
  ```

- 브로커 재부팅 시험(`aws mq reboot-broker`)은 이용이 적은 시간에 사전 승인을 받아 한 번만 한다: 재부팅 동안 ALB 대상이 healthy이고 ECS 태스크가 교체되지 않으며 방이 위임·종료되지 않는지, 5분 안에 경보가 오고 연결 복구 뒤 5분 안에 해소가 오는지 본다.

## 같이보기 시계 봇 서버 (cowatch-bot) — Runbook

어드민이 고른 시스템 계정으로 같이보기 공개방을 시계로 열어 두는 서버다(FDH-307·FDH-336). 감독 프로세스 하나가 봇마다 자식 프로세스를 띄운다. 설계 정본은 yris-docs `story/fdh-307-시계-봇-방-관리/`(ARCH §3 인프라, SPEC-FDH-307-infra).

| | 무엇 | 코드 |
|---|---|---|
| 서비스 | `cowatch-bot` — 온디맨드 1 vCPU·2GB **1대**, 오토스케일 없음. 배포는 최소 0% / 최대 100%(옛 태스크를 먼저 멈춘다) | `environments/prod/main.tf` `module "cowatch_bot"` · 태스크 수 `cowatch_bot_desired_count`(0·1만) |
| 입구 | **ALB 없음**(`enable_alb = false`) — `<redacted>:8090`(Cloud Map). 컨테이너 점검 `GET /health`(감독 자체 상태만)가 HEALTHY인 태스크만 이름에 나온다 | `ecs-service` 모듈 `enable_alb` |
| 보안그룹 | 봇 인입은 admin-api → tcp 8090 **하나**. core 8080에 봇, 8081에 admin-api를 더한다(봇에는 8081을 열지 않는다). 봇 출구는 모듈 이그레스로 NAT를 거쳐 `cowatch.yris.live` | `cowatch_bot_from_admin_api` · `core_api_from_cowatch_bot` · `core_api_from_admin_api` |
| 주입값 | 봇: `PORT`·`YRIS_API_BASE`(core 사설 이름 8080)·`YRIS_COWATCH_BASE`(공개 도메인) + 시크릿 `YRIS_BOT_SUPERVISOR_TOKEN`. admin-api: `YRIS_BOT_SUPERVISOR_URL`·`YRIS_CORE_INTERNAL_BASE_URL`(core 사설 이름 8081) + 같은 시크릿 | 시크릿 `<redacted>`(문자열, 두 서비스 공용) |
| 로그 | `/ecs/yris-prod-cowatch-bot` 14일 · 한 줄 JSON만 Datadog(위 "로그 → Datadog") | `logs_datadog.tf` |
| 배포 | `yris-cowatch-bot` 레포 `deploy.yml`(태그 `v*.*.*` → 타입 검사·테스트 → 이미지 → 서비스 갱신). 역할 `<redacted>` | shared `module.ecr` · `module.github_oidc` |

- **⚠ 배포·재시작·AWS 정비로 태스크가 바뀌면 운영 중인 봇이 모두 끝난다.** 봇 설정·상태·기록은 감독 메모리에만 있어 새 태스크로 넘어가지 않는다. 태그를 밀기 전에 어드민 「봇 방」에서 운영 중인 수를 보고, 배포는 묶어서 드물게 한다. 태그는 develop 커밋에만 단다.
- 배포 중(최소 0%) 사설 이름에 IP가 없는 동안 어드민 조회는 「봇 서버에 연결할 수 없음」(200 `reachable` false)이다.
- 태스크를 2대 이상으로 두지 않는다 — 감독 둘이 같은 이름에 등록돼 조회마다 다른 감독이 답한다. 변수 검증이 0·1 밖의 값을 plan에서 막는다.
- ⚠ ALB `allowed_cidrs`를 팀 IP로 좁히면 봇 서버의 NAT 출구 주소도 막혀 cowatch에 가지 못한다. 좁힐 때 그 주소를 함께 넣는다.

### 반영 단계

단계마다 「n단계 수행합니다」로 알리고 OK를 받은 뒤 실행하고, 확인 결과를 보고한다. 다음 단계는 다시 OK를 받는다. apply마다 아래 "plan 확인"으로 전체 plan을 먼저 본다.

| 단계 | 하는 일 | 확인 | 되돌리기 |
|---|---|---|---|
| 0 | `yris-infra` 1차 PR(`modules/ecs-service`만)과 `yris-cowatch-bot` 배포 파일 PR을 연다. 봇 레포 PR은 아무 때나 머지해도 된다 | CI | 머지 전이면 PR을 닫는다 |
| 1 | 1차 머지 → prod plan → apply | 이동 8줄·0/0/0, 다시 plan `No changes.`, 4개 서비스 배포 비율·대상 그룹 그대로 | 역방향 `moved` PR(아래 "되돌리기"). 그냥 revert하지 않는다 |
| 2 | 2차 PR(1단계 뒤 develop에서 연다) 머지 → shared plan → apply → 봇 레포 변수 설정 | `create` 4줄, ECR `IMMUTABLE`, 배포 역할 신뢰가 태그 ref만 | 저장소·역할은 두어도 무해. 변수는 `gh variable delete` |
| 3 | prod plan → apply(봇 0대) | 허용 목록과 같음, 다시 plan `No changes.` | 봇 호출·보안그룹 규칙 3개·Datadog 목록·admin 주입 줄을 뺀 PR. 시크릿 이름은 남긴다(`prevent_destroy`). admin-api는 이전 리비전으로 다시 배포 |
| 4 | 시크릿 값 주입 — **3단계 바로 뒤, 누구의 admin-api 배포보다 먼저** | 값 형식(아래 [21]) | 새 값을 넣고 admin-api·봇 서버를 다시 배포 |
| 5 | admin-api 배포: FDH-320이 든 태그. 아직 없으면 현재 태그를 `workflow_dispatch`로 다시 배포 | `rolloutState` COMPLETED. FDH-320 뒤면 `GET /v1/cowatch-bots` 200·`reachable` false | 이전 태그 `workflow_dispatch` |
| 6 | 봇 레포 첫 태그: 봇 서버 코드와 0단계 PR이 든 develop 커밋에 `v0.1.0` | 워크플로 성공 · ECR에 그 태그 · 패밀리 최신 리비전 이미지 = 그 태그 | 0대라 영향 없음. 다음 태그로 고친다 |
| 7 | 켜기 PR(`terraform.tfvars`에 `cowatch_bot_desired_count = 1`) 머지 → plan → apply | `update module.cowatch_bot.aws_ecs_service.main[0]` 한 줄, 태스크 HEALTHY, 사설 이름 = 태스크 IP | 0으로 바꾸는 PR → apply |
| 8 | 운영 스모크(admin-web 배포 뒤): 시스템 계정을 골라 봇 1개 실행·중지·지우기 | 로비에 방, 로그 한 줄 JSON·로그인 값 0건, Datadog 전달 | 봇 중지·지우기 |
| 9 | 마무리: 두 환경 다시 plan 무변화 | `No changes.` | 해당 없음 |

- ⚠ 이미지 없이 1대로 켜면 이미지 받기 실패가 되풀이된다 — 서비스는 0대로 만들고 6단계 뒤에만 켠다.
- 첫 태그를 3단계 전에 밀면 이미지는 ECR에 올라가지만 태스크 정의 패밀리가 없어 워크플로가 실패한다. 3단계 뒤 같은 태그를 `workflow_dispatch`로 다시 돌린다.
- ⚠ 3단계가 만든 admin-api 태스크 정의 리비전은 팀원의 admin-api 배포도 집는다. 시크릿 값이 빈 채 배포되면 새 태스크가 뜨지 못하고 서킷 브레이커가 되돌린다 — 4단계를 곧바로 한다.
- Datadog 구독 필터는 로그 그룹을 이름으로만 가리켜 둘 사이에 의존 간선이 없다. 3단계 apply가 「log group does not exist」로 실패하면 한 번 더 돌린다.

```bash
# 2단계: 봇 레포 변수 (environments/shared에서)
gh variable set AWS_DEPLOY_ROLE_ARN -R fact-is-development-gets-healthy/yris-cowatch-bot \
  --body "$(terraform output -json deploy_role_arns | jq -r '."yris-cowatch-bot"')"

# 4단계: 시크릿 값 주입 (화면·셸 기록·state에 값이 남지 않는다)
openssl rand -hex 32 | tr -d '\n' \
  | aws secretsmanager put-secret-value --secret-id <redacted> \
      --secret-string file:///dev/stdin >/dev/null
```

### plan 확인 (모든 apply 공통)

```bash
cd environments/prod        # 2단계는 environments/shared
terraform plan -out=fdh323.tfplan
terraform show -json fdh323.tfplan | jq -r '.resource_changes[]
  | select((.change.actions|join(",")) != "no-op" or .previous_address != null)
  | "\(.change.actions|join(",")) \(.previous_address // "-") -> \(.address)"'
terraform apply fdh323.tfplan   # 목록이 허용 목록과 같고 OK를 받은 뒤
rm -f fdh323.tfplan             # 계획 파일에 민감 값이 평문으로 든다. JSON도 파일로 남기지 않는다
```

- 목록이 그 단계의 허용 목록과 같을 때만 apply한다. 목록 밖 주소가 있거나 `aws_ecs_service`·대상 그룹이 replace로 나오면 멈춘다.
- 남의 미적용 변경이 목록 밖 주소로 섞일 때만 `-target`으로 허용 목록만 고른다. 같은 자원 안에 섞이면 `-target`으로 가를 수 없다 — 그 변경의 주인에게 함께 반영해도 되는지 묻고 PR 본문에 적는다.

허용 목록:

- **1단계(1차, prod)** — 요약 `0 to add, 0 to change, 0 to destroy`. 8줄 모두 `no-op <옛 주소> -> <새 주소>`:
  `module.{core_api,admin_api,cowatch_api,chatbot_api}.aws_lb_target_group.main` → `…main[0]`,
  `module.{core_api,admin_api,cowatch_api,chatbot_api}.aws_vpc_security_group_ingress_rule.from_alb` → `…from_alb[0]`.
  리스너 규칙(`main["0"]` …)과 서비스(`main[0]`·`autoscaled[0]`) 주소는 그대로다.
  - ⚠ 0/0/0이 아니면 apply하지 않는다 — `moved` 없이 `count`만 들어가면 4개 서비스의 대상 그룹이 지워졌다가 다시 생겨 그동안 운영 접속이 끊긴다.
  - ⚠ 이 plan에 `-target`을 쓰면 위 8개 새 주소를 모두 넣는다. 빠지면 Terraform이 `Moved resource instances excluded by targeting`으로 plan을 거부한다.
- **2단계(shared)** — 요약 `4 to add, 0 to change, 0 to destroy`: `module.ecr.aws_ecr_repository.main["yris/cowatch-bot"]` · `module.ecr.aws_ecr_lifecycle_policy.cleanup["yris/cowatch-bot"]` · `module.github_oidc.aws_iam_role.deploy["yris-cowatch-bot"]` · `module.github_oidc.aws_iam_role_policy.deploy_backend["yris-cowatch-bot"]`.
- **3단계(prod)** — 요약 `17 to add, 2 to change, 1 to destroy`:
  - `create` `module.cowatch_bot.` 아래 10개: `aws_cloudwatch_log_group.main` · `aws_iam_role.execution` · `aws_iam_role_policy_attachment.execution_managed` · `aws_iam_role_policy.execution_secrets[0]` · `aws_iam_role.task` · `aws_security_group.service` · `aws_vpc_security_group_egress_rule.all` · `aws_service_discovery_service.main[0]` · `aws_ecs_task_definition.main` · `aws_ecs_service.main[0]`
  - `create` 보안그룹 규칙 3개 · `module.secrets.aws_secretsmanager_secret.main["<redacted>"]` · `aws_kinesis_firehose_delivery_stream.datadog_logs["cowatch-bot"]` · `aws_cloudwatch_log_subscription_filter.datadog_logs["cowatch-bot"]`
  - `delete,create` `module.admin_api.aws_ecs_task_definition.main` — 차이는 env 2개(`YRIS_BOT_SUPERVISOR_URL`·`YRIS_CORE_BASE_URL`)와 secret 1개뿐. 옛 리비전은 `skip_destroy`로 남는다
  - `update` `module.admin_api.aws_iam_role_policy.execution_secrets[0]`(읽을 ARN 하나 더함) · `aws_iam_role_policy.datadog_logs_subscription`(스트림 ARN 하나 더함)
  - `module.core_api`·`module.cowatch_api`·`module.chatbot_api` 주소는 한 줄도 없어야 한다.
- **7단계(켜기, prod)** — `update module.cowatch_bot.aws_ecs_service.main[0]` 한 줄(태스크 수 0 → 1).

3단계에서 남의 변경이 목록 밖 주소로 섞일 때 쓰는 목록. ⚠ admin 태스크 정의만 고르면 실행 역할 정책이 빠져 새 태스크가 시크릿을 읽지 못한다 — 둘을 늘 함께 고른다.

```bash
TARGETS=(
  -target=module.cowatch_bot
  -target=aws_vpc_security_group_ingress_rule.cowatch_bot_from_admin_api
  -target=aws_vpc_security_group_ingress_rule.core_api_from_cowatch_bot
  -target=aws_vpc_security_group_ingress_rule.core_api_from_admin_api
  '-target=module.secrets.aws_secretsmanager_secret.main["<redacted>"]'
  '-target=aws_kinesis_firehose_delivery_stream.datadog_logs["cowatch-bot"]'
  '-target=aws_cloudwatch_log_subscription_filter.datadog_logs["cowatch-bot"]'
  -target=aws_iam_role_policy.datadog_logs_subscription
  -target=module.admin_api.aws_ecs_task_definition.main
  '-target=module.admin_api.aws_iam_role_policy.execution_secrets[0]'   # 태스크 정의와 늘 함께
)
terraform plan "${TARGETS[@]}" -out=fdh323.tfplan
```

### 확인

```bash
# 1단계 전후: 4개 서비스 배포 비율·대상 그룹 (같은 값이어야 한다 — 최소 100·최대 200)
aws ecs describe-services --cluster yris-prod --services core-api admin-api cowatch-api chatbot-api \
  --query 'services[].{n:serviceName,min:deploymentConfiguration.minimumHealthyPercent,max:deploymentConfiguration.maximumPercent,tg:loadBalancers[0].targetGroupArn}'

# 3단계 뒤: 봇 태스크 정의 — cpu 1024·memory 2048, 포트 8090 하나, stopTimeout 20, healthCheck 10/5/3/30,
#   env PORT·YRIS_API_BASE·YRIS_COWATCH_BASE·DD_SERVICE·DD_ENV, secret YRIS_BOT_SUPERVISOR_TOKEN 하나, EPISODE_SEC_OVERRIDE 없음
aws ecs describe-task-definition --task-definition yris-prod-cowatch-bot \
  --query 'taskDefinition.{cpu:cpu,mem:memory,c:containerDefinitions[].{n:name,port:portMappings,stop:stopTimeout,hc:healthCheck,env:environment,sec:secrets[].name}}'

# 봇 서비스 — FARGATE, 용량 공급자 전략 없음, loadBalancers 빈 목록, serviceRegistries 1개, 최소 0·최대 100
aws ecs describe-services --cluster yris-prod --services cowatch-bot \
  --query 'services[0].{lt:launchType,cps:capacityProviderStrategy,lb:loadBalancers,sr:serviceRegistries,dc:deploymentConfiguration,n:desiredCount}'
aws elbv2 describe-target-groups --names yris-prod-cowatch-bot   # TargetGroupNotFound가 정상

# 보안그룹 인그레스 — 봇은 admin-api → 8090 하나, core는 기존 + 봇 → 8080 · admin-api → 8081 (8081은 cowatch-api·admin-api)
for g in yris-prod-cowatch-bot yris-prod-core-api; do
  SG=$(aws ec2 describe-security-groups --filters Name=group-name,Values=$g --query 'SecurityGroups[0].GroupId' --output text)
  aws ec2 describe-security-group-rules --filters Name=group-id,Values=$SG \
    --query 'SecurityGroupRules[?!IsEgress].{from:FromPort,src:ReferencedGroupInfo.GroupId}'
done

# admin 주입값과 실행 역할 정책 — URL 둘, secret ARN이 봇과 같고 실행 역할 정책에 그 ARN
aws ecs describe-task-definition --task-definition yris-prod-admin-api \
  --query 'taskDefinition.containerDefinitions[?name==`admin-api`]|[0].{env:environment[?starts_with(name,`YRIS_BOT`)||starts_with(name,`YRIS_CORE`)],sec:secrets[?name==`YRIS_BOT_SUPERVISOR_TOKEN`]}'
aws iam get-role-policy --role-name <redacted> --policy-name read-secrets

# 로그 보관 14일 · 구독 필터 yris-prod-cowatch-bot-datadog-logs
aws logs describe-log-groups --log-group-name-prefix /ecs/yris-prod-cowatch-bot --query 'logGroups[].retentionInDays'
aws logs describe-subscription-filters --log-group-name /ecs/yris-prod-cowatch-bot

# [21] 4단계 뒤: 시크릿 값 형식만 본다(값을 화면에 내지 않는다) — 1이 정상
aws secretsmanager get-secret-value --secret-id <redacted> \
  --query SecretString --output text | grep -cE '^[0-9a-f]{64}$'

# 7단계 뒤: 태스크·Cloud Map — 1대, FARGATE, cowatch-bot 컨테이너 HEALTHY, 인스턴스 IP = 태스크 IP
aws ecs wait services-stable --cluster yris-prod --services cowatch-bot
T=$(aws ecs list-tasks --cluster yris-prod --service-name cowatch-bot --query 'taskArns' --output text)
aws ecs describe-tasks --cluster yris-prod --tasks $T \
  --query 'tasks[].{lt:launchType,ip:attachments[0].details[?name==`privateIPv4Address`]|[0].value,h:containers[?name==`cowatch-bot`]|[0].healthStatus}'
NS=$(aws servicediscovery list-namespaces --query 'Namespaces[?Name==`<redacted>`].Id' --output text)
SVC=$(aws servicediscovery list-services --filters Name=NAMESPACE_ID,Values=$NS --query 'Services[?Name==`cowatch-bot`].Id' --output text)
aws servicediscovery list-instances --service-id $SVC --query 'Instances[].Attributes.AWS_INSTANCE_IPV4'
# VPC 안(CloudShell VPC 환경 db-bootstrap)에서 — 이름은 풀리고 포트는 닿지 않는다(봇 보안그룹은 admin-api만 들인다)
dig +short <redacted>
curl -m 5 http://<redacted>:8090/health   # 시간 초과가 정상

# 8단계 뒤: 로그인 값 문자열(JWT 머리) 0건 — 0이 정상
aws logs filter-log-events --log-group-name /ecs/yris-prod-cowatch-bot --filter-pattern '"eyJ"' --query 'length(events)'
```

- 봇 서버가 SIGTERM을 받고 제때 끝나는지는 다음 태그 배포 때 본다: 옛 태스크가 멈춘 뒤 새 태스크가 뜨고(동시 2대 없음), 옛 태스크 `cowatch-bot` 컨테이너 종료 코드가 0이어야 한다. 137이면 감독이 20초 안에 끝나지 않아 SIGKILL을 받은 것이다(`aws ecs describe-tasks`).
- 봇 서버 배포가 실패하면 기존 ECS 배포 실패 알림(`alarms.tf` 이벤트 규칙)이 일반 채널에 온다. 봇 수·종료 알림은 없다.
- 스모크의 봇 방은 운영 로비·Slack 방 알림·Datadog 방 지표에 남는다. 확인이 끝나면 봇을 중지하고 지운다.

### 되돌리기

- **⚠ 1차(`ecs-service` 개정)를 적용한 뒤 그 PR을 그냥 revert하지 않는다.** state는 `main[0]`, 코드는 `main`이 되어 4개 서비스의 대상 그룹이 지워졌다가 다시 만들어지고, 그동안 운영 접속이 끊긴다. 되돌리는 PR은 `count`·`dynamic`·precondition을 지우고 `moved` 2개를 아래 역방향으로 바꾼다. 봇 호출(`enable_alb = false`)이 있으면 먼저 뺀다. plan은 다시 이동 8줄·0/0/0이어야 한다.

  ```hcl
  moved {
    from = aws_lb_target_group.main[0]
    to   = aws_lb_target_group.main
  }
  moved {
    from = aws_vpc_security_group_ingress_rule.from_alb[0]
    to   = aws_vpc_security_group_ingress_rule.from_alb
  }
  ```

- 봇 서버만 끄려면 `cowatch_bot_desired_count = 0` PR → apply. 서비스·이름·보안그룹은 남아 있어도 무해하다.
- **시크릿 회전**: 4단계 명령으로 새 값을 넣고 admin-api와 봇 서버를 각각 현재 태그 `workflow_dispatch`로 다시 배포한다. 두 서비스의 값이 잠깐 다른 동안 감독이 admin-api 요청을 401로 거절한다. 봇 서버 재배포는 운영 중인 봇을 모두 끝낸다.
- admin-api는 봇 서버 재배포 뒤 새 IP를 알기까지 최대 약 20초 걸린다(사설 DNS TTL 10초 + JVM DNS 캐시 10초 — 캐시 옵션은 admin-api 레포 Dockerfile 소관).

## 운영 경보 (CloudWatch → Slack·문자) — Runbook

경보 정의는 `environments/prod/alarms.tf`, 알림 통로는 `modules/chat-alerts`, 한눈에 보는 화면은 CloudWatch 대시보드 `yris-prod-overview`(`environments/prod/dashboard.tf`)다. 경보는 등급 두 가지다.

| 등급 | 뜻 | 받는 곳 | 복구 알림 |
|---|---|---|---|
| **P0** | 지금 사용자가 피해를 보고 있거나 곧 서비스가 멈춘다. 새벽에도 바로 본다 | `#yris-alert-p0` + 문자(팀원 3명) | `#yris-alert-p0`에만(문자 없음) |
| **일반** | 놔두면 언젠가 문제가 되지만 지금 피해는 없다. 업무 시간에 본다 | `#yris-alert` | `#yris-alert` |

```
P0 경보   ─ALARM→ SNS yris-prod-alerts-p0          ─→ Chatbot yris-prod-alerts-p0 → #yris-alert-p0
                                                    └→ 문자 구독(코드 밖)
          ─OK───→ SNS yris-prod-alerts-p0-recovery ─→ Chatbot yris-prod-alerts-p0 → #yris-alert-p0
일반 경보 ─────→ SNS yris-prod-alerts               ─→ Chatbot yris-prod-alerts    → #yris-alert
CloudFront 경보(us-east-1) → SNS yris-prod-alerts(us-east-1) ─┘
ECS 배포 실패 이벤트 → EventBridge yris-prod-ecs-deployment-failed ─→ SNS yris-prod-alerts
RDS 인스턴스 이벤트 → EventBridge yris-prod-rds-instance-event    ─→ SNS yris-prod-alerts
```

- 채널 설정만 **us-east-2**에 있다(Chatbot API가 서울에 없다 — provider 별칭 `aws.us_east_2`). CloudFront 지표는 us-east-1에만 있어 그 경보와 주제도 us-east-1이다.
- CPU·메모리 같은 원인 지표는 P0에 두지 않는다. 정말 위험하면 정상 서버 0대·5xx가 같이 울린다.
  - 예외 하나는 DB 무응답(`rds-unresponsive`)이다. 요청이 없는 새벽에는 5xx도 없고 정상 서버 0대도 잠깐이라, DB가 17분 멈춰도 둘 다 울지 않았다(2026-10-10). 그래서 DB 지표가 끊기는 것 자체를 P0로 본다.
  - 다른 하나는 CPU 포화(`cpu-saturated`)다. 에러 없이 느려지기만 하면 5xx·정상 서버 0대가 울지 않고, 응답 지연 경보(`<서비스>-latency-p95`)도 10분 뒤다.
- 경보 이름은 영어로 짧게 둔다. P0 문자에 경보 이름이 실리는데, 한글이 섞이면 문자 한 조각이 160자에서 70자로 준다.
- 비용: 표준 경보는 지표 하나당 월 $0.10(지표 2개를 쓰는 경보는 $0.20, 지표 하나에 수식만 얹은 경보는 $0.10), 이 묶음 전체 월 약 $4.6. SNS·Chatbot·EventBridge는 무료 한도 안, 문자는 아래.

### 경보 목록

수치는 2026-09-22~10-06 운영 지표(평소 값)와 AWS 권장값 사이에서 잡았다. 배포할 때마다 새 태스크가 기동하며 CPU를 2~3분 100% 쓰고 DB 연결이 10개 더 찍힌다. 배포는 새 태스크가 정상이 된 뒤 옛 태스크를 꺼서 CPU 서비스 평균은 절반쯤에 그치지만, 연결 수처럼 합으로 보는 지표는 지속 시간을 줄이면 배포마다 운다. 요청이 적은 동안 비율·백분위는 한두 건에 흔들려 최소 요청 수 조건을 붙였다.

| 등급 | 경보(`yris-prod-…`) | 조건 | 평소 값(14일) |
|---|---|---|---|
| P0 | `core-api-no-healthy-host` · `cowatch-api-no-healthy-host` | ALB 정상 서버 1 미만 2분, 지표 없음도 경보 | 2 (2026-10-15부터, 배포 중에도 0대 없음) |
| P0 | `core-api-5xx-rate` · `cowatch-api-5xx-rate` | 5분 에러율 5% 이상, 단 그 5분에 5xx 5건 이상 | 5xx 거의 0 |
| P0 | `core-api-cpu-saturated` · `cowatch-api-cpu-saturated` | CPU 평균 90% 이상 3분. 서버가 혼자 다시 뜰 때(죽어서 재기동·스팟 회수)는 기동 2~3분 100%라 울 수 있다 — 그때는 정상 서버 0대가 먼저 울어 있다 | 14일 동안 없음 (배포 중 평균 최대 53%) |
| P0 | `rds-unresponsive` | RDS 1분 지표가 3분 연속 비었다 — DB가 멈췄거나 재시작 중. 정기 정비(지금 창은 월요일 00:56~01:26 KST)·인스턴스 변경 재시작에도 운다 | 14일 동안 끊김은 2분 한 번 |
| P0 | `rds-storage-critical` | 남은 디스크 1GiB 미만 10분 (지표 없음은 `rds-unresponsive`가 맡는다) | 16.9 / 20GiB |
| P0 | `rds-connections-critical` | 연결 71개(상한 79의 90%) 이상 5분 (지표 없음은 `rds-unresponsive`가 맡는다) | 평시 40·최대 68(배포 겹침) |
| P0 | `cowatch-mq-no-connections` | 브로커 연결 0 또는 지표 없음 2분 (위 「브로커 끊김 경보」) | 2 × 태스크 수 |
| 일반 | `admin-api-no-healthy-host` · `chatbot-api-no-healthy-host` | 정상 서버 1 미만 3분 (어드민은 스팟이라 중단이 원래 가끔 생긴다) | admin 1 · chatbot 2 |
| 일반 | `core-api-single-healthy-host` · `cowatch-api-single-healthy-host` · `chatbot-api-single-healthy-host` | 이중화 깨짐 — 정상 서버가 평소 2대보다 적은 채 5분(1분 최솟값). 0대·지표 없음은 위 `no-healthy-host`가 맡아 여기선 0으로 친다(수식 `IF(FILL(hh, 2) < 1, 0, IF(FILL(hh, 2) < 2, 1, 0))`). core는 한 대가 Spot이라 회수 뒤 대체 태스크가 5분 안에 못 뜨면(Spot 자리 부족) 운다. 어드민은 1대라 없다 | 2대로 올린 10-15 저녁부터 한 대로 준 건 core Spot 회수 두 번(10-16 18:06~18:08, 10-18 12:18~12:20)뿐, 둘 다 3분이라 안 운다 |
| 일반 | `core-api-5xx-any` · `cowatch-api-5xx-any` · `chatbot-api-5xx-any` | 서버 5xx 1건 이상(1분) — core·cowatch는 P0 `5xx-rate`(5분 5건·5% 이상) 밑의 산발 5xx를 보고, chatbot은 5xx를 보는 유일한 경보다. 일부러 내는 503(같이보기 서버 혼잡·웹소켓 업그레이드 거절, 챗봇 `server-busy`)에도 운다. 챗봇 `quota-unavailable`(한도 저장소 장애)·`upstream-unavailable` 503은 실제 장애이고, 한도 소진은 429라 안 잡힌다. 챗봇 답변 실패는 HTTP 200이라 `chatbot-api-turn-failed`가, ALB가 직접 낸 5xx(시간 초과 포함)는 대상 그룹 지표가 아니라 안 잡힌다. 어드민은 내부용이라 없다 | 10-04~10-18 14일 동안 5xx가 난 분: core 3분 · cowatch 2분(연속) · chatbot 5분 |
| 일반 | `<서비스>-cpu-high` (4개) | CPU 평균 80% 초과가 10분 중 8분 (AWS 권장 80%). 지금 과부하는 `cpu-saturated`가 잡고, 이건 80~90%에 오래 머무는 「서버 크기가 모자라 간다」 신호다. 10분 내내로 두면 오르내리는 부하를 놓친다 | 5분 평균 5%, 배포 때 최대 33% |
| 일반 | `<서비스>-memory-high` (4개) | 메모리 평균 80% 초과 10분 (AWS 권장 80%) | core 63~68% · admin 66~69% (JVM 힙 50% 고정) |
| 일반 | `cowatch-api-at-max-capacity` | 정상 서버가 오토스케일 상한(4대) 이상 15분 | 2대 (최소) |
| 일반 | `core-api-latency-p95` · `cowatch-api-latency-p95` | 5분마다 응답시간 p95를 재서 1초를 넘는 칸이 두 번 연속(10분)이면 운다. 그 5분에 요청이 25건이 안 되면 그 칸은 정상으로 친다 (core 응답 목표 p95 300ms의 약 3배). chatbot은 AI 답변이라 기준이 달라 실제 사용자가 붙은 뒤 정한다 | core 중앙값 88ms(p99) · cowatch p95 0.07초·p99 0.26초 |
| 일반 | `chatbot-api-turn-failed` | 10분에 2번 이상 사용자에게 답을 끝까지 못 줌 — 챗봇 로그 「턴 종료」 status=aborted와 턴이 끊기는 예외를 센다(로그 지표 필터 → `Yris/Chatbot` `TurnFailed`). 챗봇은 실패해도 HTTP 200이라 5xx로는 안 보인다 | 0 |
| 일반 | `rds-cpu-high` | CPU 평균 80% 초과 15분 | 4% |
| 일반 | `rds-connections-high` | 연결 63개(80%) 이상 10분 | 평시 40 |
| 일반 | `rds-memory-low` | 여유 메모리 40MiB 미만 15분 (흔한 기준 256MB는 이 인스턴스에서 늘 운다) | 82MiB |
| 일반 | `rds-swap-high` | 스왑 300MiB 초과 15분 | 41~172MiB |
| 일반 | `rds-storage-low` | 남은 디스크 4GiB 미만 10분 | 16.9GiB |
| 일반 | `rds-cpu-surplus-charged` | CPU 추가 요금이 붙기 시작했다 (t4g 무제한 모드 — 빌려 쓴 크레딧을 하루 안에 못 갚았다). 크레딧 잔고로 보지 않는 건 DB 재시작 때 잔고가 0으로 돌아가 반나절 넘게 울기 때문이다 | 0 |
| 일반 | `redis-memory-high` | 메모리 80% 초과 10분 | 1.7% |
| 일반 | `redis-evictions` | 밀려난 키 1건 이상 (로그아웃 차단 목록이 TTL 키라 밀려나면 로그아웃한 토큰이 다시 통한다) | 0 |
| 일반 | `guide-web-5xx-rate` · `admin-web-5xx-rate` (us-east-1) | CloudFront 5xx 비율 5% 초과 10분, 5분에 요청 20건 이상일 때만 | — |
| 일반 | ECS 배포 실패 (EventBridge 규칙 `yris-prod-ecs-deployment-failed`) | `SERVICE_DEPLOYMENT_FAILED` — 서킷 브레이커가 직전 리비전으로 롤백한 경우 | — |
| 일반 | RDS 이벤트 (EventBridge 규칙 `yris-prod-rds-instance-event`) | AWS가 알리는 인스턴스 이벤트 중 재시작·장애·장애 조치·복구·디스크 부족·정비 — 「자동 복구 시작 → 재시작 → 복구 완료」처럼 무엇을 하는 중인지 그대로 옮긴다 | — |

- 서비스를 일부러 0대로 둘 때(`cowatch_api_live = false`, `chatbot_api_desired_count = 0`)는 그 서비스 경보가 만들어지지 않는다. 띄운 채 잠시 내릴 때는 `disable-alarm-actions`로 끄고 다시 켠다(위 「브로커 끊김 경보」와 같은 명령).
- DB가 멈췄을 때 원인 보기: RDS 콘솔 → `yris-prod` → 모니터링 → OS 프로세스 목록(Enhanced Monitoring, 1분 간격, 30일 보존 — `modules/rds`의 `monitoring_interval`)에서 메모리를 먹은 프로세스를 본다. DB 로그는 `aws rds describe-db-log-files`·`download-db-log-file-portion`으로 받는다(3일 보존).
- DB 연결 상한 79는 `SHOW max_connections` 실측값이다(db.t4g.micro 기본 계산식). 인스턴스 크기를 바꾸면 `alarms.tf`의 `rds_max_connections`를 다시 재서 고친다. cowatch가 4대까지 늘면 연결이 72개쯤이 되고, 그때 배포가 겹치면 상한을 넘는다 — 상한을 올리기 전에 이 숫자부터 본다.
- Datadog 모니터(코드 밖, Datadog US5 화면에서 관리) — 「[P0] core-api 로그인·가입 API 5xx」(모니터 <redacted>): 로그인 `GET /auth/oauth/{provider}/callback`·가입 `POST /auth/signup`의 5xx가 10분 합계 3건 이상이면 API별로 `#yris-alert-p0`에 알린다(문자는 없다 — SNS를 거치지 않는다). ALB 지표는 API를 가르지 못해 APM 지표로 건다.
  - 쿼리: `sum(last_10m):sum:trace.servlet.request.errors{env:prod AND service:core-api AND (resource_name:get_/auth/oauth/_provider_/callback OR resource_name:post_/auth/signup)} by {resource_name}.as_count() >= 3`, 데이터 없으면 0으로 본다.
  - 리소스 이름은 Datadog 태그 규칙으로 바뀐 값이다(소문자, `{변수}` → `_변수_`). 다른 API를 더할 때는 Metrics Summary의 `trace.servlet.request.hits` 태그 값에서 이름을 확인한다.
  - Slack 연동은 같은 워크스페이스로 설치돼 있고, 모니터가 보낼 수 있는 채널로 `#yris-alert-p0`를 등록했다(Integrations → Slack → Configure). 메시지의 수신 대상은 `@slack-Main_Account-yris-alert-p0`.

### 대시보드

CloudWatch 콘솔 → 대시보드 → `yris-prod-overview`. 위에서부터 경보 상태(P0·일반) → 사용자 체감(요청 수·가용률, 서비스별 응답시간 p90·p95·p99) → 서버(CPU·메모리·정상 서버 수) → DB·캐시·같이보기(RDS CPU·연결·메모리·디스크, Redis, 실시간 연결 수, 브로커 연결) → 로그(서비스별 ERROR·WARN 줄 수)·정적 웹(CloudFront)이다. 그래프의 점선은 경보 문턱이다.

- 지표는 50개로 무료 한도(대시보드 3개, 각 지표 50개까지)가 꽉 찼다. 위젯을 더하려면 다른 지표를 빼거나 월 $3를 낸다.
- API별 지연·에러는 이 화면에 없다(ALB 지표는 API를 가르지 못한다) — Datadog APM에서 본다.
- 같이보기 연결 수는 오토스케일 정책·축소 경보와 같은 `yris.realtime.connections.value`(차원 `service=yris-cowatch-api`)를 그린다. 앱 안의 미터 이름(`yris.realtime.connections`)과 ECS 서비스 이름(`cowatch-api`)이 아니다 — Micrometer CloudWatch 레지스트리가 게이지 이름 뒤에 `.value`를 붙이고, 차원에는 앱의 `spring.application.name`이 들어간다(`main.tf`의 `cowatch_connections_*`).

부하 테스트는 운영이 아니라 QA에서 한다 — 대시보드도 QA로 옮겼다(`environments/qa/dashboard_loadtest.tf`의 `yris-qa-loadtest`·`yris-qa-loadtest-data`, 아래 "QA 환경").

### 문자 구독 (코드 밖)

P0 주제 `yris-prod-alerts-p0`에 팀원 휴대폰을 문자로 구독한다. **전화번호는 코드·tfvars에 넣지 않는다** — 개인 번호가 git 기록에 남는다. 콘솔이나 CLI로 직접 등록하고, 등록·해지 절차만 여기 둔다.

- 계정이 **SMS 샌드박스**라 미리 인증한 번호(최대 10개)로만 보낼 수 있고, 문자 월 한도가 **$1**이다. 한국은 한 조각 $0.02414(AWS 국가별 요금표)라 월 41조각 — 3명이 받고 복구 문자를 보내지 않으니 **P0 약 13번**까지다. 한도를 넘으면 그달 남은 기간에는 문자가 나가지 않는다(Slack은 그대로 온다). 큰 장애 하나에 P0 여러 개가 같이 울리면 하룻밤에 절반을 쓸 수 있다.
- 한국은 발신 번호·발신자 이름을 살 수 없어 공용 국제 번호로 나간다. 보내는 번호가 매번 바뀔 수 있고 도착은 최선 노력이다 — 그래서 문자는 보조이고 주 알림은 Slack이다.

1. **번호 인증**(사람마다 한 번): SNS 콘솔(서울) → 문자 메시지(SMS) → 샌드박스 대상 전화번호 → 전화번호 추가. 번호는 `+8210…`(앞 0을 빼고 공백 없이). **확인 메시지 언어는 English (US)** — 한국어를 고르면 `InvalidParameter … languageCode`로 실패한다. 받은 인증 코드를 넣으면 `Verified`가 된다. 잘못 넣은 번호는 24시간 뒤에야 지울 수 있다.
2. **구독**(apply로 주제가 생긴 뒤): 콘솔 SNS → 주제 → `yris-prod-alerts-p0` → 구독 생성 → 프로토콜 SMS → 인증한 번호. 또는

   ```bash
   TOPIC=$(aws sns list-topics --query "Topics[?ends_with(TopicArn, ':yris-prod-alerts-p0')].TopicArn" --output text)
   aws sns subscribe --topic-arn "$TOPIC" --protocol sms --notification-endpoint '+8210XXXXXXXX'
   ```

3. 확인: `aws sns list-subscriptions-by-topic --topic-arn "$TOPIC" --query 'Subscriptions[].Protocol'` — `sms` 셋.
4. 해지: 위 목록의 `SubscriptionArn`으로 `aws sns unsubscribe`. 한도를 올리려면 샌드박스 해제를 AWS 지원 요청으로 따로 한다.

### 적용할 때

develop에 머지만 되고 아직 적용하지 않은 다른 변경이 섞일 수 있어 **경보 묶음만 `-target`으로 적용**한다.

```bash
cd environments/prod
TARGETS=(
  -target=module.chat_alerts
  -target=aws_cloudwatch_event_rule.ecs_deployment_failed -target=aws_cloudwatch_event_target.ecs_deployment_failed
  -target=aws_cloudwatch_metric_alarm.p0_no_healthy_host -target=aws_cloudwatch_metric_alarm.p0_5xx_rate
  -target=aws_cloudwatch_metric_alarm.p0_cpu_saturated
  -target=aws_cloudwatch_event_rule.rds_instance_event -target=aws_cloudwatch_event_target.rds_instance_event
  -target=aws_cloudwatch_metric_alarm.p0_rds_unresponsive
  -target=module.rds.aws_db_instance.main   # Enhanced Monitoring — 역할·정책 연결이 따라온다, 재시작 없음
  -target=aws_cloudwatch_metric_alarm.p0_rds_storage -target=aws_cloudwatch_metric_alarm.p0_rds_connections
  -target=aws_cloudwatch_metric_alarm.mq_no_connections
  -target=aws_cloudwatch_metric_alarm.no_healthy_host -target=aws_cloudwatch_metric_alarm.cpu_high
  -target=aws_cloudwatch_metric_alarm.single_healthy_host -target=aws_cloudwatch_metric_alarm.any_5xx
  -target=aws_cloudwatch_metric_alarm.memory_high -target=aws_cloudwatch_metric_alarm.cowatch_at_max_capacity
  -target=aws_cloudwatch_metric_alarm.api_latency
  -target=aws_cloudwatch_log_metric_filter.chatbot_turn_failed -target=aws_cloudwatch_metric_alarm.chatbot_turn_failed
  -target=aws_cloudwatch_metric_alarm.rds_cpu -target=aws_cloudwatch_metric_alarm.rds_connections
  -target=aws_cloudwatch_metric_alarm.rds_memory -target=aws_cloudwatch_metric_alarm.rds_swap
  -target=aws_cloudwatch_metric_alarm.rds_storage -target=aws_cloudwatch_metric_alarm.rds_cpu_surplus_charged
  -target=aws_cloudwatch_metric_alarm.redis_memory -target=aws_cloudwatch_metric_alarm.redis_evictions
  -target=aws_cloudwatch_metric_alarm.site_5xx_rate
  -target=aws_cloudwatch_dashboard.overview
  -target=aws_appautoscaling_policy.cowatch_api_connections -target=aws_cloudwatch_metric_alarm.cowatch_api_idle
)
terraform plan "${TARGETS[@]}"    # 처음 적용 때 41 to add, 2 to change, 0 to destroy
#   5xx-any·single-healthy-host 추가분은 6 to add, 1 to change(대시보드)
#   그 뒤로는 고친 경보만 바뀌어야 한다 — 서비스·태스크 정의가 끼면 멈추고 본다
terraform apply "${TARGETS[@]}"
```

- 선행: AWS Chatbot(Amazon Q Developer in chat applications) 콘솔에서 Slack 워크스페이스 승인(완료 — `<redacted>`), 두 채널이 공개 채널일 것(비공개면 채널에 `/invite @Amazon Q`).

### apply 뒤 확인

```bash
# 경보 40개(목록엔 오토스케일 축소용 cowatch-api-idle까지 41개), 전부 OK 또는 INSUFFICIENT_DATA(지표가 드문 경보). ALARM이 있으면 그 경보부터 본다
aws cloudwatch describe-alarms --alarm-name-prefix yris-prod- --query 'MetricAlarms[].[AlarmName,StateValue]' --output table
aws cloudwatch describe-alarms --region us-east-1 --alarm-name-prefix yris-prod- --query 'MetricAlarms[].[AlarmName,StateValue]' --output table
# 채널 설정 둘 — 가드레일은 CloudWatchReadOnlyAccess 하나씩
aws chatbot describe-slack-channel-configurations --region us-east-2 \
  --query 'SlackChannelConfigurations[].{name:ConfigurationName,channel:SlackChannelName,topics:SnsTopicArns,guardrail:GuardrailPolicyArns}'
# 알림 경로 — 일반: #yris-alert에 경보 1건, 1분 뒤 해소 1건
aws cloudwatch set-alarm-state --alarm-name yris-prod-redis-evictions --state-value ALARM --state-reason 'slack path test'
# 알림 경로 — P0: #yris-alert-p0에 경보 1건 + 문자 3통(한 통이 한 조각인지 본다), 1분 뒤 #yris-alert-p0에만 해소 1건
aws cloudwatch set-alarm-state --alarm-name yris-prod-rds-storage-critical --state-value ALARM --state-reason 'p0 path test'
```

- P0 시험은 문자 한도(월 41조각)에서 3조각을 쓴다. 한 번만 한다.
- ECS 배포 실패 알림은 실제 실패에서만 확인된다 — 다음 롤백 때 `#yris-alert`에 「ECS 배포 실패」가 오는지 본다.

### 후속

- ERROR 로그 경보 — core-api·admin-api 로그를 cowatch처럼 한 줄 JSON으로 바꾼 뒤, 평소 ERROR 건수를 보고 로그 지표 필터 경보를 더한다(일반).

## 로그 → Datadog (CloudWatch → Firehose) — Runbook

core-api·cowatch-api·chatbot-api·cowatch-bot의 앱 로그를 Datadog Logs(us5)로 보낸다. 정의는 `environments/prod/logs_datadog.tf`다. 앱은 지금처럼 CloudWatch(보관 14일)에 쓰고, 로그 그룹 `/ecs/yris-prod-<서비스>`의 구독 필터가 줄을 Firehose로 넘긴다. 태스크 정의·배포는 바뀌지 않는다.

```
/ecs/yris-prod-<서비스> ─구독 필터(JSON 줄만, 챗봇 /health 제외)→ Firehose yris-prod-<서비스>-datadog-logs ─→ Datadog Logs (service=<서비스>, env=prod)
                                                                      └ 60초 재시도 뒤에도 실패한 묶음 → S3 <redacted>/<서비스>/ (14일 뒤 삭제)
```

- 보내는 줄은 한 줄 JSON만이다. 필터 패턴 `{ ($.route NOT EXISTS) || ($.route != "/health") }` — 평문 줄(Datadog Agent 사이드카 로그, JSON 전환 전 core-api)은 패턴에 걸리지 않아 빠진다. **core-api는 한 줄 JSON 로그 배포 뒤부터 흐른다.**
- 서비스마다 스트림을 하나씩 둔 이유: Firehose로 들어온 로그의 service는 로그 그룹 이름으로 정해진다. 스트림의 공통 속성으로 APM과 같은 service(ECS 서비스 이름)·env를 덮어써야 트레이스 화면에서 로그가 이어진다.
- cowatch-bot(같이보기 시계 봇 서버)은 줄의 `service` 칸이 `yris-cowatch-bot`이지만 스트림이 `cowatch-bot`으로 덮어쓴다. 트레이서가 없어 트레이스와 잇는 줄은 없다. 감독은 `/health` 요청을 로그에 남기지 않는다. 평문 줄을 쓰면 필터를 지나지 못해 Datadog에 한 줄도 가지 않는다(CloudWatch에는 남는다).
- ⚠ Datadog 인덱스 보관 기간은 Terraform 밖이다. 봇 서버 로그는 처리방침 「서버 로그 14일」을 따라야 해서(FDH-307 SD-15) 그 로그가 드는 인덱스가 14일 이하인지 Datadog Logs › Indexes에서 본다.
- 비용: 지금 양(세 서비스 합 하루 약 2MB, 2026-10-18)으로 Firehose 월 US$0.1 미만 + 시크릿 월 $0.40. Datadog 수집·색인 요금은 AWS 밖이다.
- API 키는 Firehose가 Secrets Manager에서 직접 읽는다. 컨테이너가 쓰는 `<redacted>`(문자열)와 별도로 `<redacted>`에 같은 키를 **`{"api_key":"..."}` JSON**으로 넣는다(Firehose가 요구하는 형식). State에 키가 남지 않게 Terraform은 값을 넣지도 읽지도 않는다.

### 적용할 때

develop에 아직 적용하지 않은 다른 변경이 섞일 수 있어 이 묶음만 `-target`으로 적용한다. 값 없는 시크릿으로 스트림이 먼저 돌면 첫 묶음들이 전부 실패 백업으로 가므로 **시크릿 → 값 → 나머지** 순서로 한다.

```bash
cd environments/prod
# 1) 시크릿 컨테이너만
terraform apply '-target=module.secrets.aws_secretsmanager_secret.main["datadog-firehose-api-key"]'   # 1 to add

# 2) 값 — 컨테이너용 키를 그대로 JSON으로 감싸 넣는다(키가 화면·셸 기록에 남지 않는다)
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string "$(aws secretsmanager get-secret-value --secret-id <redacted> \
                       --query SecretString --output text | jq -Rc '{api_key: .}')"
#   직접 넣을 때의 모양: --secret-string '{"api_key":"<DD_API_KEY>"}'

# 3) 나머지
TARGETS=(
  '-target=module.secrets.aws_secretsmanager_secret.main["datadog-firehose-api-key"]'
  -target=aws_s3_bucket.datadog_logs_failed -target=aws_s3_bucket_public_access_block.datadog_logs_failed
  -target=aws_s3_bucket_server_side_encryption_configuration.datadog_logs_failed
  -target=aws_s3_bucket_lifecycle_configuration.datadog_logs_failed
  -target=aws_iam_role.datadog_firehose -target=aws_iam_role_policy.datadog_firehose
  -target=aws_kinesis_firehose_delivery_stream.datadog_logs
  -target=aws_iam_role.datadog_logs_subscription -target=aws_iam_role_policy.datadog_logs_subscription
  -target=aws_cloudwatch_log_subscription_filter.datadog_logs
)
terraform plan "${TARGETS[@]}"    # 처음엔 14 to add, 0 to change, 0 to destroy (1단계를 건너뛰었으면 15)
terraform apply "${TARGETS[@]}"
```

- 키를 바꿀 때는 2번만 다시 한다. 값은 Terraform 밖에 있어 plan·apply할 것이 없다.
- 끄려면 구독 필터만 지운다(`terraform destroy -target=aws_cloudwatch_log_subscription_filter.datadog_logs`). 스트림·버킷은 쓰지 않으면 과금이 없다. 코드에 필터 정의가 남아 있으면 다음 apply가 다시 만들므로, 계속 끌 때는 `logs_datadog.tf`에서도 필터를 뺀다. `enable_datadog`는 Agent 사이드카 스위치라 이 묶음을 끄지 않는다.

### apply 뒤 확인

```bash
# 전달 성공률 — 스트림마다 1에 가까워야 한다(로그가 흐르는 서비스만 점이 찍힌다)
# (아래 date는 macOS 형식이다. Linux·CloudShell에서는 date -u -d '-30 min' +%FT%TZ)
for s in core-api cowatch-api chatbot-api cowatch-bot; do
  aws cloudwatch get-metric-statistics --namespace AWS/Firehose --metric-name DeliveryToHttpEndpoint.Success \
    --dimensions Name=DeliveryStreamName,Value=yris-prod-$s-datadog-logs \
    --start-time "$(date -u -v-30M +%FT%TZ)" --end-time "$(date -u +%FT%TZ)" --period 300 --statistics Average \
    --query 'Datapoints[].Average' --output text
done
# 실패 백업 — 비어 있어야 한다. 쌓이면 대개 키 문제(403)다: 시크릿 값과 JSON 모양부터 본다
aws s3 ls s3://<redacted>/ --recursive | head
```

- Datadog Logs 검색: `service:cowatch-api @dd.trace_id:*` — 요청 처리 중에 남은 줄이 트레이스 ID를 달고 들어오는지, APM 트레이스 화면의 Logs 탭에 그 줄이 붙는지 본다. 챗봇은 `service:chatbot-api`로 `/health` 줄이 없는지 본다.
- 로그가 트레이스 화면에 붙으려면 줄에 `dd.trace_id`가 있어야 한다. 지금 그 키를 남기는 것은 cowatch-api뿐이다 — 챗봇은 `traceId`(32자리)만 남기고, core-api는 JSON 로그 전이다. 두 서비스는 앱이 `dd.trace_id`를 넣는 배포 뒤부터 이어지고, 그 전에도 `service:`로 검색은 된다.
- 필터 패턴을 고칠 때는 적용 전에 실제 줄로 시험한다(읽기 전용): `aws logs test-metric-filter --filter-pattern '<패턴>' --log-event-messages '<줄1>' '<줄2>'`.

## 이용 사건 → S3·일별 집계 (Firehose · Athena · Lambda) — Runbook

세 서버(core-api·cowatch-api·chatbot-api)가 전용 로거 `yris.event`로 남기는 이용 사건 줄을 S3에 13개월 쌓고, 매일 번호 없는 숫자를 만든다. 정의는 `environments/prod/logs_events.tf`, 함수 코드는 `lambda/usage_events_filter/`(칸 걸러 내기)·`lambda/usage_daily/`(매일 집계)다. 설계 정본은 yris-docs `story/fdh-308-자체-이용-통계/`(ARCH·SPEC-FDH-308-infra).

```
/ecs/yris-prod-<서비스> ─기존 필터(JSON 전부)──────→ Firehose <서비스>-datadog-logs → Datadog Logs 15일 (사건 줄 포함, 자동 칸 그대로)
                     └─두 번째 필터 { $.logger = "yris.event" }
                        → Firehose yris-prod-<서비스>-usage-events (풀기 → 메시지 꺼내기 → 변환 함수: 허용 칸만)
                        → S3 <redacted>/events/service=<서비스>/dt=<KST 날짜>/  (390일 뒤 삭제)
                          └ 변환 실패분 → events-errors/ (자동 칸 든 원문, 14일)
EventBridge Scheduler 매일 01:30 KST → Lambda yris-prod-usage-daily → Athena(작업 그룹 yris-prod-usage, 조회당 10GB 상한)
                        → S3 aggregates/dt=<날짜>/daily.json (무기한)  +  Datadog 지표 yris.usage.daily.* (전날 값, 실행 시각에 찍힘)
```

- 허용 칸 정본은 `lambda/usage_events_filter/fields.json` 하나다. 변환 함수가 이 칸(+`service`)만 남기고, Glue 테이블 열도 이 파일을 읽는다. 사건 줄 계약(ARCH §5.1)에 칸이 늘면 이 파일을 함께 고친다.
- 날짜 폴더는 묶음이 처음 도착한 KST 날짜라 자정 전후 사건이 앞뒤 폴더에 들어간다. 집계는 폴더를 앞뒤 하루씩 넓게 읽고 사건 시각(KST)으로 거른다.
- 집계 규칙(SQL `lambda/usage_daily/sql/`): `event_id`로 중복 제거 → 운영팀 번호 빼기 → 끝내 돌아오지 않은 `new` 번호 빼기(봇). 방문자 수·깔때기는 `cookie`·`header`·돌아온 `new` 번호만 센다.
- 신규·재방문(`history.sql`): 같은 방문자 번호를 400일 거슬러 찾아, 대상일에 처음 본 번호를 신규로 센다. 다음 날 재방문율은 전날 방문자(전체·그날 처음 온 사람·비로그인·로그인) 중 대상일에 다시 온 비율, 7일 재방문율은 7일 전 방문자(전체·비로그인·로그인) 중 그 뒤 7일 안에 다시 온 비율이다(`retention{window,cohort,step}`, cohort = all·new·anon·member). 기록 시작(2026-10-20) 앞은 모르므로 초기에는 신규가 부풀어 보인다.
- 구독 필터 슬롯: 세 로그 그룹은 이 묶음으로 2/2(Datadog 1 + 이용 사건 1)가 된다. 다른 구독 소비자가 더 필요하면 필터를 합쳐야 한다.
- 비용: 사건 줄 하루 수천 줄 기준 AWS 쪽 합계 월 US$1 안팎 이하. Datadog 사용자 지표는 시계열 140개 이하 — 넘으면 집계 함수가 보내지 않고 실패한다(최대 추정 약 137, 2026-10-22 실제 98).
- 사건 기록 자체는 서버마다 켜기 설정(`YRIS_USAGE_EVENTS_ENABLED`, 기본 꺼짐)으로 연다. 이 묶음은 배포 순서 2단계, 기록 켜기는 5단계다(ARCH §11). 켜기 전에는 집계가 0이고 경보도 조용하다.

### 적용할 때

develop에 아직 적용하지 않은 다른 변경이 섞일 수 있어 이 묶음만 `-target`으로 적용한다.

```bash
cd environments/prod
TARGETS=(
  -target=aws_s3_bucket.usage_events -target=aws_s3_bucket_public_access_block.usage_events
  -target=aws_s3_bucket_server_side_encryption_configuration.usage_events
  -target=aws_s3_bucket_lifecycle_configuration.usage_events
  -target=aws_iam_role.usage_events_filter -target=aws_iam_role_policy.usage_events_filter
  -target=aws_cloudwatch_log_group.usage_events_filter -target=aws_lambda_function.usage_events_filter
  -target=aws_iam_role.usage_events_firehose -target=aws_iam_role_policy.usage_events_firehose
  -target=aws_cloudwatch_log_group.usage_events_firehose -target=aws_cloudwatch_log_stream.usage_events
  -target=aws_kinesis_firehose_delivery_stream.usage_events
  -target=aws_iam_role.usage_events_subscription -target=aws_iam_role_policy.usage_events_subscription
  -target=aws_cloudwatch_log_subscription_filter.usage_events
  -target=aws_glue_catalog_database.usage -target=aws_glue_catalog_table.events
  -target=aws_athena_workgroup.usage -target=aws_athena_named_query.usage
  -target=aws_iam_role.usage_daily -target=aws_iam_role_policy.usage_daily
  -target=aws_cloudwatch_log_group.usage_daily -target=aws_lambda_function.usage_daily
  -target=aws_lambda_function_event_invoke_config.usage_daily
  -target=aws_iam_role.usage_daily_scheduler -target=aws_iam_role_policy.usage_daily_scheduler
  -target=aws_scheduler_schedule.usage_daily
  -target=aws_cloudwatch_metric_alarm.usage_daily_failed -target=aws_cloudwatch_metric_alarm.usage_events_filter_failed
  -target=aws_cloudwatch_metric_alarm.usage_events_processing -target=aws_cloudwatch_metric_alarm.usage_events_freshness
)
terraform plan "${TARGETS[@]}" -out=usage.tfplan    # 처음엔 45 to add, 0 to change, 0 to destroy
terraform show -json usage.tfplan > /tmp/usage-plan.json

# 아래 넷이 모두 맞아야 apply한다 — 하나라도 어긋나면 멈추고 본다
# ① Datadog 로그 경로(logs_datadog.tf)가 끼지 않았다 — 아무것도 안 나와야 한다
jq -r '.resource_changes[] | select(.change.actions != ["no-op"]) | .address' /tmp/usage-plan.json | grep datadog_logs
# ② 사건 스트림 셋 모두 변환·오류 로그가 켜져 있다 — [true,true]가 세 번
jq -c '.resource_changes[] | select(.type == "aws_kinesis_firehose_delivery_stream" and (.address | test("usage_events")))
       | .change.after.extended_s3_configuration[0] | [.processing_configuration[0].enabled, .cloudwatch_logging_options[0].enabled]' /tmp/usage-plan.json
# ③ 저장된 조회 넷에 자리표가 남지 않았다 — 0
jq -r '.resource_changes[] | select(.type == "aws_athena_named_query") | .change.after.query' /tmp/usage-plan.json | grep -c '{{excluded}}'
# ④ tfvars의 운영팀 번호가 저장된 조회 넷에 모두 들어갔다 — 아무것도 안 나와야 한다(번호는 화면에 찍지 않는다)
jq -r '.variables.usage_excluded_visitor_ids.value | length' /tmp/usage-plan.json
jq -r '.variables.usage_excluded_visitor_ids.value[] as $v
       | [.resource_changes[] | select(.type == "aws_athena_named_query") | .change.after.query | contains($v)] | all
       | select(. | not) | "빠진 번호 있음"' /tmp/usage-plan.json
rm /tmp/usage-plan.json

terraform apply usage.tfplan && rm usage.tfplan
```

- 함수 코드(`lambda/`)만 고쳤을 때는 `-target=aws_lambda_function.usage_events_filter`(또는 `usage_daily`)만 plan한다 — `1 to change`(코드 해시)여야 한다. 배포 묶음 `.build/*.zip`은 plan 때 `data "archive_file"`이 다시 만든다(git에 넣지 않는다).
- 운영팀 제외 목록을 바꿨을 때는 `aws_lambda_function.usage_daily`(환경변수)와 `aws_athena_named_query.usage`(조회문)가 바뀐다 — `1 to change, 4 to destroy·add`(저장된 조회는 고칠 수 없어 새로 만든다)가 정상이다.
- 새 경보 8개는 만들어질 때 `#yris-alert`에 OK 알림이 한 번씩 온다.

### 필터 시험 (읽기 전용 — apply 전에 해도 된다)

```bash
P='{ $.logger = "yris.event" }'
# 사건 줄 — core-api(logstash 형식)·chatbot-api(JsonFormatter 형식) 각 1건씩 일치해야 한다 → 2
aws logs test-metric-filter --filter-pattern "$P" --query 'length(matches)' --log-event-messages \
  '{"@version":"1","timestamp":"2026-10-20T03:00:00.123Z","level":"INFO","thread_name":"http-nio-8080-exec-1","service":"yris-core-api","traceId":"6712c0ffee0000000000000000000001","logger":"yris.event","message":"guide.view","event_id":"0b9e1c2d-3a4f-4b5c-8d7e-6f5a4b3c2d1e","action":"guide","category":"view","visitor_id":null,"visitor_source":"cookie","logged_in":false,"client":"web"}' \
  '{"timestamp":"2026-10-20T03:00:01.456+00:00","level":"INFO","service":"yris-chatbot-api","traceId":"6712c0ffee0000000000000000000002","dd.trace_id":"1234567890","logger":"yris.event","message":"guide_chat.ask","event_id":"1c2d3e4f-5a6b-4c7d-8e9f-0a1b2c3d4e5f","action":"guide_chat","category":"ask"}'

# 실제 운영 줄 4종 — 지난 하루 로그에서 하나씩 꺼내 시험한다 → 0
SINCE=$(( ($(date +%s) - 86400) * 1000 ))
one() { aws logs filter-log-events --start-time "$SINCE" --max-items 1 --query 'events[0].message' --output text "$@"; }
aws logs test-metric-filter --filter-pattern "$P" --query 'length(matches)' --log-event-messages \
  "$(one --log-group-name /ecs/yris-prod-core-api --filter-pattern '{ $.logger != "yris.event" }')" \
  "$(one --log-group-name /ecs/yris-prod-cowatch-api --filter-pattern '{ $.message = "room.create" }')" \
  "$(one --log-group-name /ecs/yris-prod-chatbot-api --filter-pattern '{ $.logger = "app.guide_chat.turn_runner" }')" \
  "$(one --log-group-name /ecs/yris-prod-core-api --log-stream-name-prefix datadog/)"
```

### apply 뒤 확인

```bash
B=<redacted>
# 필터 슬롯 — 그룹마다 2개, -datadog-logs의 패턴·대상은 전과 같다
for s in core-api cowatch-api chatbot-api; do
  aws logs describe-subscription-filters --log-group-name /ecs/yris-prod-$s \
    --query 'subscriptionFilters[].[filterName,filterPattern,destinationArn]' --output table
done
# 버킷 보호 — 네 항목 true, AES256
aws s3api get-public-access-block --bucket "$B"
aws s3api get-bucket-encryption --bucket "$B" --query 'ServerSideEncryptionConfiguration.Rules[].ApplyServerSideEncryptionByDefault.SSEAlgorithm'
# 수명 규칙 — events/ 390 · events-errors/ 14 · athena-results/ 7, 미완료 업로드 1일. aggregates/ 규칙 없음
aws s3api get-bucket-lifecycle-configuration --bucket "$B" \
  --query 'Rules[].[ID,Filter.Prefix,Expiration.Days,AbortIncompleteMultipartUpload.DaysAfterInitiation]' --output table
# 금지 칸 — user_id·uid·IP·User-Agent·검색어·본문·traceId 열이 없어야 한다
aws glue get-table --database-name yris_prod_usage --name events --query 'Table.StorageDescriptor.Columns[].Name'
# 스캔 상한 10GB(10737418240) · 설정 강제 true · 결과 위치 athena-results/
aws athena get-work-group --work-group yris-prod-usage \
  --query 'WorkGroup.Configuration.[BytesScannedCutoffPerQuery,EnforceWorkGroupConfiguration,ResultConfiguration.OutputLocation]'

# 함수 실측 — 집계 정상 1회(역할의 S3·Athena 권한 확인), 실패 2회(경보 경로 확인)
aws lambda invoke --function-name yris-prod-usage-daily --cli-binary-format raw-in-base64-out --payload '{}' /tmp/out.json && cat /tmp/out.json
aws s3 ls "s3://$B/aggregates/" --recursive | tail -1
aws lambda invoke --function-name yris-prod-usage-daily --cli-binary-format raw-in-base64-out --payload '{"date":"x"}' /tmp/out.json   # FunctionError
aws lambda invoke --function-name yris-prod-usage-events-filter --cli-binary-format raw-in-base64-out --payload '{}' /tmp/out.json   # FunctionError
# 한 시간 안에 usage-daily-failed·usage-events-filter-failed가 #yris-alert에 오고, 다음 시간에 OK로 돌아온다. 경보 8개:
aws cloudwatch describe-alarms --alarm-name-prefix yris-prod-usage- --query 'MetricAlarms[].[AlarmName,StateValue]' --output table
```

- 정상 실행 뒤 Datadog Metrics Explorer에서 `yris.usage.daily.visitors{env:prod}`가 보이면 지표 경로가 열린 것이다. `yris.usage.daily.events`는 사건이 있는 (action, category)만 시계열이 생겨 기록을 켜기 전에는 없다 — 켠 다음 날 다시 본다.
- SQL 케이스(중복·`new`·기록 거부·KST 경계·깔때기 6종·운영팀 제외 등)는 고정 행으로 작업 그룹에서 돌린다. 실제 버킷을 읽지 않는다(boto3와 자격증명 필요 — CloudShell이면 바로 된다):

```bash
cd "$(git rev-parse --show-toplevel)/lambda/usage_daily" && python3 -m tests.athena_fixture        # 케이스마다 "통과" — 고른 케이스만: python3 -m tests.athena_fixture 24 48a
```

### 운영팀 제외 목록 — 기록 켜기 전에 채운다

팀원이 쓰는 브라우저의 방문자 번호를 `terraform.tfvars`의 `usage_excluded_visitor_ids`에 넣으면 집계 함수와 저장된 조회가 그 번호의 사건을 방문자·사건 수에서 뺀다(뺀 줄 수는 `yris.usage.daily.excluded_internal`). 집계에는 번호가 남지 않아 **뒤늦게 넣으면 그 전 날짜는 섞인 채로 남는다** — 원본으로 다시 계산할 수 있는 것도 13개월까지다. Datadog 실시간 위젯은 이 목록을 모른다(운영팀 포함).

1. 팀원마다, 쓰는 브라우저마다 `https://yris.live`를 한 번 연다(번호 쿠키가 생긴다).
2. 같은 브라우저 새 탭에서 `https://api.yris.live/v1/main`을 열고 개발자 도구 Network → 그 요청 → 응답 헤더 `X-Yris-Visitor-Id` 값을 복사한다(또는 Application › Cookies › `api.yris.live`의 `yris_vid`). 같은 브라우저의 확장 프로그램은 같은 쿠키를 쓰므로 따로 넣지 않는다.
3. tfvars에 소문자 UUID 그대로 넣는다 — 형식이 틀리면 plan이 `validation` 오류로 멈춘다.
   ```hcl
   usage_excluded_visitor_ids = [
     "3f2a9c1e-8b7d-4e6f-9a0b-1c2d3e4f5a6b", # 이름 · 맥북 Chrome
   ]
   ```
4. plan → apply는 위 "적용할 때"와 같다(함수 환경변수 1 change, 저장된 조회 4 교체).

쿠키를 지우거나 브라우저·기기를 바꾸면 번호가 바뀐다 — 그 브라우저 번호를 다시 넣는다. `excluded_internal`이 갑자기 줄면 누군가의 번호가 바뀐 것이다.

### 기록 켜기 전 확인 (5단계 직전)

하나라도 아니면 켜지 않는다.

```bash
# 제외 목록 번호 수 = 팀 브라우저 수(번호는 찍지 않는다)
aws lambda get-function-configuration --function-name yris-prod-usage-daily \
  --query 'Environment.Variables.EXCLUDED_VISITOR_IDS' --output text | tr ',' '\n' | grep -c .
```

- Datadog Logs › Facets에 다섯 패싯이 있어야 실시간 위젯이 값을 낸다: `@action`·`@category`·`@outcome`·`@visitor_id`·`@visitor_source`(모두 문자열). 없으면 사건 줄 하나를 열어 각 속성에서 「Create facet」.
- 서버 켜기는 각 서비스 환경 변수 `YRIS_USAGE_EVENTS_ENABLED`(서버 SPEC) — 이 묶음과 따로 apply·재배포한다.

### 기록 켜기 뒤 확인

```bash
B=<redacted>
D=$(TZ=Asia/Seoul date +%F)
# 15분쯤 뒤 — 서비스마다 오늘 폴더에 객체가 생긴다. 실패 폴더는 비어 있어야 한다
for s in core-api cowatch-api chatbot-api; do aws s3 ls "s3://$B/events/service=$s/dt=$D/" | tail -1; done
aws s3 ls "s3://$B/events-errors/" --recursive | head
# 객체 내용 — 줄마다 허용 칸 밖의 키가 []여야 한다(값은 찍지 않는다)
K=$(aws s3 ls "s3://$B/events/service=core-api/dt=$D/" | awk 'NR==1{print $4}')
aws s3 cp "s3://$B/events/service=core-api/dt=$D/$K" - | gunzip \
  | jq -c --slurpfile f "$(git rev-parse --show-toplevel)/lambda/usage_events_filter/fields.json" '(keys - ([$f[0][].name] + ["service"]))' | sort | uniq -c
# 변환 성공률 — 스트림마다 1에 가깝다 (macOS date. Linux·CloudShell은 date -u -d '-30 min' +%FT%TZ)
for s in core-api cowatch-api chatbot-api; do
  aws cloudwatch get-metric-statistics --namespace AWS/Firehose --metric-name ExecuteProcessing.Success \
    --dimensions Name=DeliveryStreamName,Value=yris-prod-$s-usage-events \
    --start-time "$(date -u -v-30M +%FT%TZ)" --end-time "$(date -u +%FT%TZ)" --period 300 --statistics Average \
    --query 'Datapoints[].Average' --output text
done
```

- Athena 콘솔(작업 그룹 `yris-prod-usage`)에서 형 확인 — 오류 없이, 네 열 모두 null이 아니어야 한다:
  `SELECT anime_id, season, episode, logged_in FROM yris_prod_usage.events WHERE dt = '<KST 오늘>' AND action = 'guide' AND category = 'view' LIMIT 20`
- KST 00:00~09:00에 `dt = '<KST 오늘>'`이 0이 아닌 행을 내면 투영 범위(`NOW+1DAYS`)가 맞는 것이다.
- Datadog 경로는 그대로여야 한다 — 위 "로그 → Datadog — apply 뒤 확인"의 전달 성공률, 그리고 Datadog에서 `service:core-api @action:*` 사건 줄 하나를 열어 `traceId`(챗봇은 `dd.trace_id`)가 남아 있는지 본다(자동 칸은 Datadog 사본에만 있다).
- 켠 뒤 사흘 동안 Datadog Plan & Usage에서 일일 색인 줄 수가 main 인덱스 한도 5만의 80% 아래인지, 제외 필터 2개(cowatch 전용)가 그대로인지 본다.

### 다시 계산 · 지난 흐름 보기

```bash
# 특정 날짜를 다시 센다 — S3 aggregates/dt=<날짜>/daily.json만 덮어쓴다. Datadog에는 보내지 않는다
# (지난 날짜 지표는 Datadog이 받지 않는다. 대상일이 KST 어제면 수동 실행이어도 보낸다)
aws lambda invoke --function-name yris-prod-usage-daily --cli-binary-format raw-in-base64-out \
  --payload '{"date":"2026-10-25"}' /tmp/out.json && cat /tmp/out.json
aws s3 cp "s3://$B/aggregates/dt=2026-10-25/daily.json" - | jq -c 'select(.metric == "funnel")'
```

- 일정이 01:30에 돌 때 S3 쓰기가 늦은 묶음(01:30 넘어 도착)은 그날 집계에서 빠진다 — 그 날짜로 위 명령을 다시 돌리면 S3 집계가 바로잡힌다. 실행 자체가 안 돈 날은 대시보드 「전날 값」이 비는 것으로 안다.
- 저장된 조회 4개 — Athena 콘솔 › 작업 그룹 `yris-prod-usage` › Saved queries. 실행하면 매개변수 4개를 **따옴표째** 묻는다: 시작일−1, 끝일+1, 시작일, 끝일. 예) 11-01~11-19: `'2026-10-31'` `'2026-11-20'` `'2026-11-01'` `'2026-11-19'`. 깔때기 규칙은 일별 지표와 같은 SQL이라 하루짜리(시작=끝=D)로 돌리면 `daily.json`의 `funnel`과 같아야 한다.

| 이름 | 내용 |
|---|---|
| `usage-sc3-guide-chat-anon` | 비로그인 가이드 조회 → 가이드 챗봇 질문, 날짜별 start·done·비율 |
| `usage-sc4-picker-finder` | 회차 고르기 모달 → 회차 찾기 질문 |
| `usage-sc5-guide-signup-cowatch` | 비로그인 가이드 조회 → 가입·로그인, 가이드 조회 → 같이보기 방 입장 |
| `usage-events-by-day` | 날짜·사건별 건수와 고유 방문자 |

- 알려진 오차: 토큰이 만료된 회원의 첫 사건이 비로그인 가이드 조회면, 뒤따르는 재발급이 「비로그인 가이드 조회 → 가입·로그인」의 done으로 잡힌다. 조회 전에 로그인 행이 있는 방문자는 start에서 빼지만, 그날 첫 요청이 가이드 조회인 회원은 남는다.

### 대시보드 「이용 통계」 (Datadog, 수동)

기존 Datadog 대시보드 JSON의 `widgets` 끝에 아래 그룹 둘을 붙여 다시 가져온다. 「전날 값」은 기록을 켠 다음 날부터 값이 생긴다.

1. 대시보드 › 톱니 › Export dashboard JSON → `dashboard.json`으로 저장
2. 아래 JSON을 `usage-groups.json`으로 저장하고 붙인다: `jq --slurpfile g usage-groups.json '.widgets += $g[0]' dashboard.json > dashboard-new.json`
3. 대시보드 › 톱니 › Import dashboard JSON → `dashboard-new.json` → **Replace**

- 「이용 통계 · 실시간」은 Datadog에 15일 남는 사건 로그를 직접 센다(운영팀 제외 없음). 활성 로그인 세션 = 최근 15분 재발급 성공 방문자 — 액세스 토큰 수명이 10분이라 로그인 상태로 열어 둔 앱은 그 안에 재발급한다. 거부(번호 없음)는 세지 않는다.
- 「이용 통계 · 전날 값」은 매일 01:30 KST에 실행 시각으로 찍힌 지표를 읽는다. 깔때기는 done ÷ start(%)이고 「가이드 → 챗봇」은 비로그인 방문자만이다.

```json
[
  {
    "definition": {
      "title": "이용 통계 · 실시간",
      "type": "group",
      "layout_type": "ordered",
      "show_title": true,
      "widgets": [
        {
          "definition": {
            "title": "활성 로그인 세션 (최근 15분)",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "logs",
                    "name": "query1",
                    "indexes": ["*"],
                    "search": { "query": "service:core-api @action:account @category:session_refresh @outcome:ok" },
                    "compute": { "aggregation": "cardinality", "metric": "@visitor_id" },
                    "group_by": []
                  }
                ],
                "formulas": [{ "formula": "query1" }]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": { "live_span": "15m" }
          }
        },
        {
          "definition": {
            "title": "가이드 방문자 (최근 15분)",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "logs",
                    "name": "query1",
                    "indexes": ["*"],
                    "search": { "query": "service:core-api @action:guide @category:view @visitor_source:(cookie OR header)" },
                    "compute": { "aggregation": "cardinality", "metric": "@visitor_id" },
                    "group_by": []
                  }
                ],
                "formulas": [{ "formula": "query1" }]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": { "live_span": "15m" }
          }
        },
        {
          "definition": {
            "title": "로그인·가입 (시간별)",
            "type": "timeseries",
            "show_legend": true,
            "requests": [
              {
                "response_format": "timeseries",
                "queries": [
                  {
                    "data_source": "logs",
                    "name": "query1",
                    "indexes": ["*"],
                    "search": { "query": "service:core-api @action:account @category:(login OR sign_up)" },
                    "compute": { "aggregation": "count", "interval": 3600000 },
                    "group_by": [{ "facet": "@category", "limit": 10, "sort": { "aggregation": "count", "order": "desc" } }]
                  }
                ],
                "formulas": [{ "formula": "query1" }],
                "display_type": "bars"
              }
            ],
            "time": { "live_span": "1d" }
          }
        }
      ]
    }
  },
  {
    "definition": {
      "title": "이용 통계 · 전날 값",
      "type": "group",
      "layout_type": "ordered",
      "show_title": true,
      "widgets": [
        {
          "definition": {
            "title": "방문자 · 비로그인",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.visitors{env:prod,logged_in:false}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "방문자 · 로그인",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.visitors{env:prod,logged_in:true}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "7일 방문자",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.visitors_7d{env:prod}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "28일 방문자",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.visitors_28d{env:prod}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "사건별 건수 (상위 20)",
            "type": "toplist",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.events{env:prod} by {action,category}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1",
                    "limit": {
                      "count": 20,
                      "order": "desc"
                    }
                  }
                ]
              }
            ],
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "가이드 → 챗봇 질문 (비로그인)",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "done",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:guide_chat,logged_in:false,step:done}",
                    "aggregator": "last"
                  },
                  {
                    "data_source": "metrics",
                    "name": "start",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:guide_chat,logged_in:false,step:start}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "100 * done / start"
                  }
                ]
              }
            ],
            "autoscale": false,
            "custom_unit": "%",
            "precision": 1,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "회차 고르기 모달 → 회차 찾기",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "done",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:picker_finder,step:done}",
                    "aggregator": "last"
                  },
                  {
                    "data_source": "metrics",
                    "name": "start",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:picker_finder,step:start}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "100 * done / start"
                  }
                ]
              }
            ],
            "autoscale": false,
            "custom_unit": "%",
            "precision": 1,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "회차 찾기 답 → 후보 제시",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "done",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:finder_candidates,step:done}",
                    "aggregator": "last"
                  },
                  {
                    "data_source": "metrics",
                    "name": "start",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:finder_candidates,step:start}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "100 * done / start"
                  }
                ]
              }
            ],
            "autoscale": false,
            "custom_unit": "%",
            "precision": 1,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "방 입장 → 실시간 연결",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "done",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:room_connect,step:done}",
                    "aggregator": "last"
                  },
                  {
                    "data_source": "metrics",
                    "name": "start",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:room_connect,step:start}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "100 * done / start"
                  }
                ]
              }
            ],
            "autoscale": false,
            "custom_unit": "%",
            "precision": 1,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "비로그인 가이드 조회 → 가입·로그인",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "done",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:guide_signup,step:done}",
                    "aggregator": "last"
                  },
                  {
                    "data_source": "metrics",
                    "name": "start",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:guide_signup,step:start}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "100 * done / start"
                  }
                ]
              }
            ],
            "autoscale": false,
            "custom_unit": "%",
            "precision": 1,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "가이드 조회 → 같이보기 방 입장",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "done",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:guide_cowatch,step:done}",
                    "aggregator": "last"
                  },
                  {
                    "data_source": "metrics",
                    "name": "start",
                    "query": "max:yris.usage.daily.funnel{env:prod,funnel:guide_cowatch,step:start}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "100 * done / start"
                  }
                ]
              }
            ],
            "autoscale": false,
            "custom_unit": "%",
            "precision": 1,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "검색 방문자",
            "type": "toplist",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.search_visitors{env:prod} by {logged_in}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1",
                    "limit": {
                      "count": 2,
                      "order": "desc"
                    }
                  }
                ]
              }
            ],
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "출처별 방문자 (챗봇·같이보기)",
            "type": "toplist",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.client_visitors{env:prod} by {action,client}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1",
                    "limit": {
                      "count": 6,
                      "order": "desc"
                    }
                  }
                ]
              }
            ],
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "가이드 진입 경로",
            "type": "toplist",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.guide_entry{env:prod} by {entry}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1",
                    "limit": {
                      "count": 7,
                      "order": "desc"
                    }
                  }
                ]
              }
            ],
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "기록 거부 줄",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.opted_out{env:prod}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "돌아오지 않은 새 번호 줄 (봇 추정)",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.excluded_new{env:prod}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        },
        {
          "definition": {
            "title": "운영팀 줄 (제외)",
            "type": "query_value",
            "requests": [
              {
                "response_format": "scalar",
                "queries": [
                  {
                    "data_source": "metrics",
                    "name": "query1",
                    "query": "max:yris.usage.daily.excluded_internal{env:prod}",
                    "aggregator": "last"
                  }
                ],
                "formulas": [
                  {
                    "formula": "query1"
                  }
                ]
              }
            ],
            "autoscale": true,
            "precision": 0,
            "time": {
              "live_span": "1d"
            }
          }
        }
      ]
    }
  }
]
```

### 끄는 법

- 저장만 멈출 때: 구독 필터만 지운다 — `terraform destroy -target=aws_cloudwatch_log_subscription_filter.usage_events`. 코드에 정의가 남아 있으면 다음 apply가 다시 만들므로, 계속 끌 때는 `logs_events.tf`에서도 필터를 뺀다. 스트림·함수·일정은 줄이 없으면 과금이 거의 없다(일정은 0을 센다).
- 사건 기록 자체를 멈출 때는 서버의 `YRIS_USAGE_EVENTS_ENABLED`를 끈다 — Datadog으로 가는 사건 줄도 함께 멈춘다.
- 버킷은 `prevent_destroy`라 Terraform으로 지워지지 않는다. 13개월 원본은 수명 규칙이 지우고, `aggregates/`는 남는다.

## 회차 추론 챗봇 (chatbot-api) — Runbook

FDH-112 회차 추론 챗봇의 상시 서비스를 까는 절차다. 공유 Redis 노드의 파라미터 그룹은 **바꾸지 않는다** — `default.redis7`(`maxmemory-policy=volatile-lru`) 그대로다(SD-21). 설계 근거는 `yris-docs/story/fdh-112-회차-추론-챗봇/`(ARCH §7, SPEC-FDH-112-infra)에 있다.

- chatbot-api는 `api.yris.live` + `/v1/episode-recall/*`(회차 추론) · `/v1/chat/*`(가이드 챗봇 — 아래 "가이드 챗봇")만 받는다(우선순위 50, core-api 규칙 100보다 먼저). 나머지 `/v1/*`는 core-api 그대로.
- 한도·예약·대화 해시를 **공유 노드**(core-api·admin-api·cowatch-api·chatbot-api가 함께 쓰는 Redis 단일 노드)에 둔다(`recall:*`). core-api·cowatch-api 접속은 바뀌지 않는다.
- 태스크 역할에 정책이 없다(AWS를 부르지 않는다). 모델 값은 chatbot-api 레포 `config/recall.toml` 소관이라 여기서 주입하지 않는다.

### 최초 배선 순서

앞 단계 확인 뒤에만 다음으로 간다.

```bash
# 0. 선행 — develop에 먼저 들어간 같이보기 변경(FDH-237·FDH-263: 채팅 테이블·cowatch-api 골격·사설 DNS·core 8081,
#    FDH-268: 브로커·cowatch 브로커 배선)이 prod에 apply돼 있어야 한다. 그 전에는 이 브랜치로 plan하지 않는다.
#    · ecs-service 모듈의 태스크 역할 정책은 "정책 문서를 넘겼는가"로 개수를 정한다(챗봇은 안 넘긴다).
#      cowatch-api가 넘기는 문서는 채팅 테이블 ARN을 참조해, 테이블이 state에 없으면 그 여부가 plan 시점에 미정이다
#      → plan 전체가 Invalid count argument로 멈춘다.
#    · 브로커는 plan을 멈추게 하지는 않지만, 섞이면 브로커 생성(apply 순간부터 과금)과 cowatch 태스크 정의
#      변경(RABBITMQ_*)이 이 plan에 함께 나온다. 브로커 Runbook "만들 때"도 그 plan에 브로커 주소만 있기를 요구한다.
#    · 그 apply와 섞지 않아야 2번 plan에서 케이스 14(기존 서비스 그대로)를 가려 볼 수 있다.
#    확인: develop 트리의 plan이 무변화이고, 채팅 테이블과 브로커가 state에 있다.
terraform -chdir=environments/prod state list \
  | grep -E '^module\.(dynamodb\.aws_dynamodb_table\.chat_messages|mq\.aws_mq_broker\.main)$'   # 두 줄

# 1. shared apply — ECR yris/chatbot-api + 배포 역할 <redacted>
cd environments/shared && terraform apply
#    output deploy_role_arns 의 yris-chatbot-api 값 → chatbot-api 레포 Variable AWS_DEPLOY_ROLE_ARN

# 2. prod apply — 시크릿 3개, chatbot 서비스(태스크 0개), RDS·Redis 보안그룹 인그레스.
#    Redis 파라미터 그룹 스위치는 기본값(false) 그대로 — 공유 노드와 core-api 태스크 정의는 바뀌지 않는다.
#    plan에서 먼저 볼 것(케이스 14·16) — 하나라도 어긋나면 apply하지 않는다.
#    · 생성은 챗봇 몫뿐: module.chatbot_api.*, rds_from_chatbot_api·redis_from_chatbot_api,
#      module.secrets…["<redacted>"]·["langfuse-chatbot-public-key"]·["langfuse-chatbot-secret-key"]
#    · core-api·admin-api·cowatch-api: 태스크 정의·대상 그룹(등록 해제 30)·서비스 변경 0.
#      태스크 역할 정책은 "has moved to …task_permissions[0]"만 나오고 교체·삭제 0
#    · aws_elasticache_parameter_group.redis 생성 0, module.redis 복제 그룹 변경 0
cd ../prod && terraform apply

# 3. 2번 직후 시크릿 값 주입 + DB 계정 생성(아래 "DB 계정")
aws secretsmanager put-secret-value --secret-id <redacted> \
  --secret-string '{"username":"chatbot_api","password":"<DB 비밀번호>"}'
#    챗봇 전용 Langfuse 프로젝트(파이프라인 프로젝트와 따로 — LD-17)의 키, 문자열 그대로:
aws secretsmanager put-secret-value --secret-id <redacted> --secret-string 'pk-lf-...'
aws secretsmanager put-secret-value --secret-id <redacted> --secret-string 'sk-lf-...'
#    기존 시크릿 둘은 값이 이미 있다: <redacted>(access_signing_secret만 주입) · openai-api-key(파이프라인과 공유)

# 4. 근거 뷰 마이그레이션 적용 — chatbot_api 계정이 먼저 있어야 권한이 붙는다(SPEC-FDH-112-read-view).
#    guide-generator 배포 뒤 다음 태스크가 시작할 때 yoyo가 자가 적용한다.
#    0194(public USAGE)는 아래 "DB 계정"의 guide_gen grant option이 먼저다 — 없으면 WARNING만 내고 적용 완료로 기록된다.

# 5. Redis 파라미터 그룹 — 적용하지 않음(기본값 유지, SD-21). redis_parameter_group_enabled는 tfvars에 넣지 않는다.
#    대신 기본값 그대로인지와 메모리 사용률·축출 수를 본다 → 아래 단계 1 확인

# 6. chatbot-api 레포에서 v* 태그 push(첫 이미지) → 아래 단계 2
```

### DB 계정

[비공개] 마스터 계정으로 운영 DB에 챗봇 계정을 만들고 권한을 주는 수동 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.
```

- **`chatbot_api` 계정만 다룬다(SD-22).** 다른 계정과 다른 DB의 권한은 바꾸지 않는다 — `yris_core`·`yris_admin`·`yris_cowatch`의 PUBLIC CONNECT도 회수하지 않는다.
- 그래서 `chatbot_api`도 그 DB들에 접속은 될 수 있다(PostgreSQL엔 계정별 접속 거부가 없다). 표는 권한이 없어 읽지 못한다.
- 근거 뷰 권한은 이 블록이 아니라 guide-generator 마이그레이션이 준다(위 4).
- **`public` USAGE가 필요한 이유** — 운영 `yris_guide_gen`의 `public`은 마스터(`<redacted>`) 소유이고 PUBLIC USAGE가 없다(`nspacl` = `{<redacted>=UC/<redacted>,guide_gen=UC/<redacted>}`). 로컬·CI PostgreSQL 기본값과 다르다. USAGE가 없으면 PostgreSQL이 search_path에서 `public`을 건너뛰어 챗봇의 `::vector`가 `type "vector" does not exist`(42704)로 실패한다(chatbot-api#10). 근거 뷰 SELECT는 USAGE 없이도 성공하므로 뷰만 읽어서는 드러나지 않는다.
- `guide_gen`의 grant option은 guide-generator 마이그레이션 0194가 같은 `chatbot_api` GRANT를 yoyo 장부에 남기기 위한 선행 조건이다. 없으면 0194의 GRANT는 `WARNING: no privileges were granted`만 내고 적용 완료로 기록된다.
- 운영 `public` USAGE 두 줄은 2026-10-07 적용됐다.

확인(케이스 22): `chatbot_api`로 `yris_guide_gen` 접속 성공, `yris_core` 표 읽기(`select count(*) from curation_published`)는 `permission denied for table`.

확인(`public` USAGE): `chatbot_api`로 `yris_guide_gen`에서 `select '[1,2,3]'::vector` 성공, 원천 표 읽기(`select 1 from public.reading_summary limit 1`)는 `permission denied for table`.

### Redis 기본값 유지와 챗봇 기동

공유 노드의 파라미터 그룹은 **적용하지 않는다** — `default.redis7`(`maxmemory-policy=volatile-lru`) 그대로 둔다(SD-21). `environments/prod/variables.tf`의 `redis_parameter_group_enabled`(전용 그룹 `yris-prod-redis7`, `noeviction`)는 코드에 남아 있지만 켜지 않는다 — tfvars에 넣지 않으면 기본값 false다.

**plan에서 먼저 볼 것(케이스 16)** — `aws_elasticache_parameter_group.redis` 생성 0, `module.redis` 복제 그룹 변경 0. 둘 중 하나라도 보이면 tfvars에 스위치가 들어간 것이니 멈춘다.

| 단계 | tfvars | 하는 일 | 확인 |
|---|---|---|---|
| 1 | 없음(적용하지 않음) | Redis 기본값 유지 확인 — 파라미터 그룹·축출 정책·메모리 사용률·축출 수 | 케이스 2·3 |
| 2 | `chatbot_api_desired_count = 1` | 챗봇 기동(이미지 배포 뒤) | 케이스 6·12·13 |

```bash
RG=yris-prod-redis
CLUSTER=$(aws elasticache describe-replication-groups --replication-group-id $RG \
  --query 'ReplicationGroups[0].MemberClusters[0]' --output text)

# 1 확인 — 기본값 그대로 (케이스 2): default.redis7 · in-sync / volatile-lru
aws elasticache describe-cache-clusters --cache-cluster-id $CLUSTER --query 'CacheClusters[0].CacheParameterGroup'
aws elasticache describe-cache-parameters --cache-parameter-group-name default.redis7 \
  --query "Parameters[?ParameterName=='maxmemory-policy'].[ParameterName,ParameterValue]"
#   메모리 사용률 최대(%)와 축출 수 합 — 지난 7일 (맥 date). 축출이 0보다 크면 TTL 키가 지워지고 있다(위 "대가")
FROM=$(date -u -v-7d +%Y-%m-%dT%H:%M:%SZ); TO=$(date -u +%Y-%m-%dT%H:%M:%SZ)
aws cloudwatch get-metric-statistics --namespace AWS/ElastiCache --metric-name DatabaseMemoryUsagePercentage \
  --dimensions Name=CacheClusterId,Value=$CLUSTER --start-time $FROM --end-time $TO --period 3600 \
  --statistics Maximum --query 'max(Datapoints[].Maximum)'
aws cloudwatch get-metric-statistics --namespace AWS/ElastiCache --metric-name Evictions \
  --dimensions Name=CacheClusterId,Value=$CLUSTER --start-time $FROM --end-time $TO --period 3600 \
  --statistics Sum --query 'sum(Datapoints[].Sum)'

# 2 확인 (케이스 6·12·13·17·21 — 19는 아래 "확인용 일회성 태스크")
#   · 운영자 계정으로 가이드 웹에서 챗봇을 열어 남은 대화가 보이면(GET /v1/episode-recall/quota 200) Redis 접속이 된 것이다 (케이스 6)
#   · 종료 값과 헬스 (케이스 12)
aws ecs describe-task-definition --task-definition yris-prod-chatbot-api \
  --query 'taskDefinition.containerDefinitions[?name==`chatbot-api`].stopTimeout'                  # 120
aws elbv2 describe-target-group-attributes --target-group-arn $(terraform output -raw chatbot_api_target_group_arn) \
  --query "Attributes[?Key=='deregistration_delay.timeout_seconds'].Value"                          # 45
aws elbv2 describe-target-groups --target-group-arns $(terraform output -raw chatbot_api_target_group_arn) \
  --query 'TargetGroups[0].{path:HealthCheckPath,port:Port,matcher:Matcher.HttpCode}'             # /health · 8080 · 200
aws iam list-role-policies --role-name <redacted>                                  # 비어 있음
aws iam list-attached-role-policies --role-name <redacted>                         # 비어 있음
curl -i https://api.yris.live/v1/episode-recall/quota    # 401 — chatbot 로그·지표에 남는다
curl -i https://api.yris.live/v1/anime/1/episodes        # core-api 응답

#   · 지표 태그 (케이스 21) — 케이스 6 화면에서 질문을 한 번 보낸 뒤, Datadog(us5, tfvars datadog_site) Metrics Explorer:
#       sum:yris.recall.accept{service:chatbot-api,env:prod} by {result}.as_count()    → 값이 나온다
#     태그 목록으로도 본다(Datadog API 키·애플리케이션 키 필요). service·env 태그가 이 둘만이어야 한다:
curl -s "https://api.us5.datadoghq.com/api/v2/metrics/yris.recall.accept/all-tags" \
  -H "DD-API-KEY: $DD_API_KEY" -H "DD-APPLICATION-KEY: $DD_APP_KEY" \
  | jq -r '.data.attributes.tags[]' | grep -E '^(service|env):'                                  # service:chatbot-api · env:prod
```

- **배포 역할 범위(케이스 20)**: `aws iam simulate-principal-policy --policy-source-arn arn:aws:iam::<계정>:role/<redacted> --action-names ecs:UpdateService --resource-arns arn:aws:ecs:ap-northeast-2:<계정>:service/yris-prod/core-api` → `implicitDeny`.
- **빈 시크릿(케이스 18)**: 값 없는 시크릿을 참조한 태스크는 `ResourceInitializationError`로 뜨지 않는다 — `aws ecs describe-tasks`의 `stoppedReason`.

### 되돌리기

- 2 되돌리기: `chatbot_api_desired_count = 0`으로 apply.
- 1은 바꾸는 것이 없어 되돌릴 것이 없다. 스위치가 실수로 켜진 채 apply됐다면 tfvars에서 `redis_parameter_group_enabled`를 빼고(false) apply — 복제 그룹이 `default.redis7`로 돌아간 뒤 전용 그룹이 지워진다.
  - plan에서 `aws_elasticache_replication_group.main`이 `update in-place`(파라미터 그룹 이름만)인지 먼저 본다. `must be replaced`면 멈춘다.
  - 스위치를 끄면 `apply_immediately` 인자가 빠지지만 state에 남은 true가 쓰여 이 변경도 즉시 적용된다.

### 확인용 일회성 태스크

[비공개] 운영 VPC 안에서 일회성 태스크로 RDS·Redis에 붙어 확인하는 절차(마스터 시크릿 임시 읽기 권한 포함)라 공개 저장소에서는 본문을 제외했습니다.
```

### AT 서명 키 회전

chatbot-api는 core-api가 발급한 AT를 같은 키로 검증한다(LD-2). chatbot 실행 역할은 `<redacted>` 전체를 읽을 수 있지만(IAM은 JSON 키를 나누지 못한다) 컨테이너에는 `access_signing_secret`만 들어간다.

```bash
# 1. 시크릿의 access_signing_secret 교체(나머지 키는 그대로 두고 JSON 전체를 다시 넣는다)
# 2. 같은 키를 쓰는 서비스를 함께 재배포 — 한쪽만 바뀌면 그 사이 AT가 한쪽에서 전부 거절된다
#    core-api·chatbot-api 각 레포 deploy.yml을 workflow_dispatch(현재 이미지 태그)로.
#    cowatch-api도 같은 키로 AT를 검증하므로 떠 있으면 함께(위 "같이보기 내부 경로")
```

- 클레임 형태를 바꾸는 core-api 변경(예: `jti` 추가)도 같은 규칙이다 — chatbot-api와 함께 배포한다(core-api 레포 규약).

## 가이드 챗봇 (chatbot-api) — Runbook

FDH-12 가이드 챗봇을 여는 절차다. 회차 추론 챗봇과 **같은 서비스·같은 프로세스**(chatbot-api)에서 돈다. 설계 근거는 `yris-docs/story/fdh-12-가이드-챗봇/`(ARCH §4·§5, SPEC-FDH-12-chatbot-api §3.1)에 있다.

- 받는 경로는 `api.yris.live` + `/v1/chat/*`다(회차 추론과 같은 리스너 규칙).
- 설정이 하나라도 빠지면 앱이 기동을 거부한다 — 회차 추론 챗봇도 함께 뜨지 못한다. 그래서 아래 순서를 지킨다.
- DB 계정은 회차 추론과 같은 `chatbot_api`다. 논리 DB `yris_chatbot`(대화 · 턴 · 단가표 · 설정 · 자막 색인)을 쓰고, `yris_guide_gen`의 표 13개를 SELECT로 읽는다. 접속 문자열은 앱이 `DB_*`와 논리 DB 이름(`YRIS_CHAT_DB_NAME` · `YRIS_CHAT_CORPUS_DB_NAME`)으로 조립한다 — 접속 문자열 시크릿을 따로 두지 않는다. TLS는 `PGSSLMODE=require`.
- Redis는 공유 노드를 쓴다(`chatbot:*` — 질문 예산 · 설정 캐시 · 턴 이벤트 버퍼 · 턴 생존 키). 턴 이벤트 버퍼와 턴 생존 키는 TTL이 붙어 있어 메모리가 차면 지워질 수 있다 — 지워지면 그 답은 끊긴 답으로 끝난다.
- 회차 통산 번호 표는 core-api 공개 API에서 읽는다 — `http://<redacted>:8080`(공개 ALB를 거치지 않는다). core 보안그룹 8080에 챗봇 보안그룹만 더했다. **8081(내부 API)은 열지 않는다.**
- 대상 그룹 분산 방식은 `least_outstanding_requests`다 — 답이 턴 내내 열려 있는 스트림이고 동시 턴 자리와 대기 줄이 태스크마다 따로라, 요청 개수로 나누면 한쪽만 밀린다. 태스크 수는 고정이다(오토스케일 없음).
- 모델 값은 chatbot-api 레포 `config/guide_chat.toml` 소관이라 여기서 주입하지 않는다. 한도와 모델 단가는 환경변수가 아니라 `yris_chatbot`의 행이다(`setting` · `model_price`).

### 여는 순서

앞 단계 확인 뒤에만 다음으로 간다.

```bash
# 0. 선행(이 레포 밖)
#    · core-api — 회차 목록 응답에 통산 번호가 실린 버전이 배포돼 있다:
curl -s 'https://api.yris.live/v1/anime/<작품 id>/episodes?lang=en' | jq '.seasons[0].episodes[0].absoluteNumber'   # 숫자
#    · chatbot-api — config/guide_chat.toml의 모델 칸이 모두 채워진 커밋이 배포할 태그에 들어 있다(비면 기동 거부)

# 1. prod apply — plan에서 먼저 볼 것. 하나라도 어긋나면 apply하지 않는다.
#    · module.chatbot_api.aws_lb_listener_rule.main     제자리 변경 — 경로 조건에 /v1/chat/* 가 더해진다
#    · module.chatbot_api.aws_lb_target_group.main       제자리 변경 — 분산 방식만. must be replaced면 멈춘다
#    · module.chatbot_api.aws_ecs_task_definition.main   새 리비전 — 환경변수가 더해질 뿐이다
#    · aws_vpc_security_group_ingress_rule.core_api_from_chatbot_api   생성(tcp 8080)
#    · core-api · admin-api · cowatch-api: 태스크 정의 · 대상 그룹 · 서비스 변경 0
#    ⚠ apply는 태스크 정의 리비전만 만든다 — 돌고 있는 태스크는 그대로다. 새 환경변수는 3번(태그 배포) 때 실린다.
#      이 apply가 3번보다 먼저여야 한다. 거꾸로면 새 이미지가 설정 누락으로 뜨지 못하고 배포가 되돌려진다
#      (돌던 태스크는 남는다 — 회차 추론은 끊기지 않는다).
cd environments/prod && terraform apply

# 2. DB 부트스트랩(아래) — yris_chatbot · pgvector · 권한, yris_guide_gen 읽기 권한

# 3. chatbot-api 레포에서 v* 태그 push. 앱은 기동 때 DB · Redis · core-api에 접속하지 않으므로 표가 없어도 뜬다 —
#    /v1/chat/* 는 4번이 끝나야 답한다.

# 4. 마이그레이션 · 단가 행 · 자막 색인(아래 "일회성 태스크")

# 5. 확인(아래) → 그 뒤 가이드 웹(yris-core-web) 태그 배포로 화면을 연다
```

### DB 부트스트랩 (yris_chatbot · 코퍼스 읽기 권한)

[비공개] 운영 DB에 yris_chatbot DB를 만들고 코퍼스 읽기 권한을 주는 수동 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.
SQL
```

- 표는 여기서 만들지 않는다 — 4번 마이그레이션이 만든다(`yris_chatbot`의 마이그레이션 소유는 chatbot-api 하나). 확장만 먼저 만들어 둔다: 마이그레이션은 `CREATE EXTENSION IF NOT EXISTS`라 이미 있으면 지나간다.
- `yris_guide_gen`의 `public` USAGE는 회차 추론 "DB 계정"이 이미 준다 — 없으면 ②의 SELECT가 있어도 표 이름을 못 찾는다(`relation "embedding" does not exist`).
- 읽기 권한은 이 13개가 전부다(ARCH-FDH-12 §5.4). `chatbot_api`에 쓰기 권한이나 다른 표 권한을 주지 않는다 — `ALTER DEFAULT PRIVILEGES`로 넓히지 않는다.
- 파이프라인 마이그레이션이 이 표 가운데 하나를 지우고 다시 만들면 권한이 사라진다 — 그때는 ②를 다시 돌리거나, 회차 추론 근거 뷰처럼 파이프라인 마이그레이션이 권한을 주게 옮긴다.
- 확인: `chatbot_api`로 `yris_chatbot`에서 `\dx vector` 한 줄 · `yris_guide_gen`에서 `select 1 from embedding limit 1` 성공 · `select 1 from reading_summary limit 1`은 `permission denied for table`.
- 되돌리기: `REVOKE SELECT ON <같은 13개> FROM chatbot_api` · 대화가 쌓이기 전이면 `DROP DATABASE yris_chatbot`.
- 어드민 읽기 권한(FDH-356): 챗봇 마이그레이션 0005가 `admin_api` 역할이 있을 때만 `conversation` · `turn` · `model_price` SELECT를 준다. 없으면 NOTICE만 남기므로, 역할이 나중에 생기면 표 소유자(`chatbot_api`)로 `GRANT SELECT ON conversation, turn, model_price TO admin_api`를 손으로 건다.

### 일회성 태스크 (마이그레이션 · 자막 색인)

서비스 태스크 정의를 그대로 쓰고 **명령만 바꿔** 한 번 띄운다 — 접속 값과 시크릿이 서비스와 같다. 3번 태그 배포 뒤라야 태스크 정의의 이미지에 마이그레이션이 들어 있다. 앱 컨테이너가 끝나면 태스크도 끝난다(사이드카는 필수가 아니다).

```bash
SG=$(aws ec2 describe-security-groups --filters Name=group-name,Values=yris-prod-chatbot-api --query 'SecurityGroups[0].GroupId' --output text)
SUBNETS=$(terraform output -json pipeline_run_task | jq -r '.subnet_ids | join(",")')
once() {   # once alembic upgrade head
  TASK=$(aws ecs run-task --cluster yris-prod --task-definition yris-prod-chatbot-api --launch-type FARGATE \
    --network-configuration "awsvpcConfiguration={subnets=[$SUBNETS],securityGroups=[$SG],assignPublicIp=DISABLED}" \
    --overrides "$(printf '%s\n' "$@" | jq -R . | jq -cs '{containerOverrides:[{name:"chatbot-api",command:.}]}')" \
    --query 'tasks[0].taskArn' --output text)
  aws ecs wait tasks-stopped --cluster yris-prod --tasks $TASK
  aws ecs describe-tasks --cluster yris-prod --tasks $TASK \
    --query 'tasks[0].containers[?name==`chatbot-api`].exitCode | [0]'   # 0
}

# ① 마이그레이션 — 다시 돌려도 같은 결과다
once alembic upgrade head
once alembic current        # 로그에 마지막 리비전 + (head)
aws logs tail /ecs/yris-prod-chatbot-api --log-stream-name-prefix app --since 10m

# ② 단가 행 — model 값은 config/guide_chat.toml에 적은 이름과 글자 그대로 같아야 한다(다르면 그 턴은 차감 0).
#    "확인용 일회성 태스크"의 PostgreSQL 판으로 yris_chatbot에 넣는다(chatbot_api 계정). 임베딩 모델은 embedding_usd_micro_per_1m만:
#    INSERT INTO model_price (model, input_usd_micro_per_1m, output_usd_micro_per_1m, effective_from) VALUES ('<모델>', <…>, <…>, now());
#    넣은 뒤 Redis에서 DEL chatbot:config:quota (안 지우면 5분 뒤 반영)

# ③ 자막 색인 — 작품마다 한 번. 다시 돌려도 같은 결과다(바뀐 것만 다시 임베딩한다). 코퍼스가 갱신되면 다시 돌린다
once python -m app.guide_chat.agent.subtitle_index --anime-id <작품 id>
```

### 확인

```bash
curl -i https://api.yris.live/v1/chat/conversation/1     # 400 visitor-unidentified — chatbot-api가 답한다(core-api 404가 아니다)
curl -i https://api.yris.live/v1/episode-recall/quota    # 401 — 회차 추론은 그대로
aws elbv2 describe-target-group-attributes --target-group-arn $(terraform output -raw chatbot_api_target_group_arn) \
  --query "Attributes[?Key=='load_balancing.algorithm.type'].Value"                                 # least_outstanding_requests
aws ecs describe-task-definition --task-definition yris-prod-chatbot-api \
  --query 'taskDefinition.containerDefinitions[?name==`chatbot-api`].environment[] | [?starts_with(name, `YRIS_CHAT_`)].name'
#   운영자 계정으로 가이드 웹에서 질문 하나 — 답이 끝까지 오면 DB · Redis · core-api · LLM 경로가 모두 열린 것이다.
#   질문이 503 upstream-unavailable로 끝나면 core-api 경로(보안그룹 8080 · 사설 DNS)를 본다 — chatbot 로그 "회차 축 적재 실패"
```

- **RDS 연결 수** — 가이드 챗봇은 DB 풀 셋을 쓰고 각 풀의 상한이 동시 턴 수(`YRIS_CHAT_MAX_CONCURRENT_TURNS`)다. 16이면 태스크 하나가 최대 48 연결(+ 회차 추론 8)을 연다. `db.t4g.micro`의 연결 상한은 100 안팎이라, 동시 턴 수나 태스크 수를 올리기 전에 `DatabaseConnections`를 본다.
- **메모리** — 1 GB 그대로다. 태스크를 늘리거나 동시 턴 수를 올린 뒤에는 `MemoryUtilization`을 본다.

### 되돌리기

- 화면을 먼저 닫는다(가이드 웹을 이전 태그로) — 서버만 되돌리면 화면의 질문이 404로 떨어진다.
- chatbot-api를 이전 태그로 `workflow_dispatch` 재배포한다. 환경변수와 경로 규칙은 남겨도 이전 이미지에 영향이 없다(모르는 환경변수는 읽지 않는다).
- 경로까지 닫으려면 `path_patterns`에서 `/v1/chat/*`를 빼고 apply — `/v1/chat/*`는 core-api로 가 404가 된다.

### 비로그인 질문 켜기 (FDH-305)

로그인하지 않은 방문자의 질문(SPEC-FDH-12-visitor)에 시크릿 하나와 환경변수 하나가 더 든다 — 접속 IP를 원문 대신 HMAC으로만 다루는 키 `YRIS_CHAT_IP_HASH_KEY`(`<redacted>`, 32바이트 이상)와 만료된 한도 창 행을 지우는 간격 `YRIS_CHAT_VISITOR_PURGE_INTERVAL_S`. 이 버전의 chatbot-api는 둘 중 하나라도 없으면 기동하지 않는다.

```bash
# 0. 선행 — core-api가 /v1 응답에 방문자 쿠키(yris_vid)를 내려주는 버전으로 배포돼 있다
curl -si https://api.yris.live/v1/visitors/guide-requests | grep -i '^set-cookie: yris_vid='

# 1. prod apply — plan에서 볼 것: module.secrets…["chatbot-ip-hash-key"] 생성 · chatbot 태스크 정의 새 리비전
#    (YRIS_CHAT_VISITOR_PURGE_INTERVAL_S 환경변수 · YRIS_CHAT_IP_HASH_KEY 시크릿이 더해질 뿐) · 그 밖의 서비스 변경 0
cd environments/prod && terraform apply

# 2. 1번 직후 키 주입 — 값은 화면에 남기지 않는다. 바꾸면 그때까지의 IP 창이 모두 새로 열린다(한도가 한 번 풀린다)
aws secretsmanager put-secret-value --secret-id <redacted> --secret-string "$(openssl rand -base64 48)"

# 3. chatbot-api 태그 배포 → 위 "일회성 태스크" ①로 마이그레이션(0004 — 대화 소유자 두 칸 · 한도 창 표)
#    0004 전에는 새 태스크가 /v1/chat/* 에 500을 낸다 — 태그 배포와 마이그레이션 사이를 비우지 않는다
```

- 되돌리기: 이전 chatbot-api 태그로 다시 배포하면 된다(옛 버전은 두 값을 읽지 않는다). 0004를 되돌리는 `alembic downgrade 0003`은 방문자 대화가 남아 있으면 실패한다 — 지우지 않는다.

## QA 환경 (qa 겸 staging) — Runbook

운영과 같은 모듈·같은 사양·같은 이미지로 띄우는 온디맨드 미러다(`environments/qa`). 지금 주 목적은 부하테스트이고, 운영 배포 전 확인에도 쓴다. 평시에는 없고, 쓸 때 띄우고 다 쓰면 통째로 지운다. 설계 정본은 docs `context/infrastructure.md` "QA 환경 설계".

**운영과 다른 점** — 그 외는 같다. `environments/qa/main.tf`는 prod의 복사본이라 **prod를 고치면 여기도 같이 고친다**.

- 삭제 보호를 끈 모듈(`protect = false`, 아래) — `destroy`로 지운다. 시크릿은 복구 대기 없이 바로 지워진다.
- 데이터: RDS는 시드 스냅샷(운영 스냅샷에서 개인정보를 뺀 것)에서 복원하고, 가이드 게시본은 기동할 때마다 운영 표 내보내기를 적재한다. 채팅 표·Redis·브로커는 빈 채로 시작한다.
- 주소: QA 주소는 `<redacted>` 아래에 둔다. 존은 `yris.live`를 조회만 하고(`dns_zone_name`), 인증서도 그 QA 도메인용으로 따로 받는다 — 운영 `*.yris.live`를 또 받으면 검증 레코드를 두 state가 나눠 가져 QA를 지울 때 운영 인증서 갱신이 깨질 수 있다.
- 접근: ALB는 팀 IP(`allowed_cidrs`)와 QA NAT 출구(`alb_from_nat`)만 받는다. 어드민 API는 운영처럼 팀 IP 조건이 한 번 더 걸린다.
- 없는 것: 가이드 웹·어드민 웹·moe 301·Search Console TXT·콘텐츠 이미지 CDN(이미지 주소는 운영 `asset.yris.live`를 읽기만 한다)·경보·운영 대시보드·이용 통계 반출·Datadog 로그 반출. 챗봇·시계 봇은 0대다(tfvars).
- 설정값만 다르다(이미지는 같다): 요청 한도 해제(`SPRING_APPLICATION_JSON`으로 규칙 목록을 통째로 바꾼다), CORS·웹 주소를 QA로, 디스코드 서버·채널 값을 비움, 같이보기 연결 수 지표 네임스페이스 `Yris/Cowatch-qa`(같은 이름이면 운영 오토스케일이 QA 연결까지 센다), 사설 DNS `<redacted>`.
- 대시보드: CloudWatch `yris-qa-loadtest`(입구·서버·브로커) · `yris-qa-loadtest-data`(저장소·크레딧·디스크), Datadog 「yris 앱 상태」에서 환경 qa.

**처음 한 번**

1. Terraform Cloud `yris-qa` 워크스페이스의 실행 모드를 **Local**로 둔다(웹 → Settings → General → Execution Mode). remote면 스크립트가 시작 전에 멈춘다.
2. 시드 스냅샷을 만든다 — `scripts/qa/qa-seed.sh`(30~40분, 1달러 미만). 운영 자동 스냅샷을 QA VPC의 임시 인스턴스로 복원해 거기서 정리하고 스냅샷으로 남긴 뒤 임시 인스턴스를 지운다 — 운영 DB에는 조회가 가지 않는다. 운영 데이터를 새로 받고 싶을 때만 다시 돌린다(최근 2개만 남긴다).

**띄우기·지우기**

```bash
scripts/qa/qa-up.sh                               # 운영이 지금 돌리는 태그 그대로 (40분~1시간)
scripts/qa/qa-up.sh --tag core-api=v0.1.30        # 이 서비스만 다른 태그로 (ECR에 있어야 한다)
scripts/qa/qa-down.sh                             # 통째로 지운다 (15~25분) — 시드 스냅샷만 남는다
```

- ⚠ **rc 태그는 아직 쓰지 않는다** — 앱 레포 `deploy.yml`의 트리거(`v*.*.*`)가 `vX.Y.Z-rc.N`에도 걸려, rc 태그를 push하면 운영에 배포된다. rc를 빌드만 하게 고치는 워크플로 손질(배포 대상 `qa`/`prod` 입력 포함)이 끝나기 전까지 `--tag`에는 이미 ECR에 있는 태그만 쓴다.
- 떠 있는 QA에 `qa-up`을 다시 돌리지 않는다(스크립트가 막는다) — 서비스는 태스크 정의 변경을 따라가지 않아 태그가 바뀌지 않는다. 다른 값으로 띄우려면 지우고 다시 띄운다.
- 비용: 켜 둔 동안 시간당 약 $0.8(오토스케일 상한까지 늘면 $1.2 안팎). **켜 둔 채 잊으면 한 달 약 $600**이다.
- `qa-up`은 골격을 태스크 0대로 만든 뒤 시크릿을 새로 넣고(DB·토큰 키는 무작위, Slack·디스코드·외부 키는 가짜 값, Datadog 키만 운영 값 복사), 작업 태스크로 DB 계정 비밀번호·브로커 앱 사용자를 맞추고, 가이드 게시본을 적재한 다음 태스크를 올린다.
- 띄운 값(이미지 태그·시드 스냅샷)은 `environments/qa/qa-run.auto.tfvars`에 남는다(커밋하지 않는다) — 손으로 plan·apply해도 같은 값이 들어간다. `rds_snapshot_identifier`는 띄운 뒤에 바뀌어도 무시된다(바뀌면 DB를 다시 만드는 인자라 막아 뒀다). 새 시드로 바꾸려면 지우고 다시 띄운다.
- 시드에서 어드민 계정을 비웠다 — QA 어드민 로그인이 필요하면 「처음 띄우는 순서」 8번의 INSERT를 QA DB에 넣는다(작업 태스크 경로, 스크립트에는 아직 없다).
- 부하 발생기는 QA VPC 안(앱 서브넷)에서 돌리면 NAT 출구로 ALB에 닿는다. 밖에서 돌리면 그 출구 IP를 `allowed_cidrs`에 더한다. 요청 한도는 풀려 있다.

**시드 정리 범위** (`scripts/qa/ops/scrub/`)

| DB | 비우는 것 | 남기는 것 |
|---|---|---|
| `yris_core` | 회원·자격증명·이메일·프로필·동의, 진행도·최근 본 작품·좋아요·가이드 요청·조회 집계 원본, 이벤트 댓글·신고, 문의·비회원 이메일, 알림 신청, 닉네임 검사 기록 | 작품·시즌·회차·게시·블록 구성·큐레이션·배너·정책·번역·문의 분류·인기 집계 |
| `yris_admin` | 어드민 계정(비밀번호 해시)·운영팀 접속 기록 | 정책 초안·편성 발송 기록 |
| `yris_cowatch` | 방·참여·방장 교체, 채팅 신고·차단·개인 설정, 비회원·접속 기록(IP), 티어표(사용자 것) | 같이보기 작품·회차·OTT 연결, 편성, 도배·신고 한도, 티어표 항목 |
| `yris_chatbot` | 대화·턴·비회원 한도 창 | 단가표·설정·자막 색인 |
| `yris_guide_gen` | (없음 — 사람 정보가 없다) | 전부 |

- 외부 알림 스위치(회원가입·같이보기 Slack, 디스코드 서버 이벤트)를 끈다. 로그인 계정 비밀번호는 전부 무작위로 바꾼다(운영 비밀번호가 시드에 남지 않게).
- 안전장치: 정리 전후 콘텐츠 표 건수를 대조해 다르면 시드를 만들지 않는다(`CASCADE`가 콘텐츠까지 지웠다는 뜻). 새 표가 생기면 여기와 `scrub/<DB>.sql`을 같이 고친다 — 개인정보 표면 비우는 목록에, 콘텐츠 표면 대조 목록(`scrub.sh`)에.

**작업 태스크** `yris-qa-ops` — QA VPC는 운영 VPC와 이어지지 않아 운영의 CloudShell(`db-bootstrap`)이 닿지 않는다. 그래서 VPC 안의 일회용 태스크(아마존 리눅스 + psql·aws·jq·boto3)가 정리(`scrub`)·계정 맞추기(`bootstrap`)·게시본 적재(`load-guide-blocks`)를 한다. 스크립트는 작업 버킷에서 받고, 로그는 `/ecs/yris-qa-ops`.

**`prevent_destroy`와 QA의 destroy — 모듈 스위치 `protect`로 푼다.**

`prevent_destroy`는 **리터럴만 받는다** — 변수로 켜고 끌 수 없다. 그래서 prod를 지키려고 건 보호가 같은 모듈을 쓰는 QA의 destroy까지 막는다. 걸린 모듈은 `modules/rds` · `modules/dynamodb` · `modules/secrets` · `modules/mq` 넷이다.

네 모듈은 `protect` 변수(기본 `true`)를 받고, 보호판(`prevent_destroy` 있음)과 비보호판(`ephemeral`, 없음) 리소스를 둘 다 두되 `protect`에 따라 하나만 만든다. prod는 값을 넘기지 않아 보호판 그대로이고, 보호판으로 옮긴 주소는 모듈 안 `moved`가 받는다(prod plan은 이동 4건뿐 — 아래). QA는 `protect = false`를 넘긴다.

- ⚠ 두 블록은 `lifecycle`만 다르다. 한쪽 인자를 고치면 다른 쪽도 같이 고친다.
- RDS 비보호판만 `snapshot_identifier`(스냅샷에서 복원)를 받는다.
- 위 `Invalid count argument`는 `ecs-service`의 `attach_task_role_policy = true`로 피한다 — 붙일지를 직접 알려 주면 정책 문서가 아직 미정이어도 plan이 선다(prod는 넘기지 않아 기존 동작 그대로).

**prod 반영(이동만)** — 이동한 리소스는 옛 주소·새 주소를 함께 target해야 plan이 선다(하나만 주면 `Moved resource instances excluded by targeting`). plan에 `has moved to` 4줄과 `0 to add, 0 to change, 0 to destroy`만 나와야 한다:

```bash
cd environments/prod
terraform apply \
  -target='module.rds.aws_db_instance.main'                -target='module.rds.aws_db_instance.main[0]' \
  -target='module.mq.aws_mq_broker.main'                   -target='module.mq.aws_mq_broker.main[0]' \
  -target='module.dynamodb.aws_dynamodb_table.guide_blocks'  -target='module.dynamodb.aws_dynamodb_table.guide_blocks[0]' \
  -target='module.dynamodb.aws_dynamodb_table.chat_messages' -target='module.dynamodb.aws_dynamodb_table.chat_messages[0]'
```

부하 테스트 대시보드를 QA로 옮기며 prod의 `yris-prod-loadtest`를 지운다 — 위 명령에 `-target=aws_cloudwatch_dashboard.loadtest`를 붙이면 한 번에 반영된다(plan: 이동 4건 · `0 to add, 0 to change, 1 to destroy`). prod 전체 plan에 함께 보이는 이용 통계 Firehose 4건 제자리 변경은 이 변경과 무관한 기존 차이라 target하지 않는다.

## 비용 (문서 비용표 기준 감각치)

- **상시 과금 3대장: NAT(~$40/월) + ALB(~$20/월) + RDS·Redis(~$30/월)** — apply 순간부터 시작. prod 1차 합계 약 $115~205/월.
- **QA는 켜 둔 동안만 과금 — 시간당 약 $0.8**(Fargate 약 $0.44 · 브로커 약 $0.2 · NAT·ALB·RDS·Redis 약 $0.15). 지우면 시드 스냅샷 저장비(20GB 남짓)만 남는다.
- 서브넷·IGW·Gateway Endpoint·SG는 무료. DynamoDB·S3·CloudFront는 사용량 과금(초기 미미). Route53 존은 개당 $0.5/월 — 사설 DNS 네임스페이스(`<redacted>`)도 사설 호스팅 영역 하나라 같은 값이고, Cloud Map 등록 인스턴스는 태스크 수만큼 소액이 붙는다.
- **같이보기 브로커(Amazon MQ) 월 약 $146** — `mq.m7g.medium` 단일 인스턴스 시간당 $0.1682(약 $122.79/월) + EBS 200GB × $0.114(약 $22.80/월), 서울 가격표 2026-09-11판. apply 순간부터 나간다. 브로커 시크릿 2개는 약 $0.80/월.
- Datadog은 AWS 밖 별도 과금(무료 티어 시작 검토 — 문서 미결). Gemini API도 별도(파이프라인 RunTask 실행량에 비례). 시크릿은 개당 $0.40/월 — 파이프라인 10개 추가로 약 $4/월, 챗봇 3개 추가로 약 $1.2/월 증가. 로그 → Datadog(Firehose)은 지금 양으로 월 $0.1 미만 + 시크릿 $0.40.
- 챗봇(chatbot-api)은 0.5 vCPU·1 GB 온디맨드 1개 — 서울 리전 기준 약 $20/월. OpenAI·Langfuse는 AWS 밖 사용량 과금.

## 미결 사항

- 🟡 **D4(명의)는 부분 해소** — **도메인 등록만 완료**: `yris.live`·`yris.moe` 2개 모두 **Namecheap**에 등록됐다(AWS 밖 등록기관 → NS 위임 수동, 위 "도메인 켜기"). **AWS 계정 결제 주체·도메인 결제 명의·Datadog org·Terraform Cloud org 명의는 아직 미정**(docs `context/infrastructure.md` 미결 D4). ⚠ **shared는 이미 현재 AWS 계정에 apply됐고 TFC org도 배선돼 있다** — 명의 확정이 계정·org 이관을 뜻한다면 state·리소스 이관 비용이 뒤늦게 발생한다. 이관 가능성이 있으면 prod apply 전에 정리하는 편이 싸다.
- 🟢 **Terraform Cloud 백엔드 연결됨** — 두 루트의 `cloud` 블록이 활성화돼 있다(workspace: `yris-shared`/`yris-prod`). `terraform login` 후 `terraform init`이면 된다. 첫 apply 전이라 마이그레이션 비용이 0이었다. ⚠ 이건 **destroy 방어가 아니다** — TFC의 state history가 롤백하는 건 state 파일이지 AWS 리소스가 아니다. **state 유실·동시 apply 방어**다(`.gitignore`가 `*.tfstate`를 무시하므로 로컬 state는 `git clean -x` 한 방에 사라진다).
- 🟡 **TFC 실행 모드 = local이 당분간 정본** — OIDC 부트스트랩은 완료(shared apply됨, `yris-shared`에 환경변수 2개 입력됨). 단 **CLI 방식 remote 실행은 `../../modules` 구조 때문에 실패함이 실측 확인**(위 "remote 실행 전환" 절의 ⚠ 참고) — remote 전환은 VCS-driven 연동(GitHub 연결 + working directory)으로 후속. `yris-prod` 워크스페이스에도 환경변수 입력은 그때 함께.
- 🟢 **`yris-qa` 워크스페이스** — QA 환경이 재사용한다. 실행 모드는 Local이어야 한다(위 "QA 환경").
- 🟡 **DNS 켜기**: 도메인 등록이 끝났으니 켤 수 있다(명의 미정과 무관 — 위임은 등록기관 계정 접근만 있으면 된다). 절차는 위 "도메인 켜기" 참고 — **shared의 `enable_dns_zones` → Namecheap NS 위임 → prod의 `enable_dns`** 순서가 강제된다.
- 🟡 **DynamoDB 키 스키마**(D-19): 현재 PK/SK placeholder — **실데이터 적재 전 확정 필수** (변경 = 테이블 재생성). ⚠ 확정할 때 `modules/dynamodb`의 `lifecycle { prevent_destroy }` 를 **먼저 주석 처리해야 한다** — `hash_key`·`range_key`는 ForceNew라 replace가 계획되고, 그 destroy leg를 prevent_destroy가 plan에서 막는다. 절차는 모듈 주석 참고.
- 🟡 **moe 301 구현 방식**(ARCH-FDH-10): 현재 CloudFront Function 잠정 — S3 방식 확정 시 `modules/redirect-site` 교체
- 🟡 **서브도메인 배치**: `api.`·`admin.` 잠정 — 각 서비스 ARCH에서 확정 시 tfvars로 조정
- 🟡 앱 환경변수 이름(`DB_HOST` 등)은 백엔드 컨벤션 확정 시 조정
- 🟡 **ALB 응답 시간 알람**을 만들 때 chatbot 대상 그룹(`chatbot_api_target_group_arn`)은 넣지 않는다 — 대화 조회 GET이 최대 20초 기다리는 것이 정상이다(ARCH-FDH-112 §8). 챗봇 POST 지연은 앱 지표 `yris.recall.http.duration`으로 본다.
- ~~🟡 **core-api 인증 시크릿 이름 미확정**~~ — **해소**: `<redacted>`(`client_id`·`client_secret`)과 `<redacted>`(`access_signing_secret`·`refresh_signing_secret`·`ticket_secret`) JSON으로 확정해 ECS 환경변수에 키별 주입한다. 실제 값 주입 후 core-api `workflow_dispatch` 재배포가 필요하다. 어드민 JWT 시크릿은 별도 인증 슬라이스에서 확정한다.
- ~~🔴 **로컬 파이프라인(B7) → prod 스테이징 상시 쓰기 경로**~~ — **해소(RunTask 이관 확정)**: 파이프라인이 VPC 안 배치 태스크로 돌게 되어 로컬→prod 상시 쓰기 경로 자체가 불필요해졌다. 남는 1회성 접속(DB 부트스트랩·계정 생성)은 종전대로 ARCH-FDH-10 소관.
- ~~🟡 **파이프라인 운영 config 미커밋**~~ — **해소**: `yris-guide-generator`에 운영 프로파일 `config/pipeline.prod.toml`이 커밋됐고(용도별 모델·provider 4종 포함) tfvars의 `YRIS_PIPELINE_CONFIG`가 그 경로를 가리킨다. 로컬 전용 `config/pipeline.toml`은 여전히 이미지에 실리지 않는다(의도).
