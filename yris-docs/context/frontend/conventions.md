# FE 개발 컨벤션

프론트엔드 코드를 쓰기 직전에 읽는 **FE 컨벤션의 SSOT**다. `frontend/CLAUDE.md`는 이 문서의 요약본이며, 어긋나면 이 문서가 이긴다. 테스트는 [testing.md](./testing.md), 디자인 토큰·접근성은 [design-system.md](./design-system.md), 인증 처리 규칙은 [../auth.md](../auth.md), 워크스페이스 공통 규칙(SDD·git)은 [../conventions.md](../conventions.md).

> 스택: **Vite 8 · React 19 · TypeScript 6 · TanStack Router(파일 기반)·Query · Zustand · MSW · Zod 4 · Tailwind 4 · Vitest**. 스캐폴드는 완료됐고 아래 규칙 대부분은 **이미 레포에 있는 코드의 패턴을 박제**한 것이다. ESLint·Prettier는 도입 결정만 됐고 **아직 미설치**(§9). CI(PR) 게이트에는 E2E가 포함된다([testing.md](./testing.md) §5).

## 1. 원칙

우리 팀은 **FE 전담이 없고, 백엔드 개발자 3인이 페이지 단위로 나눠 개발**한다. 컨벤션의 목표는 하나다 — **누가 짠 페이지든 같은 모양이어서, 남의 페이지를 열었을 때 찾는 로직을 바로 찾는 것**(토스 SLASH 21 "클린 코드 ≠ 짧은 코드").

- **자동 강제 우선**: 린트·포매터로 강제 가능한 규칙은 도구가 잡는다(§9). 문서에는 도구가 못 잡는 판단 규칙만 남긴다. 리뷰에서 스타일 논쟁 금지 — 논쟁이 생기면 규칙을 이 문서에 추가해 박제한다.
- **개정 절차**: 컨벤션 변경은 이 문서의 PR로 제안하고 3인 합의로 머지한다. 판단이 갈리면 "먼저 문서에 있는 규칙"이 이긴다.
- **담대하게 고친다**: 컨벤션 위반을 발견하면 자기 페이지가 아니어도 고친다.

## 2. 프로젝트 구조

```
src/
├─ routes/      파일 기반 라우트 — 파일 = URL (§7). 페이지 컴포넌트는 라우트 파일 안에
├─ api/         fetch 함수 + queryOptions (§5)
├─ schemas/     Zod 스키마 + z.infer 타입 (§5)
├─ stores/      Zustand 스토어 (§8)
├─ mocks/       MSW 핸들러 한 벌 (handlers.ts) — dev·test 공유
├─ components/  공용 UI 컴포넌트
├─ lib/         QueryClient 등 싱글턴
└─ test/        Vitest 셋업
```

- **공용 승격 규칙**: 컴포넌트·훅은 처음엔 그 페이지 근처(라우트 파일 또는 인접 파일)에 둔다. **두 번째 사용처가 생길 때** `components/`·`lib/`로 승격한다 — 미리 일반화하지 않는다.
- **경로 별칭 `@/` = `src/`**. 상대 경로 `../..`가 두 단계를 넘으면 별칭을 쓴다.
- 배럴(index.ts) 재수출은 만들지 않는다 — 컴포넌트 파일을 직접 import(번들·순환참조 예방).

## 3. TypeScript 규칙

tsconfig는 이미 엄격하다(`strict`, `noUnusedLocals/Parameters`, `verbatimModuleSyntax` 등) — **완화 금지**.

| 규칙 | 근거 |
|---|---|
| `any` 금지. 불확실한 값은 `unknown`으로 받고 narrowing 또는 **Zod parse**로 좁힌다 | any는 타입 시스템을 끈다. API 응답은 어차피 §5의 Zod 경계를 지난다 |
| 타입 전용 import는 `import type` | `verbatimModuleSyntax`가 켜져 있어 컴파일 에러다. 린트로도 강제(§9) |
| `interface`는 **Props·스토어 상태 같은 객체 계약**에, `type`은 유니온·함수·`z.infer` 별칭에 | 현재 코드 패턴(`CounterState` interface, `type User = z.infer<...>`) 박제. 판단 비용 제거 |
| `enum` 금지 — 리터럴 유니온 또는 `as const` 객체(값 나열은 `z.enum`) | Zod와 궁합, 오타를 타입이 잡음. TS 커뮤니티 주류(erasable syntax) |
| API 응답 모양의 `interface` 수기 중복 정의 금지 — 타입은 스키마에서 `z.infer`로만 | 스키마와 타입이 절대 어긋나지 않게(단일 원천) |
| `default export` 금지, named export만 (예외: `vite.config.ts` 등 도구가 요구하는 설정 파일) | 이름 일관성·리팩터링 안전. 라우트의 `export const Route`도 named |

