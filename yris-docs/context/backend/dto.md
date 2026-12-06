# Backend DTO 규약

> **SSOT**: 이 문서는 [backend-module.md](./backend-module.md)가 정한 구조 규범(DTO의 패키지 소유·entity 노출 금지·의존 규칙)을 **제외한** DTO 세부 — **선언 형식·명명·변환 위치·검증 배치** — 의 정본이다. backend 레포 `CLAUDE.md`에는 요약과 이 문서 링크만 둔다.

**스코프 경계** — 아래는 여기서 재서술하지 않는다:

| 주제 | 소관 |
|---|---|
| 구조 표준(패키지 구성·레이어 규칙·ArchUnit 룰)·DB-per-service | [backend-module.md](./backend-module.md) |
| BE↔FE API 계약(OpenAPI 정본·코드젠) · 검증 제약의 OpenAPI 스키마 표현 | backend-module §5 · [api.md](./api.md) |
| 일반 코딩 규칙 | [conventions.md](./conventions.md) — 단 DTO의 선언 형식·명명·검증 배치는 이 문서 소관 |
| git·커밋·SDD 워크플로 | [../conventions.md](../conventions.md) |
| 도메인 간·레이어 간 계약(`dto.interdomain` — `…Command`/`…Query`/`…Result` record) | [backend-module.md](./backend-module.md) §3 — 웹 API DTO와 별개 하위 레이어(룰 5·6) |

## 전제 (비규범 요약 — 정본: [backend-module.md](./backend-module.md) §3·§5)

- 요청/응답 DTO(전송 객체)는 **각 도메인 `dto.api` 패키지**(`external`·`internal`) 소유. `@Entity`는 controller·dto(api·interdomain 전체)에 노출 금지(ArchUnit 룰 3) — **웹 경계**를 넘는 것은 `dto.api`, **도메인·레이어 경계**를 넘는 것은 `dto.interdomain`의 `…Command`/`…Query`/`…Result` record뿐이다 (D-16).
- entity↔도메인 매핑 계층은 없다 — `@Entity` = 도메인 모델(DIP 없음). **DTO 변환이 유일한 변환 지점**이다.

## 확정 — 변환 코드의 위치

- 변환은 두 지점으로 나뉜다: **`dto.api↔dto.interdomain`은 `controller`**(external·internal 각 컨트롤러가 Request를 Command/Query로, Result를 Response로), **`dto.interdomain↔entity`는 `service`**. **service는 `dto.api`를 참조하지 않는다** — 그래서 external·internal·타 도메인 호출이 같은 service 메서드를 재사용한다(D-16 의존 방향·룰 1). OSIV off(AD-4)로 응답 데이터를 트랜잭션 안에서 완전 로딩하는 지점(service)과 `interdomain↔entity` 변환 지점이 일치한다.
- ~~**서비스 간 전송 계약** 스키마는 각 도메인 `dto.api.internal` 패키지 소유 — 형식·변환 위치는 admin→api 이동 방식 확정에 종속~~ → **admin→api 경로는 불요(2026-07-15, D-37)**: 어드민이 논리 DB에 직접 접근하므로 admin→api 콘텐츠 이동용 전송 계약 DTO가 없다. (타 MSA HTTP 경계용 `dto.api.internal` 구조 자리는 backend-module §3 룰 7·8로 유지 — 1차 미사용.) DTO 카테고리는 여전히 **웹 경계(`dto.api`)와 도메인 경계(`dto.interdomain`)** 둘뿐이다.

> ⚠️ 물리 현실: 레포 세분화(D-14)는 **물리 분리까지 완료** — 현 코드는 레포별 단일 Gradle 프로젝트(단일 모듈 표준과 정합, 도메인 패키지 스캐폴딩 미착수). 경로 인용은 레포 폴더명 기준(`yris-core-api/...`). → [../architecture.md](../architecture.md) 드리프트 절

## 확정 — 선언·명명·검증 배치

- **DTO는 Java record로 선언** — 불변 + 보일러플레이트 제거, 전송 객체 성격과 부합(Java 25 표준 관행). 필드 많으면 중첩 record로 분해.
- **패키지 경로와 클래스명 suffix를 함께 쓴다** — `dto.api` 아래에서 **어느 클라이언트용 API인지**(`external` 외부 클라이언트 / `internal` 타 MSA)와 **요청인지 응답인지**를 패키지로 나누고(`api/external/request` 등), 클래스명 suffix `…Request`/`…Response`로 방향·역할을 이름에서도 드러낸다(예: `CreateGuideRequest`, `GuideDetailResponse`; 내부 API는 `…InternalRequest`/`…InternalResponse`). 패키지가 대상·방향을 가르고 이름이 방향을 재확인하므로 import 없이도 식별된다. ※ 도메인 간 계약(`dto.interdomain`)의 suffix는 `…Command`/`…Query`/`…Result`로 구분(backend-module §3 룰 6).
- **Bean Validation은 웹 경계(Request DTO)까지만** — 형식 검증(`@NotBlank`·`@Size` 등)은 Request DTO에서 `@Valid`로, 도메인 불변식은 entity·service가 스스로 강제. entity에 깔면 검증이 persist 직전으로 밀려 400이 500으로 샘.

## 제안 (팀 미합의 — 채택 시 본문 승격)

현재 없음.

확정 흐름 — **동적 API(progress·auth·admin 등) 한정**. 가이드 서빙은 회차별 정적 페이지(D-17)라 대상 아님:

```
FE 요청 ─▶ controller.external ──(Request→Command/Query)──▶ service ──▶ repository · entity
FE 응답 ◀── controller.external ◀──(Result→Response)─────── service     (service: interdomain ↔ entity · @Transactional)
```

## 미결 🔴

- ~~🔴 **서비스 간 전송 계약 형식**(admin→api 이동 방식)~~ → **소멸(2026-07-15) — D-37 참조.** 어드민이 필요한 논리 DB를 직접 읽고 쓰므로 admin→api 콘텐츠 이동용 전송 계약이 필요 없다(착수 금지 게이트 해제). 타 MSA HTTP용 `dto.api.internal` 구조 자리(경계 `controller.internal`, 룰 7·8)는 그대로이나 1차엔 이를 쓰는 구체 호출이 없다. 남은 미결은 계약 형식이 아니라 **어드민의 크로스 DB 접근 수단·트랜잭션 경계**다([backend-module.md](./backend-module.md) 미결 #1).
- 🔴 **게이팅 관련 ArchUnit 룰** — 구조 룰 8종(entity 노출 금지 포함)은 확정(backend-module §3), 게이팅 관련 룰만 미정 — 확정 시 이 문서는 링크만 갱신한다. → [../decisions.md](../decisions.md) 미해결 목록
