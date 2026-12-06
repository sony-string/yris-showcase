# yris-core-web

Yris 인증/가이드 프론트엔드 — 사용자 웹 SPA (가이드·검색·메인). Vite + React + TypeScript.

## 기술 스택

| 영역             | 도구                                                       |
| ---------------- | ---------------------------------------------------------- |
| 빌드 도구        | [Vite](https://vite.dev) 8                                 |
| UI               | [React](https://react.dev) 19 + TypeScript 6               |
| 라우팅           | [TanStack Router](https://tanstack.com/router) (파일 기반) |
| 서버 상태        | [TanStack Query](https://tanstack.com/query)               |
| 클라이언트 상태  | [Zustand](https://zustand.docs.pmnd.rs)                    |
| API 모킹         | [MSW](https://mswjs.io)                                    |
| 스키마 검증      | [Zod](https://zod.dev) 4                                   |
| 스타일           | [Tailwind CSS](https://tailwindcss.com) 4                  |
| 단위/통합 테스트 | [Vitest](https://vitest.dev) + Testing Library             |
| E2E 테스트       | [Playwright](https://playwright.dev)                       |

## 사전 요구사항

- Node.js **20.19+** 또는 **22.12+** (권장: 최신 LTS)
- npm 10+

## 시작하기

```bash
npm install                  # 의존성 설치
npx playwright install       # E2E용 브라우저 다운로드 (최초 1회)
npm run dev                  # 개발 서버 → http://localhost:5173
```

개발 모드에서는 [MSW](https://mswjs.io)가 `/v1/*` 요청을 가로채 목 데이터를 돌려주므로
백엔드 없이 바로 화면을 확인할 수 있다.

## 로컬 실행 — 목 / 실서버

목이 **기본값**이다. 백엔드 없이 화면을 만드는 것이 기본 작업 형태이고 E2E 스위트도 목 위에서 돈다.
끄는 경로는 `npm run dev:live` 하나뿐이다.

| 명령               | 목  | `/v1` 요청이 가는 곳                            |
| ------------------ | --- | ----------------------------------------------- |
| `npm run dev`      | 켬  | 서비스 워커(`src/mocks/handlers.ts`)에서 끝난다 |
| `npm run dev:live` | 끔  | dev 프록시 → `http://localhost:8080` (core-api) |

### 스위치는 env가 아니라 빌드 타임 상수다

`npm run dev:live` = `vite --mode live`. 이 모드를 `vite.config.ts`의 `define`이 전역 상수
`__YRIS_MOCKS_ENABLED__`로 박고, `src/main.tsx`가 그 상수를 보고 워커 기동을 건너뛴다.

**`import.meta.env`로는 안 된다.** TanStack 라우터 플러그인이 그 객체를 고정 값으로 통째 치환한다 —
dev 서버가 실제로 내려주는 변환 결과가 이렇다(실측 2026-07-26):

```text
import.meta.env = {"BASE_URL":"/","DEV":true,"MODE":"development","PROD":false,
                   "SSR":false,"TSS_INLINE_CSS_ENABLED":"false"};
```

`VITE_*`가 하나도 실리지 않고, `--mode live`로 띄워도 `MODE`가 `"development"`로 박혀 있다.
그래서 `VITE_ENABLE_MSW` 같은 env 스위치도, `MODE` 분기도 클라이언트까지 닿지 않는다.
`define`은 별개 키라 그 치환과 부딪히지 않는다.

> 위 실측은 **dev 서버 한정**이다. 프로덕션 빌드(`vite build`)는 `VITE_*`를 정상적으로
> 인라인한다(실측 2026-07-29 — 당시 이 레포에 `.env`가 없어 dev에서 키가 비어 보였던 것).
> 배포 워크플로(`.github/workflows/deploy.yml`)가 이 경로로 API 오리진을 주입하고,
> 빌드 직후 산출물 grep으로 인라인을 검증한다.

### 실서버 연결은 CORS가 아니라 dev 프록시로 한다

`vite.config.ts`의 `server.proxy`가 `/v1`을 `localhost:8080`으로 넘긴다. BE에 CORS를 여는 대신
프록시를 택한 이유 둘:

1. 허용 오리진·자격증명 정책은 **배포 토폴로지에 딸린 결정**이라 이 슬라이스가 발명할 것이 아니다.
2. 브라우저가 보는 오리진이 하나로 유지돼, 프리플라이트 유무 같은 차이가 **로컬에만 존재하는 상태**를
   만들지 않는다.

> ⚠️ **`VITE_API_BASE_URL`은 비워 둔다 — 로컬 dev 한정 규칙이다.** 여기에 `http://localhost:8080`을
> 적으면 요청이 프록시를 우회해 크로스 오리진이 되고, 로컬 BE 기본 설정의 허용 오리진과 어긋나면
> 브라우저가 막는다. **배포 빌드는 반대다** — deploy.yml이 `VITE_API_BASE_URL=https://api.yris.live`를
> 주입하고, core-api가 `https://yris.live` 오리진을 CORS로 허용한다.

### 실서버로 화면 보기 — 순서

```bash
# 1) BE 띄우기 (별 터미널, ../yris-core-api)
YRIS_ASSET_BASE_URL=https://cdn.yris.test ./gradlew bootTestRun

# 2) 시드 넣기 — 빈 DB로 뜨므로 이걸 안 하면 섹션이 0개다
scripts/seed-local.sh

# 3) FE 띄우기 (여기)
npm run dev:live
```

1)의 `YRIS_ASSET_BASE_URL`은 목 픽스처의 커버 URL과 **문자 단위로 같게** 맞추는 값이다. 목을 켜고 본
화면과 실서버로 본 화면이 같아야, 둘이 갈릴 때 그 차이가 곧 결함 신호가 된다.

시드 데이터는 목 픽스처와 같은 3섹션에 **음성 케이스 2건**을 더한 것이다(자세한 건
[`yris-core-api/README.md`](../yris-core-api/README.md#시드-데이터) 참조) — 화면에 안 나오는 것이
정상이다.

## 스크립트

| 명령                        | 설명                                                 |
| --------------------------- | ---------------------------------------------------- |
| `npm run dev`               | Vite 개발 서버 (HMR + MSW 목킹)                      |
| `npm run dev:live`          | 목 끄고 dev 프록시로 core-api(8080)에 붙는다         |
| `npm run lint`              | ESLint (flat config — `eslint.config.ts`)            |
| `npm run format`            | Prettier 일괄 포맷                                   |
| `npm run format:check`      | Prettier 검사 (CI 게이트)                            |
| `npm run build`             | 타입 체크 후 프로덕션 번들을 `dist/` 에 생성         |
| `npm run preview`           | 빌드 결과물을 로컬에서 미리보기                      |
| `npm run typecheck`         | `tsc` 타입 체크만 수행                               |
| `npm test`                  | Vitest 단위/통합 테스트 (1회 실행)                   |
| `npm run test:watch`        | Vitest watch 모드                                    |
| `npm run test:ui`           | Vitest UI                                            |
| `npm run test:e2e`          | Playwright E2E (dev 서버 자동 기동)                  |
| `npm run test:e2e:ui`       | Playwright UI 모드                                   |
| `npm run verify:css-layers` | 빌드 산출물의 `@layer` 순서 검사 (build가 자동 호출) |

CI(PR) 필수 게이트 = **lint → format:check → typecheck → test → build**, 별도 잡으로 E2E.

`typescript`는 **`~6.0.3`에 고정**돼 있다 — 7.x로 올리면 `typescript-eslint`가 로드 시점에 throw 한다.
사유와 해제 조건은 [CLAUDE.md](./CLAUDE.md)를 보라.

## 배포

**태그 기반 CD**다(D-13). 병합 2단(작업 → `develop` → `main`)을 거친 뒤 `main`에 `vX.Y.Z` 태그를
push 하면 `.github/workflows/deploy.yml`이 돈다: 테스트 → 빌드(`VITE_API_BASE_URL` 인라인 + 검증) →
S3 업로드(해시 에셋 immutable / `index.html`·고정명 파일 no-cache, index는 마지막) →
CloudFront 무효화(`/*`) → 스모크.

```bash
git tag v0.1.1 origin/main && git push origin v0.1.1   # 배포는 이 한 줄
```

- **인프라 계약**: 버킷 `yris-prod-guide-web-<account>` · 배포 역할은 yris-infra
  `github-oidc` 모듈(신뢰 정책이 **태그 ref 전용** — 브랜치에서는 배포 불가).
  Repository Variable 두 개가 필요하다: `AWS_DEPLOY_ROLE_ARN`, `CLOUDFRONT_DISTRIBUTION_ID`
  (값은 yris-infra terraform output).
- **재배포·롤백**: `gh workflow run deploy.yml --ref vX.Y.Z` — 해당 태그 소스에서
  재빌드해 배포한다(아티팩트 저장소가 없어 바이트 동일이 아니라 **소스 동일** 재현).
- **배포 후 수동 스모크** (API는 ALB 팀 IP 제한이라 워크플로가 못 본다 — 팀 IP에서):

```bash
curl -is -H "Origin: https://yris.live" https://api.yris.live/v1/main | grep -i '^access-control'
# 기대: access-control-allow-origin: https://yris.live / access-control-allow-credentials: true
```

## 프로젝트 구조

```
yris-core-web/
├─ e2e/                     # Playwright E2E 테스트
├─ public/
│  ├─ favicon.svg
│  └─ mockServiceWorker.js  # MSW가 생성한 Service Worker (npx msw init)
├─ src/
│  ├─ api/                  # 데이터 패칭 + Query 옵션 (fetch → Zod 검증)
│  ├─ components/           # 재사용 UI 컴포넌트
│  ├─ lib/                  # 공용 싱글턴 (QueryClient 등)
│  ├─ mocks/                # MSW 핸들러 / browser(worker) / server
│  ├─ routes/               # 파일 기반 라우트 (TanStack Router)
│  │  ├─ __root.tsx         #   루트 레이아웃 + 네비게이션 + devtools
│  │  ├─ index.tsx          #   "/"
│  │  └─ users.tsx          #   "/users"
│  ├─ schemas/              # Zod 스키마 (+ 추론 타입)
│  ├─ stores/               # Zustand 스토어
│  ├─ test/                 # 테스트 셋업 (jest-dom, MSW 서버)
│  ├─ main.tsx              # 진입점 (Provider 트리, MSW 부팅)
│  ├─ router.tsx           # 라우터 인스턴스 + 타입 등록
│  ├─ routeTree.gen.ts      # 자동 생성 (플러그인) — 커밋됨, 수정 금지
│  └─ styles.css            # Tailwind 진입점
├─ index.html
├─ vite.config.ts           # Vite + 플러그인 + Vitest 설정
├─ playwright.config.ts
├─ tsconfig.json            # 앱(src, e2e)용
└─ tsconfig.node.json       # 설정 파일용 (Node 컨텍스트)
```

## 핵심 컨벤션

### 경로 별칭

`@/` 는 `src/` 를 가리킨다. `import { Counter } from '@/components/Counter'` 처럼 쓴다.
(Vite `resolve.alias` + `tsconfig` `paths` 양쪽에 설정되어 있다.)

### 라우팅 — 파일 기반

`src/routes/` 의 파일이 곧 라우트다. 파일을 추가/이동하면 Vite 플러그인이
`src/routeTree.gen.ts` 를 자동으로 다시 생성한다(개발 서버 실행 중 또는 빌드 시).

- `__root.tsx` — 모든 페이지를 감싸는 루트 레이아웃
- `index.tsx` → `/`, `about.tsx` → `/about`, `posts.$id.tsx` → `/posts/:id`

### 서버 상태 — TanStack Query + Router 로더

데이터 정의는 `src/api/` 의 `queryOptions` 로 모은다. 라우트 로더에서
`ensureQueryData` 로 prefetch 하고, 컴포넌트에서는 `useSuspenseQuery` 로 캐시를 읽는다.
`QueryClient` 는 라우터 컨텍스트로 주입되어 로더에서 접근할 수 있다.

### 클라이언트 상태 — Zustand

UI/세션 상태는 `src/stores/` 의 Zustand 스토어에 둔다. (예: `counter-store.ts`)

### 스키마 검증 — Zod

네트워크 경계에서 응답을 항상 검증한다. `fetch` 결과를 `schema.parse()` 로 통과시키고,
타입은 `z.infer` 로 스키마에서 추론한다 — 스키마가 단일 진실 공급원.

### API 모킹 — MSW

요청 핸들러는 `src/mocks/handlers.ts` 한 곳에 정의하고 두 환경에서 공유한다.

- **브라우저(dev)**: `src/mocks/browser.ts` 의 워커를 `main.tsx` 에서 기동
- **Node(test)**: `src/mocks/server.ts` 의 서버를 `src/test/setup.ts` 에서 기동

브라우저 워커의 on/off는 `VITE_API_BASE_URL`이 아니라 실행 모드로 가른다 — 위
[로컬 실행 — 목 / 실서버](#로컬-실행--목--실서버)를 보라.

### 테스트

- **단위/통합**: 소스 옆에 `*.test.ts(x)` 로 둔다. jsdom 환경, MSW 서버가
  네트워크를 가로챈다. `npm test`.
- **E2E**: `e2e/*.spec.ts`. Playwright가 dev 서버를 자동 기동한다. `npm run test:e2e`.

## 참고

- `src/routeTree.gen.ts` 는 자동 생성 파일이다. **직접 수정하지 말 것.** 라우트 구조가
  바뀔 때만 내용이 갱신되며, 신규 클론에서 타입 체크가 바로 통과하도록 커밋해 둔다.