**네이밍** — 백엔드(Java) 관행을 들고 오기 쉬운 지점이라 명시한다:

- 컴포넌트·타입 `PascalCase`, 함수·변수·훅(`useXxx`) `camelCase`, 전역 상수 `UPPER_SNAKE_CASE`.
- 파일명: 컴포넌트는 `PascalCase.tsx`(`Counter.tsx`), 그 외는 `kebab-case.ts`(`counter-store.ts`) — 현재 코드 박제.
- interface에 `I` 접두사 금지(`IUser` ✗). Props 타입은 `XxxProps` 접미사.
- 약어는 단어처럼: `fetchApiUrl`(`fetchAPIURL` ✗).
- 복수는 `xxxList`(`userList`) — 단 **컴포넌트·핸들러의 지역 변수에 적용**한다. API 함수명·queryKey는 REST 자원 복수형 그대로(`fetchUsers`, `['users']` — 현재 코드 박제).
- 이벤트 핸들러는 `handle + 대상 + 동작`(`handleGuideBlockToggle`). 핸들러가 두 가지 일(로깅+이동 등)을 하면 분리한다.

## 4. 컴포넌트 작성

- **함수 선언식**으로 쓴다. 공용 컴포넌트는 named export(`export function Counter() {}`), 라우트 파일의 페이지 컴포넌트는 export 없이 하단 함수 선언(`function UsersPage() {}`)으로 두고 `Route.component`로만 노출한다 — 현재 코드 박제.
- **내부 순서 고정**: 훅 호출 → 파생 변수 → 이벤트 핸들러 → `return` JSX. 파일이 달라도 모양이 같아진다.
- **로딩·에러는 early return**으로 컴포넌트 상단에서 끝낸다. 본 JSX에 3항 중첩 금지.
- **~150줄 상한**: 넘으면 하위 컴포넌트나 커스텀 훅으로 추출.
- **추상화 수준 통일**: 한 컴포넌트 안에서 저수준 DOM 조작과 고수준 선언적 조합을 섞지 않는다. 페이지 컴포넌트는 조합만 한다.
- **복잡한 조건식엔 이름을 붙인다**: `const isPublishableBlock = ...` — 인라인 3중 조건 금지.
- **함께 바뀌는 로직은 커스텀 훅으로** 묶되, 컴포넌트 이해에 필요한 핵심 입력(쿼리 파라미터, enabled 조건)은 훅 인자로 노출하고 세부 구현만 숨긴다 — 전부 숨기는 훅은 역효과.
- **UI 컴포넌트는 Astryx가 1순위**([design-system.md](./design-system.md) §스타일링 우선순위). 자체 공용 컴포넌트는 Astryx에 없는 것만 만든다.
- 클릭되는 것은 Astryx `Button`/`<button>`, 이동은 라우터 `<Link>` — `<div onClick>` 금지. 상세 체크리스트는 [design-system.md](./design-system.md) §접근성.
- 주석보다 네이밍. 파일·함수 설명은 한 줄 JSDoc(`/** ... */`), 본문 주석은 브라우저 quirk·API 제약 설명에만. 주석·에러 메시지는 **한국어**(현재 코드 박제). 테스트 이름은 `it`만 한국어이고 `describe`는 대상 식별자다 — §10.

## 5. API 호출

**네트워크 경계는 세 조각이 한 세트**다 — Zod 스키마(`schemas/`) → fetch 함수 + `queryOptions`(`api/`) → MSW 핸들러(`mocks/handlers.ts`). 엔드포인트 하나를 추가하면 셋을 같이 추가한다.

```ts
// src/api/users.ts — 표준 패턴 (실제 코드)
export async function fetchUsers() {
  const response = await fetch(`${API_BASE_URL}/api/users`)
  if (!response.ok) {
    throw new Error(`사용자 목록을 불러오지 못했습니다 (HTTP ${response.status})`)
  }
  return userListSchema.parse(await response.json())   // 네트워크 경계에서 Zod 검증
}

export const usersQueryOptions = queryOptions({ queryKey: ['users'], queryFn: fetchUsers })
```

