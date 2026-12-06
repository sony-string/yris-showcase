# yris-core-web

Yris **인증/가이드 프론트엔드** — 사용자 웹 SPA(가이드·검색·메인). 워크스페이스 `Yris/`의 하위 레포 하나다.

이 파일은 **요약본**이다. 어긋나면 `yris-docs/context/frontend/`가 이긴다 — 코딩 규칙은
[conventions.md](../yris-docs/context/frontend/conventions.md), 테스트는
[testing.md](../yris-docs/context/frontend/testing.md), 디자인 토큰·접근성은
[design-system.md](../yris-docs/context/frontend/design-system.md), 인증은
`yris-docs/context/auth.md`. 기능 작업은 항상 `yris-docs/story/<key>/`의 스펙을 먼저 읽고 시작한다.

@.claude/CLAUDE.md

## 이 레포에서 위 Astryx 지침을 덮는 것

`.claude/CLAUDE.md`는 `astryx init`이 생성·재생성하는 파일이라 **일반적인** 안내를 담는다.
아래 두 가지는 이 레포 설정이 이긴다.

- **`main.tsx`에서 `reset.css`·`astryx.css`를 import 하지 마라.** 이 레포는
  `src/styles.css`가 두 파일을 `layer(reset)`·`layer(astryx-base)`로 이미 넣는다.
  중복 import는 **레이어 없이** 들어가고, 레이어 없는 CSS는 모든 레이어드 CSS를 이겨서
  캐스케이드가 통째로 뒤집힌다.
- **`src/styles.css`의 `@layer` 선언·import 순서를 바꾸지 마라.** 순서가 캐스케이드를 결정한다
  (design-system.md §3). 빌드 시 `@layer` 선언문이 제거되고 물리적 첫 등장 순서로 대체되므로,
  `styles.css` 안에 `@layer` 블록을 인라인으로 붙이면 **dev는 멀쩡하고 prod만 깨진다**.
  `npm run build`에 물린 `scripts/assert-css-layer-order.mjs`가 이를 검사한다.

## 명령

| 명령                        | 설명                                                   |
| --------------------------- | ------------------------------------------------------ |
| `npm run dev`               | Vite dev 서버 (HMR + MSW 목킹) → http://localhost:5173 |
| `npm run lint`              | ESLint (flat config — `eslint.config.ts`)              |
| `npm run format`            | Prettier 일괄 포맷                                     |
| `npm run format:check`      | Prettier 검사 (CI 게이트)                              |
| `npm run build`             | typecheck → `vite build` → `verify:css-layers`         |
| `npm run typecheck`         | `tsc --noEmit` (app + node 설정 각각)                  |
| `npm test`                  | Vitest 1회 실행                                        |
| `npm run test:e2e`          | Playwright (dev 서버 자동 기동)                        |
| `npm run verify:css-layers` | 빌드 산출물의 `@layer` 순서 검사 (build가 자동 호출)   |

CI(PR) 필수 게이트 = **lint → format:check → typecheck → test → build**, 그리고 별도 잡으로 E2E.

## TypeScript는 6.x에 고정한다 — 올리지 마라

