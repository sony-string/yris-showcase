# FE 테스트

프론트엔드 테스트를 작성할 때 읽는 **FE 테스트 전략의 SSOT**다. 도구는 **Vitest + Testing Library + MSW**(레포에 셋업 완료). 코딩 컨벤션은 [conventions.md](./conventions.md), 접근성 쿼리의 배경은 [design-system.md](./design-system.md) §접근성.

> **E2E는 진행한다 — 시나리오·테스트 코드는 AI가 작성하고 사람은 리뷰·유지한다**(§5). FE 전담 없는 3인 팀에서 E2E의 최대 리스크는 작성·유지 비용(매드업 실측: Cypress 전체 ~30분, CI 병렬화 실패)이므로, "AI 작성 + 핵심 여정 한정 + 깨지면 즉시 수리"로 비용을 통제한다. 실행은 **GitHub Actions로 PR마다**(§1·§5). 레포의 Playwright 스캐폴드(`e2e/`·`playwright.config.ts`)는 활성이다.

## 1. 전략 — 무엇을 테스트하는가

**페이지 단위 통합 테스트가 주력이다.** 우리는 페이지 단위로 개발을 나누므로, 담당 산출물 단위(라우트)와 테스트 단위가 일치한다. 유닛 테스트는 복잡한 순수 로직에만 쓴다. "테스트가 개발 사이클을 단축하는가"가 유일한 판단 기준이다(토스 모닥불 EP.3 — 초단기엔 손해, 장기 생산성 이득).

| | 쓴다 | 안 쓴다 |
|---|---|---|
| **통합(페이지)** | 페이지의 핵심 사용자 동선 — 조회→입력→제출→결과. 분기 많은 플로우(폼 검증, 인증 상태별 화면, 게이팅된 가이드 표시) | 모든 분기의 조합 — 세부 분기는 유닛으로 내린다 |
| **유닛** | Zod 스키마 변환·유틸 함수·복잡한 커스텀 훅 | 단순 표시용 컴포넌트, 스타일·레이아웃 |
| **E2E** | **핵심 사용자 여정만** — 로그인→가이드 조회, 검색→상세 등 시나리오 단위(§5, AI 작성) | 페이지 내부 분기·엣지 케이스(→ 통합/유닛으로) |
| — | | 곧 갈아엎을 프로토타입, 커버리지 숫자를 위한 테스트 |

- **커버리지 목표를 정하지 않는다.** 기준은 "핵심 동선이 깨지면 테스트가 먼저 깨지는가"다.
- **`it` 이름은 스펙의 수용 기준 문장을 한국어로 그대로 쓴다**: `it('로그인 성공 시 홈으로 이동한다')`. SDD의 스펙 문서(`story/<base>/<task-key>/spec.md`)와 테스트가 서로의 문서가 된다 — 스펙이 바뀌면 테스트가 먼저 깨진다. `describe`를 포함한 이름·표기 규약 전체의 정본은 [conventions.md](./conventions.md) §10이다.
- 테스트 코드는 **DAMP > DRY**: 중복 제거보다 각 테스트가 혼자 읽히는 것을 우선한다.
- CI(PR)마다 `vitest run`을 돌리는 게이트를 둔다(D-13 규약) — **남의 페이지를 깨뜨리는 회귀를 CI가 잡는 것**이 3인 분담 구조의 안전망이다. **E2E도 같은 GitHub Actions 게이트에서 PR마다 실행한다**(§5). 두 FE 레포 모두 `.github/workflows/pr-ci.yml`이 있고 보호 브랜치(`dev`·`main`) PR에서 `npm ci → typecheck → test → build`를 필수 게이트로, E2E를 분리 잡으로 돌린다. **아직 없는 것은 lint·format 게이트**다 — ESLint·Prettier 셋업 태스크에서 이 워크플로에 스텝으로 추가한다([conventions.md](./conventions.md) §9).

## 2. 셋업 (레포 사실)

- Vitest `jsdom` 환경, `globals: false` — `describe/it/expect`를 **명시적으로 import**한다.
- 전역 셋업은 `src/test/setup.ts`: MSW `server.listen({ onUnhandledRequest: 'error' })`(테스트 중 미처리 요청 = 에러), `afterEach`에서 `server.resetHandlers()` + `cleanup()`.
- 테스트 파일은 소스 옆 co-location: `users.ts` 옆 `users.test.ts`, `Counter.tsx` 옆 `Counter.test.tsx`.
- 실행: `npm test`(1회) / `npm run test:watch`.

## 3. 통합 테스트 표준 패턴

### 모킹은 네트워크 레벨(MSW)에서만

**fetch·queryFn·커스텀 훅을 `vi.mock`으로 목킹하지 않는다.** API는 항상 MSW 핸들러로 격리한다 — 실제 코드 경로(fetch → Zod parse → Query 캐시)가 전부 실행되므로 통합 테스트가 계약 검증을 겸한다.