- **모든 응답은 `schema.parse()`를 거친다** — 백엔드가 스펙과 다르게 주면 조용히 깨지는 대신 즉시 throw. 스키마가 곧 API 계약이고, MSW 핸들러가 그 계약의 예시 데이터다.
- `axios` 등 HTTP 클라이언트 도입 금지 — 브라우저 `fetch`로 충분하다. 베이스 URL은 서비스마다 하나다 — core는 `VITE_API_BASE_URL`, 같이보기 cowatch-api(별도 호스트)는 `VITE_COWATCH_API_BASE_URL`. 호출별 대상은 공용 fetch 래퍼가 고르고, cowatch 요청은 쿠키를 싣지 않으며 토큰 재발급은 늘 core로 간다(ARCH-FDH-252 D-1).
- **인증이 필요한 요청은 공용 fetch 래퍼를 경유한다**(만들 것): `Authorization: Bearer <AT>` 부착, `credentials: 'include'`, 401 → refresh 1회 → 재시도. 페이지 코드가 토큰을 직접 만지지 않는다 — 규칙 자체는 [../auth.md](../auth.md)가 SSOT.
- 목 데이터는 `src/mocks/handlers.ts` **한 곳에만** 추가 — dev(브라우저)·test(Node)에 자동 반영된다.

## 6. 서버 상태 — TanStack Query

**서버에서 온 데이터는 전부 TanStack Query가 관리한다.** Zustand·useState에 복사해 두지 않는다(이중 원천 금지 — [../conventions.md](../conventions.md)의 상태 분리 원칙).

- **`queryOptions`로 쿼리 정의를 한 곳에**: queryKey와 queryFn을 같은 객체로 export — 컴포넌트·라우트 로더·테스트가 같은 정의를 공유한다.
- **queryKey는 계층 배열**: `['users']`, `['users', userId]`, `['guides', animeId, { episode }]`. 파라미터가 다르면 키가 다르다.
- **언어가 걸린 조회의 queryKey는 `lang`을 첫 가변 세그먼트에 둔다**(전역 규칙 — 구 D-45 4항): `['curation-sections', lang]`, 확장 시 `['curation-sections', lang, slug]`·`['policy', lang, slug]`. TanStack prefix 매칭이 위치 기반이라 `lang`이 꼬리에 있으면 언어 스코프 무효화·`useIsFetching`이 성립하지 않아, `?lang=` 쿼리 파라미터를 택한 근거(언어가 queryKey에 담겨 캐시 분리·refetch 자동 성립 — [backend/api.md](../backend/api.md) 언어 파라미터)가 깨진다. ⚠ **역반영 필요**: FDH-28 FE 구현(FDH-105/106)의 캐시 키가 `['policy', slug, lang]`(lang 꼬리) 형태라면 `['policy', lang, slug]`로 수정한다.
- **서버 저작 텍스트의 언어 전환은 조회 키가 처리한다**(구 D-53): 정책 문서 본문처럼 **서버에서 오는 텍스트**는 조회 키에 표시 언어를 포함해 언어 전환 시 재요청이 자동으로 따라오게 하고, 전환 즉시 본문 영역을 로딩 상태로 바꿔 **이전 언어 본문이 화면에 남지 않게** 한다. i18next 재렌더(§표시 언어)는 FE 번들 문자열만 커버하므로, 이 규칙이 없으면 언어를 바꿔도 서버 텍스트만 이전 언어로 남아 "동의 표면 전 구간 일관"이 깨진다. (한·영 본문 동시 전송·재진입 요구는 기각 — 항상 두 배 전송이거나 전 표면 일관 포기.)
- **표준 데이터 흐름**(현재 코드 박제): 라우트 `loader`에서 `context.queryClient.ensureQueryData(xxxQueryOptions)`로 프리페치 → 컴포넌트는 `useSuspenseQuery(xxxQueryOptions)`로 캐시를 읽는다. 로딩 UI는 컴포넌트별 스피너 대신 라우터 레벨 pending으로 — `router.tsx`의 `defaultPendingComponent`는 **현재 미설정**, 첫 페이지 스토리에서 추가한다.
- mutation 성공 시 관련 쿼리를 `invalidateQueries({ queryKey })`로 무효화 — 수동으로 캐시를 고치는 `setQueryData`는 낙관적 업데이트가 정말 필요할 때만.
- 전역 기본값은 `lib/query-client.ts`(staleTime 60초, retry 1)에서만 바꾼다.

## 7. 라우팅 — TanStack Router (파일 기반)

