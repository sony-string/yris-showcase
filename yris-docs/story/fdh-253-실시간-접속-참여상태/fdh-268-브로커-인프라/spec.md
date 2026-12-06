# Spec: 같이보기 실시간 접속·참여 상태 — 브로커 인프라 (infra)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-253-infra |
| 도메인 | 인프라 (`yris-infra`) |
| 목적 | cowatch 서버 사이 브리지가 쓰는 Amazon MQ RabbitMQ 브로커와 그 접근 경로·브로커 사용자·시크릿·정비 창·끊김 경보를 만드는 A 몫 인프라 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (Approved) · ARCH-FDH-253 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-06 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `NFR-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「bridge」 = [SPEC-FDH-253-bridge](../fdh-267-서버간-브리지/spec.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../../fdh-252-방-생성-입장-권한/fdh-222-공개방-기반-서버/spec.md) · 「252 infra」 = [SPEC-FDH-252-infra](../../fdh-252-방-생성-입장-권한/fdh-263-내부경로-인프라/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 코드 사실은 `yris-infra` develop 기준이다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-infra` PR 세 단계와 운영 수동 절차 하나
  - 1단계(지금): 새 모듈 `modules/mq`(브로커·보안그룹·자리표시 관리자 비밀번호) · 환경 루트 호출과 출력 · 시크릿 컨테이너 `<redacted>`·`<redacted>` · README
  - 부트스트랩(운영 수동, 1단계 apply 뒤): 관리자 비밀번호 교체 · 앱 사용자와 권한 · 시크릿 값(§3.2)
  - 2단계(팀원의 cowatch 서버 배포 작업이 cowatch 모듈 호출을 머지한 뒤): 보안그룹 규칙 cowatch → MQ 5671 · cowatch 태스크 주입값
  - 3단계(브리지 배포와 Slack 워크스페이스 승인 뒤): 끊김 경보 · 알림 통로(SNS 주제 · AWS Chatbot Slack 채널 설정 · 채널 설정용 미국 리전 provider 별칭 `aws.us_east_2`). 알림 통로는 FDH-287 운영 경보와 함께 쓰는 P0·일반 두 채널 구조이고, 끊김 경보는 P0다
- 도메인: 인프라
- 연결: PRD [NFR-2] / Architecture [§3 인프라, §6 D-13, §7, §11] / 장부 [SD-14, SD-11, SD-10] / 계약 [5-1, 5-2]. 담당 FR은 없다 — 브리지(FDH-267)의 배포 기반이다(ARCH §11).
- 이 슬라이스 밖: 앱의 AMQP 설정·큐 선언·브로커 헬스 끄기(bridge) · 서비스·오토스케일·태스크 역할·`stopTimeout` 90초(팀원의 cowatch 서버 배포 작업, SD-10) · 앱 지표(`yris.*`)의 반출(이번에 하지 않는다 — ARCH §7) · 부하 측정용 브로커(FDH-244와 C가 정한다) · `context/infrastructure.md` 개정(`/update-context`)

## 2. 동작 명세 (Behavior Spec — EARS)

### 브로커 (→NFR-2, ARCH §6 D-13, SD-14)
- THE SYSTEM SHALL RabbitMQ 4.3 `mq.m7g.medium` 단일 인스턴스 브로커 하나를 데이터 서브넷 2a에 공개 접근 없이 둔다.
- THE SYSTEM SHALL 패치 업그레이드를 자동으로 받고(메이저·마이너는 4.3 고정), 브로커 일반 로그를 CloudWatch Logs에 14일 보존한다.
- WHEN 서브넷·이름·엔진 종류처럼 브로커 교체를 부르는 변경이 plan에 들어오면, THE SYSTEM SHALL plan을 오류로 멈춘다(`prevent_destroy`).

### 접근 경로 (→ARCH §3 인프라)
- WHILE 2단계가 적용돼 있으면, THE SYSTEM SHALL MQ 보안그룹 인그레스를 cowatch 서비스 보안그룹 → tcp 5671 하나로 둔다.
- THE SYSTEM SHALL 관리 API·콘솔 포트 443을 평소 닫아 두고, 부트스트랩 동안만 CloudShell VPC 환경의 보안그룹에서 임시 규칙으로 열었다가 지운다.

### 브로커 사용자·시크릿 (→ARCH §3 인프라)
- THE SYSTEM SHALL 초기 관리자 `yris_admin`을 Terraform이 만든 자리표시 비밀번호로 만들고, 부트스트랩에서 관리 API로 바꾼 뒤 Terraform은 사용자 차이를 무시한다.
- THE SYSTEM SHALL 앱 사용자 `cowatch_api`를 태그 없이 만들어 기본 vhost `/`에서 configure·write·read를 모두 `^cowatch\.`로 한정한다.
- THE SYSTEM SHALL cowatch 태스크에 `<redacted>`만 주입하고 `<redacted>`은 매핑하지 않는다.