`typescript`는 **`~6.0.3`**이다. 7.x로 올리면 `typescript-eslint`가 **로드 시점에 throw** 한다
(`typescript-eslint does not support TS 7.0.` — 릴리스 8.65 기준 peer `>=4.8.4 <6.1.0`).
`--legacy-peer-deps`나 npm `overrides`로 린트 서브트리에만 TS 6을 물리는 우회는 **동작하지 않는다**
— `typescript`가 peer 의존이라 `--legacy-peer-deps`가 중첩 설치 자체를 건너뛴다.
ESLint는 conventions.md §9의 확정 사항이므로, 둘 중 하나를 골라야 하면 **TS 버전이 양보한다.**
`typescript-eslint`가 TS 7을 지원하면([issue #10940](https://github.com/typescript-eslint/typescript-eslint/issues/10940))
그때 함께 올린다. 같은 이유로 `eslint`도 **9.x**다 — `eslint-plugin-jsx-a11y@6`의 peer가 `^9`까지다.

## 스텁 표기 규약

다른 스토리 소유의 계약을 우회해 선행할 때는 **고정 서식**으로 적는다(자유 서식 금지 — 기계 수거 대상):

```
// STUB(<소유 스토리 키>): <무엇이 미결인가> · 회수조건: <무엇이 도착하면 걷는가>
```

`no-warning-comments`가 이를 **`warn`으로 센다**(error 아님 — 스텁 위에서 출발하는 것이 전제라
막으면 규약이 우회된다). **lint 경고 수 = 미상환 부채 카운터**다. 스텁 위에서 테스트가 초록인 것은
계약 정합의 증거가 아니다 — PR 본문에 그 사실을 적는다.

## 구조

```
src/
├─ routes/      파일 기반 라우트 — 파일 = URL. 페이지 컴포넌트는 라우트 파일 안에
├─ api/         fetch 함수 + queryOptions
├─ schemas/     Zod 스키마 + z.infer 타입
├─ stores/      Zustand 스토어 (xxx-store.ts)
├─ mocks/       MSW 핸들러 한 벌(handlers.ts) — dev·test 공유
├─ components/  공용 UI 컴포넌트
├─ lib/         QueryClient 등 싱글턴
└─ test/        Vitest 셋업(setup.ts)
```

- **`src/routeTree.gen.ts`는 자동 생성 파일 — 수정 금지**(커밋은 한다).
  빌드가 라우트 선언 순서를 뒤바꿔 무의미한 diff를 만들 때가 있다. 그 변경은 커밋에 담지 마라.
- 경로 별칭 `@/` = `src/`. 배럴(`index.ts`) 재수출은 만들지 않는다.
- 공용 승격은 **두 번째 사용처가 생길 때** — 미리 일반화하지 않는다.

## 규칙 요약

**TypeScript** — `any` 금지(→ `unknown` + Zod). 타입 전용 import는 `import type`
(`verbatimModuleSyntax`). `enum` 금지(리터럴 유니온·`z.enum`). `default export` 금지
(예외: `*.config.ts`). API 응답 타입은 손으로 쓰지 말고 `z.infer`로만.

**네이밍** — 컴포넌트·타입 `PascalCase`, 그 외 `camelCase`, 파일은 컴포넌트만
`PascalCase.tsx`이고 나머지는 `kebab-case.ts`. `I` 접두사 금지, Props는 `XxxProps`.
핸들러는 `handle + 대상 + 동작`.

**컴포넌트** — 함수 선언식. 내부 순서 고정(훅 → 파생 변수 → 핸들러 → JSX).
로딩·에러는 early return. ~150줄 상한. UI는 **Astryx 컴포넌트가 1순위**이고
자체 공용 컴포넌트는 Astryx에 없는 것만 만든다.

**네트워크 경계는 세 조각이 한 세트** — `schemas/`(Zod) → `api/`(fetch + `queryOptions`)
→ `mocks/handlers.ts`. 엔드포인트 하나를 추가하면 셋을 같이 추가한다.
**모든 응답은 `schema.parse()`를 거친다.** `axios` 등 HTTP 클라이언트 도입 금지 —
`fetch`와 `VITE_API_BASE_URL` 하나로 충분하다.

**상태 분리** — 서버 데이터는 전부 TanStack Query, Zustand·`useState`에 복사 금지.
Zustand에는 UI·세션 상태만. 셀렉터로 구독(`useStore((s) => s.x)`), 스토어 전체 구독 금지.
`persist`는 기본 금지(특히 auth 토큰).

**라우팅** — 라우트 `loader`에서 `ensureQueryData` 프리페치 → 컴포넌트는 `useSuspenseQuery`.
내부 이동은 `<Link to>`. 로그인 가드는 라우트 `beforeLoad`에서. 검색·필터 상태는
컴포넌트 state가 아니라 search params(`validateSearch` + Zod).

**테스트** — 주력은 **페이지 단위 통합 테스트**. 모킹은 **네트워크 레벨(MSW)에서만** —
`fetch`·`queryFn`·커스텀 훅을 `vi.mock` 하지 않는다. 에러 케이스는 테스트 안에서
`server.use()`로 덮는다. `globals: false`라 `describe/it/expect`를 명시적으로 import한다.
상호작용은 `userEvent`(`fireEvent` 금지). **테스트명은 스펙의 수용 기준 문장을 한국어로 그대로** 쓴다.
테스트 파일은 소스 옆 co-location.

**언어** — 주석·에러 메시지·테스트명은 한국어.

## 같이보기 채팅 화면은 확장 코드의 사본이다

확장을 쓸 수 없는 환경의 채팅 화면(`/cowatch/rooms/$roomId/chat`)은 확장(`yris-cowatch-extension`)의 채팅·
실시간 연결·방 상태 코드를 **같은 파일 이름으로 복사해** 쓴다(SPEC-FDH-344-chat-web §3.1). 두 벌이 어긋나지 않게:

- 아래 자리를 고치면 확장의 같은 파일도 본다 — 버그 수정·규칙 변경은 두 레포에 같이 넣는다(확장 `CLAUDE.md`에
  반대 방향 규칙이 있다).
- 웹에서 바꾼 곳(확장 API 대신 웹 것·웹 값)은 그 자리에 주석으로 적는다. 그 밖은 쓰지 않더라도 그대로 둔다.
- 복사한 파일의 단위 테스트도 함께 복사해 돌린다.

| 확장                                                                                                | 웹                                                                         |
| --------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------- |
| `src/realtime/`                                                                                     | `src/lib/cowatch/realtime/`                                                |
| `src/lib/chat/`                                                                                     | `src/lib/cowatch/chat/`                                                    |
| `src/components/chat/`                                                                              | `src/components/cowatch/chat/` (`src/components/chat/`은 가이드 챗봇이다)  |
| `src/lib/room/`                                                                                     | `src/lib/cowatch/room/`                                                    |
| `src/stores/room-state-store.ts`·`open-rooms-store.ts`                                              | 같은 경로                                                                  |
| `src/schemas/room-snapshot.ts`·`room-events.ts`·`account.ts`                                        | 같은 경로                                                                  |
| `src/sync/engine/sync-store.ts`·`schemas.ts`·`types.ts`, `src/sync/bar/format.ts`                   | `src/lib/cowatch/sync/`                                                    |
| `src/lib/theme.ts`·`src/hooks/use-theme.ts`                                                         | `src/lib/cowatch/theme.ts`·`src/hooks/use-cowatch-theme.ts`                |
| `src/lib/jwt.ts`                                                                                    | `src/lib/cowatch/jwt.ts`                                                   |
| `lib/api-fetch.ts`·`lib/account.ts`·`lib/auth/get-access-token.ts`·`lib/visitor-id.ts`·`lib/env.ts` | `src/lib/cowatch/` 같은 이름 — 이름·모양만 같고 내용은 웹 세션·요청 함수다 |

이 화면만 웹 규칙 두 가지의 예외다 — 서버 데이터를 TanStack Query 대신 복사한 저장소에 두고(실시간 수신과 REST
응답을 한 저장소에서 합친다), 응답 검사는 복사한 Zod 스키마가 해서 `api/` 함수를 따로 두지 않는다. 화면 자체
(`src/components/cowatch/chat-screen/`·`src/lib/cowatch/chat-screen/`)는 웹 것이다.

## jsdom 주의

`src/test/setup.ts`가 `window.matchMedia` 스텁(`src/test/match-media.ts`)을 깐다 — jsdom에 없는데 Astryx의
`useTheme → useMediaQuery`가 호출해서 **컴포넌트 렌더 자체가 막히기** 때문이다.
기본은 모든 쿼리 미매치라 테스트는 **라이트 모드 · hover 가능(데스크톱) · 모션 정상** 경로를 탄다.
휴대폰 배치(`(pointer: coarse)`)·기기 다크 같은 분기는 렌더 전에 `setMatchingMediaQueries([...])`로 맞는
쿼리를 준다(매 테스트 뒤 되돌린다). 스텁은 바뀜을 알리지 않는다.

같은 셋업이 전역 `WebSocket`을 가짜 소켓(`src/test/cowatch/fake-sockets.ts`)으로 바꾼다 — MSW `listen()`이
전역 `WebSocket`을 가로채기로 바꾸므로 그 **뒤에** 덮는다. 채팅 화면 테스트는 `src/test/cowatch/chat-screen.ts`로
연다.
