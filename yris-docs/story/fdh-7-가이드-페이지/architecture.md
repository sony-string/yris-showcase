# Architecture: 가이드 페이지

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-FDH-7 |
| 목적 | 게시된 (작품·경계 N·언어·블록) 완성 뷰를 키 조회해 렌더하는 스포일러-세이프 가이드 화면의 구조·계약·데이터 모델을 확정한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-7 (`prd.md`, Approved) |
| 후행 문서 | SPEC-FDH-7-serving · SPEC-FDH-7-guide-shell · SPEC-FDH-7-block-registry · SPEC-FDH-7-character-graph · SPEC-FDH-7-progress-declaration (§11) |
| 상태 | Review |
| 최종 수정일 | 2026-10-11 |

> **합동 문서**: 이 ARCH는 JIRA FDH-37이 지정한 대로 **ARCH-FDH-9와 합동**이다 — `decisions.md D-19`가 "물리 테이블 설계는 FDH-7 ARCH 합동 확정"으로 남긴 미결을 §4.1이 닫고, `ARCH-FDH-9 §4.4`의 논리 계약(4튜플·payload 무변환 복사·400KB·published만 존재)은 소비만 하고 재서술하지 않는다.
>
> 참조 표기: 전역 결정은 완전 수식 `decisions.md D-n` · `C-n` = `constraints.md` · `SD-n` = 이 스토리 `decision.md`(스테이징) · **`LD-n` = 이 문서 고유 로컬 결정**(구 D-48 → `conventions.md` 결정 식별자 체계) · `P1~P12`·`§6.x` = `ai/ai-pipeline.md` · `FR-n`/`US-n` = PRD-FDH-7.
>
> 🔬 **코드 실측 기준 = `yris-core-web`·`yris-core-api`의 `origin/develop`**(2026-07-28 실측). 두 레포는 템플릿 원본이 아니다 — FDH-97·98·99·103·104·105·109가 이미 머지돼 Astryx·i18n·인증·큐레이션·읽음 이력이 동작한다. 이 문서 초판이 "코드 레포가 비어 있다"는 잘못된 관측 위에 §3·§5·§11을 세웠고, **2026-07-28 실측 정정 패스**에서 아래를 고쳤다(각 지점에 `[실측]` 표기): Astryx 설치 완료 · `api-client.ts`(인증 fetch 래퍼) 실재 · `season`·`episode` 스키마 실재(V3) · `anime.title`이 병기 컬럼이 아니라 번역 포인터 · 진행도 선언 API 구현 완료.
>
> 📐 **상류 대조 정정(2026-07-28, 2차)** — 이 문서를 최신 `origin/main`(`63266a0`) 위로 옮기면서 근거 문서 5건이 그 사이 바뀐 것을 확인해 정정했다: **`data-model.md` §2.2가 `episode`를 이미 🟢 확정**(컬럼명 `episode_number` · `title_translation_id` · `anime_id` — §4.2가 전역을 따르고 실물 rename은 `serving` 몫) · **`constraints.md` C-6 신설**(TMDB 표기 의무 — 열린 사항에 TODO) · **`design-system.md` 토큰 값 정본 = Figma로 역전**(§3) · `decisions.md` **D-71**(`DEFERRABLE` 재정렬 선례를 §4.2가 차용) · `decision.md` 갱신 제안 대상 정정(§5 #4 → §2.2 + §5 #8).
>
> 🔁 **2026-07-29 `serving` SPEC 리뷰 역반영 3건** — ① `season`·`episode` `publish_status`를 정렬 마이그레이션에 포함하고 404를 **체인 AND**로(초판의 "조회 경로가 안 쓴다"는 틀렸다 — §4.2 주) · ② **완결 여부 1차 미노출**로 범위 축소(§5.1·§7 · PRD 역류 R-7) · ③ 응답 회차 필드를 **`seasonNumber`·`episodeNumber`**로 컬럼명과 정렬(§5.1).
>
> 🖼 **2026-07-30 Figma 정합 검사 반영** — 시안(node 607-2) 전수 대조 후 사용자 확정 4건: ① 응답에 **`anime.genreCode`(nullable) 추가**(SD-12 — §4.2·§5.1) ② **비로그인 안내 배너** 채택(`guide-shell` SPEC — 문구는 SPEC 비정의) ③ **관계도 전체화면 = 비-데스크톱 뷰포트만**(`character-graph` SPEC — 1440 인라인 정본·768 착수 실측) ④ **`prev`/`next`에 `title`(nullable) 추가**(페이저 회차 제목 표시 — §5.1). 검사 결과 상세·시안 정정 목록 = 열린 사항 [Figma 정합].
>
> 🔗 **2026-08-17 `ARCH-FDH-145`(블록 노출 설정) 역반영 4건** — 그 스토리가 `yris_core`에 블록 노출 구성을 들이면서 이 문서 4곳이 더 이상 참이 아니게 됐다. 사용자 택일로 **FDH-145 작업이 이 문서를 직접 수정**했다: ① §4.4 불변식 4 — `blocks[]`의 지시 대상을 진짜 노출 구성으로 바꾸고 빈 배열 사유를 2종으로 ② §4.1 접근 패턴 표 · §5.1 응답 스키마 — `blocks[]` **순서 규약 신설**(적용 구성의 `display_order` 오름차순, 정렬·필터는 서빙이 한다. **FE 계약·Zod 스키마는 무변경**) ③ LD-7 — ArchUnit 룰 문면을 「**게이팅 판정에 기반한** 필터 금지」로 좁힘(노출 구성 필터는 허용) ④ LD-10 — PG 호출 1회 → 2회. **이 문서의 상태(Review)는 바뀌지 않았다.**
>
> ⚠️ **선행 PRD 역류 6건 대기(§7)** — PRD-FDH-7이 2026-07-21·22에 확정된 `decisions.md D-31`·`D-40`을 반영하지 않아 이 ARCH와 어긋난다. 3b 택일로 방향은 정해졌고(LD-1·LD-8·LD-9), **PRD 문면 개정은 §7 "선행 PRD 역류 제안"의 승인 대상**이다.

---

## 1. 개요 & 설계 원칙 (Overview & Principles)

가이드 페이지는 **읽기 전용 조회 화면 + 진행도 선언 쓰기 1개**다. 사용자가 고른 경계 N에 대해 게시된 완성 뷰를 **키 조회 1회**로 받아 렌더하며, 조회 시점에 게이팅 판정·LLM·fold 계산이 전혀 없다(`decisions.md D-17`·`D-20`). core-api는 `yris_core` 원본(작품 축)과 DynamoDB 게시본(블록 view) 두 스토어를 읽어 **FE에 한 응답으로 합쳐 내리고**, FE는 블록 타입→렌더러 레지스트리로 그 작품 구성 블록만 그린다. FDH-7이 소유하는 유일한 쓰기는 `decisions.md D-31`이 이 화면에 배정한 **"여기까지 봤어요!" 진행도 선언**이며, 그 API·저장은 FDH-28 소유다(FDH-7은 계약 소비).

**핵심 원칙** (이 ARCH 고유분 — 전역 원칙은 재서술하지 않음)

- **게이팅은 이미 키에 내재한다 — 서빙에 판정 로직을 두지 않는다**: `decisions.md D-17`이 게이팅을 생성·게시 시점으로 옮겼으므로 서빙 코드에 회차 비교·필터 분기가 **존재하지 않는 것**이 정상이다. 게이팅 강제 지점은 "어떤 키가 payload에 들어갔나"이고, 서빙은 그 키를 고를 뿐이다(LD-7).
- **경계 N은 사용자가 고르는 값이지 진행도가 씌우는 상한이 아니다**: 게이팅 불변식은 "고른 N 초과 정보 0"이며, N 자체를 진행도 이하로 제한하지 않는다 — `decisions.md D-40`이 두 축의 대소 제약을 명시적으로 없앴고(`최근 조회 > 진행도` 정상), `decisions.md D-18`·`backend/api.md`가 "게이팅은 인증이 아니라 게시 시점 정적 페이지가 담당"으로 못 박았다(LD-1).
- **진입 계약은 FDH-7이 소유하고 공개한다 — 호출자에 의존하지 않는다**: 가이드 URL 스킴이 인바운드 계약이고, FDH-26 카드·이어보기·회차 선택 모달·FDH-27 목록·검색이 전부 **그 URL로 navigate할 뿐**이다. FDH-7은 어느 호출자도 import하지 않는다(LD-2·LD-3).
- **원본은 있어야 할 곳에 하나만**: 작품 메타(제목·커버·총 화수·완결 여부·회차 제목)는 `yris_core` 원본에서 읽고, DynamoDB에서는 **거기에만 있는 값**(게시 상한 회차·블록 view)만 읽는다(`decisions.md D-37` 3항 — 사본·미러 금지, LD-10).
- **부분 실패는 데이터 부재만 격리한다**: 블록이 반려·격리로 없는 것(SD-5)과 전송 실패는 다르다 — 전자는 조용히 숨기고, 후자는 페이지 단위로 다룬다(LD-1). 블록 단위 재시도 채널은 두지 않는다.

## 2. 기술 제약 & 목표 (Technical Constraints & Goals)

| 항목 | 값 |
|---|---|
| 성능 목표 | **서빙 API p95 < 300ms** · **CLS ≤ 0.1** — 전역 정본 인용(`architecture.md` 인프라 절 · 상세 `story/FDH-26/architecture.md` §2). **LCP는 1차 하드 목표가 아니다**(2026-07-23 사용자 결정으로 해제 — 값 재서술 금지). 계측 지점·수단은 `[범위 밖 — 인프라(FDH-10)]`(Datadog — `infrastructure.md`) |
| 제약 | C-1 스포일러 게이팅(노출 예외 = 총 화수·완결 여부·회차 제목 — `decisions.md D-22`) · C-2 이미지 저작권(SD-3 폴백) · `decisions.md D-17`·`D-20`(조회 경로에 게이팅·LLM·fold 없음) · `decisions.md D-19`(DynamoDB에 published만 · 쓰기 권한 없음) · `decisions.md D-37` 3항(사본·미러 금지) · `decisions.md D-31`(진행도 갱신 경로 단일) · `decisions.md D-40`(두 축 독립·대소 제약 없음) · **반응형 CSS 경계 = Tailwind 4 기본**(`story/FDH-26/architecture.md` §3 확정 인용 — 시안 폭 375·768·1440은 디자인 타깃이지 경계가 아니다) |
| 규모 | 1차 **6~7작품**(FDH-10 DoD "6개 이상" · 검수 후보 7 — `story/FDH-9/architecture.md` §2와 FDH-32 개정) · 작품당 게시 뷰 ≈ 회차 × 2언어 × 선택 블록(주술회전급 ≈ 470뷰) · **1차 무트래픽**(`story/FDH-26/architecture.md` §2) · 한 화면이 읽는 뷰 아이템 = 그 작품 구성 블록 수(통상 ~5, 상한 10 — `domain.md` §2) |
| 처리 모드 | **온라인 동기 조회** — 배치·비동기 없음. 쓰기는 진행도 선언 1건(FDH-28 소유 API 소비) + 최근 조회 부수효과 기록(FDH-28 소유 내부 훅) |
| 비용 목표 | N/A — AI 서브시스템이 아니다. 조회당 LLM 비용 0이 구조적으로 보장된다(`decisions.md D-20`) |

## 3. 시스템 구조 & 컴포넌트 (Architecture & Components)

### Frontend (`yris-core-web`)

스택은 전역 확정 사실이라 재논쟁하지 않는다 — Vite 8 · React 19 · TS 6 · TanStack Router(파일 기반)·Query · Zustand · Zod 4 · MSW · Tailwind 4 (`frontend/conventions.md`). 렌더는 **CSR SPA + 정적 자산·CDN**이고 SSR 런타임을 두지 않는다(LD-6).

**[실측 — `origin/develop`]** 이 스토리가 올라탈 기반은 이미 서 있다: **Astryx 설치 완료**(`@astryxdesign/core`·`theme-neutral`·`@astryxdesign/cli`·`@stylexjs/stylex`) · **인증 fetch 래퍼 `src/lib/api-client.ts` 실재**(세션 배선 `boot-session.ts`·`session.ts` 포함) · i18n 배선(`lib/i18n.ts`) · 공통 셸(`routes/__root.tsx`)과 헤더·푸터·계정 영역·언어 선택란 · 큐레이션 메인(`routes/index.tsx`) · `routes/search.tsx`. 즉 **§11의 선행 슬라이스 대부분이 이미 충족**이고, 이 스토리는 새 라우트 2개와 블록 렌더러를 얹는다.

**라우트 트리** — 파일 = URL(`frontend/conventions.md` §7). 공통 셸(`__root.tsx`)은 FDH-26 소유이고 이 스토리는 그 아래에 붙는다.

| 파일 | URL | 책임 | FR |
|---|---|---|---|
| `routes/anime.$animeId.guide.tsx` | `/anime/{animeId}/guide` | **착지 리다이렉트 전용** — 최근 조회 → 진행도 → 1화 순으로 착지 회차를 판정해 정규 URL로 `redirect`한다(LD-9). 자체 렌더 없음 | FR-1·2 |
| `routes/anime.$animeId.guide.$season.$episode.tsx` | `/anime/{animeId}/guide/{season}/{episode}` | 가이드 본체 — 헤더·블록 목차·블록 컨테이너·페이저·챗봇 목업·선언 버튼 조립 | FR-3~10·12·14 |

- **URL 스킴이 이 스토리의 인바운드 계약**이다(LD-2) — FDH-26 큐레이션 카드·이어보기·회차 선택 모달, FDH-27 목록·검색이 전부 이 URL로 `navigate`한다. FDH-7은 그들 중 어느 것도 import하지 않는다.
- **회차 미지정 경로가 별도 라우트인 이유**: 착지 판정이 서버 상태(FDH-28 `reading-history`) 또는 로컬 어댑터를 읽어야 해서 렌더 전에 끝나야 하고, 판정 결과를 URL에 반영해야 공유·새로고침이 성립한다. 판정은 `beforeLoad`에서 하고 `throw redirect()`로 끝낸다.

**컴포넌트 구조** (`frontend/conventions.md` §2 승격 규칙 — 처음엔 라우트 파일 근처, 두 번째 사용처에서 `components/` 승격)

```
routes/anime.$animeId.guide.$season.$episode.tsx   페이지 — 조립만(§4 규칙: 페이지는 조합만)
├─ GuideHeader              제목·커버·총 화수·완결·회차 제목 + 회차 변경 트리거
├─ BlockTableOfContents     블록 목차(탭·앵커) — Figma "TOC · 상단 탭"
├─ BlockContainer           응답 blocks 순회 → 레지스트리 조회 → 렌더 (LD-4)
│  └─ blocks/               표준 10종 렌더러 + FillerBadge 오버레이
├─ EpisodePager             이전/다음 회차 · 회차 축 네비
├─ ProgressDeclareButton    "여기까지 봤어요!" (LD-8 · FDH-28 계약 소비)
└─ ChatbotEntryMock         "준비 중" 목업 (decisions.md D-01)
```

- **UI 기반 = Astryx 1순위**(`frontend/design-system.md` §1·§4) — 자체 공용 컴포넌트는 Astryx에 없는 것만. **[실측] Astryx는 이미 설치돼 있다**(FDH-97 머지 완료) — 이 스토리의 선행 게이트가 아니다.
- **토큰: 이름은 Astryx, 값의 정본은 Figma**(2026-07-28 전역 역전 — `frontend/design-system.md` §2·§8). 종전 "Figma가 Astryx를 따라온다"가 폐기됐다. 이 화면도 **시안 값을 그대로 쓰고** 코드가 따라간다. 구현 지점은 `yris-core-web/src/styles.css`의 `astryx-theme` 레이어 `:root` 오버라이드이며, 시안 고유 브랜드 색은 `--color-brand-*`로 정의돼 있다. **raw hex 금지는 그대로**다(값이 Figma에서 오는 것과 하드코딩은 별개).
  - ⚠️ **`@astryxdesign/theme-neutral/theme.css`를 import하지 않는다** — `@scope ([data-astryx-theme="neutral"])`로 스코프돼 `<Theme>` 프로바이더 없이는 한 줄도 적용되지 않고, 이 앱은 프로바이더 없이 CSS만 쓴다(전역 실측으로 확인해 걷어낸 상태). 이 스토리가 되살리지 않는다.
  - **폰트는 값 정본 규칙의 명문 예외** — 시안의 `Noto Sans KR`이 아니라 팀 합의 **경기천년제목체**를 쓴다(`design-system.md` §6).
- **회차 변경 트리거는 FDH-26 회차 선택 모달을 재사용한다**(LD-3) — `ARCH-FDH-26` 열린사항(2026-07-23 택일)이 1차 잠정 소유를 FDH-26으로 확정했고 `SPEC-FDH-26-episode-dialog`(FDH-100)가 모달과 회차 목록 조회 계약을 진다. 모달의 선택 결과는 **가이드 URL로의 `navigate` 하나**이므로 결합면이 URL 한 줄이다.
- **블록 렌더러 레지스트리**는 `Record<BlockType, Renderer>` 상수 맵이고, 응답 블록을 순회하며 맵을 조회해 hit만 렌더한다. **miss는 조용히 스킵하되 관측 이벤트를 발행**한다(LD-4).
- 반응형(→NFR-1): CSS 경계 = Tailwind 4 기본(`sm` 640 · `md` 768 · `lg` 1024 · `xl` 1280). PRD 3뷰포트 매핑 = 모바일 base(<768) · 태블릿 `md` · 데스크톱 `lg`. `story/FDH-26/architecture.md` §3의 확정을 그대로 인용하며 이 ARCH가 재정의하지 않는다.

**상태 분리**(`frontend/conventions.md` §6·§8)

- 서버 데이터는 전부 TanStack Query. 쿼리 키 = **`['guide', lang, animeId, season, episode]`** — `lang`이 첫 가변 세그먼트라는 전역 규칙(구 D-45 4항, `frontend/conventions.md` §6)을 따른다.
- 라우트 `loader`가 `ensureQueryData`로 프리페치하고 컴포넌트는 `useSuspenseQuery`로 읽는다(현 코드 박제 패턴). **프리페치 단위 = 가이드 조회 1개**(LD-1 — 계약이 하나라 loader 합성 문제가 없다).
- Zustand에는 서버 데이터를 두지 않는다. 관계도 전체화면 열림 상태 같은 UI 상태만 지역 `useState`.

### Backend (`yris-core-api`)

`decisions.md D-16` 공통 구조(단일 모듈 + 도메인 패키지별 3레이어 + ArchUnit 룰)를 따르고, 이 기능은 **`guide` 도메인 패키지 하나**를 신설한다.

```
com.yris.core.guide
├─ controller/   GuideController — GET /v1/anime/{animeId}/guide
├─ service/      GuideService — 착지 아님(FE 몫) · 회차 해석 · 두 스토어 조회 합성
│                EpisodeAxisResolver — (season_number, episode_number) ↔ absolute_number 변환 단일 격리 (LD-5)
├─ repository/   AnimeAxisRepository(JPA — yris_core 읽기 전용)
│                PublishedGuideRepository(DynamoDB SDK — GetItem/Query)
└─ dto/          GuideResponse · BlockView(payload 무변환 통과)
```

- **읽기 전용 도메인이다** — `guide` 패키지는 `yris_core`에 쓰지 않고 DynamoDB에도 쓰지 않는다(`decisions.md D-19` — 게시 승격이 유일한 서빙-쓰기이고 그 소유는 admin-api). 진행도 선언 쓰기는 FDH-28의 `progress` 패키지 소유다.
- **최근 조회 부수효과**는 `ARCH-FDH-28 §5 "내부 훅"` 계약대로 이 서비스가 호출한다 — 조회가 200으로 끝나는 시점에 `progress` 서비스를 interdomain 호출(`decisions.md D-16` 룰 ⑤)하며 **best-effort**(기록 실패가 조회 응답을 실패시키지 않는다).
- **DynamoDB 접근은 이 패키지가 core-api 최초 도입분**이다 — SDK 의존·클라이언트 설정·자격 증명(읽기 전용 IAM)이 `serving` 슬라이스의 산출물이다(§11).
- **[실측 — `origin/develop`]** core-api는 템플릿 원본이 아니다. `com.yris.core` 아래 **`auth`·`curation`·`policy`·`progress`·`users` 도메인 패키지가 실재**하고, Flyway는 `V1__curation_schema` · `V2__create_users_and_policy_tables` · `V3__create_episode_axis_tables_temporary` · `V4__create_reading_history_tables`까지 와 있다. `src/integrationTest` 소스셋·Testcontainers 티어도 동작한다. **`guide` 패키지만 없다** — 가이드 서빙이 미착수라는 이 문서의 전제는 실측과 맞다.
- 스택은 `decisions.md D-08` 확정 그대로(Spring Boot · PostgreSQL · Flyway 단일 `db/migration` · 테스트는 Testcontainers PostgreSQL 단일 엔진). 이 스토리가 얹는 마이그레이션은 **`episode` 축의 잔여 컬럼분**이다(§4.2 — 기존 V3에 대한 ALTER).

### AI · 파이프라인

**해당 없음** — 이 기능은 AI를 호출하지 않는다(`decisions.md D-03`·`D-20`). 생성·검증·물질화는 FDH-9 소유이고 FDH-7은 그 산출물인 게시 완성 뷰를 **소비만** 한다. 조회 경로에 LLM·fold가 없다는 것이 §2 비용 목표 N/A의 근거다.

### 다이어그램

```mermaid
graph TD
  subgraph WEB["yris-core-web (FDH-7 소유분)"]
    RT["라우트 /anime/:id/guide/:s/:e"]
    HD["GuideHeader"]
    REG["BlockContainer + 렌더러 레지스트리"]
    CG["CharacterGraph"]
    PB["ProgressDeclareButton"]
  end

  subgraph EXT["외부 진입 (FDH-7을 부르는 쪽)"]
    M26["FDH-26 카드·이어보기·회차 선택 모달"]
    M27["FDH-27 목록·검색"]
  end

  subgraph API["yris-core-api"]
    GC["guide 도메인 — 조회 합성"]
    AX["EpisodeAxisResolver"]
    PG28["progress 도메인 (FDH-28 소유)"]
  end

  subgraph STORE["스토어"]
    PGDB["yris_core — anime · season · episode"]
    DDB["DynamoDB 게시본 — published 뷰 + 작품 메타"]
  end

  CDN["CloudFront — 커버·캐릭터 이미지 (공개 비서명)"]

  M26 -->|navigate URL| RT
  M27 -->|navigate URL| RT
  RT --> GC
  GC --> AX --> PGDB
  GC -->|Query PK=anime#lang#N| DDB
  GC -->|GetItem 작품 메타| DDB
  GC -.->|best-effort 부수효과| PG28
  GC --> HD
  GC --> REG --> CG
  PB -->|PUT progress| PG28
  HD --> CDN
  CG --> CDN
```

> admin-api에서 DynamoDB로 가는 게시 승격 간선은 이 문서 범위 밖이다(`ARCH-FDH-9 §5`). core-api에는 DynamoDB **읽기 권한만** 있다.

## 4. 데이터 모델 (Data Model)

> 이 스토리는 **새 저장소를 만들지 않는다** — `yris_core` 작품 축(어드민 쓰기·core 읽기, `decisions.md D-37` 3·4항)과 DynamoDB 게시본(admin-api 쓰기·core 읽기, `decisions.md D-19`)을 소비한다. 아래는 그 두 스토어 중 **이 화면이 읽는 부분과 이 ARCH가 확정하는 부분**이다.

### 4.1 DynamoDB 게시본 — 물리 키 확정 (LD-11 · `decisions.md D-19` 🔴 해소)

논리 계약(식별자 4튜플 · `payload` 무변환 복사 · 400KB 한도 · published만 존재 · 진단 필드 부재)은 `ARCH-FDH-9 §4.4`가 정본이며 재서술하지 않는다. 이 절은 **물리 키·아이템 표현**만 확정한다.

**단일 테이블 · 아이템 2종**

| 아이템 | PK | SK | 속성 |
|---|---|---|---|
| **뷰 아이템** | `{animeId}#{lang}#{N}` | `{blockType}` | `payload`(Map — 스테이징 `materialized_view.payload` 무변환 복사) · `contentVersion`(입력 해시) · `publishedAt` |
| **작품 메타 아이템** | `{animeId}#meta` | `meta` | `publishedCeiling`(게시 상한 통산 회차 — "여기까지 준비됨") |

- `N` = **통산화 절대 회차**(`ARCH-FDH-9 §4.4` "값 정규화: 통산화 N"). 표시·비교용 (시즌, 시즌 내 회차) 튜플과의 변환은 LD-5가 단일 지점에 격리한다.
- `lang` ∈ `en|ko`(`decisions.md D-26`) · `blockType` = 표준 10종 enum(`domain.md` §2) · `animeId`에 키 구분자 `#` 금지(`ARCH-FDH-9 §4.4` 정규화 조건).
- **접근 패턴 4종이 이 키로 전부 커버된다**:

  | 패턴 | 연산 | 비고 |
  |---|---|---|
  | 한 회차 가이드 로드 | `Query(PK = {animeId}#{lang}#{N})` | 그 경계의 게시 블록 전부 = 1콜. **응답에 실리는 것은 그중 노출 구성에 있는 것뿐이고 순서도 구성이 정한다** — 정렬·필터는 서빙이 하고 키 설계는 무관하다(`ARCH-FDH-145 §6 D-3`, 2026-08-17 추가) |
  | 게시 상한 확인 | `GetItem(PK = {animeId}#meta, SK = meta)` | "준비 중" 판정의 근거 |
  | 여러 작품의 게시 상한 | `BatchGetItem(PK = {animeId}#meta, SK = meta)` — 작품 수만큼의 키를 1콜로 | 작품 목록 카드의 「가이드 준비 중」 판정(`ARCH-FDH-27 §6 LD-12` — 게시 상한 회차 이내에 공개된 회차가 있는가). 아이템이 없으면 게시 이력이 없는 작품이다 |
  | 단일 블록 재조회 | `GetItem(PK, SK = {blockType})` | 1차엔 소비처 없음(LD-1) — 키가 열어둘 뿐 |

- **GSI 불요** — 어드민 조회는 전부 스테이징(`yris_guide_gen` contract 뷰) 소관이라 게시본에 2차 인덱스 요구가 없다(`ARCH-FDH-9 §5`).
- **soft-hide의 아이템 표현 = 아이템 제거** — `decisions.md D-19`의 "DynamoDB엔 published만 존재" 불변식을 상태 컬럼 없이 유지한다. 서빙 전파 메커니즘은 별도로 두지 않는다(LD-11).
- **파티션 크기**: 한 파티션 = 한 (작품, 언어, 회차)의 블록들 ≤ 10 × 400KB = 4MB. 작품 길이와 무관해 초장편에서도 커지지 않는다(`ai-pipeline.md` §6.6 초장편 수용 설계와 정합).

### 4.2 `yris_core` 작품 축 — 읽기 소비 + `episode` 형태 확정 (LD-5)

쓰기 소유는 어드민이다(`decisions.md D-37` 3·4항 — 온보딩 시 직접 INSERT·PK 채번). core-api는 읽기만 한다. 규약은 `story/FDH-26/architecture.md` §4 프리앰블을 따른다(PostgreSQL · snake_case · PK = `id bigint GENERATED BY DEFAULT AS IDENTITY` · 서비스 내부 FK는 물리).

**[실측 — `origin/develop`] 세 테이블 모두 이미 실재한다.** `anime`은 `V1__curation_schema.sql`(FDH-99), `season`·`episode`는 `V3__create_episode_axis_tables_temporary.sql`(FDH-104)이 세웠다. 이 스토리는 **신규 테이블을 만들지 않고 `episode`에 컬럼만 얹는다.**

| 테이블 | 이 화면이 읽는 컬럼 | 실측 상태 |
|---|---|---|
| `anime` | `id` · **`title_translation_id`**(→ `translation.ko_text`/`en_text` 조인) · `cover_asset_key` · `total_episodes` · `genre_code`(TEXT NULL — SD-12 장르 chip 원천) · `publish_status`(`opened`\|`closed`) | V1 실재(`genre_code` 포함). **이 스토리 신규 컬럼 없음.** 제목이 병기 컬럼이 아니라 **번역 포인터**다(2026-07-24 스키마 리뷰) — `decisions.md D-43`의 "소싱 텍스트 = 병기 컬럼" 분류와 실물이 어긋나며, **LD-14가 실물(포인터) 쪽으로 확정**했다 |
| `season` | `id` · `anime_id` · `season_number` | V3 실재(컬럼명은 `number`) — **rename 대상** |
| `episode` | `id` · `season_id` · `episode_number` · `title_translation_id` + **신설 `absolute_number`** | V3 실재(`id`+`season_id`+`number`만). 제목·`anime_id`는 **전역이 이미 🟢 확정**했고 실물이 안 따라온 상태다. **이 ARCH가 얹는 순수 신규분은 `absolute_number` 하나**(LD-5·LD-11) |

**⚠️ 이 표는 세 출처가 어긋나는 지점이다** — 전역 `data-model.md` §2.2가 2026-07-26에 `episode`를 🟢 확정으로 올렸는데, 실물 `V3` DDL은 그 이전 형태이고 이 ARCH 초판은 실물만 보고 썼다. 정리:

| 컬럼 | 전역 `data-model.md` 🟢 | 실물 `V3` | 이 ARCH의 처리 |
|---|---|---|---|
| 시즌 내 회차 | `episode_number` | `number` | **전역 따름** — 실물 rename이 `serving` 슬라이스 몫 |
| 시즌 번호 | `season_number` | `number` | **전역 따름** — 동상 |
| 회차 제목 | `title_translation_id` | 없음 | **전역 따름**(LD-14가 같은 결론에 독립 도달) |
| `anime_id` | 있음 | 없음 | **전역 따름** — ADD COLUMN |
| `publish_status`(season·episode) | `opened`\|`closed` 계층 | 없음 | **정렬 ①에 포함** — 404 체인 AND의 입력(아래 주) |
| `absolute_number` | **없음** | 없음 | **이 ARCH가 신설 + 전역 변경 제안**(`decision.md`) |

> **`publish_status`는 게시본 존재와 다른 축이다 — 둘 다 필요하고 AND로 걸린다**(2026-07-29 `serving` SPEC 확인 결과. 초판은 "조회 경로가 쓰지 않는다"로 적었으나 틀렸다).
> `publish_status`(anime·season·episode 공통)는 **어드민 노출 제어**이고 DynamoDB 게시본 존재는 **콘텐츠 준비 상태**다. `data-model.md`의 게시 상태 계층이
> *"상위 anime > season > episode 우선·비재귀 — 실효 노출은 **앱이 체인 AND 계산**"*을 🟢로 확정했고, 사용자 서빙에서 그 앱이 `guide` 도메인이다.
> 따라서 404 판정은 **세 값을 각각 보는 체인 AND**이며(비재귀라 상위 closed가 하위 값을 바꾸지 않는다), 세 컬럼 모두 정렬 ①이 갖춘다.
> 게이팅(`decisions.md D-17`·LD-7)과는 무관한 축이다 — 게이팅은 *어떤 블록이 payload에 들어갔나*이고 이것은 *이 회차를 노출할 것인가*다.

**`episode` — 실재분 + 이 ARCH의 ALTER (LD-5)**

```sql
-- 실재 (V3__create_episode_axis_tables_temporary.sql · FDH-104)
CREATE TABLE episode (
    id        BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    season_id BIGINT  NOT NULL REFERENCES season (id),
    number    INTEGER NOT NULL,              -- 시즌 내 회차 (decisions.md D-35)
    CONSTRAINT uk_episode_season_number UNIQUE (season_id, number)
);

-- 이 ARCH가 얹는 것 (SPEC-FDH-7-serving 소유)

-- (1) 전역 🟢 형태로 정렬 — 컬럼명·전역이 이미 확정한 컬럼
ALTER TABLE season  RENAME COLUMN number TO season_number;
ALTER TABLE episode RENAME COLUMN number TO episode_number;

-- 노출 제어 계층 (전역 🟢 · 404 체인 AND 입력 — anime 은 V1 에 이미 있다)
ALTER TABLE season  ADD COLUMN publish_status VARCHAR(16) NOT NULL DEFAULT 'opened'
    CHECK (publish_status IN ('opened', 'closed'));
ALTER TABLE episode ADD COLUMN publish_status VARCHAR(16) NOT NULL DEFAULT 'opened'
    CHECK (publish_status IN ('opened', 'closed'));

ALTER TABLE episode
    ADD COLUMN anime_id             BIGINT NOT NULL REFERENCES anime (id),
    -- 회차 제목 = 번역 포인터 (LD-14 · 전역 data-model.md §2.2와 동형).
    -- anime 과 달리 NULL 허용: 외부 소스가 회차 제목을 주지 않는 작품이 있고,
    -- 제목은 헤더 부가 정보라 없어도 가이드가 성립한다(§5.1 episode.title 은 nullable).
    ADD COLUMN title_translation_id BIGINT UNIQUE REFERENCES translation (id);

-- (2) 이 ARCH의 순수 신규분 — 통산 경계 N (DDB 키 축 · LD-5·LD-11)
--     DEFERRABLE 인 이유는 아래 "회차 삽입 시 재정렬" 주 참조.
ALTER TABLE episode
    ADD COLUMN absolute_number INTEGER NOT NULL,
    ADD CONSTRAINT uk_episode_anime_absolute
        UNIQUE (anime_id, absolute_number) DEFERRABLE INITIALLY IMMEDIATE;
```

- **surrogate PK + `UNIQUE(season_id, episode_number)`는 실물이 이미 그렇다** — LD-5가 택일한 형태와 일치하므로 이 부분은 확정 재확인이고 변경이 아니다(`ARCH-FDH-26 §6 LD-2`의 복합 PK 튜플 방향은 실물이 채택하지 않았다).
- `episode_number`는 **방영 회차 번호**이고 필러 회차도 번호를 차지한다(`ai-pipeline.md` §6.14 — 회차 축에서 제외 불가). 필러 여부는 회차 축이 아니라 블록 payload가 담는다.
- `anime_id`를 `season_id`와 함께 드는 것은 비정규화이나, `absolute_number`의 유일성 스코프가 작품이고 서빙 변환이 매 조회에 붙어 조인 1회를 상시 지불하지 않기 위해서다. **전역 🟢에도 `anime_id`가 이미 있어** 이 비정규화는 이 ARCH가 새로 도입하는 것이 아니다.
- **회차 삽입 시 재정렬** — 중간에 회차가 끼면 그 뒤 `absolute_number`가 전부 +1 밀린다. 순차 UPDATE가 유일 제약에 걸리므로 `DEFERRABLE`로 문장 단위 검사를 연다. **같은 문제를 `decisions.md D-71`이 `curation_published.display_order`에서 `UNIQUE … DEFERRABLE INITIALLY IMMEDIATE`로 이미 풀었고**("전체 제약이라 재정렬이 가능하다") 그 패턴을 그대로 쓴다. `UNIQUE(season_id, episode_number)`도 같은 이유로 재정렬 대상이나 **실물 제약을 이 ARCH가 건드리지 않는다** — 온보딩 쓰기 소관이라 필요 시 그쪽이 연다.
- ⚠️ **삽입의 진짜 비용은 PostgreSQL이 아니라 게시본이다** — 삽입 지점 이후 회차의 DynamoDB 뷰가 옛 N에 박혀 있어 **재물질화가 필요**하다(파이프라인 FDH-9 몫, `[범위 밖 — ARCH-FDH-9]`). `absolute_number`를 컬럼으로 드는 이유가 여기 있다: UPDATE가 **명시적 이벤트**라 재물질화를 붙일 지점이 생긴다. 매 조회 계산 방식이었다면 같은 튜플의 통산값이 조용히 바뀌어 **사용자가 다른 회차 가이드를 보게 된다**(C-1 사고 계열).
- ⚠️ **V3는 "임시분"을 자처한다** — 파일 머리말이 "소유: 작품 온보딩 소관의 선행 태스크… 선행 태스크가 생기면 이 파일을 그쪽으로 이관하고 버전을 재할당한다"로 남겼다. 이 ALTER도 같은 지위이며, 작품 온보딩 스토리가 서면 함께 이관 대상이다.

### 4.3 ERD (이 화면이 걸치는 범위)

```mermaid
erDiagram
  anime   ||--o{ season   : "보유"
  season  ||--o{ episode  : "보유"
  anime   ||--o{ episode  : "통산 축(absolute_number 스코프)"
  episode ||--o| DDB_VIEW : "논리 참조 — absolute_number = N (물리 FK 불가)"
  anime   ||--o| DDB_META : "논리 참조 — 게시 상한"
```

> `DDB_VIEW`·`DDB_META`는 PostgreSQL 테이블이 아니라 DynamoDB 아이템이다 — 엔진이 달라 물리 FK가 성립하지 않고, `decisions.md D-15` 6항의 논리 참조(ID만)와 같은 취급이다.

### 4.4 불변식 (invariant)

1. **N 초과 정보 0** — 렌더된 어떤 블록·이미지·식별자도 요청 경계 N을 초과하는 내용을 담지 않는다(C-1). 강제 지점은 서빙이 아니라 게시 시점이며(`decisions.md D-17`), 서빙의 불변식은 **"요청한 N 아닌 키의 아이템을 응답에 섞지 않는다"** 하나다.
2. `episode`의 `(season_id, episode_number)`와 `(anime_id, absolute_number)`는 각각 유일하고, 둘은 같은 회차를 가리키는 두 표현이다(LD-5 변환 함수의 전제).
3. core-api는 DynamoDB에 **쓰지 않는다** — IAM에 쓰기 권한이 부재해야 한다(`decisions.md D-19`, §8 대응).
4. 응답의 `blocks[]`는 **그 회차에 적용된 블록 노출 구성**(`ARCH-FDH-145 §4` — `anime_block_layout` 또는 `episode_block_override`의 `stage='live'`)에 있는 블록 중 게시본이 존재하는 것들이며, 순서는 그 구성의 `display_order` 오름차순이다. **빈 배열의 사유는 둘이고 응답에서 구분되지 않는다** — ① 이 회차 게시본 없음 ② 노출 구성이 비어 있음(`PRD-FDH-145` FR-6 · SD-10 — 구성하지 않은 작품은 사용자에게 블록이 나가지 않는다). FE는 두 경우 모두 SD-4의 "준비 중"을 낸다(`ARCH-FDH-145 §6 D-12`, SD-5 대안 절의 "블록 0개는 SD-4의 미커버 취급으로 흡수"가 그대로 성립).
   > **2026-08-17 개정** — 종전 문면은 「그 작품 **어드민 블록 구성**의 부분집합이며, 빈 배열은 "이 회차 게시본 없음"과 동치」였다. 고친 이유 둘: (a) 그 "어드민 블록 구성"은 core-api가 읽을 경로가 없었다 — 당시 `anime_block_config`는 `yris_admin`이고 `decisions.md D-37` 2항이 크로스 DB 접근을 어드민으로 한정한다. 실제로 부분집합을 만들던 것은 파이프라인 생성 모수(`onboarding_config.block_selection`)였다. (b) FDH-145가 진짜 노출 구성을 `yris_core`에 들이면서 **생성 모수 축과 노출 구성 축이 분리**된다(`ARCH-FDH-145 §6 D-8`).
5. 가이드 조회는 진행도를 바꾸지 않는다(`decisions.md D-40` — 조회에 의한 상향 없음). 최근 조회 축만 갱신한다.

### 4.5 상태 전이

**이 스토리가 소유하는 상태 머신은 없다.** 게시 상태 머신(`draft → validated → approved → published(+hidden)`)은 `ai-pipeline.md` §6.7이 정본이고 쓰기 주체는 파이프라인·admin-api다. 서빙은 `published` 아이템의 존재/부재만 관측하며, `hidden` 전이는 아이템 제거로 나타난다(§4.1).

## 5. 인터페이스 & 계약 (Interfaces & Contracts)

### 5.0 인바운드 — 가이드 진입 URL 스킴 (FDH-7 소유 · LD-2)

**이것이 FDH-7이 외부에 공개하는 계약이다.** 호출자는 컴포넌트를 import하지 않고 이 URL로만 진입한다.

| 경로 | 의미 | 호출자 |
|---|---|---|
| `/anime/{animeId}/guide/{season}/{episode}` | 정규형 — 그 회차 가이드 | FDH-26 회차 선택 모달 · 페이저 · 공유 링크 |
| `/anime/{animeId}/guide` | 회차 미지정 — 착지 판정 후 정규형으로 redirect(LD-9) | FDH-26 큐레이션 카드·이어보기 · FDH-27 목록·검색 |

- **언어 세그먼트를 두지 않는다** — 표시 언어는 브라우저 로컬 전용(`yris.language` — `frontend/conventions.md` §8.5)이고 SD-7이 SEO를 비목표로 두어 hreflang 수요가 0이다. 서버에는 `?lang=`으로 전달한다(`backend/api.md` 언어 파라미터).
- `season`·`episode`는 **(시즌, 시즌 내 회차) 튜플**이다(`decisions.md D-35`) — 통산 회차가 아니다. 통산 변환은 서버가 한다(LD-5).

### 5.1 (동기 API) BE 제공 ↔ FE 소비

와이어 규칙 정본은 `backend/api.md`(kebab-case 복수 명사 · `/v1` 프리픽스 · RFC 9457 ProblemDetail · ISO-8601 UTC · 성공 200 통일). 여기엔 이 기능 고유분만 적는다.

**엔드포인트**

| 메서드 | 경로 | 설명 | 인증/멱등 |
|---|---|---|---|
| GET | `/v1/anime/{animeId}/guide?season={n}&episode={n}&lang=<en\|ko>` | **가이드 조회** — 작품 헤더 + 그 경계의 전 블록 view를 한 응답으로(LD-1) | **optional 인증** — 토큰이 있으면 최근 조회 부수효과를 기록하고, 없으면 기록하지 않는다. **401을 내지 않는다** · 안전·멱등 |

- 경로가 `anime` 단수인 것은 `backend/api.md` URL 네이밍 예외 ②(불가산 명사는 단수 — `/v1/anime/{animeId}/episodes` 선례)를 따른 것이다.
- **optional 인증인 이유**: 가이드 콘텐츠 자체는 공개이고(게이팅은 키가 담당), 인증은 최근 조회 기록에만 쓰인다. 401을 내면 FR-2("인증 실패를 열람 차단으로 승급시키지 않는다")가 깨지고 FDH-26 부트스트랩이 같은 이유로 401을 없앤 선례와도 어긋난다.

**응답 스키마** (형태만 — 필드 검증 규칙·문구는 SPEC)

```jsonc
{
  "anime": {                    // required — yris_core 원본 (LD-10)
    "animeId": 42,
    "title": "주술회전",         //   [실측] anime.title_translation_id → translation 조인 후
                                //   요청 언어 컬럼 선택 (ko_text|en_text) — LD-14
    "coverAssetUrl": "https://…" | null, // 서버 조립 절대 URL (backend/api.md 에셋 규칙)
                                //   null = 커버가 아직 없는 작품(FE는 헤더 커버 자리에 자리표시)
    "totalEpisodes": 47,        //   D-22 노출 예외
                                //   ⚠️ 완결 여부 필드 없음 — 1차 미노출로 범위 축소(2026-07-29 택일).
                                //   전역 data-model.md 가 anime.is_completed 를 "소비처 없음"으로
                                //   제거한 상태를 유지한다(재도입 안 함) → PRD FR-3 역류 반영
    "genreCode": "fantasy" | null //  SD-12(2026-07-30 · Figma 정합 검사) — D-43 유한 enum 분류:
                                //   코드만 내리고 표시명은 FE 번들(genre.<code>)이 푼다.
                                //   null = 소스 미제공(FE는 chip 생략) · 원천 anime.genre_code(V1 실재)
  },
  "episode": {                  // required
    "seasonNumber": 1,          //   요청 경계 (D-35 튜플) — 컬럼명과 짝을 맞춘 camelCase
    "episodeNumber": 5,         //   (2026-07-29 택일 · DB season_number/episode_number 의 와이어 짝)
    "title": "결전" | null,      //   D-22 노출 예외 · episode.title_translation_id 조인 (LD-14)
                                //   null = 소스가 회차 제목을 주지 않은 작품
    "prev": { "seasonNumber": 1, "episodeNumber": 4, "title": "마차 여정과 휴식" | null } | null,
    "next": { "seasonNumber": 1, "episodeNumber": 6, "title": "봉인 마법" | null } | null
                                //   prev/next.title — 페이저 표시용(2026-07-30 Figma 정합 확장 · 시안
                                //   "← 11화 · 마차 여정과 휴식"). D-22 노출 예외·LD-14 조인 규칙 동일,
                                //   null이면 FE는 번호만 표시
  },
  "publishedCeiling": { "seasonNumber": 2, "episodeNumber": 3 },  // required — "여기까지 준비됨"
  "blocks": [                   // required — 빈 배열 = 준비 중 (§4.4 불변식 4)
                                // 순서 = 그 회차에 적용된 노출 구성의 display_order 오름차순
                                // (ARCH-FDH-145 §5.2 · 2026-08-17). 구성 밖 블록은 빠진다.
                                // FE 계약은 무변경 — 정렬·필터는 core-api가 끝낸다
    { "type": "episode-summary", "view": { /* fe-view 스키마 */ },
      "fillerOverlay": { "view": { … } } | null }   // ai-pipeline §6.14
  ]
}
```

- **제목류는 서버가 조인·언어 선택을 끝낸 문자열로만 나간다**(LD-14) — `anime.title`·`episode.title` 둘 다 `translation` 포인터를 서버가 푼 결과이고, 응답에 `translation` id나 ko/en 묶음이 실리지 않는다. FE는 언어별 분기를 갖지 않는다(표시 언어 결정은 `?lang=` 한 곳).
- `blocks[].view`의 **JSON Schema 정본은 `yris-guide-generator/contracts/fe-view/`**(`domain.md` §2)다 — 이 문서도 SPEC도 필드를 복제하지 않고, FE Zod 스키마가 그 정본을 수기 번역한다(`decisions.md D-36` code-first · 수기 Zod).
- `payload`는 core-api가 **무변환 통과**시킨다 — 서빙이 view를 재조립하면 `decisions.md D-20`의 "조회 경로에 조립 없음"이 깨진다. **예외는 인물 관계도(`character-graph`) view의 `characters[].image` 한 필드다**: 게시본에는 S3 객체 키가 실리고(`ai-pipeline.md` §6.11 이미지 저장 계약 — 어느 저장 계층에도 완성 URL을 담지 않는다), core-api가 그 키에 CDN base를 붙인 절대 URL로 바꿔 내린다(`decision.md` SD-8 — 응답의 이미지 필드는 서버가 CDN base를 prepend한 절대 URL이다 · 조립 규칙은 커버와 같은 `backend/api.md` 에셋 규칙). 값 하나를 바꿔 끼울 뿐 view의 구조와 나머지 필드는 손대지 않으며, `fillerOverlay.view`에도 같은 규칙이 선다.
- `fillerOverlay`는 N이 필러 구간 안일 때만 non-null이고 구간을 벗어나면 서버 응답에서 사라진다(`ai-pipeline.md` §6.14 — 물질화가 N별이라 FE가 판정하지 않는다).

**오류 코드** (ProblemDetail · `type` = 슬러그 — `backend/api.md`. 이 표가 가이드 담당분 카탈로그다)

| HTTP | 코드(type) | 설명 |
|---|---|---|
| 400 | `invalid-request` | 파라미터 형식 위반(`season`·`episode` 비정수·`lang` 미지원 값) |
| 404 | `guide-not-found` | **없는 작품 · 노출 제어 closed(작품·시즌·회차 어느 층이든) · 실존하지 않는 회차 · 게시 이력 전무를 하나로 묶은 단일 응답**(FR-11 — 존재/미게시 구분 미노출). closed 판정은 체인 AND(§4.2 주) |

- **404 단일화가 계약이다** — `backend/api.md`의 "마스킹은 전부 아니면 무의미"에 따라 세 사유의 상태코드·`type`·`title`·`detail`·헤더를 구분 불가능하게 맞춘다. 서버 로그에는 실제 사유를 남긴다(같은 절의 "블랭킷 404의 대가").
- **"준비 중"은 오류가 아니다** — 실존하는 회차인데 게시본이 없으면 `200 + blocks: []`이고 FE가 SD-4 안내 화면을 낸다. 404(실존하지 않음)와 구분되며, 판정 근거는 `publishedCeiling`이 아니라 응답 자체다.

**(FE) 소비 관점**

- `/anime/$animeId/guide/$season/$episode`의 `loader`가 `ensureQueryData(guideQueryOptions)`로 프리페치하고 페이지가 `useSuspenseQuery`로 읽는다. 실패는 라우트 `errorComponent`가 잡고 셸(`__root`)은 생존한다.
- **낙관적 업데이트 없음** — 유일한 쓰기인 진행도 선언은 응답을 기다려도 UX 손해가 없다(`ARCH-FDH-28 §5` "PUT 후 완료 안내만").
- 네트워크 경계 3종 세트(Zod 스키마 → fetch + `queryOptions` → MSW 핸들러)를 함께 추가한다(`frontend/conventions.md` §5). **1차는 MSW 목으로 선행**한다 — FDH-9 게시본 실데이터보다 FE가 앞설 수 있다(Jira FDH-7 의존 절).

### 5.2 소비하는 외부 계약 (FDH-7이 만들지 않는 것)

| 계약 | 소유 | 이 화면의 소비 |
|---|---|---|
| `PUT /v1/users/me/progress/{animeId}` | FDH-28 — **[실측] 구현 완료**(`ProgressController`) | "여기까지 봤어요!" 선언(LD-8). 비로그인은 로컬 어댑터만. ⚠️ **응답이 `204 No Content`**인데 `backend/api.md`는 "성공 상태코드 200 통일 · 204로 세분하지 않는다"를 확정했다 — 규약↔구현 드리프트(열린 사항). 컨트롤러 주석의 근거("가이드 화면에 진행도 표시를 두지 않으므로 FE가 돌려받은 값을 쓸 자리가 없다")는 **LD-8과 정확히 일치**한다 |
| `GET /v1/users/me/reading-history` | FDH-28 | 착지 회차 판정의 `landing` 입력(LD-9). 비로그인은 로컬 어댑터 |
| 최근 조회 내부 훅 | FDH-28 (`ARCH-FDH-28 §5` "내부 훅") | 가이드 조회 200 시점에 서버가 부수효과 기록. **FDH-7은 훅을 호출할 뿐 계약을 정하지 않는다** |
| 회차 선택 모달 + 회차 목록 조회 | FDH-26 (`SPEC-FDH-26-episode-dialog` · FDH-100) | 헤더의 회차 변경 트리거가 연다. 결과는 §5.0 URL로 navigate(LD-3) |
| 공통 셸 `__root`(헤더·언어 전환·푸터·404) | FDH-26 (`SPEC-FDH-26-shell` · FDH-98) | 가이드 라우트가 그 아래 붙는다 |
| 인증 fetch 래퍼 | FDH-28 — **[실측] 구현 완료**(`src/lib/api-client.ts` + `session.ts`·`boot-session.ts`) | 선언 버튼·`reading-history` 호출에 그대로 사용. **선행 대기·목 우회가 불요하다**(초판의 "도착 전 목 로그인 + 평문 fetch" 전제는 소멸) |
| 블록 view JSON Schema | FDH-9 (`yris-guide-generator/contracts/fe-view/`) | FE Zod 스키마의 수기 번역 원본 |

### 5.3 (비동기·파이프라인) 단계 간 데이터 계약

**해당 없음** — AI·배치 서브시스템이 아니다(§3 AI · §10).

## 6. 주요 기술 결정 & 근거 (Decisions)

> 로컬 결정 번호는 `LD-n`(구 D-48 → `conventions.md` 결정 식별자 체계). 전역감 결정·기존 전역 🔴 해소는 이 절이 아니라 스토리 장부 `decision.md`에 있고, 여기서는 키로 참조한다(이중 장부 — 복제 금지).

### LD-1: 조회 계약 = 단일 조회 1콜 · 격리 단위 = 페이지  (→FR-1·10, NFR-3)
- **결정**: 한 회차 가이드를 `GET /v1/anime/{animeId}/guide` **한 번**으로 받는다(헤더 + 전 블록 view). 블록별 엔드포인트·블록 단위 에러바운더리·블록 단위 재시도 채널을 두지 않는다. 데이터 부재 블록은 응답에서 빠져 조용히 숨겨지고(SD-5), 전송 실패는 페이지 단위로 다룬다.
- **대안·기각**: ① *부트스트랩 1 + 블록별 N*(`ARCH-FDH-26 §6 LD-16` 선례) — 격리 단위가 렌더 단위와 같아져 FR-10 후반을 구조로 충족하나, DynamoDB Query 1콜로 끝나는 조회를 HTTP N콜로 쪼개고 워터폴 1단을 새로 만든다. 큐레이션과 달리 가이드는 **블록이 서로 독립한 편성 단위가 아니라 한 회차의 한 문서**라 부분만 살아 있는 화면의 제품 가치가 낮다(사용자 택일 2026-07-28 — "블록 단위 실패는 격리하지 말자"). ② *부트스트랩 1 + 블록 일괄 1(2콜)* — 블록 단위 재로딩은 여전히 불가하면서 콜만 늘어 중간값의 이득이 없다.
- **이유**: `decisions.md D-20`의 "조회 = 게시본 키 조회뿐"과 계약 형태가 1:1로 대응하고, §4.1 키 설계(Query 1콜)가 그대로 응답 1개가 된다. **대가는 명시적이다** — FR-10 후반·NFR-3의 "블록만 재로딩·부분 실패 격리"가 전송 실패에는 성립하지 않으며, PRD 역류로 문면을 정정한다(§7).
- 수거: PRD `[범위 밖 — ARCH]` "게이팅 뷰 조회 API 형태·리소스 설계".

### LD-2: 가이드 URL 스킴 = 경로 세그먼트 · 언어 세그먼트 없음 (인바운드 계약)  (→FR-4·6, §5.0)
- **결정**: `/anime/{animeId}/guide/{season}/{episode}`(정규형) + `/anime/{animeId}/guide`(착지 리다이렉트). 언어는 URL에 두지 않고 API에 `?lang=`으로 전달한다. **이 스킴이 FDH-7이 소유·공개하는 계약**이며 호출자는 전부 이 URL로 navigate한다.
- **대안·기각**: ① *search params(`?s=&e=`)* — `frontend/conventions.md` §7의 "상태는 search params" 패턴에 맞고 TanStack `validateSearch`가 매끄러우나, 회차는 필터가 아니라 리소스 식별자이고 `decisions.md D-17`의 "회차별 정적 페이지" 모델이 URL에 드러나지 않는다. ② *언어 세그먼트(`/{lang}/…`)* — 후일 SEO를 지게 되면 hreflang이 공짜로 성립하지만, 표시 언어가 로컬 저장 전용이라 URL↔로컬 동기화 규칙을 새로 만들어야 하고 메인·검색은 세그먼트가 없어 불균형해진다. SD-7이 SEO를 비목표로 둔 지금 수요가 0이다.
- **이유**: 진입 계약을 URL 하나로 좁히면 **FDH-7이 어떤 호출자도 import하지 않는다** — 사용자 지시("FDH-27에 의존적이지 않은 형태")를 구조로 실현하고, FDH-26·27 어느 쪽 진척에도 묶이지 않는다. `ARCH-FDH-26` 열린사항이 "가이드 URL 스킴은 FDH-7 미확정"으로 남긴 아웃바운드 미결을 여기서 닫는다.
- 수거: PRD `[범위 밖 — ARCH]` "가이드 URL 스킴".

### LD-3: 회차 변경 = FDH-26 모달 재사용 · FDH-27 비의존  (→FR-4, SD-6)
- **결정**: 헤더의 회차 변경 트리거는 `SPEC-FDH-26-episode-dialog`(FDH-100)가 소유하는 회차 선택 모달을 재사용한다. 모달의 선택 결과는 §5.0 URL로의 navigate 하나이고, 진행도 쓰기를 유발하지 않는다(`decisions.md D-31` — 선언 경로는 버튼 하나뿐).
- **대안·기각**: ① *FDH-7 자체 회차 선택 UI* — 완전 독립이나 시즌·회차 2단 선택 UI가 두 벌이 되고, 회차 목록 조회 계약도 두 벌이 된다. ② *의존 역전(인터페이스만 정의 + 구현체 주입)* — 가장 유연하나 1인 개발·사용처 2곳에 추상화 비용을 먼저 지불한다.
- **이유**: PRD FR-4·SD-6은 모달 소유를 FDH-27로 적었으나 `ARCH-FDH-26` 열린사항(2026-07-23 택일)이 **1차 잠정 소유를 FDH-26으로 확정**했다 — 사유는 "FDH-27은 `story/`에 폴더 자체가 없어 이 컴포넌트를 만들 문서도 태스크도 없다"였다. FDH-27 비의존이라는 요구는 이 재배치로 이미 충족되며, LD-2가 결합면을 URL 한 줄로 줄여 **FDH-100이 늦어도 페이저·회차 축 네비로 회차 이동이 성립한다**(모달은 점프 편의). SD-6은 §7에서 갱신한다.

### LD-4: 블록 렌더러 레지스트리 = 타입→컴포넌트 맵 · 미지 타입 스킵 + 관측  (→FR-5·8·10)
- **결정**: `Record<BlockType, Renderer>` 상수 맵에 표준 10종을 등록하고, 응답 `blocks[]`를 순회하며 맵을 조회해 hit만 렌더한다. **맵에 없는 타입은 렌더를 건너뛰되 무음이 아니라 관측 이벤트를 발행한다**(Datadog — `infrastructure.md`). 블록별 Zod 스키마는 `contracts/fe-view/` 정본의 수기 번역이다.
- **대안·기각**: ① *미지 타입에 Zod throw* — 계약 드리프트가 즉시 드러나고 `frontend/conventions.md` §5의 "required 누락 없다 가정"과 일관되나, LD-1로 격리가 없으므로 **신규 블록 1종이 가이드 전면을 다운시킨다** — 파이프라인이 FE보다 먼저 배포되는 순간이 실재하는 실패 경로다. ② *블록별 `React.lazy` code-split* — 관계도 라이브러리를 번들에서 떼는 이득이 있으나 블록마다 Suspense 경계가 생겨 LD-1의 "격리 없음"과 결이 엇갈리고, 1차 무트래픽에서 번들 최적화 이득이 작다.
- **이유**: 실패 방향을 "과소 렌더"로 정렬한다 — 스포일러 누출이 아니라 블록 하나가 안 보이는 쪽이고, 이는 SD-5(데이터 부재 블록 조용히 숨김)와 같은 방향이다. 관측을 붙이는 것은 "조용히 빠진 블록"이 지표 없이 방치되지 않게 하기 위해서다(사용자 요구 2026-07-28).
- 수거: PRD `[범위 밖 — ARCH]` "블록 렌더러 레지스트리 구조".

### LD-5: 회차 표현 변환 = `episode.absolute_number` · 단일 지점 격리  (→FR-1·6, §4.2)
- **결정**: `episode`는 surrogate PK `id` + `UNIQUE(season_id, episode_number)` + `UNIQUE(anime_id, absolute_number)`를 갖는다. URL·진행도의 (시즌, 시즌 내 회차) 튜플과 DynamoDB 키의 통산 N 사이의 변환은 **`EpisodeAxisResolver` 한 클래스에만** 존재한다.
- **대안·기각**: ① *복합 PK `(season_id, episode_number)`*(`ARCH-FDH-26 §6 LD-2` 방향) — 튜플이 곧 키라 D-35를 직접 표현하나, 전 테이블 공통 surrogate 규약의 예외가 되고 `ARCH-FDH-28 §6 D-5`가 이미 `episode_id` 단일 값 계약을 쓰고 있어 그쪽 개정을 유발한다. ② *`season` 테이블 소멸·평면화* — 조인이 한 단 줄지만 작품 축 스키마를 FDH-7이 뒤집는 것이고(쓰기 소유는 어드민 — `decisions.md D-37`), 시즌 메타를 둘 곳이 없어진다. ③ *DynamoDB 키를 튜플 문자열로* — 변환 자체가 불요해지나 `ARCH-FDH-9 §4.4`가 Approved 상태로 "값 정규화: 통산화 N"을 확정해 두어 합동 개정이 된다.
- **이유**: `decisions.md D-35`가 "비교·변환은 단일 함수에 격리해 표현이 흔들려도 교체 지점이 한 곳으로 남게 한다"를 명시했고, 이 결정은 그 격리 지점을 지목한 것이다. `anime_id` 비정규화는 `absolute_number` 유일성 스코프가 작품이고 서빙 변환이 매 조회에 붙기 때문이다.
- 수거: PRD `[범위 밖 — ARCH]` "도메인 ERD". ⚠️ 초판은 `data-model.md` §5 #4를 근거로 들었으나 **§5 #4는 회차 번호 체계이고 `decisions.md D-35`로 이미 해소**됐다 — `episode` 형태의 전역 정본은 **§2.2 `episode` 행(2026-07-26 🟢)**이고, 이 결정은 거기에 `absolute_number`를 더하는 변경 제안이다(`decision.md`).

### LD-6: 렌더 방식 = CSR 유지 · `decisions.md D-17` "정적 페이지"의 의미 명문화  (→NFR, SD-7)
- **결정**: 가이드도 core-web의 CSR SPA 셸 위에 선다 — 프리렌더·SSR을 도입하지 않는다(`architecture.md` 인프라 절 · `story/FDH-26/architecture.md` §6 LD-7). 그리고 **`decisions.md D-17`의 "회차별 정적 페이지"는 서버측 완성 뷰가 미리 구워진다(물질화)는 뜻이지 크롤러가 읽을 HTML을 보장하지 않는다**를 이 문서가 명문화한다.
- **대안·기각**: ① *가이드만 빌드타임 프리렌더* — SD-7 긴장을 구조로 해소하나, 게시 승격·재물질화가 수시로 도는 데이터라 "재빌드 전까지 반영 안 됨"이 큐레이션보다 훨씬 아프고(그 이유로 전역이 이미 SSG를 기각했다), 작품 × 회차 × 언어로 페이지 수가 폭발한다. ② *SSR* — Node 런타임이 "프론트 = 정적 자산 + CDN" 전제를 뒤집는다(전역 기각 사유 그대로).
- **이유**: 전역 렌더 결정을 재논쟁하지 않으면서, 그 결정이 근거로 든 "1차 SEO 롱테일은 가이드가 진다"가 SD-7(가이드 SEO 비목표)로 비어 버린 사실을 드러낸다. **이 ARCH는 그 공백을 메우지 않고 장부에 올려 FDH-10·전역이 받게 한다** — 렌더 방식은 여기서 닫히고, SEO 획득 경로 지위는 이 스토리 고도가 아니다.
- 수거: PRD `[범위 밖 — ARCH]` "가이드 렌더 방식" + SD-7. 전역 연동은 `decision.md` 참조.

### LD-7: 게이팅 강제 = 서빙에 판정 로직 부재 · ArchUnit 룰은 "없음"을 지킨다  (→FR-1, C-1)
- **결정**: `guide` 도메인에 회차 비교·마스킹 분기와 **게이팅 판정에 기반한 필터**를 두지 않는다. 서빙이 하는 일은 (작품, 언어, N)으로 키를 만들어 조회하는 것뿐이고, **게이팅 관련 ArchUnit 룰은 "게이팅 로직을 넣지 못하게 막는" 형태**가 된다 — 예: `guide` 패키지가 `reveal`·`gate`류 판정 유틸리티에 의존하지 않을 것, 응답 조립에서 **회차 비교·reveal 스탬프 등 게이팅 입력에 근거해** `blocks`를 필터링하지 않을 것.
  > **2026-08-17 개정** — 종전 문면은 「응답 조립에서 `blocks`를 필터링하지 않을 것」으로 **모든** 필터를 막았다. `ARCH-FDH-145 §6 D-3`이 서빙에 **노출 구성 필터·정렬**을 얹으면서 문면이 그 변경을 형태로 막게 됐다. 룰의 의도는 게이팅 로직 유입 차단이지 필터 일반의 금지가 아니므로 근거를 명시하는 형태로 좁혔다. **노출 구성 필터는 허용된다** — 게이팅 입력(진행도·reveal·경계 비교)을 전혀 읽지 않고 `yris_core`의 구성 행만 읽으며, 블록을 **더 빼기만** 하므로 실패 방향이 과소 노출로 정렬된다(C-1과 같은 방향).
- **대안·기각**: *서빙에 방어적 이중 게이트 추가* — "한 번 더 거르면 안전하다"는 직관이 있으나, 두 번째 게이트는 판정에 필요한 입력(진단 필드·reveal 스탬프)을 게시 스키마에 되살려야 성립한다 — P8(진단 필드 게시 제외)을 깨고 공격 표면을 오히려 늘린다.
- **이유**: 전역 🔴 "게이팅 강제 방식 — 정적 서빙(D-17) 전제에서 재검토"의 **서빙측 몫**을 닫는다. `decisions.md D-16`이 구조 룰 8종을 확정하면서 게이팅 관련 룰만 미결로 남긴 것이 이 항목이고, 서빙에 로직이 없다는 결론이 나야 룰의 형태가 정해진다.
- 수거: 전역 🔴 "게이팅 강제 방식"(서빙측 — 전역 연동은 `decision.md`).

### LD-8: 진행도 표면 = 선언 버튼 O · 현재 진행도 표시 X  (→신규 FR, `decisions.md D-31`)
- **결정**: 가이드가 **"여기까지 봤어요!" 버튼**을 소유하고(`PUT /v1/users/me/progress/{animeId}` 소비 — FDH-28 계약), 버튼은 진행도 상태와 무관한 단일 형태이며 누르면 저장 + 완료 안내만 낸다. **헤더에 현재 진행도를 표시하지 않는다.**
- **대안·기각**: ① *버튼 O + 진행도 표시 O* — "3화까지 봤는데 지금 5화를 보고 있다"를 화면이 설명해 LD-1의 상한 해제와 궁합이 좋으나, `decisions.md D-31`이 "가이드 화면에 현재 진행도를 드러내는 표시를 두지 않는다"를 명시 확정해 전역 개정 제안이 된다. ② *버튼을 FDH-28이 슬롯에 주입* — FDH-26 헤더 계정 영역 슬롯 선례와 같은 형태이나, 그러면 FDH-7이 자기 화면의 유일한 쓰기를 갖지 않아 이 스토리의 DoD가 외부에 묶인다.
- **이유**: `decisions.md D-31`이 진행도 갱신 경로를 **이 화면의 버튼 하나**로 못 박았고 `ARCH-FDH-28 §5`가 그 계약을 이미 세워 뒀는데(Jira FDH-28: "FDH-7은 선언 버튼·조회 이벤트의 발원 화면"), **PRD-FDH-7에는 이 요구가 없다** — 전역이 배정한 유일한 쓰기가 PRD에서 누락된 상태다. PRD 역류로 신규 FR을 추가한다(§7).

### LD-9: 회차 미지정 진입의 착지 = 최근 조회 → 진행도 → 1화  (→FR-1·2)
- **결정**: `/anime/{animeId}/guide`(회차 없음) 진입 시 ① 최근 조회 ② 없으면 진행도 ③ 둘 다 없으면 1화 순으로 착지 회차를 정하고, 판정 후 정규 URL로 redirect한다. 로그인은 FDH-28 `reading-history`의 `landing`을, 비로그인은 로컬 어댑터를 입력으로 쓴다.
- **대안·기각**: ① *진행도 → 1화* — 제품 문장("어디까지 봤는가에 맞춰 본다")에 직결되나, 방금 5화를 보다 나갔다 재진입하면 3화로 되돌아가 `decisions.md D-40`이 최근 조회 축을 만들며 없애려 한 행동이 가이드 진입에만 되살아난다. ② *항상 1화* — 서버 조회 0으로 auth 대기가 없으나, 이어보기·카드 진입의 가치가 사라진다.
- **이유**: `decisions.md D-40`의 이어보기 착지 규칙("착지 = 최근 조회 그대로, 없는 작품만 진행도로 폴백")을 가이드 진입에 **그대로 재사용**한다 — 같은 질문에 두 규칙을 두지 않는다. `ARCH-FDH-26` 열린사항이 "어느 회차로 착지시킬지는 FDH-7이 정한다"로 명시 위임한 항목을 여기서 닫는다. 하한 1화는 `domain.md` §0.

### LD-10: 헤더 메타 원천 = `yris_core` 원본 · DynamoDB는 게시 상한만  (→FR-3, `decisions.md D-37` 3항)
- **결정**: 제목·커버·총 화수·완결 여부는 `yris_core.anime`, 회차 제목은 `yris_core.episode`에서 읽는다. DynamoDB 작품 메타 아이템에서는 **거기에만 있는 값**인 게시 상한 회차만 읽는다. FE 계약은 여전히 1콜이고(LD-1), core-api 내부가 **PG 2회**(작품·회차 축 해석 + 블록 노출 구성) + DDB Query 1회 + DDB GetItem 1회를 합성한다.
  > **2026-08-17 개정** — PG 호출이 1회에서 2회가 됐다. 늘어난 것은 `ARCH-FDH-145 §9.3`의 노출 구성 질의이며, 회차 해석으로 `episode_id`가 확정된 뒤 실행된다. 실측상 `episode` 1,150 → 102,000행(89배)에서 `0.070 / 0.068 / 0.069 ms`로 **불변**이고 상속 경로(전체의 95%)도 같다 — 한 번 조회가 만지는 행 수가 구조적으로 잠겨 있기 때문이다(`ARCH-FDH-145 §6 D-6`). 구성은 **회차당 1회**만 읽는다(블록마다 묻지 않는다 — LD-1과 같은 원칙).
- **대안·기각**: *DynamoDB 작품 메타 아이템만 소비* — 서빙이 단일 스토어 의존이 되어 PG 장애가 가이드 열람을 막지 않는 이득이 있으나, 총 화수·완결 여부가 `yris_core.anime`의 **사본**이 되어 `decisions.md D-37` 3항(사본·미러 금지)과 정면으로 만난다. 커버·제목까지 옮기면 어드민의 작품 메타 수정이 재게시를 요구하게 된다.
- **이유**: "원본은 있어야 할 곳에 하나만"(D-37 3항)이 작품 축을 `yris_core`에 둔 이유가 곧 **주 소비자가 사용자 서빙**이라는 것이었다 — 가이드 헤더가 바로 그 소비자다. `ARCH-FDH-9 §4.4`의 작품 메타 아이템도 총 화수·완결 여부를 담고 있으나 **이 결정이 그 필드를 읽지 않으므로 두 원천이 갈릴 경로가 없다** — 중복 정리 제안은 실해가 없어 기각됐다(§7 · 2026-07-28 리뷰 라운드 2).

### LD-11: DynamoDB 물리 키 = `PK {animeId}#{lang}#{N}` · `SK {blockType}` · soft-hide = 아이템 제거  (→FR-1·9·10, `decisions.md D-19`)
- **결정**: §4.1 표대로. GSI를 두지 않고, soft-hide는 아이템 제거로 표현하며 **서빙 전파 메커니즘을 별도로 두지 않는다** — 게시본 제거가 곧 전파이고 FE 동작은 SD-4·SD-5가 이미 정의한다.
- **대안·기각**: ① *`PK {animeId}#{lang}` · `SK {N}#{blockType}`* — 회차 범위 Query가 되어 이전/다음 회차 프리페치를 한 콜로 묶을 수 있으나, 초장편 작품 전체가 단일 파티션에 몰려 10GB 한도·핫 파티션 리스크가 생긴다(`ai-pipeline.md` §6.6이 열어 둔 초장편 구조와 충돌). ② *`PK`에 블록까지 · `SK` 없음* — 순수 키-값이라 단순하나 페이지 로드가 BatchGetItem이 되고 "이 회차에 어떤 블록이 있나"를 별도 메타로 알아야 한다. ③ *어드민→서빙 캐시 무효화 채널 신설* — soft-hide 반영 지연을 0으로 만들지만 1차에 존재하지 않는 인프라를 새로 세운다(`ARCH-FDH-26 §6 LD-16`도 이 채널의 부재를 인정하고 FE 재로딩으로 대신했다).
- **이유**: `ARCH-FDH-9 §4.4`가 동봉한 키 제안 1안을 소비자 관점에서 검증해 채택한 것이다 — 접근 패턴 3종을 GSI 없이 전부 커버하고, 파티션 크기가 작품 길이와 무관하다. 반영 지연 상한은 TanStack `staleTime` 60초(전역 기본값)이고 CDN은 `backend/api.md`가 이미 무캐시로 확정했다.
- 수거: PRD `[범위 밖 — ARCH]` "DynamoDB 키 설계" + 전역 🔴 "DynamoDB 물리 테이블 설계"·"정적 서빙 파생(soft-hide)". 전역 연동은 `decision.md`.

### LD-12: 관계도 그래프 라이브러리 = 후보·판정 기준 고정 · 선정은 SPEC 스파이크  (→FR-7, SD-3)
- **결정**: 이 ARCH는 **계약과 후보·판정 기준만** 박는다. 계약 = 노드는 공식 캐릭터 이미지 기본·미확보 시 이름칩 폴백(SD-3) · 관계 라벨 엣지 · 전체화면 · 키보드 탐색(NFR-2). 후보 3종 = `@xyflow/react` · `cytoscape.js` · 자체 SVG(+`d3-force`). 판정 기준 = 이미지 노드 커스텀 · 팬/줌/전체화면 · 키보드 접근성 · gzip 번들 예산 · Astryx 토큰 적용 가능성. **선정은 `SPEC-FDH-7-character-graph`의 타임박스 스파이크**가 한다.
- **대안·기각**: ① *지금 `@xyflow/react`로 확정* — 요구와 가장 짧게 만나지만 실측 없이 박는 것이고 Jira가 명시한 "라이브러리 스파이크(타임박스)"를 건너뛴다. ② *자체 SVG로 확정* — 번들·토큰 제어가 완전하나 레이아웃·팬/줌·충돌 회피를 직접 구현해야 해 1인 개발에 비용이 크고, 역시 실측 없는 선정이다.
- **이유**: SPEC이 후보를 발명하지 못하게 막으면서 ARCH가 실측 없이 라이브러리를 정하는 임의 결정도 피한다(고도 분담).
- 수거: PRD `[범위 밖 — ARCH]` "관계도 그래프 라이브러리 선정".

### LD-13: 슬라이스 = 5분해 (serving BE + FE 4)  (→§11 전체)
- **결정**: §11의 5슬라이스 — `serving`(BE) · `guide-shell`(FE) · `block-registry`(FE) · `character-graph`(FE) · `progress-declaration`(FE).
- **대안·기각**: ① *수직 3분해(FE+BE 한 몸 — `ARCH-FDH-26 §11` 선례)* — MSW 목 → 실데이터 교체가 한 자리에서 끝나나, 1번 슬라이스가 FR 10개짜리 거대 SPEC이 되어 SD-1("분해는 §11 슬라이스로만")의 목적이 희박해진다. ② *7분해(블록 렌더러를 프로즈형/테이블형으로 재분할)* — Jira의 "블록당 Task 1개 권장"에 가깝지만, 10종이 같은 레지스트리 계약을 공유해 나누면 계약이 세 곳에 복제되고 1인 운영에 문서 비용이 과하다.
- **이유**: BE를 먼저 떼면 계약이 조기 고정돼 FE 4개가 MSW로 병행할 수 있다. 관계도를 따로 떼는 것은 라이브러리 스파이크(LD-12)가 다른 블록을 막지 않게 하려는 것이고, 선언 버튼을 따로 떼는 것은 그것만 FDH-28 계약에 종속되기 때문이다.

### LD-14: 회차 제목 저장 = **번역 포인터** · API는 렌더용 문자열만 내린다  (→FR-3, `decisions.md D-43`)
- **결정**: `episode.title_translation_id`(→ `translation` 조인) — 실물 `anime.title_translation_id`와 **같은 형태**를 따른다. `anime`과 달리 **NULL 허용**이다(외부 소스가 회차 제목을 주지 않는 작품이 있고, 제목은 헤더 부가 정보라 없어도 가이드가 성립한다).
- **API 경계**: **core-api가 조인·언어 선택을 끝내고 FE에는 렌더용 제목 문자열 하나만 내린다** — `translation` id도, ko/en 묶음도 응답에 나가지 않는다(§5.1 `anime.title`·`episode.title`). 즉 이 결정은 **저장 형태에만 걸리고 계약 형태는 바꾸지 않는다** — LD-1(단일 조회 1콜)·`D-20`(조회 = 키 조회, 조립 없음)이 그대로 성립하고, 표시 언어 결정도 `?lang=` 한 곳에 남는다.
- **⚠️ 이 결정은 신규가 아니라 재확인이다**(2026-07-28 상류 대조 후 정정). 초판은 `V3` 마이그레이션이 회차 제목 컬럼을 비워 두고 *"소비처가 생길 때 선행 태스크가 저작 규약과 함께 정한다"*로 남긴 것을 보고 **FR-3이 그 소비처이므로 이 ARCH가 새로 연 분기**로 서술했다. **틀렸다** — 전역 `data-model.md` §2.2가 **2026-07-26에 `episode.title_translation_id`(TMDB 소싱)를 🟢로 이미 확정**했다. 실물 `V3`가 그 확정을 안 따라온 상태였을 뿐이다. 리뷰 택일이 전역과 같은 결론에 독립적으로 도달했으므로 **결론은 그대로 서고**, 이 항목의 지위만 *신규 결정* → *전역 확정의 이 스토리 적용*으로 내린다.
- **왜 이 문서에 남기나**: 지위가 재확인이어도 **API 경계(렌더용 문자열만 내린다)는 이 ARCH가 정하는 몫**이다. 전역은 저장 형태만 확정했고 조회 계약은 말하지 않는다.
- **대안·기각**: ① *병기 컬럼 `title_ko`·`title_en`* — `decisions.md D-43`의 소싱 텍스트 분류에 문면상 충실하고 조인이 없으나, **전역 🟢·실물 `anime` 둘 다 포인터**라 이 스토리만 다른 형태를 쓰게 된다. ② *`D-43` 재분류를 먼저* — 분류 문면과 실물의 어긋남을 전역에서 먼저 닫는 순서이나, 이미 🟢로 확정된 형태를 기다릴 이유가 없다.
- **이유**: 전역 🟢가 이미 이 형태이고 형제 테이블(`anime`)의 실물도 같다. 대가(외부 소스 값에 fresh-mint·GC 규약이 따라붙고 `translation` 행이 회차 수만큼 는다)는 전역이 이미 감수한 것이다.
- **남는 전역 항목**: `decisions.md D-43`이 소싱 텍스트를 "병기 컬럼"으로 분류하는데 **`anime`·`episode` 둘 다 포인터**다 — 분류 문면과 확정 스키마가 어긋난 채로 있다. FDH-7이 닫을 고도가 아니라 `decision.md` SD-11로 스테이징만 한다. `translation` 저작 규약의 **외부 소스 값 적용 여부**도 작품 온보딩 소관이다.
- 수거: `V3` 마이그레이션이 남긴 명시 위임 + 전역 `data-model.md` §2.2 대조. **택일**: lavish 리뷰(2026-07-28) — "번역 포인터가 맞아. 백엔드는 프론트에게 ui 렌더링에 필요한 제목만 내려주게 돼."

## 7. 리스크 & 트레이드오프 (Risks → Mitigation)

- **[선행 PRD가 전역 D-31·D-40을 반영하지 않아 이 ARCH와 6곳에서 어긋난다]** → 아래 "선행 PRD 역류 제안"으로 전량 드러내고 리뷰에서 판정받는다. 승인 전까지 이 ARCH의 해당 결정(LD-1·LD-8·LD-9)은 전역 결정을 근거로 서 있다.
- **[LD-1로 전송 실패 격리가 없어 블록 하나의 5xx가 페이지를 죽인다]** → 실패 원인이 core-api 단일 응답이라 "블록 하나만 실패"라는 상태가 애초에 성립하지 않는다(부분 실패의 실체는 데이터 부재뿐이고 그건 SD-5가 처리). 라우트 `errorComponent` + 재시도가 페이지 단위 복구 경로다.
- **[FDH-9 게시본 실데이터가 FE보다 늦다]** → MSW 목 3종 세트로 선행하고(`frontend/conventions.md` §5), `contracts/fe-view/` JSON Schema가 목 데이터의 정본이다. Jira FDH-7 의존 절이 이미 이 방식을 전제한다.
- ~~[Astryx 미설치가 전 FE 슬라이스를 막는다]~~ · ~~[`authFetch` 부재로 선언 버튼이 인증 진입점을 발명할 위험]~~ → **[실측] 둘 다 소멸**했다. Astryx는 설치돼 있고(FDH-97 머지) 인증 fetch 래퍼는 `src/lib/api-client.ts`로 실재한다.
- **[이 문서 초판이 "코드 레포가 비어 있다"는 잘못된 관측 위에 서 있었다]** → `origin/develop` 실측으로 §3·§4.2·§5.2·§7·§11을 정정했다(2026-07-28). **잔여 위험 = 실측 시점 이후의 드리프트** — `develop`이 계속 움직이므로 SPEC 착수 시점에 각 슬라이스가 자기 전제를 재확인한다(특히 `episode` 축은 V3가 스스로 "임시분·이관 대상"이라 밝혔다).
- ~~[`anime.publish_status`가 `opened|closed`라 "완결 여부"의 원천이 아니다]~~ → **해소 — 1차 미노출로 범위 축소(2026-07-29 택일)**. `serving` SPEC 확인 결과 실물·전역 모두 컬럼 부재였고, 전역 `data-model.md`가 `is_completed`를 "소비처 없음"으로 **의도적 제거**한 상태였다. 재도입 대신 **완결 여부를 1차 노출 대상에서 뺀다** — 전역 스냅샷은 무변경(제거 상태 유지)이고 PRD FR-3에서 그 항목을 걷는다(§7 역류 R-7).
- **[SD-3 이미지 노드가 C-2(저작권) 미확정에 묶여 있다]** → 서빙 방식은 이 ARCH가 닫았으나(`decision.md` SD-8) **저작권 확인 자체는 별건**이다 — 미확정이면 어댑터 토글이 off라 payload에 이미지 키가 없고, FE는 이름칩 폴백으로 정상 동작한다(SD-3). FE 코드가 이미지 유무에 분기를 갖는 것이 그 대비다.
- **[LD-10의 두 스토어 합성이 응답 시간을 늘린다]** → PG 1회 + DDB 2회가 직렬이면 p95 < 300ms를 위협한다. 완화 = DDB 두 호출은 서로 독립이라 병렬화 가능하고, 작품 메타는 회차와 무관해 캐시 대상이다(구체 전략은 `serving` SPEC). 계측 수단 부재는 FDH-10 종속이다.
- **[초장편(원피스급) 실전 검증이 1차 범위 밖]** → §4.1 키가 작품 길이와 무관하게 파티션을 나누므로 구조는 열려 있다(`ai-pipeline.md` §6.6 정합). 회차 축 네비의 UI 확장성만 SPEC 단계 관심사로 남는다.

### 선행 PRD 역류 (R-1~R-6 반영 완료 · R-7 = serving SPEC 리뷰분 2026-07-29)

> 전부 **PRD-FDH-7이 2026-07-21·22 확정된 전역 결정을 반영하지 않아 생긴 것**이다. R-1~R-5는 **2026-07-28 리뷰 라운드 1에서 사용자 명시 승인 후 PRD에 직접 반영**했다(PRD 헤더 개정 이력 참조). PRD 상태는 Approved 유지 — 범위 확장이 아니라 상류 정본과의 정합이다.

| # | PRD 문면 | 어긋나는 정본 | 처리 |
|---|---|---|---|
| R-1 | FR-6·US-3.3 "진행도 초과 회차로의 이동을 **차단**해야 한다(상한 = 진행도)" | `decisions.md D-40`("두 축 대소 제약 없음 — 최근 조회 > 진행도 정상") · `decisions.md D-18`·`backend/api.md`("게이팅은 인증이 아니라 게시 시점이 담당") | ✅ **반영** — "차단" 삭제, 이동 상한 = 게시 상한 회차. 경계 N은 사용자가 고르는 값이고 게이팅은 "고른 N 초과 정보 0"이다(LD-1) |
| R-2 | FR-3·US-2.1 헤더에 "**현재 진행도**(시즌N · M화까지)" 표시 | `decisions.md D-31`("가이드 화면에 현재 진행도를 드러내는 표시를 두지 않는다") | ✅ **반영** — 헤더 항목에서 진행도 삭제(LD-8) |
| R-3 | (누락) 진행도 선언 요구가 없다 · §6 "동시성·감사 N/A — **읽기 전용 조회로 쓰기·상태 변경이 없다**" | `decisions.md D-31`("갱신 경로는 가이드의 '여기까지 봤어요!' 버튼 하나뿐") · `ARCH-FDH-28 §5` · Jira FDH-28("FDH-7은 선언 버튼의 발원 화면") | ✅ **반영** — **FR-14·US-2b 신설** + §6 동시성 문면 정정(쓰기 1건 존재, 단일 값 upsert·마지막 쓰기 승이라 제어 불요) + SC-2에 FR-14 편입 |
| R-4 | FR-4·US-2.2·SD-6 "**FDH-27** 공용 회차 선택 모달을 호출" | `ARCH-FDH-26` 열린사항(2026-07-23 택일 — 1차 잠정 소유 = FDH-26 · `SPEC-FDH-26-episode-dialog`/FDH-100) | ✅ **반영(변형 채택)** — 사용자 택일로 **소유 스토리 이름을 PRD 문면에서 제거**했다(FDH-26으로 바꿔 박는 대신). 소유가 또 옮겨도 PRD가 안 흔들린다. SD-6 본문은 갱신 반영 |
| R-5 | FR-10 후반 "블록의 일시적 로드 실패는 **그 블록만 재로딩**" · NFR-3 "한 블록의 로드 실패가 페이지 전체 실패로 번지지 않아야" | LD-1(단일 조회 1콜 · 격리 단위 = 페이지 — 사용자 택일 2026-07-28) | ✅ **반영** — 전송 실패는 페이지 단위(셸 생존 + 본문 오류·재시도). **데이터 부재 블록의 조용한 숨김(SD-5)은 그대로 유지** |
| R-6 | §7 영향·§8 의존성 "FDH-27(회차 선택 모달 소비 · 라우팅 인입)" | LD-2·LD-3(FDH-7은 URL 스킴을 공개할 뿐 FDH-27을 소비하지 않는다) | ✅ **반영**(라운드 2) — FDH-27을 **아웃바운드 호출자**로 재분류하고 §8 의존성 목록에서 뺐다. FDH-27 진척이 이 스토리를 막지 않는다 |
| R-7 | FR-3·§0·§2·US-1.3·US-2.1 "작품 헤더에 **완결 여부**" | `SPEC-FDH-7-serving`이 §7 위임("완결 여부 원천 확인")을 수행한 결과 — 원천 컬럼이 실물·전역 모두 부재였고 전역 `data-model.md`가 `anime.is_completed`를 "소비처 없음"으로 **의도적 제거**한 상태였다 | ✅ **반영**(2026-07-29) — 컬럼 재도입 대신 **요구에서 걷었다**(1차 미노출). 전역 스냅샷 무변경. 총 화수·회차 제목의 D-22 예외는 유지 |

### 합동 확정 제안 — ~~ARCH-FDH-9 §4.4 중복분 정리~~ **기각(2026-07-28 리뷰 라운드 2)**

- 제안 내용이었던 것: `ARCH-FDH-9 §4.4`의 작품 메타 아이템이 총 화수·완결 여부를 담아 `yris_core.anime`와 중복하므로(`decisions.md D-37` 3항 사본 금지) 게시 상한 회차만 담도록 정리하자는 것.
- **기각 사유**(사용자 판정): 그 필드를 **현재 어느 소비자도 읽지 않는다** — FDH-7은 LD-10에 따라 총 화수·완결을 `yris_core.anime`에서만 읽고, 어드민 조회는 전부 스테이징 소관이다. 게시 시점 스냅샷으로 읽을 여지도 있어 사본이라 단정하기 어렵다. **Approved 문서를 실해 없는 항목으로 열지 않는다.**
- **재상정하지 않는다**(`review-loop.md` — 기각된 발견은 새 근거가 생겼을 때만 새 발견으로). 새 근거가 될 조건: 어떤 소비자가 그 필드를 실제로 읽기 시작하면 두 원천이 갈릴 수 있어 그때 다시 본다.

### 수거 대장 (선행 PRD `[범위 밖 — ARCH]` + 전역 🔴/🟡 — 전량 처리)

| # | 수거 대상 | 출처 | 처리 |
|---|---|---|---|
| 1 | 게이팅 뷰 조회 API 형태·리소스 설계 | PRD §7 | **확정** — LD-1 · §5.1 |
| 2 | 블록 게이팅 태깅 입도(회차형/누적형) | PRD §7 · 전역 🟡 | **해소 판정** — 계층이 달라 택일 대상이 아니었다. `decision.md` 갱신 제안 |
| 3 | 가이드 URL 스킴(경로·언어 세그먼트) | PRD §7 · `ARCH-FDH-26` 열린사항 | **확정** — LD-2 · §5.0 · `decision.md` SD-10 |
| 4 | DynamoDB 키 설계 | PRD §7 · 전역 🔴(`decisions.md D-19`) | **확정** — LD-11 · §4.1 · `decision.md` 갱신 제안 |
| 5 | 도메인 ERD(작품·시즌·회차·블록·게시 상태) | PRD §7 · `data-model.md` §2.2 | **확정** — LD-5 · §4.2·§4.3 · `decision.md` 갱신 제안(`absolute_number` 신설) |
| 6 | 블록 렌더러 레지스트리 구조 | PRD §7 | **확정** — LD-4 |
| 7 | 관계도 그래프 라이브러리 선정 | PRD §7 · Jira "스파이크" | **부분 확정** — LD-12가 계약·후보·판정 기준 고정, **선정은 SPEC 스파이크로 명시 이연** |
| 8 | 게이팅 캐릭터 이미지 서빙 방식 | PRD §7·§8 · 전역 🔴 · SD-3 종속 | **확정** — `decision.md` SD-8(공개 CDN 비서명) |
| 9 | 가이드 렌더 방식(CSR/프리렌더/SSR) | PRD §7·§8 · SD-7 | **확정** — LD-6(CSR). 여기서 열린 SEO 공백은 `decision.md` SD-9 🔴로 승격 |
| 10 | NFR-1 반응형 브레이크포인트 | PRD §6 | **해소(인용)** — `ARCH-FDH-26` §3 확정값(Tailwind 4 기본)을 §2·§3·§8이 인용. 정본 승격은 그쪽 소관 |
| 11 | 성능·계측 구체 목표·계측 지점 | PRD §6 | **부분 확정** — §2가 전역 정본 인용(p95 300ms·CLS 0.1·LCP 해제). **계측 지점은 🔴 유지 + 사유**(FDH-10 종속 — 열린 사항) |
| 12 | 게이팅 강제 방식·ArchUnit 게이팅 룰 | 전역 🔴(`decisions.md` 미해결) | **서빙측 해소** — LD-7 · `decision.md` 갱신 제안. 어드민 ungated 예외 범위는 잔여 |
| 13 | 정적 서빙 파생 — soft-hide 재생성 트리거·범위 | 전역 🔴 · `ARCH-FDH-9 §5`가 서빙 ARCH로 위임 | **서빙측 해소** — LD-11 · `decision.md` 갱신 제안. 장편 비용(FDH-9)·검색 경로(FDH-27)는 잔여 |
| 14 | 이어보기 소비 계약의 스토리 간 어긋남 | 전역 🔴(`decisions.md D-40` 주의) | **🔴 유지 + 사유** — FDH-7은 최근 조회 발생 트리거만 내고 이어보기 화면을 소유하지 않아 당사자가 아니다(열린 사항) |
| 15 | 어드민 크로스 DB 접근 수단·트랜잭션 경계 | 전역 🔴(`decisions.md D-37` 미결 ①·`D-44`) | **🔴 유지 + 사유** — 가이드 서빙은 크로스 DB 접근이 없어 직접 종속되지 않는다(열린 사항) |
| 16 | 스토리 장부 🔴 SD-n | `decision.md` | **해당 없음** — SD-1~SD-7 전량 🟢였다. SD-3의 종속 🔴는 #8이, SD-7의 긴장은 #9가 처리 |

## 8. 비기능 대응 방안 (How NFRs are met)

- **(→NFR-1 반응형)** CSS 경계 = Tailwind 4 기본(`story/FDH-26/architecture.md` §3 인용). 블록 렌더러는 모바일 base 우선으로 작성하고 관계도만 뷰포트별 상호작용이 갈린다(전체화면 — FR-7). PRD가 `[범위 밖 — ARCH]/design-system` 두 수신처를 열어 뒀고 값의 정본은 design-system이다.
- **(→NFR-2 접근성)** `frontend/design-system.md` §7 체크리스트 준수 — 클릭되는 것은 Astryx `Button`/라우터 `<Link>`(`<div onClick>` 금지), 블록 목차는 앵커 링크, 관계도는 키보드 탐색이 라이브러리 판정 기준에 포함된다(LD-12). 지키면 `getByRole` 쿼리가 따라온다.
- **(→NFR-3 부분 실패 격리)** **데이터 부재만 격리한다** — 반려·격리로 빠진 블록은 응답에 없어 조용히 숨겨지고(SD-5), 전 블록 부재는 "준비 중"으로 흡수된다(SD-4·§4.4 불변식 4). 전송 실패의 페이지 단위 취급은 LD-1의 명시된 대가이고 R-5로 PRD를 정정한다.
- **(→NFR-4 인증 장애 격리)** 가이드 조회가 **optional 인증**이라 인증 하위 시스템이 죽어도 열람 경로가 산다(§5.1) — 잃는 것은 최근 조회 기록과 착지 정확도뿐이고 착지는 1화로 폴백한다(LD-9). `auth.md` 유저 API fail-open과 같은 방향이다.
- **(→C-1 게이팅)** 서빙에 판정 로직을 두지 않는 것 자체가 대응이다(LD-7) — 강제 지점이 게시 시점 한 곳으로 모여 있고, 서빙 불변식은 "요청한 N 아닌 키를 섞지 않는다" 하나로 테스트 가능하다. 캐릭터 이미지도 같은 원리로 payload에 들어간 키만 도달한다(`decision.md` SD-8).
- **(→성능)** 조회당 LLM·fold 0(`decisions.md D-20` 구조적 보장) + DynamoDB Query 1콜 + PG 조회 1회. p95 계측은 FDH-10 종속이며 이 스토리 SPEC에 응답 시간 단언 케이스를 두지 않는다.
- **(→관측성)** 렌더러 레지스트리 miss(LD-4)와 "준비 중" 진입(SD-4), 404 사유(§5.1)를 Datadog 이벤트로 발행한다 — "조용히 빠진 블록"·"준비 안 된 회차"가 지표로 잡히지 않으면 SD-5의 무음 정책이 곧 무관측이 된다.

## 9. 시퀀스 다이어그램 (Key Flows)

### 9.1 가이드 조회 (→FR-1·3·5·13 · LD-1·LD-10)

```mermaid
sequenceDiagram
  autonumber
  actor U as 사용자
  participant FE as core-web — 가이드 라우트
  participant API as core-api — guide 도메인
  participant PG as yris_core
  participant DDB as DynamoDB 게시본
  participant PR as progress 도메인 (FDH-28)

  U->>FE: /anime/42/guide/1/5 진입
  FE->>API: GET /v1/anime/42/guide?season=1&episode=5&lang=ko
  API->>PG: 작품 메타 + 회차 해석 (season_number, episode_number → absolute_number)
  PG-->>API: 제목·커버·총화수·완결·회차제목 · N=5
  par 독립 호출
    API->>DDB: Query(PK = 42#ko#5)
    API->>DDB: GetItem(PK = 42#meta)
  end
  DDB-->>API: 블록 view 5건 · 게시 상한
  API-)PR: 최근 조회 기록 (best-effort · 토큰 있을 때만)
  API-->>FE: 200 { anime, episode, publishedCeiling, blocks[] }
  FE->>FE: blocks 순회 → 레지스트리 조회 → hit만 렌더
  FE-->>U: 헤더 · 목차 · 블록 · 페이저 · 선언 버튼
```

### 9.2 회차 미지정 진입의 착지 (→FR-1·2 · LD-9)

```mermaid
sequenceDiagram
  autonumber
  actor U as 사용자
  participant FE as core-web — 착지 라우트
  participant H as FDH-28 reading-history / 로컬 어댑터
  participant G as 가이드 본체 라우트

  U->>FE: /anime/42/guide (이어보기·카드·검색에서)
  alt 로그인
    FE->>H: GET /v1/users/me/reading-history
    H-->>FE: landing = 최근 조회 (없으면 진행도)
  else 비로그인
    FE->>H: 로컬 어댑터 조회
    H-->>FE: landing 또는 없음
  end
  Note over FE: landing 없음 → 1화 (domain.md §0 하한)
  FE->>G: throw redirect /anime/42/guide/1/5
  G-->>U: 9.1 흐름
```

### 9.3 "준비 중" · 404 분기 (→FR-9·11 · SD-4)

```mermaid
sequenceDiagram
  autonumber
  participant API as core-api
  participant PG as yris_core
  participant DDB as DynamoDB

  API->>PG: 작품·회차 실존 조회
  alt 작품 없음 · 미게시 · 회차 실존 안 함
    PG-->>API: 없음
    API-->>API: 404 guide-not-found (세 사유 구분 불가 · 로그에만 실제 사유)
  else 실존
    API->>DDB: Query(PK = anime#lang#N)
    alt 아이템 0건
      DDB-->>API: 빈 결과
      API-->>API: 200 · blocks: []  → FE가 "준비 중" (SD-4)
    else 아이템 있음
      DDB-->>API: 블록 view
      API-->>API: 200 · blocks[…]
    end
  end
```

> 상향 폴백은 어떤 분기에도 없다(SD-4 — C-1). 하위 게시본·1화로의 자동 폴백도 없다.

## 10. AI 품질·평가·비용 인프라 (AI Quality / Eval / Cost Infra)

**해당 없음** — AI 서브시스템이 아니다. 이 화면은 조회 경로에서 LLM을 호출하지 않으며(`decisions.md D-03`·`D-20`), Eval 하네스·judge 운영·모델 비용은 전부 FDH-9 소관이다(`ARCH-FDH-9 §10`).

## 11. 슬라이스 분해 & 후행 SPEC 매핑 (Slices & SPEC Mapping)

**후행 SPEC 목록**: `SPEC-FDH-7-serving` · `SPEC-FDH-7-guide-shell` · `SPEC-FDH-7-block-registry` · `SPEC-FDH-7-character-graph` · `SPEC-FDH-7-progress-declaration`

**슬라이스 × FR 커버리지**:

| 슬라이스 (SPEC 키) | 도메인 | 커버하는 FR | 유형 | 태스크 키 |
|---|---|---|---|---|
| `SPEC-FDH-7-serving` | BE | FR-1 · FR-2 · FR-9 · FR-11 · FR-13 (+ §4.1 키 · §5.1 계약 · LD-5 변환 · LD-7 룰) | 결정론 | `FDH-116` |
| `SPEC-FDH-7-guide-shell` | FE | FR-3 · FR-4 · FR-6 · FR-9 · FR-12 (라우트·URL 스킴·헤더·목차/앵커·페이저·"준비 중"·모달 연동·챗봇 목업) | 결정론 | `FDH-117` |
| `SPEC-FDH-7-block-registry` | FE | FR-5 · FR-8 · FR-10 (레지스트리·표준 10종 렌더러·필러 오버레이 배지·데이터 부재 숨김) | 결정론 | `FDH-118` |
| `SPEC-FDH-7-character-graph` | FE | FR-7 (라이브러리 스파이크 · 이미지 노드 · 이름칩 폴백 · 전체화면) | 결정론 | `FDH-119` |
| `SPEC-FDH-7-progress-declaration` | FE | **FR-14**(진행도 선언 버튼 · FDH-28 계약 소비 — R-3 반영으로 신설) | 결정론 | `FDH-120` |
| **미커버 FR** | — | **없음** — FR-1~14 전수가 위 슬라이스에 잡힌다 | — | — |

- **태스크 키 전량 미발급**: FDH-7 하위에는 `FDH-36`(PRD)·`FDH-37`(ARCH) 둘뿐이고 구현 태스크가 없다(2026-07-28 Jira 실측). `conventions.md`의 "SPEC 슬라이스는 기존 Jira 태스크 키와 1:1"(구 D-57)에 따라 **키 발급이 SPEC 착수의 선행**이며, 발급 후 후행 SPEC 파일 위치(`story/fdh-7-가이드-페이지/<task-dir>/spec.md`)가 그 키에 묶인다.

**순서 제약** — **[실측] 외부 선행 대부분이 이미 충족됐다.**

| 선행 | 상태(`origin/develop` 2026-07-28) | 이 스토리에 남는 것 |
|---|---|---|
| FDH-26 `setup`(FDH-97) — Astryx | ✅ **충족** — 설치·테마 완료 | 없음 |
| FDH-26 `shell`(FDH-98) — 공통 셸 | ✅ **충족** — `routes/__root.tsx` 실재 | 가이드 라우트를 그 아래 붙이기 |
| FDH-26 `be-setup`(FDH-109) — 디템플릿·Flyway·테스트 티어 | ✅ **충족** — V1~V4 · `src/integrationTest` 동작 | DynamoDB SDK 도입은 **`serving`이 처음**이라 이 슬라이스 몫 |
| FDH-28 `progress-be`(FDH-104) — 선언 API·인증 래퍼 | ✅ **충족** — `ProgressController` · `lib/api-client.ts` | 계약 소비만 |
| FDH-26 `episode-dialog`(FDH-100) — 회차 선택 모달 | ⬜ **미착수** | 하드 게이트 아님 — 모달 없어도 페이저·회차 축 네비로 회차 이동 성립(LD-3) |

**내부 순서**
- **`serving` → FE 4개**(계약 고정). MSW 목으로 병행 가능해 하드 게이트는 아니다.
- **`block-registry` → `character-graph`.** 관계도는 레지스트리에 등록되는 블록 1종이라 컨테이너 계약이 먼저 서야 한다.
- **`serving`의 마이그레이션은 두 묶음이다**(§4.2) — ① **전역 🟢 형태로의 정렬**(`season`·`episode` 컬럼 rename + `anime_id`·`title_translation_id` 추가) ② **이 ARCH의 신규분**(`absolute_number`). ①은 실물이 전역 확정을 안 따라온 분의 상환이라, 작품 온보딩 스토리가 서면 그쪽으로 이관될 수 있다(V3가 스스로 "임시분·이관 대상"이라 밝혔다).
  - ⚠️ **rename은 파괴적 변경이다.** 실물 `number` 컬럼을 읽는 코드가 `yris-core-api`에 이미 있는지 `serving` SPEC이 착수 시점에 확인한다 — 실측 시점(`d642d82`)에 `episode`를 읽는 도메인 코드는 없었으나 `develop`이 계속 움직인다.
  - `title_translation_id`가 NULL 허용이라 온보딩이 제목을 채우기 전에도 마이그레이션·조회가 성립한다.

---

## 열린 사항 (Review 전 해소 / 정본 개정)

- **[해소 — 2026-07-28 리뷰 라운드 1]** ~~선행 PRD 역류 6건~~ → **R-1~R-5 반영 완료**(사용자 명시 승인 · PRD 헤더 개정 이력). **R-6만 잔여**로 라운드 2 재상정 — 라운드당 판정 상한 5건 때문이지 판정이 갈려서가 아니다.
- **[기각 — 2026-07-28 리뷰 라운드 2]** ~~`ARCH-FDH-9 §4.4` 작품 메타 아이템 중복분 정리~~ → **기각**(§7). 어느 소비자도 그 필드를 읽지 않아 실해가 없고, Approved 문서를 실해 없는 항목으로 열지 않는다. 재상정 조건 = 어떤 소비자가 그 필드를 실제로 읽기 시작할 때.
- **[승급 대기 — full 적대 검증]** 이 문서는 전역 🔴를 4건 닫고(DDB 물리 키·이미지 서빙·게이팅 강제·soft-hide 전파) C-1 안전 경로에 닿는 데이터 계약 문서다. `review-loop.md`가 "승급(Approved) 직전이나 치명 영역 문서"에 권장한 **N렌즈 적대 검증을 Approved 전에 1회** 돌릴 것을 남긴다(라운드 1·2는 quick으로 진행).
- **[전역 승격]** §4.1 DynamoDB 물리 키 · §4.2 `episode` 형태 → 승인 시 `data-model.md`로 승격(`decisions.md D-19`가 "합동 확정 후 data-model 승격"으로 지정, `data-model.md` §5 #8이 DynamoDB 테이블 설계의 확정처를 서빙 ARCH로 지정).
- **[전역 승격]** 반응형 CSS 브레이크포인트는 `ARCH-FDH-26` 열린사항이 이미 `design-system.md` 승격 대상으로 잡았다 — 이 문서는 인용만 하고 중복 제안하지 않는다.
- **[미결 유지 — 사유 있음]** 전역 🔴 **이어보기 소비 계약의 스토리 간 어긋남**(`decisions.md D-40` 주의 — FDH-26 `SD-4`·`SD-6`이 전역과 다른 이어보기 설계를 스토리 로컬로 보류 중). FDH-7은 최근 조회의 **발생 트리거**만 내고 이어보기 화면을 소유하지 않아 이 어긋남을 닫을 당사자가 아니다. 다만 LD-9가 `reading-history`의 `landing`을 착지 입력으로 쓰므로, 그 계약이 바뀌면 LD-9가 연쇄 수정 대상이다.
- **[미결 유지 — 사유 있음]** 전역 🔴 **정적 서빙 파생** 중 soft-hide 서빙 전파 외의 잔여분(장편 페이지 생성 비용 · 검색 경로 재설계) — 검색은 FDH-27, 생성 비용은 FDH-9 소관이라 이 문서가 닫지 않는다. 서빙측 몫만 LD-11이 닫았다.
- **[미결 유지 — 전역 종속]** 전역 🔴 **어드민 크로스 DB 접근 수단·트랜잭션 경계**(`decisions.md D-37 미결 ①`·`D-44`) — 가이드 서빙은 크로스 DB 접근이 없어(자기 DB `yris_core` + DynamoDB 읽기) 직접 종속되지 않으나, 작품 축에 실데이터가 생기려면 어드민 온보딩 쓰기가 먼저 돌아야 한다.
- **[미결 — FDH-10 종속]** 서빙 응답 시간 관측 수단 부재 — §2의 p95 < 300ms를 읽을 지표가 아직 없다(`ARCH-FDH-26` 열린사항과 같은 항목). 이 스토리 SPEC에 응답 시간 단언 케이스를 두지 않는 근거다.
- **[미결 — 인프라]** DynamoDB **테이블 물리명·용량 모드·PITR**은 `[범위 밖 — 인프라(FDH-10 · FDH-63)]`. 이 문서는 논리 키 설계만 확정한다.
- **[미결 — 디자인 선행]** 가이드 화면의 스켈레톤·로딩 표현 — `ARCH-FDH-26`이 "섹션별 스켈레톤 도입 여부 자체가 디자인 선행 미결"로 열어 둔 항목과 같은 계열이다. LD-1로 로딩 단위가 페이지 하나라 라우터 레벨 pending으로 충분할 수 있고, 도입 여부가 닫힌 뒤 `guide-shell` SPEC이 명문화한다.
- **[Figma 정합 — 2026-07-30 검사 완료]** 시안 정본 = Figma · FDH-7 Guide (node 607-2). 6프레임 전수 대조(메타데이터 + 스크린샷) 결과: **진행도 표시는 시안에 없다**(초판 우려 해소 — LD-8 정합) · 블록 10종·헤더 구성·페이저·오버레이 전체화면·비로그인 1화 하한 전부 정합. **검사 반영 개정 3건(사용자 확정)**: ① 장르 chip 채택(SD-12 — §5.1 `genreCode`) ② 비로그인 안내 배너 채택(`guide-shell` SPEC — 문구는 SPEC 비정의) ③ 관계도 전체화면 = 비-데스크톱 뷰포트만(`character-graph` SPEC — 1440 인라인 정본 · 768 착수 실측). **시안 정정·보강 대상(디자인 몫)**: 「완결」 chip 제거(R-7 위반 — 4프레임) · 선언 버튼("여기까지 봤어요!" FR-14)·챗봇 목업(FR-12)·"준비 중"(FR-9)·필러 오버레이(FR-8)·오류 화면 시안 부재 · 관계도 이미지 노드 기본형 미표현(SD-3 — 이름칩만 그려짐, 계약은 이미지 노드 유지로 사용자 확정). **로딩 스켈레톤 시안 도착** — 위 [미결 — 디자인 선행]의 입력이 생겼다(도입 택일은 별도). **페이저 회차 제목**(잔여 판정이었던 것): **계약 확장으로 해소**(2026-07-30 택일) — `prev`/`next`에 `title`(nullable) 추가(§5.1 · D-22 예외라 게이팅 안전).
- **[해소 — 2026-07-28 lavish 리뷰]** ~~LD-14 회차 제목 저장 형태~~ → **번역 포인터 `episode.title_translation_id`**(사용자 택일). 이후 상류 대조에서 **전역 `data-model.md` §2.2가 2026-07-26에 이미 🟢로 확정**해 둔 것이 확인돼, LD-14의 지위를 *신규 결정* → *전역 확정의 적용*으로 내렸다. API가 렌더용 문자열만 내리는 계약은 이 ARCH 몫으로 남는다.
- **[미결 유지 — 전역 종속]** `decisions.md D-43`의 **i18n 3분류 문면과 확정 스키마의 어긋남**(소싱 텍스트를 병기 컬럼으로 분류했으나 `anime`·`episode` 모두 번역 포인터로 🟢 확정). 문면 재정리는 전역 몫 — `decision.md` SD-11 참조.
- **[전역 변경 제안 — 신규]** **`episode.absolute_number`가 전역 🟢 스냅샷에 없다.** `data-model.md` §2.2 `episode` 행이 2026-07-26에 확정됐는데 통산 경계 N 컬럼이 빠져 있다. DynamoDB 게시본 키의 축이 통산 N이라(`ARCH-FDH-9 §4.4` Approved) 이 컬럼 없이는 서빙 변환이 매 조회 집계가 된다. **컬럼 유지로 택일**(2026-07-28 리뷰)했고 `decision.md`에 변경 제안으로 올렸다.
- **[TODO — 회수 조건 있음]** **TMDB 표기 의무**(`constraints.md` C-6, 2026-07-26 신설). 로고 표시 + 고지문(*"This product uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB."*)이 **수익화와 무관하게 지금 적용된다**고 못 박혔고 표기 위치는 미정이다. FDH-7이 당사자인 이유 = **회차 제목이 TMDB 소싱**(`data-model.md` §2.2)이고 FR-3이 그것을 노출한다. **이 ARCH는 지금 소유를 확정하지 않고 TODO로 둔다**(2026-07-28 택일). *회수 조건 = 표기 위치가 전역에서 정해질 때, 또는 1차 출시 전 법무 확인 묶음이 돌 때. 그때 이 화면이 지는 몫이 있는지 판정한다.*
- **[규약↔구현 드리프트 — 전역]** `backend/api.md`가 "**성공 상태코드 200 통일 · 201·204로 세분하지 않는다**"를 확정 규칙으로 두는데, 실측상 `ProgressController`·`UserProfileController`가 **`204 No Content`**를 낸다. FDH-7이 선언 버튼으로 그 계약을 소비하므로 당사자다. 규약을 고칠지 구현을 고칠지는 **`backend/api.md` 소유(백엔드 공통)** 몫이라 이 ARCH가 닫지 않고 드러낸다.
- **[타 스토리 역반영 완료 — 2026-08-17]** `ARCH-FDH-145`(블록 노출 설정)가 이 문서 4곳을 직접 고쳤다(헤더 🔗 항목 참조). **이 문서가 새로 지는 구현 몫은 `SPEC-FDH-145-serving` 슬라이스가 진다** — `guide` 도메인의 구성 조회·정렬·필터 추가와 LD-7 ArchUnit 룰 문면 반영이 그쪽 산출물이고, FDH-7의 기존 5개 슬라이스는 범위가 늘지 않는다. `SPEC-FDH-7-serving`(FDH-116)이 이미 머지된 상태라면 그 SPEC의 케이스 표에 순서·필터 케이스를 더할지는 FDH-145 착수 시 판정한다.
- **[실측 기준선]** 이 문서의 `[실측]` 표기는 전부 **2026-07-28 `origin/develop`** 기준이다(core-web `670d634` · core-api `d642d82`). `develop`은 계속 움직이므로 각 SPEC이 착수 시점에 자기 전제를 재확인한다. **2026-08-17 FDH-145 작업의 재실측**: `yris-core-api`에 `V5`~`V8`이 추가돼 있고 **`guide` 도메인이 구현 완료**다(`GuideService`·`GuideCatalogRepository`·`GuideViewRepository`·`EpisodeAxisResolver`·`EpisodeListService`). §4.2가 예고한 `episode` ALTER 두 묶음(정렬 ①·`absolute_number` ②)은 `V6`·`V7`로 **전부 반영됐다** — 이 문서의 "미착수" 서술이 그 범위에서 낡았다.
- **[참조 정합 — 타 문서]** `story/FDH-26/architecture.md` §6 LD-7이 렌더 모델의 원본을 "전역 `decisions.md D-40`"으로 인용하는데, **현재 `decisions.md` D-40은 진행도·최근 조회 축 분리(2026-07-22)**다. 렌더 결정은 `architecture.md` 인프라 절로 이관돼 "구 결정 로그의 D-40 두 번째 정의"로 표기돼 있다(같은 번호의 두 정의). 이 ARCH는 렌더를 인용할 때 항상 `architecture.md` 인프라 절을, 축 분리를 인용할 때만 `decisions.md D-40`을 쓴다. **LD-7 문면 정정은 FDH-26 소관**이라 기록만 남긴다.
- **[인덱스 정합 — 타 스토리]** `story/README.md`의 FDH-26 ARCH 열이 `—`인데 `story/FDH-26/architecture.md`(Review)가 실재한다. 기계 유지 인덱스의 스테일이며 **FDH-26 소관**이라 이 스토리가 고치지 않는다.