- **라우트는 `src/routes/`에 파일을 만들어 추가한다.** 파일 = URL(`users.tsx` → `/users`, `__root.tsx` = 공통 레이아웃). `src/routeTree.gen.ts`는 플러그인이 재생성하는 **자동 생성 파일 — 절대 수정 금지**(커밋은 한다).
- 라우트 파일 표준형: `export const Route = createFileRoute('/users')({ loader, component })` + 같은 파일 하단에 페이지 컴포넌트 함수 선언.
- **페이지 = 라우트 파일 = 담당 단위.** 페이지 전용 로직은 그 라우트 파일에서 시작한다(§2 승격 규칙).
- 내부 이동은 `<Link to>`(타입 체크되는 경로), 프로그램적 이동은 `useNavigate`. `<a href>`는 외부 링크만.
- **로그인 가드는 라우트 `beforeLoad`에서** auth 스토어를 읽어 리다이렉트한다 — 컴포넌트 안 if문으로 가드하지 않는다. → [../auth.md](../auth.md)
- 검색·필터 상태는 컴포넌트 state가 아니라 **search params**(`validateSearch` + Zod)로 — URL 공유·새로고침이 공짜로 된다.

## 8. 클라이언트 상태 — Zustand

**Zustand에는 서버 데이터가 아닌 것만 산다**: UI 상태(사이드바 열림, 테마), 세션 상태(auth의 Access Token — [../auth.md](../auth.md)).

- 스토어 파일은 `stores/xxx-store.ts`, 훅 이름은 `useXxxStore`. 상태+액션을 한 interface에 선언(현재 코드 박제).
- **셀렉터로 구독**: `useCounterStore((s) => s.count)` — 스토어 전체 구독(`useCounterStore()`) 금지(불필요 리렌더).
- 상태 변경은 스토어 안에 정의한 액션으로만 — 컴포넌트에서 `setState` 직접 호출 금지.
- **`persist` 미들웨어는 기본 금지.** 특히 auth 스토어(AT)는 절대 영속화하지 않는다([../auth.md](../auth.md) — XSS 표면). 정말 필요한 UI 설정(테마 등)만 합의 후 예외.
- 한 컴포넌트만 쓰는 상태는 스토어가 아니라 `useState` — 전역 스토어는 최소로.

## 8.5 표시 언어·i18n (확정 — 구 D-49·D-50·D-51·D-56)

