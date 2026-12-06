# FE 디자인 시스템 가이드라인

UI를 만들 때 읽는 **디자인 시스템·토큰·테마·타이포·접근성 규칙의 SSOT**다. 코딩 컨벤션은 [conventions.md](./conventions.md), 테스트와의 연결(getByRole)은 [testing.md](./testing.md).

> 이 문서의 결정([Astryx](https://astryx.atmeta.com/) 채택 · 다크모드 · 경기천년제목체 단독 사용)은 **아직 코드에 미설치**다 — 이 문서가 도입 태스크의 입력이다.

## 이 문서의 전제가 된 결정 (팀 합의)

| # | 결정 | 내용 |
|---|---|---|
| 1 | 디자인 시스템 = **Astryx** | Meta의 디자인 시스템·React 컴포넌트 라이브러리를 **메인으로 사용**. 자체 토큰 체계·자체 공용 컴포넌트 우선 전략은 기각 — Astryx 컴포넌트·토큰이 기본값 |
| 2 | 다크모드 = 지원 확정 | Astryx는 토큰이 라이트/다크 값을 내장(`light-dark()`)하므로 **테마 하나로 두 모드가 해결**된다 |
| 3 | 폰트 = **경기천년제목체 단독(본문 포함)** | 경기도청 무료 서체(웹 사용·임베딩 공식 허용). 헤딩·본문 모두 제목체로 통일 — 별도 본문 서체 페어링 없음(§6) |

## 1. Astryx 도입

- **설치**: `npm install @astryxdesign/core @astryxdesign/theme-neutral @astryxdesign/cli` → `npx astryx init --features agents --agent claude`(Astryx용 CLAUDE.md 생성 — AI가 페이지를 만들 때 컴포넌트 문서를 참조하게 함). 테마는 **theme-neutral**로 시작한다(theme-gothic은 다크 전용이라 라이트/다크 요구와 안 맞음).
- **AI 워크플로**(우리 팀 개발 방식과 직결): `npx astryx template --list` → `template <name> --skeleton`(레이아웃 학습) → `component <Name>`(props·예제 확인). MCP 서버(`https://astryx.atmeta.com/mcp`) 등록도 검토.
- **컴포넌트 import는 서브패스로**: `import {Button} from '@astryxdesign/core/Button'` — 배럴 import 금지(번들). 모달류는 `Modal`이 아니라 Overlay 카테고리의 **Dialog**다.
- 🟡 **도입 태스크에서 검증할 것**: React 19·Vite 8 호환(공식 Vite 예제는 존재), StyleX(`xstyle`) 사용 시 Vite 빌드 설정 필요 여부, npm 패키지 라이선스. 첫 UI 스토리 전 스파이크 1회 권장.

## 2. 토큰 — 이름은 Astryx 시맨틱, **값은 Figma가 정본**

자체 토큰 체계(Target-Role-Variant, `--token-*`)는 **쓰지 않는다** — Astryx가 같은 역할의 시맨틱 토큰을 CSS custom property로 제공한다:

- 색: `--color-text-primary`, `--color-background-surface`, `--color-accent`, status(`success`/`error`/`warning`) 등 (접두사 없음 — `--astryx-*` 아님).
- 그 외: `--spacing-*`, `--radius-*`, `--shadow-*`, `--font-*`, `--duration-*`, `--ease-*`.
- **raw hex 하드코딩 금지** — hex는 다크모드·테마 변경에 적응하지 않는다. 커스텀 스타일 값도 토큰만(`var(--spacing-4)`, StyleX에서는 `@astryxdesign/core/theme/tokens.stylex`의 타입 지원 토큰).
- 🟢 **토큰 값의 정본은 Figma다** (2026-07-28 확정 — 종전 "Figma 값 매핑 기각"을 역전). Figma 파일(`<redacted>`)의 변수 값이 코드 토큰 값을 결정한다 — 시안도 Astryx와 같은 시맨틱 변수 **이름**을 쓰므로, 갈리는 것은 값뿐이다. 현재 구현은 `yris-core-web/src/styles.css`의 `astryx-theme` 레이어 `:root` 오버라이드(Yris 팔레트 블록 — 시안이 실제 참조하는 변수만 명시). `defineTheme` 풀 파이프라인은 테마 변형이 더 생기면 도입.
- 시안 고유 브랜드 변수는 Astryx 시맨틱 밖이라 `--color-brand-*` 이름으로 `styles.css`에 정의한다 — `--color-brand-coral(-soft)`(COMING SOON 배지), `--color-brand-accent-blue`(이어보기 카드 스트립).
- ⚠ **theme-neutral import 함정**: `@astryxdesign/theme-neutral/theme.css`는 `@scope ([data-astryx-theme="neutral"])`로 스코프돼 `<Theme>` 프로바이더 없이는 한 줄도 적용되지 않는다. 이 앱은 프로바이더 없이 CSS만 쓰므로 import가 통째로 사장된다 — 실측으로 확인해 걷어냈다(2026-07-28).

## 3. Tailwind 4 병용 — 공식 브리지

Astryx는 Tailwind v4 브리지(`@astryxdesign/core/tailwind-theme.css`)를 공식 제공한다. 브리지를 쓰면 `bg-surface`·`text-primary`·`border-border` 같은 유틸리티가 **Astryx 토큰과 같은 CSS 변수를 참조**해서, 테마·다크모드 전환을 자동 추종한다.

`src/styles.css`를 다음 순서로 교체한다(레이어 선선언 + import 순서가 캐스케이드를 결정 — 바꾸면 깨진다):

```css
@layer reset, theme, base, astryx-base, astryx-theme, components, utilities;

@import 'tailwindcss/theme.css' layer(theme);
@import 'tailwindcss/preflight.css' layer(base);
@import '@astryxdesign/core/reset.css' layer(reset);
@import '@astryxdesign/core/astryx.css' layer(astryx-base);
@import '@astryxdesign/theme-neutral/theme.css' layer(astryx-theme);
@import '@astryxdesign/core/tailwind-theme.css';
@import 'tailwindcss/utilities.css' layer(utilities);
```

- Tailwind 색·간격은 **브리지가 매핑한 시맨틱 유틸리티만** 쓴다(`bg-surface` ✓). Tailwind 기본 팔레트(`bg-blue-500`) 금지 — "시맨틱 토큰만" 원칙.
- 🟡 위 개별 임포트가 기존 `@import "tailwindcss"` 한 줄(현 styles.css) 및 `@tailwindcss/vite` 플러그인과 그대로 조합되는지는 도입 스파이크에서 검증(공식 브리지 예제는 Next.js 기준).

## 4. 스타일링 우선순위 — 3단계 (코드리뷰 기준)

1. **Astryx 컴포넌트의 variant/prop**으로 해결한다 — 컴포넌트가 있으면 만들지 않는다(Action·Container·Data Input·Overlay·Table 등 12개 카테고리 제공).
2. 컴포넌트 세부 override는 **`xstyle` prop** — `stylex.create()`로 만든 StyleX 스타일만 허용(인라인 객체·클래스 문자열 불가). `:hover`는 반드시 `@media (hover: hover)` 가드.
3. **레이아웃·간격·래퍼는 Tailwind 유틸리티**를 `className`으로 — Astryx도 이 용도를 공식 권장.

- 복합 컴포넌트는 하위 조각별로 `xstyle`/`className`을 개별 전달한다(drill-down prop 금지).
- 외부 CSS로 Astryx를 타깃팅해야 하면 `[data-variant="primary"]` 데이터 속성 셀렉터(bare class 금지).
- 깊은 커스터마이징의 공식 탈출구는 `npx astryx swizzle`(소스 복사) — 페이지에서 컴포넌트를 복제·수정하지 않는다("우회 금지" 원칙).
- **자체 공용 컴포넌트(`components/`)는 Astryx에 없는 것만** 만든다 — 만들 때도 Astryx 토큰·패턴을 따른다.

## 5. 라이트/다크 모드 (팀 합의 확정)

- Astryx 토큰은 라이트/다크 값을 내장하고 **CSS `light-dark()`로 자동 전환**된다 — 다크 팔레트를 따로 설계하지 않고, 자체 `.dark` 클래스·`@custom-variant` 체계도 쓰지 않는다.
- 모드 제어는 `<Theme theme={...} mode="system" | "light" | "dark">` provider — **mode 상태는 테마 스토어(Zustand)** 에 두고 provider에 내려준다(persist 예외 허용 — [conventions.md](./conventions.md) §8). 기본값 `system` + 수동 토글.
- 🟡 도입 스파이크에서 확인: `<Theme>` provider 필수 여부(CSS-only 사용 시 전환 방법), FOUC(첫 페인트 깜빡임) 대응, `light-dark()` 미지원 구형 브라우저 폴백.

## 6. 타이포그래피 — 경기천년제목체 단독 사용 (팀 합의)

> 🟢 **폰트는 "값의 정본 = Figma"(§2·§8)의 명문 예외다 (2026-07-28 재확정)**: 시안의 `--font-family-title`(Noto Sans KR)은 이 절의 팀 합의(경기천년제목체)를 미추종한 것으로 확정 — 코드는 경기천년제목체를 유지하고, **시안 쪽을 경기천년제목체로 정리해야 한다**(역류 관찰).

- **수급·라이선스**: 경기도청 공식 무료 서체 — "웹·프로그램 탑재 배포 허용, 서체 판매·유료 양도만 금지". 공식 **웹폰트 zip(WOFF)** 제공: 경기천년제목 Light·Medium·Bold + 제목V + 바탕 Regular·Bold. **셀프호스팅**으로 서빙하고(눈누 jsDelivr CDN은 비공식 미러 — 프로토타이핑용), 출처표시(공공누리 제1유형) 고지를 라이선스 페이지/NOTICE에 넣는다.
- **등록**: 단일 패밀리로 weight 매핑 — Light=300 · Medium=500 · Bold=700, `font-display: swap`. Astryx의 `--font-family-*` 토큰에 연결한다(연결 방법은 테마 커스텀 — 도입 스파이크에서 확인 🟡).
- **성능 주의**: 공식 WOFF는 웨이트당 550~690KB(풀 글립). woff2 변환·서브셋으로 줄이는 게 정석이나 **폰트 파일 수정 허용 여부가 라이선스에 명시돼 있지 않음**(판매만 금지 — 눈누 요약과 상충) — 🟡 도청(031-8008-3321) 확인 후 진행, 그 전엔 원본 WOFF + 사용 웨이트 최소화.
- **본문 페어링: 본문까지 경기천년제목체를 쓴다** — 헤딩·본문 단일 서체. 시스템 폰트·경기천년바탕체(웹폰트 2.7MB) 페어링, "헤딩=제목체·본문=시스템 폰트" 안은 비채택. 단 제목체는 도청 구분상 "제목용" 디스플레이 서체이므로, **본문 장문 구간의 가독성(행간·자간 보정)을 첫 UI 스토리에서 확인**하고, 본문에 얇은 웨이트(Light)는 쓰지 않는다(§7 대비 재검증과 동일 맥락).
- 간격·radius 등 나머지 스케일은 Astryx 토큰(`--spacing-*`, `--radius-*`)을 그대로 쓴다. 눈금 밖 임의 값(`p-[13px]`) 금지는 유지.

## 7. 접근성 (A11y) — 체크리스트

Astryx 컴포넌트(Button·Dialog·Field 등)가 시맨틱·키보드 처리를 상당 부분 내장하지만, **조합하는 쪽 책임은 남는다**. 지키면 Testing Library `getByRole` 쿼리가 공짜로 따라온다([testing.md](./testing.md)).

- 클릭되는 것은 Astryx `Button`/`Link`(또는 `<button>`·라우터 `<Link>`) — `<div onClick>` 금지.
- 입력 UI는 `<form>` + `type="submit"`으로 브라우저 기본 동작을 살린다. 그 외 버튼은 `type="button"`.
- 아이콘 전용 버튼 `aria-label` 필수(한국어), 반복 레이블(행마다 "삭제")은 항목명 포함 고유 이름.
- 이미지 `alt`(장식용은 `alt=""`), 버튼 중첩 금지, 테이블 행 `onClick` 금지.
- 본문 텍스트 대비 4.5:1(WCAG AA) — Astryx 토큰을 쓰면 기본 보장되나 **커스텀 색·경기천년제목체의 얇은 웨이트(Light)** 사용 시 재검증.
- 포커스 링 제거 금지. `eslint-plugin-jsx-a11y`([conventions.md](./conventions.md) §9)로 자동 강제.

## 8. Figma 연동

- 정본 파일: `Yris`(fileKey `<redacted>`). SWM-Project-Mockup은 구버전이다.
- 🟢 **방향 (2026-07-28 역전)**: **Figma가 정본이다** — 시안 변수 값이 코드 토큰 값을 결정하고, 코드(테마 CSS)가 Figma를 따른다. 종전 "Figma가 Astryx 토큰·컴포넌트 체계를 따라오는 쪽" 결정은 폐기. 단 토큰 **이름** 체계와 컴포넌트 라이브러리는 계속 Astryx다(§1 불변 — 시안도 같은 변수 이름을 쓴다).
- 다크: 시안이 라이트 값만 제공한다 — 다크 값은 theme-neutral의 다크 값을 잠정 계승(`yris-core-web/src/styles.css` 주석 명시). 다크 시안이 나오면 그 값으로 교체.

## 9. 참고 자료

- [Astryx Docs](https://astryx.atmeta.com/docs/) — Getting Started·Theme·Styling·Tokens (채택 근거·사용법의 원 출처)
- [경기도청 — 경기천년체](https://www.gg.go.kr/contents/contents.do?ciIdx=679&menuId=2457) (라이선스·공식 웹폰트 배포처)
- [토스 — 디자인 시스템 다시 생각해보기](https://toss.tech/article/rethinking-design-system) (우회 금지 원칙 — swizzle 규칙의 배경)
- [토스 — A11y Fundamentals](https://toss.tech/article/A11y_Fundamentals) (접근성 체크리스트 원 출처)