### 정비 창 (→SD-14)
- THE SYSTEM SHALL 정비 창 시작을 매주 수요일 05:00 Asia/Seoul로 둔다(정비는 최대 2시간이라 07:00 전에 끝난다).

### 끊김 경보 (→SD-14)
- WHEN 브로커 지표 `ConnectionCount`의 1분 최솟값이 2분 연속 1 미만이거나 지표가 비면, THE SYSTEM SHALL 경보를 울려 P0 주제를 거쳐 AWS Chatbot으로 P0 Slack 채널에, 그리고 같은 주제의 문자 구독자에게 알린다.
- WHEN 경보가 해소되면, THE SYSTEM SHALL P0 복구 주제를 거쳐 P0 Slack 채널에만 해소를 알린다(문자 없음).
- THE SYSTEM SHALL 정비 창에도 경보를 끄지 않는다 — 경보 설명에 정비 창 시각을 적어 운영자가 가른다(§8).
- THE SYSTEM SHALL 경보와 SNS 주제는 서울 리전에, Chatbot 채널 설정만 Chatbot API가 있는 us-east-2에 둔다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 1단계 — Terraform

| 위치 | 변경 |
|---|---|
| `modules/mq/main.tf`(redis 모듈처럼 한 파일에 변수·출력, `required_providers`에 aws·random) | `aws_security_group.mq`(이름 `yris-prod-mq`, 인그레스·이그레스 없음) · `random_password.admin`(32자, `special = false` — 쉼표·콜론·등호 금지 조건 회피) · `aws_mq_broker.main`(아래 인자) |
| `aws_mq_broker.main` 인자 | `broker_name` `yris-prod-cowatch` · `engine_type` `RabbitMQ` · `engine_version` `4.3` · `host_instance_type` `mq.m7g.medium` · `deployment_mode` `SINGLE_INSTANCE` · `subnet_ids` = 받은 서브넷 하나 · `security_groups` = 위 SG · `publicly_accessible` false · `auto_minor_version_upgrade` true(3.13 이상 필수) · `apply_immediately` false · `maintenance_window_start_time { day_of_week = "WEDNESDAY", time_of_day = "05:00", time_zone = "Asia/Seoul" }` · `logs { general = true }` · `user { username = "yris_admin", password = random_password.admin.result }` · `storage_type`·`encryption_options` 생략(RabbitMQ는 EBS뿐, 저장 암호화는 AWS 소유 키 — C-4 충족) · `lifecycle { prevent_destroy = true, ignore_changes = [user] }` |
| 모듈 출력 | `amqps_endpoint`(= `instances[0].endpoints[0]`, `amqps://…:5671`) · `console_url`(= `instances[0].console_url`) · `broker_name` · `security_group_id` · `admin_initial_password`(sensitive) |
| `environments/prod/main.tf` | `module "mq"`(`vpc_id`, `subnet_ids = [module.network.data_subnet_ids[0]]`) · 출력 `mq_amqps_endpoint`·`mq_console_url`·`mq_security_group_id`·`mq_admin_initial_password`(sensitive) |
| `environments/prod/providers.tf`·잠금 파일 | `hashicorp/random` 추가, 잠금 파일은 `terraform providers lock`으로 CI·로컬 플랫폼 해시를 함께 넣는다 |
| `modules/secrets/main.tf` | 기본 목록에 `"<redacted>"`(cowatch-api 브리지 전용)·`"<redacted>"`(운영 보관, 태스크 주입 금지) 두 줄, 헤더 값 형식에 `{"username","password"}`. 환경 루트에서 목록을 넘기지 않는다(252 infra §3.1과 같은 이유) |
| `README.md` | 「처음 띄우는 순서」에 MQ 줄 · §3.2 절차 · 「443 규칙은 부트스트랩 동안만」 · 「브로커 끊김 경보」 절(§3.4 해석법) · 일반 로그 보존 명령 |

- 일반 로그 그룹 `/aws/amazonmq/broker/<브로커 ID>/general`은 Amazon MQ가 만든다. apply 뒤 `aws logs put-retention-policy --retention-in-days 14`를 README 절차로 건다(ecs-service 기본 보존과 같게). 로그 게시에 CloudWatch Logs 리소스 정책이 필요하다는 오류가 첫 apply에서 나면 그때 `aws_cloudwatch_log_resource_policy`를 이 PR에 더한다.
- plan의 변경 주소는 허용 목록뿐이어야 한다: `module.mq.aws_security_group.mq` · `module.mq.random_password.admin` · `module.mq.aws_mq_broker.main` · `module.secrets.aws_secretsmanager_secret.main["<redacted>"]`·`["<redacted>"]`. 목록 밖 변경이 있으면 apply하지 않고 멈춰 보고한다. 생성은 최대 30분 걸린다(provider 기본 타임아웃).

