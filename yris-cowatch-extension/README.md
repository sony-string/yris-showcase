# yris-cowatch-extension

YRIS 같이보기 크롬 확장 — 넷플릭스 옆 사이드 패널에서 같이보기 방을 보여 준다.

- 스택: WXT · React 19 · TypeScript · Tailwind 4 · Astryx · Zustand · TanStack Query · react-i18next · Zod · Vitest · Playwright
- 설계 정본: `yris-docs/story/fdh-234-확장-설치와-복귀/` (ARCH-FDH-234 · SPEC-FDH-234-ext-shell)
- 통합 브랜치는 `develop`, `main`은 릴리스 기준이다. PR은 `develop`으로 보낸다.

## 개발 확장 ID

`dmoolakkdiedknemjgdkjnjmbhflephf` — 개발 빌드(`npm run build:dev`)의 매니페스트 `key`가 고정한다(계약 1-5).
공개키는 `wxt.config.ts`의 `DEV_EXTENSION_KEY` 한 곳에 있고, 개인키는 레포에 두지 않는다.
키를 바꾸면 이 ID도 함께 고친다(`src/manifest.test.ts`가 둘이 맞는지 본다).

이 ID를 받아야 하는 곳(각 레포 담당):

- core-web 개발 env `VITE_COWATCH_EXTENSION_ID`(웹 → 확장 메시지)
- core-api·cowatch-api 로컬 CORS 허용 출처 `chrome-extension://dmoolakkdiedknemjgdkjnjmbhflephf`
  (core-api는 `YRIS_CORS_ALLOWED_ORIGINS`)

## 스토어 확장 ID

`bfeeeonfknhgbggnaimejilgfcbengpn` — 크롬 웹 스토어가 항목을 만들 때 준 ID다(FDH-17). 스토어에서 설치한 운영 빌드가 이 ID를 갖는다.
운영 빌드를 압축 해제로 올리면 매니페스트에 `key`가 없어 ID가 설치 경로마다 달라진다. 스토어 심사 전에 운영 서버로 시험할 때는
릴리스의 `…-chrome-store-id.zip`을 쓴다 — 같은 운영 빌드에 스토어 공개키(`release.yml`의 `STORE_EXTENSION_KEY`)를 넣은 판이라
압축 해제로 올려도 이 ID가 나온다. 스토어에는 `key` 없는 `…-chrome.zip`을 올린다.

이 ID를 받는 곳:

- core-web `deploy.yml`의 `VITE_COWATCH_EXTENSION_ID`
- core-api·cowatch-api 운영 CORS(각 운영 yaml), cowatch-api STOMP 접속 Origin(yris-infra `YRIS_REALTIME_ALLOWED_ORIGINS`, 개발 ID와 함께)

## 로컬 실행

```bash
npm install            # postinstall이 `wxt prepare`로 .wxt/ 타입을 만든다
npm run build:dev      # .output/chrome-mv3-dev — 개발 key·localhost 권한이 든 빌드
```

1. `chrome://extensions` → 개발자 모드 → 「압축해제된 확장 프로그램을 로드」 → `.output/chrome-mv3-dev`
2. ID가 위 개발 확장 ID인지 확인한다.
3. core-api(`:8080`)를 위 CORS 출처를 더해 띄우고, core-web(`:5173`)에서 로그인한다.
   확장은 `http://localhost:8080/auth/refresh`의 `yris_rt` 쿠키로 같은 계정을 잇는다.
4. 툴바 아이콘을 누르면 지금 탭에 사이드 패널이 열린다. 패널은 탭마다 따로다 — 다른 탭으로 옮기면 숨고 돌아오면 다시 보인다.

주소는 `.env.development`(개발)·`.env.production`(운영)에 있다.

| 변수                        | 개발                    | 운영                        |
| --------------------------- | ----------------------- | --------------------------- |
| `VITE_API_BASE_URL`         | `http://localhost:8080` | `https://api.yris.live`     |
| `VITE_COWATCH_API_BASE_URL` | `http://localhost:8082` | `https://cowatch.yris.live` |
| `VITE_WEB_BASE_URL`         | `http://localhost:5173` | `https://yris.live`         |
| `VITE_SHARE_BASE_URL`       | `http://localhost:5173` | `https://yris.moe`          |
| `VITE_PROFILE_MENU_ENABLED` | `false`                 | `false`                     |

`VITE_SHARE_BASE_URL`은 채팅 머리줄 「방 링크 복사」 링크(`<값>/cowatch/rooms/<방 ID>`)의 앞부분이다. `VITE_WEB_BASE_URL`은
`sender.origin` 대조에도 써서 따로 둔다.

