# YRIS — 스포일러 없는 애니메이션 가이드 · 같은 회차 같이보기

> **YRIS**는 *「내가 본 회차까지만」* 줄거리·인물 관계·설정·떡밥을 보여 주는 애니메이션 가이드와, 같은 작품의 같은 회차를 보는 사람들이 OTT 영상을 맞춰 틀어 놓고 실시간으로 채팅하는 **같이보기**를 제공하는 서비스입니다.
> 서비스: <https://yris.live> · 팀 「팩트는개발이건강해지고있다는거임」(SW마에스트로 17기)

*English summary — YRIS is a spoiler-safe anime guide (shows only what happened up to the episode you watched) plus a watch-party Chrome extension that syncs OTT playback and chat in real time. This repository is a curated, public snapshot of the team's 12 private service repositories.*

## 이 레포에 대해

운영 중인 서비스라 원본 레포는 비공개입니다. 이 레포는 그중 코드와 설계 문서를 **공개해도 되는 범위로 추려 한곳에 모은 사본**입니다.

- 원본은 서비스(배포) 단위로 나뉜 **멀티 레포**이고, 여기서는 레포마다 최상위 폴더 하나로 옮겼습니다.
- 커밋 이력은 담지 않았습니다. 기준 시점은 2026-12-04이고, 코드는 각 레포의 `develop` 브랜치, 문서는 `main` 브랜치 기준입니다.
- 일부 파일을 뺐기 때문에 **그대로 빌드하거나 실행되지 않습니다.** 읽기용입니다.

## 폴더 구성

| 폴더 | 역할 | 스택 |
|---|---|---|
| [`yris-docs/`](./yris-docs) | 설계 문서(SDD): 제품·아키텍처 컨텍스트, 기능별 PRD → ARCH → SPEC | Markdown |
| [`yris-core-web/`](./yris-core-web) | 사용자 웹: 메인·작품 목록·가이드 열람·같이보기 로비 | React 19 · TypeScript · Vite · TanStack Router/Query · Zustand · Tailwind 4 |
| [`yris-admin-web/`](./yris-admin-web) | 어드민 웹: 가이드 생성 요청·검수·게시 | React 19 · TypeScript · Vite |
| [`yris-cowatch-extension/`](./yris-cowatch-extension) | 같이보기 크롬 확장: OTT 옆 사이드 패널, 재생 싱크·채팅 | WXT(MV3) · React · STOMP |
| [`yris-admin-extension/`](./yris-admin-extension) | 어드민 전용 크롬 확장: 작품·회차 수집 결과를 어드민 화면에 전달 | TypeScript(MV3) |
| [`yris-core-api/`](./yris-core-api) | 사용자 서빙 API: 인증, 가이드 조회(스포일러 게이팅), 검색, 진행도 | Spring Boot 4 · Java 25 |
| [`yris-admin-api/`](./yris-admin-api) | 어드민 API: 생성 잡 실행, 검수, 게시(DynamoDB 승격) | Spring Boot 4 · Java 25 |
| [`yris-cowatch-api/`](./yris-cowatch-api) | 같이보기 API: 방·접속 상태·재생 싱크·채팅 | Spring Boot 4 · Java 25 · WebSocket(STOMP) · Redis · MQ |
| [`yris-guide-generator/`](./yris-guide-generator) | AI 가이드 생성 파이프라인: 수집 → 추출 → 자막 → 처리 → 구체화 → 게시 | Python 3.12 · PostgreSQL(pgvector) |
| [`yris-chatbot-api/`](./yris-chatbot-api) | 회차 제한 RAG 챗봇: 「본 회차까지만」 근거로 답하는 가이드 챗봇 | Python 3.12 · FastAPI |
| [`yris-infra/`](./yris-infra) | 인프라 문서(코드는 담지 않음) | — |

백엔드 3개는 같은 내부 구조(단일 모듈 + 도메인 패키지별 레이어드)를 공유합니다.

## 아키텍처 핵심

- **AI는 생성 시점에만 씁니다.** 사용자 조회 경로에서는 LLM을 호출하지 않습니다. 파이프라인이 회차별 가이드 블록을 미리 만들고, 사람이 검수해 게시한 고정 데이터를 사용자는 키 조회 한 번으로 받습니다. 비용·지연·환각·스포일러 누출을 함께 막기 위한 결정입니다.
- **가이드 흐름**: `yris-guide-generator`(배치 생성·검증) → `yris-admin-web`/`yris-admin-api`(검수·승인) → DynamoDB 게시본 → `yris-core-api`가 (작품, 언어, 회차) 키로 조회 → `yris-core-web` 블록 렌더러.
- **같이보기 흐름**: 크롬 확장 ↔ `yris-cowatch-api`(STOMP over WebSocket). 방 상태는 Redis, 서버 여러 대 사이의 브로드캐스트는 메시지 브로커 브리지, 채팅 원문은 DynamoDB에 둡니다.
- **저장소**: PostgreSQL 한 인스턴스에 논리 DB 3개(사용자 서빙 · 어드민 · 생성 파이프라인 스테이징+벡터)를 두고, 서비스는 자기 DB만 씁니다(어드민만 예외). 게시된 가이드와 채팅은 DynamoDB, 레이트리밋·세션·캐시는 Redis에 둡니다.