### 3.2 부트스트랩 (운영 수동)

[비공개] 운영 브로커 관리자·앱 사용자 자격 증명과 임시 접근 규칙을 다루는 수동 절차(런북)라 공개 저장소에서는 본문을 제외했습니다.

### 3.3 2단계 — 팀원의 cowatch 모듈 호출에 얹는 것

| 항목 | 값 |
|---|---|
| `environment_variables` | `RABBITMQ_ADDRESSES` = `module.mq.amqps_endpoint` · `RABBITMQ_VIRTUAL_HOST` = `"/"`(고정값 — 앱 사용자 권한을 기본 vhost `/`에만 줬다) |
| `secrets` | `RABBITMQ_USERNAME`·`RABBITMQ_PASSWORD` ← `module.secrets.secret_arns["<redacted>"]`의 `:username::`·`:password::` |
| 보안그룹(환경 루트, 기존 `redis_from_*` 형식) | `aws_vpc_security_group_ingress_rule.mq_from_cowatch_api`(MQ SG ← cowatch SG, tcp 5671, 설명 `cowatch-api to RabbitMQ AMQPS`) |

- 이름은 bridge 설정 표(`spring.rabbitmq.addresses=${RABBITMQ_ADDRESSES}` 등)와 같다. `amqps://` 주소라 TLS는 주소가 켠다. cowatch 서비스 SG의 이그레스는 모듈이 전부 허용이라 따로 열지 않는다.
- ECS 서비스는 태스크 정의 변경을 무시하므로 cowatch 레포 배포 워크플로를 태그 ref로 실행해야 반영된다(252 infra §3.3과 같다).

### 3.4 3단계 — 끊김 경보와 Slack 알림

선행(사용자, 콘솔 1회): AWS Chatbot(Amazon Q Developer in chat applications) 콘솔에서 Slack 워크스페이스를 승인하고 워크스페이스 ID(`T…`)를 얻는다. 알림 채널 둘(P0 `#yris-alert-p0`·일반 `#yris-alert`)의 ID(`C…`)를 정하고, 비공개 채널이면 채널에 앱을 초대한다. 문자 구독은 코드 밖에서 사람이 등록한다(전화번호를 코드에 두지 않는다 — yris-infra README 「운영 경보」).

| 위치 | 변경 |
|---|---|
| `environments/prod/providers.tf` | `provider "aws" { alias = "us_east_2", region = "us-east-2" }`, `default_tags`는 기존 `us_east_1` 별칭과 같게. Chatbot API는 us-east-2·us-west-2·ap-southeast-1·eu-west-1에만 있고 서울 엔드포인트가 없다. 잠금 파일이 aws 5.100.0(`~> 5.0`)이라 리소스별 `region` 인자(6.x부터)를 쓸 수 없어 별칭으로 넘긴다. 잠금 파일은 바뀌지 않는다(같은 provider) |
| `modules/chat-alerts/main.tf`(새 모듈 — 다른 경보도 같은 통로를 쓴다) | `required_providers`의 aws에 `configuration_aliases = [aws.us_east_2, aws.us_east_1]`(acm-certs 모듈과 같은 형식) · 주제 넷(서버 측 암호화 없음 — AWS 관리 키로 암호화하면 CloudWatch가 발행하지 못한다. 경보 내용에 개인정보 없음): `aws_sns_topic.p0`(`yris-prod-alerts-p0` — P0 경보, 문자 구독이 붙는다) · `aws_sns_topic.p0_recovery`(`yris-prod-alerts-p0-recovery` — P0 해소, Slack만) · `aws_sns_topic.general`(`yris-prod-alerts` — 일반 경보) · `aws_sns_topic.general_us_east_1`(us-east-1, 같은 이름 — CloudFront 지표용) · `aws_sns_topic_policy.general`(계정 소유자 문장 + `events.amazonaws.com` 발행 — ECS 배포 실패 이벤트용) · `aws_iam_role.chatbot`(`<redacted>`, 신뢰 `chatbot.amazonaws.com`, 인라인 정책 `cloudwatch:Describe*`·`Get*`·`List*`) · 채널 설정 둘(`provider = aws.us_east_2`, `iam_role_arn = aws_iam_role.chatbot.arn`, `guardrail_policy_arns = ["arn:aws:iam::aws:policy/CloudWatchReadOnlyAccess"]` — 생략하면 AdministratorAccess가 붙는다, `logging_level` `ERROR`): `aws_chatbot_slack_channel_configuration.p0`(`yris-prod-alerts-p0`, P0 채널, 주제 p0·p0_recovery) · `.general`(`yris-prod-alerts`, 일반 채널, 주제 general·general_us_east_1 — 한 채널 설정이 다른 리전의 주제를 받을 수 있다) · 출력 `p0_topic_arn`·`p0_recovery_topic_arn`·`general_topic_arn`·`general_us_east_1_topic_arn` |
| `environments/prod/variables.tf`·`terraform.tfvars` | `alert_slack_team_id`·`alert_slack_p0_channel_id`·`alert_slack_channel_id` — 기본값 없는 필수 변수에 ID 모양 검증(`^T…`·`^[CG]…` — 워크스페이스와 채널을 바꿔 넣는 실수를 plan에서 막는다). 값은 사용자가 승인 뒤 tfvars에 넣어 커밋한다(식별자라 비밀이 아니다). 값이 들어가기 전에는 누구의 plan도 돌지 않으므로 3단계 PR은 값을 넣은 커밋과 함께 머지한다 |
| `environments/prod/alarms.tf`(운영 경보 — FDH-287 경보 묶음과 한 파일) | `module "chat_alerts"`(`providers = { aws = aws, aws.us_east_2 = aws.us_east_2, aws.us_east_1 = aws.us_east_1 }` — `module "acm"`과 같은 형식) · `aws_cloudwatch_metric_alarm.mq_no_connections`(아래, 서울) |