- 기본 성공 응답은 `src/mocks/handlers.ts`의 공용 핸들러가 담당(dev 화면과 동일 데이터).
- 에러·엣지 케이스는 **각 테스트 안에서 `server.use()`로 덮어쓴다**(실제 코드):

```ts
it('서버 오류면 throw 한다', async () => {
  server.use(http.get('*/api/users', () => new HttpResponse(null, { status: 500 })))
  await expect(fetchUsers()).rejects.toThrow()
})
```

- `vi.mock`은 네트워크와 무관한 모듈(시간, 난수 등)에만 최후 수단으로.

### 사용자 관점으로 검증한다

- **When은 사용자 상호작용**: `userEvent.setup()` 후 `await user.click(...)` / `user.type(...)`. `fireEvent` 금지.
- **쿼리 우선순위**: `getByRole(name 포함)` > `getByLabelText`/`getByText` > `getByTestId`(최후 수단). Role 쿼리가 통하지 않으면 대개 마크업이 접근성 규칙을 어긴 것이다 — 테스트가 아니라 마크업을 고친다([design-system.md](./design-system.md)).
- **화면에 보이는 결과만 assert 한다**: Zustand 스토어 값·훅 내부 상태·렌더 횟수를 직접 assert 하지 않는다.
- 비동기 UI는 `findBy*` / `waitFor`로 최종 상태를 기다린다 — 로딩 표시의 소멸을 기다리는 패턴: `await waitFor(() => expect(screen.queryByText('불러오는 중')).not.toBeInTheDocument())`.
- 구조는 **Given(핸들러·초기 상태) → When(상호작용) → Then(화면 assert)**, 한 테스트에 검증 주제 하나.

### assert 매처 표준

라이브러리는 고를 게 없다 — Vitest `expect` + jest-dom(`src/test/setup.ts`가 `@testing-library/jest-dom/vitest`를 side-effect import하므로 **파일별 import 없이** 매처가 붙는다). 정할 것은 **어떤 매처를 쓰느냐**이고, 아래는 실제로 실패시켜 메시지를 비교해 정했다(구 D-66 — 이 표가 정본).

| 상황 | 표준 | 이유 |
|---|---|---|
| 원시값 동등 | `toBe` | 객체에 쓰면 Vitest가 직접 "replace toBe with `toStrictEqual`"이라고 알려준다 |
| 객체·배열 동등 | **`toStrictEqual`** | `toEqual`은 ① 여분의 `undefined` 값 키 ② 클래스 인스턴스 vs 평범한 객체를 **조용히 통과시킨다**. Zod 파싱 결과·도메인 객체 변환이 새는 지점이 정확히 여기다 |
| 객체 배열 포함 | `toContainEqual` | `toContain`은 참조 동일성이라 구조가 같아도 실패하고 diff도 안 준다. 원시값 배열에만 `toContain` |
| 요소 존재 | `getBy*` / `findBy*` | 실패 시 **DOM 트리 전문**을 찍는다 |
| 요소 부재 | `expect(queryBy*).not.toBeInTheDocument()` | `queryBy*`는 부재 전용. 존재 assert에 쓰면 로그가 "Received: null"로 끝난다 |
| 텍스트·상태 | jest-dom (`toHaveTextContent`·`toBeDisabled`·`toHaveValue`) | `el.textContent`를 꺼내 `toBe`하지 않는다 — 정보량은 같아도 의도가 사라지고 부분 일치가 안 된다 |
| 거부(rejection) | `await expect(p).rejects.toThrow('…')` | `await` 누락은 리뷰 반려 — 지금은 자동 await로 잡히지만 Vitest가 "다음 major에서는 실패"라고 경고한다 |

- **소프트 assert(`expect.soft`)는 기본 금지**: 여러 실패를 모아 보고 싶다는 충동은 대개 한 테스트에 시나리오가 여럿이라는 신호다(→ [../conventions.md](../conventions.md) 유닛 테스트 이름 절). 객체 여러 필드를 한 번에 보려는 것이면 `toStrictEqual` 한 번으로 끝난다. **객체 단위 assert로 대체 불가한 이유를 리뷰에서 설명할 때만 쓴다** — 강제 수단 없음, 리뷰 관행(구 D-65 — 트랙 공통 원칙은 루트 [conventions.md](../conventions.md) 유닛 테스트 이름 절).

### Provider는 custom render로

TanStack Query·Router가 걸린 컴포넌트는 Provider 래핑이 필요하다. **`src/test/test-utils.tsx`를 만들어 공용화한다**(현재 없음 — 첫 페이지 테스트 때 생성):

- 테스트 전용 `QueryClient`를 매 테스트 새로 생성 — `retry: false`, `gcTime: Infinity`.
- 라우트 컴포넌트는 `createRouter` + 메모리 히스토리로 렌더하거나, 라우터 의존이 얇으면 페이지 내부 컴포넌트를 분리해 직접 렌더한다.
- 반복되는 `QueryClientProvider` 래핑은 custom `render`로 감춘다.