`VITE_PROFILE_MENU_ENABLED`는 채팅 닉네임 메뉴·시청자 목록 줄 메뉴의 「프로필」 항목을 켜고 끈다. 프로필 화면이 아직 없어
꺼 두었다 — `true`로 바꿔 다시 빌드·배포하면 보인다.

## 명령

| 명령                                                          | 설명                                          |
| ------------------------------------------------------------- | --------------------------------------------- |
| `npm run dev`                                                 | WXT 개발 서버(브라우저를 띄우고 즉석 갱신)    |
| `npm run build`                                               | typecheck → 운영 빌드 `.output/chrome-mv3`    |
| `npm run build:dev`                                           | 개발 빌드 `.output/chrome-mv3-dev`            |
| `npm run zip`                                                 | 스토어 업로드용 zip                           |
| `npm run lint` · `npm run format:check` · `npm run typecheck` | 정적 검사                                     |
| `npm test`                                                    | Vitest(jsdom + WXT fakeBrowser + MSW)         |
| `npm run test:e2e`                                            | 운영 빌드를 Chromium에 올려 Playwright로 본다 |

## 릴리스

`vX.Y.Z` 태그를 push하면 `.github/workflows/release.yml`이 GitHub Release를 만든다.

1. PR을 `develop`에 머지하고 그 커밋에 태그를 단다. develop·main에 없는 커밋의 태그는 워크플로가 끊는다.
   ```bash
   git fetch origin && git tag v0.0.2 origin/develop && git push origin v0.0.2
   ```
   GitHub 화면에서 릴리스를 만들며 태그를 새로 달아도 같다.
2. 워크플로가 단위 테스트 뒤 운영·스토어 ID·개발 zip을 빌드해 릴리스에 올린다. 매니페스트 `version`은 `package.json`이 아니라 태그를 따른다.
3. 본문은 `scripts/release-notes.ts`가 쓴다. 내려받기 표(확장 ID·권한)와, 이전 태그 뒤 머지된 PR을 제목 유형(`feat`·`fix`…)별로 묶은 목록이다.
   손으로 고친 본문은 다시 돌리면 덮인다.

다시 만들기는 `gh workflow run release.yml --ref vX.Y.Z`. `v0.x` 태그는 시험판(pre-release)으로 만든다.

## 업데이트 요청 실측 (SPEC-FDH-234-ext-handoff 케이스 75)

웹 설치 안내의 「지금 업데이트」(`request-update`)가 받는 값. 압축 해제한 개발 빌드는 스토어 업데이트 경로가 없어
새 버전을 받지 않는다.

| 환경                                                                  | 1회째       | 곧바로 2회째 |
| --------------------------------------------------------------------- | ----------- | ------------ |
| Playwright Chromium 151, 개발 빌드(압축 해제, 위 개발 ID), 2026-10-01 | `no_update` | `throttled`  |

- 데스크톱 Chrome 안정판 수동 확인(케이스 74·75)과 스토어 두 버전 업데이트(케이스 76, FDH-17 뒤)는 남았다.

## 통합 시험 (실시간 연결)

`npm run test:integration`은 cowatch-api `stub` 프로필(계약 9-1)에 진짜 WebSocket으로 붙는다. 서버가 떠 있어야 해서
기본 `npm test`·CI에는 들지 않는다.

```bash
# cowatch-api 체크아웃에서 (8082가 비어 있지 않으면 다른 포트)
./gradlew bootTestRun --args='--spring.profiles.active=stub --server.port=18082'

# 이 레포에서
COWATCH_STUB_URL=http://localhost:18082 npm run test:integration
# 서버를 죽였다 다시 띄우는 케이스(재기동·재배포 1012)까지 — 그 체크아웃 경로를 준다
COWATCH_API_DIR=<cowatch-api 경로> npm run test:integration
```

`COWATCH_API_DIR`을 주면 시험이 그 포트의 서버를 `SIGTERM`·`SIGKILL`로 내리고 같은 명령으로 다시 띄운다
(macOS `lsof`, Docker 데몬 필요). 시험 뒤에도 서버는 떠 있으니 다 쓰면 내린다.

싱크 결선 시험(`src/sync/engine/sync.itest.ts`)은 sync-api(FDH-274)가 들어간 cowatch-api여야 돈다 — 그 전 판
stub에는 `GET /v1/rooms/{id}/sync`와 싱크 SEND 처리가 없다.