`aws_cloudwatch_metric_alarm.mq_no_connections`: 이름 `yris-prod-cowatch-mq-no-connections` · `namespace` `AWS/AmazonMQ` · `metric_name` `ConnectionCount` · `dimensions = { Broker = module.mq.broker_name }` · `statistic` `Minimum` · `period` 60 · `evaluation_periods` 2 · `datapoints_to_alarm` 2 · `threshold` 1 · `comparison_operator` `LessThanThreshold` · `treat_missing_data` `breaching` · `alarm_actions` = P0 주제 · `ok_actions` = P0 복구 주제 · `alarm_description` = 「cowatch 브로커 연결 0 또는 지표 없음 2분. 수요일 05:00~07:00 KST는 예정 정비일 수 있다 — 07:00 뒤에도 이어지면 장애다. 대응: yris-infra README 「브로커 끊김 경보」」.

- 주제·역할·역할 정책은 기본(서울) provider로, CloudFront용 주제만 `aws.us_east_1`로, 채널 설정은 `aws.us_east_2`로 만든다(IAM 역할은 전역이라 리전과 무관).
- 3단계는 FDH-287 운영 경보 묶음과 한 PR로 나간다. plan은 yris-infra README 「운영 경보」의 `-target` 묶음으로 보고, 생성만 있어야 한다(알림 통로 `module.chat_alerts.*` · 경보 `aws_cloudwatch_metric_alarm.*` · ECS 배포 실패 이벤트 규칙·대상 — 변경·삭제 0). 경보는 서비스 모듈 출력을 참조하지 않아(대상 그룹은 이름으로 읽는다) 다른 미적용 변경이 끌려오지 않는다. providers.tf 별칭 추가는 리소스 주소가 아니라 목록에 없다. apply 뒤 `set-alarm-state`로 Slack·문자 수신을 확인한다(케이스 22).
- 비용: 표준 경보 월 $0.10, SNS·Chatbot은 무료 한도 안.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 1단계 plan 안전 | develop + 1단계 PR로 plan / apply 뒤 두 번째 plan | 변경 주소가 §3.1 허용 목록뿐, 기존 리소스 변경·삭제 0 / 무변화 | ARCH §3 인프라 |
| 2 | 브로커 모양 | 1단계 apply 뒤 `aws mq describe-broker`(브로커 ID는 `list-brokers`에서 이름 `yris-prod-cowatch`로 찾는다) | `EngineType` RABBITMQ · `EngineVersion` 4.3 · `HostInstanceType` mq.m7g.medium · `DeploymentMode` SINGLE_INSTANCE · `PubliclyAccessible` false · `SubnetIds` = 데이터 서브넷 2a 하나 · `SecurityGroups` = `yris-prod-mq` 하나 · `AutoMinorVersionUpgrade` true · `MaintenanceWindowStartTime` WEDNESDAY 05:00 Asia/Seoul · `Logs.General` true · `EncryptionOptions.UseAwsOwnedKey` true | ARCH §6 D-13, SD-14 |
| 3 | 엔드포인트 | 1단계 뒤 `terraform output mq_amqps_endpoint` / `mq_console_url` | `amqps://`로 시작해 `:5671`로 끝남 / `https://`로 시작 | ARCH §3 인프라 |
| 4 | 자리표시 비밀번호 | 1단계 뒤 `terraform output mq_admin_initial_password`(값은 `wc -c`로만) · PR diff·gitleaks | 32자, 영숫자만 / 코드·diff에 비밀번호 문자열 없음 | ARCH §3 인프라 |
| 5 | 443 닫힘 복구 | 부트스트랩 3번 뒤 `aws ec2 describe-security-groups --group-ids "$MQ_SG"` | 인그레스 0개(설명 `mq-bootstrap-temporary` 규칙 없음) | ARCH §3 인프라 |
| 6 | 관리자 교체 | 부트스트랩 뒤 CloudShell에서 `GET $API/api/whoami`를 자리표시 값 / 시크릿 값으로 (임시 규칙이 열린 동안) | 401 / 200·`tags` administrator | ARCH §3 인프라 |
| 7 | 앱 사용자 권한 | 같은 때 `GET $API/api/users/cowatch_api` · `GET $API/api/permissions/%2F/cowatch_api` | `tags` 빈 값 / configure·write·read 모두 `^cowatch\.` | ARCH §3 인프라 |
| 8 | 앱 사용자 관리 차단 | 같은 때 `cowatch_api` 자격으로 `GET $API/api/overview` | 401 | ARCH §3 인프라 |
| 9 | 시크릿 값 형식 | 부트스트랩 뒤 `get-secret-value <redacted>`·`<redacted>`을 `jq 'keys'`와 `.password | length`로만 | 키 `password`·`username`, 길이 ≥ 12, 쉼표·콜론·등호 없음 | ARCH §3 인프라 |
| 10 | 사용자 차이 무시 | 부트스트랩 뒤 plan | `aws_mq_broker.main` 변경 없음 | ARCH §3 인프라 |
| 11 | 교체 방지 | 로컬에서 `subnet_ids`를 `data_subnet_ids[1]`로 바꾼 plan(커밋하지 않음) | `prevent_destroy` 오류로 plan 실패 | ARCH §3 인프라 |
| 12 | 2단계 plan 안전 | 2단계 plan / apply 뒤 두 번째 plan | 변경 = 인그레스 규칙 하나 + cowatch 태스크 정의 새 리비전(환경 변수·시크릿 가산만) + `module.cowatch_api.aws_iam_role_policy.execution_secrets[0]` 제자리 변경(읽을 시크릿 가산) / 무변화 | ARCH §3 인프라 |
| 13 | SG 2단계 | 2단계 apply 뒤 `yris-prod-mq` 인그레스 | 정확히 1개 — 원천 cowatch SG·tcp 5671. 443·15671·5672 규칙 없음 | ARCH §3 인프라 |
| 14 | 다른 원천 차단 | 2단계 뒤 CloudShell `db-bootstrap`에서 브로커 호스트 5671·443 TCP 연결(`timeout 5 bash -c '</dev/tcp/<host>/5671'`) | 둘 다 시간 초과 | ARCH §3 인프라 |
| 15 | 주입값 | 2단계 뒤 `describe-task-definition` cowatch-api 최신 | `RABBITMQ_ADDRESSES` = 케이스 3 값 · `RABBITMQ_VIRTUAL_HOST` `/` · `RABBITMQ_USERNAME`·`RABBITMQ_PASSWORD` ← `<redacted>` `:username::`·`:password::` · `<redacted>` 매핑 없음 | ARCH §3 인프라 |
| 16 | 첫 연결 | 브리지가 든 cowatch 태스크 2대 기동 뒤 관리 API `GET /api/connections`(임시 규칙을 다시 열어 확인하고 닫는다 — 케이스 5 재확인) | `cowatch_api` 연결 4개(서버당 발행·소비 2개), 서버마다 `cowatch.bridge.{instanceId}.realtime`·`.control`·`.dropped` 큐, 세 큐 모두 classic·배타, 익스체인지 `cowatch.bridge.dropped`(direct·내구). 같은 때 `GET /api/channels`로 서버당 채널 수를 센다(케이스 26) | NFR-2, 계약 5-1·5-2 |
| 17 | 큐 누적 없음 | cowatch 태그 재배포(태스크 전부 교체) 뒤 같은 조회 | `cowatch.bridge.*` 큐 수 = 3 × 실행 중 태스크, 옛 instanceId 이름의 큐 없음(세 큐 모두 배타라 연결과 함께 사라진다) | NFR-2 |
| 18 | 평소 경보 기준선 | 3단계 뒤 태스크 N대에서 `get-metric-statistics AWS/AmazonMQ ConnectionCount Broker=yris-prod-cowatch` 10분 | 1분 값이 매분 있고 = 2N(다르면 경보 문턱을 두고 멈춰 보고) | SD-14 |
| 19 | 경보 정의 | 3단계 뒤 `aws cloudwatch describe-alarms --alarm-names yris-prod-cowatch-mq-no-connections` | §3.4 값 그대로, `ActionsEnabled` true, `AlarmActions` = P0 주제 · `OKActions` = P0 복구 주제, 상태 OK | SD-14 |
| 20 | Chatbot 설정 | 3단계 뒤 `aws chatbot describe-slack-channel-configurations --region us-east-2` | 설정 둘 — `yris-prod-alerts-p0`(P0 채널, `SnsTopicArns` = 서울 P0·P0 복구 주제) · `yris-prod-alerts`(일반 채널, 서울·us-east-1 일반 주제). 둘 다 `IamRoleArn` = `<redacted>` · `GuardrailPolicyArns` = CloudWatchReadOnlyAccess 하나 · `LoggingLevel` ERROR | SD-14 |
| 21 | 3단계 plan 안전 | 3단계 plan / 두 번째 plan | §3.4 허용 목록뿐 / 무변화 | ARCH §3 인프라 |
| 22 | 알림 경로 | `aws cloudwatch set-alarm-state --state-value ALARM --state-reason 'slack path test'` | 1분 안에 P0 채널에 경보 1건과 문자 구독자마다 문자 1통, 다음 평가(1분)에 OK로 돌아와 P0 채널에만 해소 1건 | SD-14 |
| 23 | 브로커 재부팅 — 접속 유지 | 이용이 적은 시간·사전 승인, 방 1개에 태스크 2대로 나뉜 접속자 2명, `aws mq reboot-broker` | 재부팅 동안 ALB 대상 healthy, ECS 태스크 교체 0, 방이 위임·빈 방 종료되지 않음, 재부팅 뒤 같은 엔드포인트로 연결이 돌아와 방 채팅 전파 재개 | NFR-2, SD-14 |
| 24 | 재부팅 경보 | 케이스 23과 같은 실행 | 재부팅 시작 뒤 5분 안에 Slack 경보 1건, 연결 복구 뒤 5분 안에 해소 1건 | SD-14 |
| 25 | 서버 0대 | 3단계 뒤 cowatch `desired_count`를 0으로 둔 기간이 생기면 관찰 | 경보가 울린다(0대도 끊김으로 본다 — §8의 끄기·켜기 절차를 쓴다) | SD-14 |
| 26 | 연결·채널 한도 여유 | 3단계 뒤 브로커 자원 한도(Amazon MQ 기본값 — mq.m7g.medium 단일 인스턴스 노드당 연결 100·채널 500·큐 500) · 서버당 최대 채널(bridge의 연결당 채널 상한 `spring.rabbitmq.cache.channel.size` 합 — 지금 연결 둘 × 8 = 16, 케이스 16의 실측과 대조) · 팀원 오토스케일 최대 태스크 수 N·cowatch 서비스 배포 최대 비율 P(명시 없으면 ECS 기본 200%) | 배포 중 최대 태스크 M = N × P. 2 × M ≤ 100 · 서버당 최대 채널 × M ≤ 500 · 3 × M ≤ 500. 셋 중 가장 작은 값이 M의 상한(P 200%면 N ≤ 15, 넘으면 멈춰 보고) | SD-11, ARCH §6 D-13 |
| 27 | 패치 자동 | 첫 정비 창이 지난 뒤 describe-broker | `EngineVersion` 4.3 그대로, 두 번째 plan 무변화 | ARCH §6 D-13 |
| 28 | 일반 로그 | 브리지 연결이 한 번 끊겼다 붙은 뒤 `/aws/amazonmq/broker/<ID>/general` 조회 · 로그 그룹 보존 | 연결 종료·수립 줄 / 14일 | SD-14 |
| 29 | CI | 각 단계 PR | fmt·validate·tflint·gitleaks 통과. Checkov는 soft_fail이라 MQ·SNS 항목 결과표를 PR 본문에 남긴다 — 고객 관리 키 항목(브로커·SNS)과 Chatbot 역할 정책의 `resources = ["*"]` 항목은 실패로 남고 수용(§8) | ARCH §3 인프라 |
| 30 | 비용 | 가동 한 달 뒤 Cost Explorer 서비스 Amazon MQ·CloudWatch(서울) | Amazon MQ 약 $146(인스턴스 약 $123 + EBS 200GB 약 $23), 경보 $0.10 안팎 | ARCH §6 D-13 |