- **표시 언어는 공통 헤더의 언어 선택란**(헤더 우측·유저 정보 좌측)으로 선택한다 — 1차 한국어·영어(D-26 정합), 추후 언어 추가를 고려한 **확장형 선택 UI**(한/영 택일 토글 아님). 선택란·헤더의 **화면(UI) 소유는 FDH-26**이고, **언어 상태 구현체(i18n 번들·브라우저 언어 감지·로컬 저장 `yris.language`)의 소유는 FDH-28**이다 — 헤더 선택란은 이 배선을 호출하는 UI 컨트롤일 뿐, 언어 상태의 단일 소유자는 i18next 인스턴스다. (감지·저장을 FDH-26으로 넘기면 FDH-28의 FE 전체가 FDH-26 착수에 묶인다 — 의존 방향이 반대.)
- **전 표면 일관**: 언어를 바꾸면 UI 문자열부터 동의(consent) 표면 — 동의·재동의 모달·정책 문서 — 까지 모두 해당 언어로 렌더된다. consent가 읽을 수 없는 언어로 나오면 동의([auth.md](../auth.md) §가입 시 동의)의 실질이 훼손되므로, 표시 언어는 소유 스토리를 가리지 않고 전 표면에 일관 적용된다.
- **지속 = 브라우저 로컬 전용**(`yris.language`) — 계정(서버) 저장·기기 간 동기화 없음, 로그인·비로그인 동일. **로그아웃 시 읽음 이력과 함께 삭제**한다 — "로그아웃 = 최초 방문 상태"에 예외를 만들지 않는다(다음 방문에 브라우저 언어 감지로 복원되므로 사용자가 잃는 것이 없다).
- **초기값 = 브라우저 언어 감지** — 브라우저 언어가 한국어면 한국어, 그 외(미지원 언어 포함)는 영어 폴백. (한국어 고정 기본은 기각 — 영어권 방문자가 첫 화면을 못 읽는다.)
- **예외 — 첫 진입 주소의 `?lang`**(2026-10-09, FDH-115): 앱을 처음 여는 주소에 `lang=ko|en`이 있으면 **그 탭에서는** 저장값·브라우저 언어보다 먼저 그 언어로 표시한다. **저장하지 않는다**(`yris.language` 불변 — 다음 방문은 위 규칙대로). 사용자가 언어를 바꾸면 주소에서 `lang`을 지운다. **`lang`으로 들어온 탭에서는 화면 안 링크·이동이 그 `lang`을 이어 붙인다**(2026-10-18 개정, FDH-115) — 루트 라우트의 `retainSearchParams(['lang'])` 한 곳에서 붙이므로 링크를 만드는 화면마다 규칙을 둘 필요가 없다. 언어를 바꾸면 지운 뒤로는 붙이지 않고, `lang` 없이 들어온 탭의 링크에도 붙이지 않는다. **근거**: 구글 검색 로봇은 언어 설정 없이 들어와 브라우저 언어 감지만으로는 영어판만 색인된다 — 한국어판을 색인시킬 주소가 따로 있어야 한다. 경로(`/anime/{animeId}/guide/{season}/{episode}`)는 그대로라 FDH-7의 가이드 URL 스킴(언어 세그먼트 없음)과 부딪히지 않는다. (10-09의 「화면 안 링크에는 붙이지 않는다」는 뒤집었다 — 한국어 주소가 사이트 안 어디서도 링크를 받지 못해 구글이 sitemap으로만 알았고, 10-18 Search Console에서 크롤링까지 간 30개 중 한국어 주소가 0개였다.) 상세는 [seo-analytics-setup.md](../../story/fdh-115-seo-ga-세팅/seo-analytics-setup.md) §8.
- **도구 = react-i18next**: UI 고정 문자열의 언어별 JSON 번들(D-43 분담)을 화면에 바인딩한다. 초기값 감지는 i18next 감지 플러그인, 지속은 localStorage로 배선한다. 적용 범위는 **yris-core-web 전 화면 공통**(헤더 언어 선택란 소유 FDH-26 포함) — 번들 파일·키 체계는 공통 기반과 공유한다. (자체 경량 구현은 보간·복수형·번들 분할이 필요해지는 순간 재작성 위험, 컴파일형(Paraglide·Lingui)은 빌드 통합 비용·친숙도 열세로 기각.)
- **EN 문구 정본 확정 지점 = i18n 배선 SPEC의 문구 표**(SPEC-FDH-28-auth-fe — 한국어 정본 ↔ 영어 확정본): 구현 전 그 표에서 확정하며, 그전까지 Figma `[EN 시안]`은 번역 초안(비구속)이다.

## 9. 린트·포맷 — ESLint + Prettier (확정 · 미설치 🟠)

도구는 **ESLint + Prettier**로 확정됐다(Biome 아님 — 재논쟁 금지). 아직 레포에 설정이 없으므로 **첫 FE 스토리 전에 셋업 태스크로 도입한다**:

- ESLint(flat config): `typescript-eslint`(strict) · `eslint-plugin-react-hooks` · `eslint-plugin-jsx-a11y` · `@tanstack/eslint-plugin-query` · `eslint-plugin-react-refresh` · `eslint-plugin-import-x`.
- 핵심 룰 = 이 문서의 자동 강제 대상: `no-explicit-any`(error), `consistent-type-imports`, `import-x/no-default-export`(단 `*.config.ts`는 override로 제외 — Vite 등이 default export 요구), `eqeqeq`, `prefer-const`, `no-throw-literal`, jsx-a11y recommended.
- Prettier: **세미콜론 없음 · 작은따옴표 · 후행 콤마 · 2칸 들여쓰기**(현재 코드 스타일 그대로 박제) + `prettier-plugin-tailwindcss`(클래스 정렬).
- `package.json`에 `lint`·`format` 스크립트를 추가하고, **이미 있는 `.github/workflows/pr-ci.yml`에 `lint`·`format:check` 스텝을 얹는다** — 그 워크플로는 이미 `typecheck + test + build`를 필수 게이트로, E2E(Playwright)를 분리 잡으로 돌리고 있다(test 게이트는 D-13, E2E PR 게이트는 [testing.md](./testing.md) §5, lint·format 확장은 이 문서의 제안). git hook(Husky)은 두지 않는다 — CI가 잡는다.

## 10. 유닛 테스트 — 이름·표기 (확정)

전략(무엇을 통합/유닛/E2E로 볼지)·표준 패턴·안티패턴은 [testing.md](./testing.md)가 SSOT다. 여기엔 **이름과 실행 표기**만 둔다. 트랙 공통 원칙은 [../conventions.md](../conventions.md) 유닛 테스트 이름 절.