자세한 내용은 [`yris-docs/context/architecture.md`](./yris-docs/context/architecture.md)와 [`yris-docs/context/product.md`](./yris-docs/context/product.md)에 있습니다.

## 설계 문서 읽는 순서

모든 기능은 **PRD → ARCH → SPEC** 순서로 문서를 먼저 쓰고 구현했습니다(SDD). 공개용 사본에는 대표 스토리 6개만 담았습니다.

| 스토리 | 내용 | 작성 |
|---|---|---|
| [`FDH-9`](./yris-docs/story/FDH-9) | AI 가이드 생성 파이프라인 | 김민우 |
| [`fdh-7-가이드-페이지`](./yris-docs/story/fdh-7-가이드-페이지) | 가이드 조회: core-api가 DynamoDB 게시본을 읽어 스포일러 없는 화면을 그리는 흐름 | 손의현 |
| [`fdh-233-재생-싱크`](./yris-docs/story/fdh-233-재생-싱크) | 같이보기 재생 싱크 | 김영표 |
| [`fdh-237-실시간-채팅`](./yris-docs/story/fdh-237-실시간-채팅) | 같이보기 실시간 채팅 | 손의현 |
| [`fdh-252-방-생성-입장-권한`](./yris-docs/story/fdh-252-방-생성-입장-권한) | 같이보기 방 생성·입장 권한 | 김민우 |
| [`fdh-253-실시간-접속-참여상태`](./yris-docs/story/fdh-253-실시간-접속-참여상태) | 같이보기 실시간 접속·참여 상태 | 김민우 |

문서 템플릿은 [`yris-docs/templates/`](./yris-docs/templates)에 있습니다.

## 팀

| 이름 | GitHub | 주로 맡은 영역 |
|---|---|---|
| 손의현 | [sony-string](https://github.com/sony-string) | 사용자 웹(메인·가이드 페이지·작품 목록), 같이보기 실시간 채팅·도배 방지·신고·클린챗·차단, 가이드 챗봇, 어드민 검수 화면 |
| 김영표 | [meowingwhitey](https://github.com/meowingwhitey) | 같이보기 재생 싱크·크롬 확장, 같이보기 작품·회차 수집, 로그인·회원가입·인증, 시계 봇, 회차 추론 챗봇, 닉네임 AI 판정 |
| 김민우 | [MyRealChoco](https://github.com/MyRealChoco) | AI 가이드 생성 파이프라인, 같이보기 방 생성·입장 권한·실시간 접속, 어드민 작품 대시보드·블록 검수·잡 실행, 자체 이용 통계 |

## 공개용으로 뺀 것

운영 중인 서비스를 보호하려고 아래 내용은 빼거나 자리표시자로 바꿨습니다. 가린 자리에는 `[비공개]` 표시를 남겼습니다.

- **LLM 프롬프트 본문**: 파일·함수 구조는 그대로 두고 본문만 안내 문구로 바꿨습니다.
- **어뷰징에 쓰일 수 있는 운영 값**: 레이트리밋, 도배·모더레이션 임계값, 금칙어 목록. 로직은 남기고 값만 가렸습니다. 설계 문서에 적힌 같은 값도 가렸습니다.
- **OTT 플랫폼 내부 접근 구현**: 플랫폼별 수집기와 플레이어 어댑터. 공통 인터페이스와 싱크 엔진은 남겼습니다.
- **외부 자막 원천 접근 구현**: 자막을 받아 오는 어댑터와 HTTP 페처. 자막 단계의 구조와 원문을 저장하지 않는 설계는 남겼습니다.
- **저작권이 있는 원문**: 자막·줄거리·위키 발췌가 든 평가셋과 테스트 데이터, 캐릭터 이미지.
- **운영 보안 정보**: 시크릿, 클라우드 식별자, 내부 주소, 배포 워크플로, 인프라 코드(Terraform). 인프라는 문서만 남겼습니다.
- **일부 운영 기능**, 그리고 사내 도구(Slack·Notion·Figma 등)로 가는 링크.

## 라이선스

라이선스를 부여하지 않습니다. 열람 목적의 공개이며, 코드와 문서의 저작권은 팀에 있습니다(All rights reserved).