테스트 층: 모두 운영 실측이다(인프라 CI에는 plan·AWS 자격증명이 없다). 1~4·29(1단계)는 1단계, 5~11은 부트스트랩, 12~15는 2단계, 16·17은 브리지 배포 뒤, 18~22·26은 3단계, 23·24는 3단계 뒤 한 번, 25·27·28·30은 해당 시점에 관찰한다. 결과는 각 PR 본문에 남긴다. 앱 쪽 동작(권한 밖 이름 선언 거부, 브로커 없이 기동해도 헬스 200)은 같은 버전 컨테이너로 bridge가 검증한다(§6).

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 앱 데이터 없음. Terraform state는 TFC `yris-prod`(apply는 로컬 실행). State에는 자리표시 관리자 비밀번호만 남고 부트스트랩 뒤 무효다.
- Terraform 밖 수동 상태: 관리자 비밀번호, 앱 사용자·권한, 두 시크릿 값. 브로커를 다시 만들면 전부 사라지므로 `prevent_destroy`로 막는다. 불가피하게 교체하면 §3.2를 처음부터 다시 돌고 cowatch를 재배포한다.
- 큐·익스체인지·바인딩은 브리지가 런타임에 선언한다 — 인프라가 만들지 않는다.
- 단계 전이: 1단계 → 부트스트랩 → (팀원 cowatch 모듈 호출) → 2단계 → 브리지 배포 → (Slack 승인) → 3단계. 3단계를 브리지 배포 전에 적용하면 연결이 0이라 경보가 계속 울린다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 팀원의 cowatch 서버 배포 작업(슬라이스 밖): `module.cowatch_api`와 그 보안그룹 출력이 2단계의 전제다. 넘겨받을 조건 — 2단계 전에는 브리지가 든 이미지를 배포하지 않는다(브로커에 못 붙는다) · 오토스케일 최대 태스크 수는 브로커 연결·채널·큐 한도 안(케이스 26) · 종료 대기 `stopTimeout` 90초(SD-10 — 종료 단계 최악 합 약 73초를 덮는다) · 태스크 역할의 `cloudwatch:PutMetricData`는 연결 수 게이지 몫이고 이 슬라이스와 무관하다.
- bridge(FDH-267)에 넘기는 값: 환경 변수 이름 네 개(§3.3) · 자원 이름은 모두 `cowatch.`로 시작(권한 정규식) · 서버별 큐는 서버가 사라지면 함께 사라져야 함(케이스 17 — 남으면 재배포마다 쌓여 4.x 기본 큐 한도 500에 닿는다) · 큐 유형 classic 명시(4.x 기본은 quorum) · Testcontainers 이미지 `rabbitmq:4.3`(엔진과 같은 major.minor) · vhost는 `/` 고정 · 권한 거부와 브로커 없는 기동 검증은 bridge 케이스 · 브로커 헬스 끄기(room-core §3.6 `management` 행).
- 교체 지점: 브로커가 없는 동안 로컬·CI는 계약 9-1의 대체 구현과 Testcontainers로 돈다. 운영에는 대체 빈이 없다(ARCH §11 운영 공개 게이트). 인프라 쪽 대체 구현은 없다.
- 252 infra(FDH-263): 같은 `modules/secrets` 기본 목록을 고친다 — 기능 의존은 없고 나중 머지 쪽이 되베이스한다.
- 사용자: Slack 워크스페이스 승인과 알림 채널 지정(3단계 선행). CloudShell VPC 환경의 보안그룹 ID 확인(부트스트랩 선행).
- FDH-244(C): 이 슬라이스는 prod VPC에만 브로커를 만든다. 실제 브리지로 부하를 잴 곳(부하 실험 VPC에 같은 사양 임시 브로커 — 서울 시간당 약 $0.17, 또는 prod VPC)은 C와 정한다. 브로커 CPU·메모리 경보(`SystemCpuUtilization`·`RabbitMQMemUsed`)를 그때 함께 본다.
- 문서: README는 각 PR이 고친다. `context/infrastructure.md`의 MQ·관측성 서술은 `/update-context` 대상이다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `modules/mq` — SG·자리표시 비밀번호·브로커·출력  (→ARCH §6 D-13, SD-14)
- [ ] 2. 환경 루트 `module "mq"`·출력, `hashicorp/random` 잠금, `modules/secrets` 두 줄, README  (→ARCH §3 인프라)
- [ ] ✅ 체크포인트: 케이스 29 → plan 검토(케이스 1 허용 목록) → apply(별도 승인) → 두 번째 plan → 케이스 2·3·4, 로그 보존 명령, 결과를 PR 본문에
- [ ] 3. 운영 — §3.2 부트스트랩(별도 승인)  (→ARCH §3 인프라)
- [ ] ✅ 체크포인트: 케이스 6~8(임시 규칙 열린 동안) → 규칙 삭제 → 케이스 5·9·10, 케이스 11은 로컬 plan으로 한 번
- [ ] 4. 2단계 — `mq_from_cowatch_api`와 주입값(§3.3)  (→NFR-2)
- [ ] ✅ 체크포인트: plan 검토 → apply·배포(각각 승인) → 케이스 12~15. 브리지 배포 뒤 케이스 16·17
- [ ] 5. 3단계 — provider 별칭 `aws.us_east_2`·`modules/chat-alerts`(P0·일반 두 채널)·변수·경보(§3.4)  (→SD-14)
- [ ] ✅ 체크포인트: plan 검토 → apply(별도 승인) → 케이스 18~22·26. 사전 승인을 받아 케이스 23·24를 한 번 실행

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 경보는 브로커 전체 연결이 0이거나 지표가 빌 때만 운다. 서버 한 대만 못 붙는 경우(자격증명·보안그룹·재연결 실패)는 다른 서버 연결이 남아 울리지 않는다 — 앱 지표를 반출하지 않는 동안의 한계이고, 그 서버의 방은 로컬 감사로 정리는 계속된다(SD-14).
- 정비 창의 경보: 정비가 실제로 브로커를 멈춘 주에는 수요일 05:00~07:00 사이에 경보와 해소가 온다. 끄지 않는 이유는 끄는 장치(경보 동작 끄기·켜기 일정)가 켜기에 실패하면 실제 장애도 조용해지기 때문이다. 07:00 뒤에도 해소가 없으면 장애로 본다(README).
- cowatch를 일부러 0대로 두면 경보가 계속 운다. 그 기간에는 `aws cloudwatch disable-alarm-actions`로 끄고, 다시 띄운 뒤 `enable-alarm-actions`로 켠다(README).
- [비공개] 부트스트랩 실패 때의 복구 절차(운영 런북)는 공개 저장소에서 제외했습니다.
- 443 임시 규칙은 `aws_vpc_security_group_ingress_rule` 리소스 밖이라 plan이 잡지 못한다 — 케이스 5와 README 경고로 막는다. 규칙이 열린 동안에는 CloudShell 환경 SG를 쓰는 다른 자원도 관리 API에 닿으므로 부트스트랩 직후 닫는다.
- Chatbot 채널 설정을 서울 provider로 만들면 plan은 통과해도 apply가 실패한다(서울에 Chatbot API가 없다) — 별칭 provider가 막는다. Chatbot 호출의 CloudTrail 기록은 us-east-2에 남는다.
- Checkov: 브로커·SNS의 고객 관리 키 항목은 실패로 남는다. 브로커 저장 암호화는 AWS 소유 키로 충족하고(C-4), SNS는 AWS 관리 키로 암호화하면 CloudWatch가 발행하지 못한다. 경보 내용에 개인정보가 없어 수용한다. Chatbot 역할 정책의 `resources = ["*"]`(CKV_AWS_356)도 실패로 남는다 — `cloudwatch:Describe*`·`Get*`·`List*`는 리소스 수준으로 좁힐 수 없는 읽기 권한이라 수용한다.
- 연결·채널 한도: mq.m7g.medium 단일 인스턴스 기본은 노드당 연결 100·채널 500이다. 연결로는 태스크 50대(서버당 2개)가 상한이지만, 채널은 서버당 채널 수에 따라 그보다 먼저 닿을 수 있다 — 서버당 채널은 bridge 설정(연결당 채널 상한)으로 묶고 케이스 26이 더 작은 쪽을 오토스케일 상한으로 넘긴다. 채널 한도를 넘으면 RabbitMQ 4.3은 채널을 열려던 연결 전체를 530 NOT_ALLOWED로 닫는다(실측, 앱 로그 `bridge.disconnected`의 `cause`도 `530 NOT_ALLOWED`) — 소비 연결이면 서버별 큐·바인딩이 사라지고 재연결 흐름을 타며, 발행 연결이면 발행이 다시 열릴 때까지 전부 실패한다. 롤링 배포 동안 옛 태스크와 새 태스크가 함께 떠 있으므로(ECS 기본 최대 200%) 상한은 배포 중 최대 태스크 수로 계산한다. 올려야 하면 Amazon MQ 설정으로 연결 300·채널 900까지 올릴 수 있다 — 그때 이 SPEC을 고친다. 메시지 상한 512KB는 클라이언트 프레임 8KB보다 크다.
- 브로커 장애·정비 중 실시간 중단은 수용한다(SD-14). 태스크가 교체되지 않는 것은 브로커 헬스를 끈 bridge 설정에 달렸다 — 케이스 23이 운영에서 확인한다.
- 엔진 메이저·마이너를 올리는 일은 제자리 업그레이드(재부팅)이며 이 SPEC 범위 밖이다. `engine_version`이 바뀌는 plan은 apply 전에 멈추고 보고한다.
