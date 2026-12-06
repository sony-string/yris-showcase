# yris-react-web-template

Vite + React + TypeScript 기반 SPA 템플릿.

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

- Node.js **22.22+** 또는 **24.15+** (권장: 24 LTS, CI와 같다 — Vitest 5·jsdom 30은 25를 지원하지 않는다)
- npm 10+

## 시작하기

```bash
npm install                  # 의존성 설치
npx playwright install       # E2E용 브라우저 다운로드 (최초 1회)
npm run dev                  # 개발 서버 → http://localhost:5173
```

개발 모드에서는 [MSW](https://mswjs.io)가 `/api/*` 요청을 가로채 목 데이터를 돌려주므로
백엔드 없이 바로 화면을 확인할 수 있다.

## 스크립트

| 명령                  | 설명                                         |
| --------------------- | -------------------------------------------- |
| `npm run dev`         | Vite 개발 서버 (HMR + MSW 목킹)              |
| `npm run build`       | 타입 체크 후 프로덕션 번들을 `dist/` 에 생성 |
| `npm run preview`     | 빌드 결과물을 로컬에서 미리보기              |
| `npm run typecheck`   | `tsc` 타입 체크만 수행                       |
| `npm test`            | Vitest 단위/통합 테스트 (1회 실행)           |
| `npm run test:watch`  | Vitest watch 모드                            |
| `npm run test:ui`     | Vitest UI                                    |
| `npm run test:e2e`    | Playwright E2E (dev 서버 자동 기동)          |
| `npm run test:e2e:ui` | Playwright UI 모드                           |

## 프로젝트 구조

```
yris-react-web-template/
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

실제 백엔드에 붙이려면 `.env` 에 `VITE_API_BASE_URL` 을 설정한다(`.env.example` 참고).

### 테스트

- **단위/통합**: 소스 옆에 `*.test.ts(x)` 로 둔다. jsdom 환경, MSW 서버가
  네트워크를 가로챈다. `npm test`.
- **E2E**: `e2e/*.spec.ts`. Playwright가 dev 서버를 자동 기동한다. `npm run test:e2e`.

## 참고

- `src/routeTree.gen.ts` 는 자동 생성 파일이다. **직접 수정하지 말 것.** 라우트 구조가
  바뀔 때만 내용이 갱신되며, 신규 클론에서 타입 체크가 바로 통과하도록 커밋해 둔다.