```ts
// src/**/*.test.ts(x) — describe/it 이름 표준
describe('fetchUsers', () => {                    // api/users.test.ts — 대상 함수 식별자 (실제 코드)
  it('서버 오류면 throw 한다', () => {})           // 기대 동작 한 문장 (실제 코드)
})
describe('<Counter />', () => {                   // components/Counter.test.tsx — 컴포넌트는 JSX 표기
  it('증가 버튼을 누르면 값이 1 늘어난다', () => {}) // 현재 코드는 '증가/감소/초기화 버튼이 동작한다' — 분할 대상
})
```

- **`describe`는 대상 심볼의 식별자를 그대로 쓴다**: 함수·스키마는 이름 그대로(`'fetchUsers'`·`'userSchema'`), 컴포넌트는 JSX 표기(`'<Counter />'`) — 현재 코드 박제.
- **`it`은 기대 동작을 한국어 평서문으로 쓴다**('~한다' 종결). §4 한국어 표기 규칙의 테스트 코드 적용형이고, 문장 자체는 스펙의 수용 기준을 그대로 옮긴다([testing.md](./testing.md) §1).
- **중첩은 `describe` 1단계까지**: 상황별 분기가 늘면 중첩을 파지 말고 파일을 나눈다 — 중첩을 늘려도 CI 그룹핑은 바뀌지 않는다([../conventions.md](../conventions.md) 유닛 테스트 이름 절).
- **테스트명에 정규식 메타문자(`( ) ? * + | [`)를 넣지 않는다**: 로컬 디버깅에서 `-t`로 지목할 때 매칭이 깨진다(`-t`는 정규식이다). 구분자가 필요하면 `—`나 `/`를 쓴다.
- **CI 스텝에서 한국어 `-t` 필터를 쓰지 않는다**: 문자열이 NFD로 정규화돼 들어오면 **0건 매칭인데 종료 코드가 0**이라 테스트가 하나도 돌지 않은 채 파이프라인이 통과한다. 단일 테스트 지목은 `vitest run src/api/users.test.ts:17`처럼 경로+줄번호로 한다.
- **test 스크립트는 verbose 리포터로 고정한다**: 기본 리포터는 전부 통과하는 실행에서 파일·케이스 집계만 남기고 개별 테스트명은 물론 파일 경로도 찍지 않는다 — `package.json`의 `"test"`를 `vitest run --reporter=verbose`로 둔다. `junit` XML 아티팩트는 두지 않는다(구 D-61 — 현행 FE CI는 `npm test`의 종료 코드만 게이트로 쓰고 결과를 PR 화면에 렌더링하지 않아 XML을 읽는 소비처가 없다) — PR 체크 화면에 결과를 렌더링하기로 하면 `reporters`·`outputFile` 두 줄로 추가한다.
- **`test.each`를 쓸 때**(현재 코드엔 없음 — 첫 사용 시): 제목에 **행을 구분하는 판별자를 반드시 보간**한다. 인덱스는 `%#`(0-based)·`%$`(1-based)이고 **`$#`·`%p`는 Vitest에서 동작하지 않는다**(Jest 전용 — 리터럴로 출력된다). `$prop` 보간은 케이스가 **객체일 때만** 치환되고 아니면 조용히 리터럴로 남는다.
- **제목을 바꾸면 스냅샷 키가 갈린다**: 옛 `.snap` 항목이 고아로 남으므로 제목 변경 시 `--update`로 정리한다.
- **리포터 옵션은 오타가 조용히 무시된다**: Vitest는 모르는 리포터 옵션을 경고 없이 버린다 — 설정을 바꿨으면 산출물을 실제로 확인한다.

## 11. 참고 자료

작성 근거가 된 자료 — 규칙의 "왜"가 궁금할 때:

- [토스 SLASH 21 — 실무에서 바로 쓰는 Frontend Clean Code](https://toss.im/slash-21/sessions/3-3) (응집도·단일책임·추상화 수준)
- [우아한형제들 — 타입스크립트 컨벤션 정하기 여정](https://techblog.woowahan.com/9804/) (any/enum/type 규칙, 자동 강제 원칙)
- [React + TypeScript Style Guide](https://react-typescript-style-guide.com/) (컴포넌트 내부 순서·early return·150줄)
- [Qualcomm QUI TypeScript Style Guide](https://react.qui.qualcomm.com/patterns/typescript-style-guide) (네이밍·named export)