## 4. 유닛 테스트

- **Zod 스키마**: 유효/무효 입력의 `parse` 성공·실패를 검증(스키마 = API 계약이므로 가장 가성비 높은 유닛 대상).
- **커스텀 훅**: `renderHook`(@testing-library/react 내장)으로 독립 렌더, 상태 변경은 `act()`로 감싸고 **최종 상태(`result.current`)만 assert** — 중간 렌더 횟수 assert 금지.
- **Zustand 스토어**: 목킹하지 말고 `renderHook(() => useXxxStore())`로 직접 렌더 후 `act()`에서 액션 호출. **테스트 간 격리**: 스토어는 모듈 싱글턴이므로 `afterEach`에서 초기 상태로 리셋(`useXxxStore.setState(initialState)`)한다.
- **타이머 로직**(디바운스·폴링·토스트): `vi.useFakeTimers()` + `vi.advanceTimersByTime(ms)` — 실제 대기 금지.

## 5. E2E — Playwright + AI 작성 (팀 합의)

**시나리오와 테스트 코드는 AI(Claude Code)가 쓰고, 사람은 리뷰와 유지만 한다.**

- **작성 워크플로**: ① 스펙(docs/specs)의 수용 기준에서 핵심 사용자 여정을 시나리오로 정리(AI) → ② AI가 `e2e/*.spec.ts` 생성 — 시나리오명은 스펙 문장 그대로, 셀렉터는 `getByRole` 우선(§3 규칙 동일) → ③ 사람이 리뷰·로컬 실행 확인 후 머지. **스펙이 바뀌면 E2E 시나리오도 같은 PR에서 갱신**한다.
- **대상 환경**: 현 스캐폴드는 dev 서버(MSW 목) 대상이다 — 1차 E2E는 **목 기반 프론트 여정 검증**으로 시작한다. 실 백엔드를 물리는 E2E는 QA 환경 도입 후(🟡 — [../infrastructure.md](../infrastructure.md) 환경 전략, 1차엔 QA 미구축).
- **비용 통제 규칙**: 시나리오는 핵심 여정 소수 정예로 유지(전 분기 커버 금지 — 분기는 통합/유닛 몫), 전체 실행이 오래 걸리기 시작하면 시나리오를 줄이지 말고 병렬화·선별 실행을 먼저 검토.
- **깨진 E2E 방치 금지** — `test.skip` 처리로 덮지 않는다. 깨짐 = 스펙 위반 또는 시나리오 노후이므로 즉시 수리하거나 스펙과 함께 갱신.
- **실행 정책: GitHub Actions로 PR마다 실행한다** — nightly·머지 전 선별안은 비채택. FE CI 워크플로(§1 — ESLint·Prettier 셋업 태스크에서 함께 도입)에 E2E 잡을 포함한다. 실행 시간이 병목이 되면 PR 게이트를 풀지 말고 병렬화·선별 실행을 먼저 검토한다(위 비용 통제 규칙).
- 실행: `npm run test:e2e`(dev 서버 자동 기동) / 디버깅은 `npm run test:e2e:ui`.

## 6. 안티패턴 (리뷰 반려 기준)

- 내부 구현 assert — 스토어 값·훅 호출 여부·컴포넌트 인스턴스 검사.
- `fireEvent`, `getByTestId` 남용, `container.querySelector`로 DOM 구조 탐색 — 실패 로그가 `expected null not to be null` 한 줄이 전부라 **셀렉터도 화면 상태도 남지 않는다**.
- 객체 비교에 `toEqual`을 관성으로 쓰는 것(→ `toStrictEqual`), 객체 배열에 `toContain`을 쓰는 것(→ `toContainEqual`) — 위 §3 매처 표준.
- fetch·useQuery·커스텀 데이터 훅의 `vi.mock` 목킹(→ MSW로).
- 렌더 타이밍 의존 assert(`setTimeout` 대기, 고정 sleep).
- 커버리지 채우기용 스냅샷·단순 렌더 테스트.

## 7. 참고 자료

- [우아한형제들 — 프론트엔드 단위 테스트 Part 1 이론](https://techblog.woowahan.com/17404/) · [Part 2 실전](https://techblog.woowahan.com/17721/) (Given-When-Then, MSW 오버라이드, DAMP)
- [토스 모닥불 EP.3 — 프론트엔드 테스트 자동화](https://toss.tech/article/firesidechat_frontend_3) (통합 우선, 쓰는/안 쓰는 기준)
- [우아한형제들 — 프론트엔드 통합 테스트](https://techblog.woowahan.com/19509/) (custom render, 레벨 배분)
- [매드업 — 프론트엔드 테스트 팁](https://tech.madup.com/front-test-tips/) (renderHook·타이머, E2E 비용 실측 — §5 비용 통제 규칙의 근거)
