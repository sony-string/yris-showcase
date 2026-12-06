# yris-cowatch-extension

YRIS **같이보기 크롬 확장**. 워크스페이스 `Yris/`의 하위 레포 하나다.

이 파일은 요약본이다. 어긋나면 `yris-docs`가 이긴다 — 코딩 규칙은
`yris-docs/context/frontend/conventions.md`, 확장 설계는
`yris-docs/story/fdh-234-확장-설치와-복귀/architecture.md`와 그 아래 SPEC.
기능 작업은 항상 해당 스토리의 SPEC을 먼저 읽고 시작한다.

## 브랜치

- 통합은 `develop`, `main`은 릴리스 기준. 기능 PR은 `develop`으로 보낸다(`decisions.md` D-13).
- 릴리스는 develop 커밋에 `vX.Y.Z` 태그 → `release.yml`이 zip·본문을 올린다(README 「릴리스」).

## 검사

CI(PR) 필수 게이트 = **lint → format:check → typecheck → test → build**, 그리고 별도 잡으로 E2E.
다섯 개 모두 종료 코드 0이어야 PR을 연다.

| 명령                   | 설명                                                                  |
| ---------------------- | --------------------------------------------------------------------- |
| `npm run lint`         | ESLint. 경고 수 = 미상환 `STUB(...)` 부채 카운터(오류는 0이어야 한다) |
| `npm run format:check` | Prettier                                                              |
| `npm run typecheck`    | `tsc` (앱 + 설정 파일)                                                |
| `npm test`             | Vitest. 매니페스트 스냅샷은 WXT로 두 모드를 실제로 빌드해 본다        |
| `npm run build`        | typecheck → `wxt build`                                               |
| `npm run test:e2e`     | `wxt build` 뒤 Playwright로 확장을 Chromium에 올린다                  |

실시간 연결 통합 시험 `npm run test:integration`은 cowatch-api `stub`이 떠 있어야 해서 CI 밖이다(README 「통합 시험」).

## 구조

```
src/
├─ entrypoints/  WXT 입구 — background.ts · netflix.content.ts · tving.content.ts · coupang-play.content.ts · sidepanel/(index.html·main.tsx·App.tsx)
├─ lib/          토큰(auth/)·apiFetch·계정 신호·탭 통로·playerChannel·패널 포트·탭 전용 패널(tab-panel)·i18n·env·OTT 목록(ott/providers)
│  └─ chatbot/   가이드 챗봇 — 지금 보는 가이드 회차 판정(watching)·챗봇 API(api)·ndjson·조회 캐시(query-client)
├─ player/       OTT 탭 스크립트의 플레이어 어댑터(ext-player) — 공통부 startPlayerAdapter(platform)·찾기·명령·입력 막기, OTT부(넷플릭스·TVING·쿠팡플레이 구현은 [비공개] 공개 저장소에서 제외)
├─ schemas/      Zod 스키마 + z.infer 타입(메시지·계정·재발급·방 스냅샷·챗봇)
├─ stores/       Zustand — 연 방 목록(open-rooms-store)·챗봇 화면 상태(chatbot-store)
├─ hooks/        패널 훅(use-account·use-language·use-panel-startup) · 눌러 여는 목록 use-listbox(네이티브 select 대신)
├─ realtime/     패널 STOMP 연결 하나(ext-connection) — connection·RealtimeProvider와 훅 넷
├─ sync/         재생 싱크(FDH-233) — engine/(판단 엔진·결선 SyncController)·bar/(싱크 바)
├─ components/   PanelShell·PanelBody·PanelTabs(「채팅」·「챗봇」 탭 줄)·RoomFrame·LanguageSelect·화면 자리
│  ├─ room/      ext-room 화면 — P27 목록 판·P28 확인 창·P29 강퇴 안내·P30 종료 띠(상태는 lib/room/)
│  └─ chatbot/   가이드 챗봇 화면 — core-web `src/components/chat/`를 옮긴 것(파일 이름이 같다). 입구는 ChatbotTab
├─ locales/      ko.json·en.json (키는 `영역.화면.요소`)
├─ mocks/        MSW 핸들러(`POST */auth/refresh`)
└─ test/         Vitest 셋업·크롬 API 대역(fake-chrome.ts)
```

- 경로 별칭 `@/` = `src/`. WXT 자동 import는 껐다(`imports: false`) — import를 적는다.
- 방문자 번호·기록 거부 표시: `lib/visitor-id.ts`(`yris_vid` 쿠키 → `X-Yris-Visitor-Id`, 패널·서비스 워커 각자 메모리 캐시)·
  `lib/visitor-cookie.ts`(쿠키가 없을 때 서비스 워커가 한 번 발급받음)·`lib/no-track.ts`(유럽 시간대면 `X-Yris-No-Track: 1`,
  목록 정본은 core-web `src/lib/no-track.ts`). 번호는 헤더에만 싣고 저장소·콘솔·메시지에 남기지 않는다.
  시험의 시간대는 `src/test/time-zone.ts`로 고정한다.
- **`src/entrypoints/` 바로 아래에는 테스트 파일을 두지 않는다** — WXT가 입구로 읽어 빌드가 깨진다.
  입구는 얇게 두고 하는 일은 `src/lib/start-*.ts` 같은 곳에서 시험한다.
- 권한·host 권한·탭 스크립트를 바꾸면 `wxt.config.ts`와 `src/manifest.test.ts` 목록을 함께 고친다
  (ARCH §7 — 스토어 배포 뒤 권한이 늘면 확장이 꺼진다).

## 다른 조각이 붙는 자리

| 자리                                     | 파일                                                                                                                                                                                 |
| ---------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| ext-handoff(FDH-271) 백그라운드 등록     | `src/entrypoints/background.ts`에 `registerHandoff()` 한 줄                                                                                                                          |
| ext-handoff 화면 여섯·P01 조립·방 고르기 | `src/components/HandoffSlots.tsx` · `PanelBody.tsx` P01 · `hooks/use-panel-startup.ts`                                                                                               |
| ext-handoff `room/*`·`tab/revert` 스키마 | `src/schemas/messages.ts`에 더함                                                                                                                                                     |
| ext-room(FDH-281) P29                    | `src/components/KickedSlot.tsx`                                                                                                                                                      |
| ext-room 공개 함수(233·237·ext-handoff)  | `src/lib/room/room-state.ts` — 읽기 함수와 `closeRoom`·`useRoomFrameProps`·`startRoomModule`                                                                                         |
| ext-room(FDH-281) 방장·참여자 목록       | 채팅 「내보내기」의 방장 여부는 `lib/chat/use-chat-room.ts`가 `useRoomState(roomId).amHost`로 읽는다. 목록 여는 버튼은 P01 `RoomFrame`의 `onViewerCountClick` → `ChatHeader` 인원 수 |
| ext-player(FDH-280) 탭 쪽                | `src/entrypoints/netflix.content.ts`·`tving.content.ts`·`coupang-play.content.ts`에서 `startPlayerAdapter(platform)`, `onPanelConnect`(`lib/tab-channel.ts`)                         |
| ext-connection(FDH-278)                  | `src/realtime/`, `RealtimeProvider`는 `PanelShell` 본문을 감싼다                                                                                                                     |
| FDH-233                                  | `playerChannel`(`lib/player-channel.ts`), `RoomFrame`의 `syncBar`                                                                                                                    |
| 같이보기 채팅 기능(FDH-238·239·243·240)  | `components/chat/ChatRoom.tsx` 방 컨텍스트에 더해 머리줄·본문·모달에 나눈다. 차단 목록은 `PanelShell`의 `BlockStoreProvider`                                                         |
| 가이드 챗봇 탭(ext-chatbot)              | `PanelBody.tsx` P01 `RoomTabsScreen` — `RoomFrame` `header` 자리에 채팅 머리줄과 `PanelTabs`, 본문 자리에 `ChatPanel`·`ChatbotTab`. 탭을 여는 판정은 `lib/chatbot/watching.ts`       |

- ext-handoff(FDH-271)가 쓰는 ext-room 함수 `closeRoom`·`useRoomFrameProps`는 `src/lib/handoff/ext-room.ts`가
  `src/lib/room/room-state.ts`에서 재수출한다. 방 모듈은 `usePanelStartup`이 `startRoomModule(getPanelRealtime())`로
  `startPlayerChannel()`보다 먼저 띄운다(밀려난 방의 떼기가 통로 닫힘보다 먼저 나가게).
- 백그라운드 인계(외부 메시지·방 짝 처리기·업데이트)는 `src/lib/handoff/`, 패널 방 고르기는 `lib/handoff/room-picker.ts`
  (`useRoomPicker`가 패널 시작에 붙음)다. 방 짝 저장 키·스키마는 `src/schemas/room-pairs.ts`
  (`rooms.byTab`·탭 기준 넘김 기록 `rooms.handoffs`·`rooms.reverts`).
- FDH-233 싱크 결선은 `src/sync/engine/panel-sync.ts`(`usePanelSync`가 `usePanelStartup` 맨 앞 — 연 방 목록 알림·입장
  스냅샷보다 먼저 건다)이고, 싱크 바는 ext-handoff `RoomScreen`이 `RoomFrame`의 `syncBar`에 둔다.

## 가이드 챗봇 탭

방 화면(P01)의 「챗봇」 탭에 웹 가이드 챗봇 화면을 옮겨 심었다. 정본:
`yris-docs/story/ext-chatbot-패널-가이드-챗봇/`(ARCH-ext-chatbot · SPEC-ext-chatbot-tab), 챗봇 화면 자체의
동작은 웹 쪽 SPEC-FDH-12-fe-panel.

- **웹 챗봇 화면(`yris-core-web` `src/components/chat/`)을 고치면 `src/components/chatbot/`도 함께 본다 —
  파일 이름이 같다.** 옮기며 바꾼 것은 import 경로, 문구 키 접두(`chat.` → `chatbot.`, `common.`·
  `episodeDialog.`·`guide.block.`도 `chatbot.` 아래), 스토어 이름(`useChatbotStore`)과 SPEC §3.1의 이음매뿐이다
  (닫기 버튼·입력바 예약 전송 없음, 근거 칩은 웹 가이드를 새 탭으로, 대화 상자는 챗봇 본문만 덮음). 비로그인(방문자)
  분기는 비회원(계정 상태 `guest`)이 쓴다 — 토큰 없이 방문자 번호로 챗봇 서버의 방문자 한도를 탄다.
  좁고 낮은 패널과 다크 모드 때문에 고친 클래스는 그 자리에 주석이 있다(`ChatOverlay`·`ChatBasisDialog`·
  `ChatHeader`·`ChatBasisBar`).
  `api/chat.ts`·`schemas/chat.ts`·`stores/chat-panel-store.ts`는 `lib/chatbot/api.ts`·`schemas/chatbot.ts`·
  `stores/chatbot-store.ts`다.
- 「챗봇」 탭은 `useWatching`(`lib/chatbot/watching.ts`)이 `ready`일 때만 열린다 — 방이 보는 같이보기 회차에서
  회차 ID로 공개된 가이드 회차(core 회차 목록 중 게시 상한 `publishedCeiling` 이내)를 찾지 못하면 잠근다
  (틀린 회차로 답하면 스포일러다).
- 두 본문은 `hidden`으로 숨기기만 한다(채팅 수신·답변 스트림·입력 중인 글 유지). 챗봇 본문은 탭을 처음 열 때
  마운트한다 — 그 전에는 `/v1/chat/*`를 부르지 않는다.
- TanStack Query는 챗봇 코드만 쓴다. 패널 뿌리에 Provider가 없고 `lib/chatbot/query-client.ts`의
  `chatbotQueryClient` 하나를 `ChatbotTab`(Provider)과 `useWatching`(직접 넘김)이 쓴다. 요청은 `apiFetch` 위의
  `lib/chatbot/api.ts`로만 나간다(챗봇 서버는 core-api와 같은 주소라 권한이 늘지 않는다).

## 설문 공지 띠(core-web #237)

- 웹과 같은 띠(`components/notice-snackbar/NoticeSnackbarBand.tsx` — 모양 정본은 core-web 같은 이름 파일). 자리는
  P01 「채팅」·「챗봇」 탭 줄 아래 배너 자리(`RoomScreen` — ext-room 종료 띠 다음), 방 밖 화면은 패널 맨 위(`PanelBody`).
  웹 복사 대상 폴더 밖이라 웹에 사본이 없다.
- 조회는 `lib/notice-snackbar.ts` — core 공개 `GET /v1/notice-snackbar`(200 띠 · 204 없음)를 `apiFetch` 없이
  부른다(토큰 불필요, 로그인 안내 화면에서도 띄움). 패널을 열 때(`usePanelStartup`)와 다시 보일 때(1분 간격) 부른다.
  닫은 판(`<id>:<updatedAt>`)은 `chrome.storage.local`의 `yris.noticeSnackbarDismissed`.
- 시험 MSW 기본은 204(`mocks/handlers.ts`), e2e 기본도 204(`e2e/fixtures.ts`)다. 띠 시험은 `NoticeSnackbarBand.test.tsx`.

## 탭 전용 패널

패널은 **탭 하나에만** 붙는다 — 방의 넷플릭스 탭마다 패널 문서가 하나고, 그 패널은 자기 탭과 짝지은
방(`rooms.byTab`)만 고른다. 다른 탭으로 옮기면 숨고 돌아오면 다시 보이며, 숨은 동안에도 문서와
실시간 연결은 살아 있다. 정본 코드는 `src/lib/tab-panel.ts`.

- 매니페스트에 전역 패널(`side_panel.default_path`)을 두지 않는다 — `wxt.config.ts` 훅이 뺀다.
  한 번 열린 전역 패널은 탭별 `enabled: false`로 숨겨지지 않는다(실측).
- 패널 문서는 자기 탭을 묻는 API가 없어 주소 `sidepanel.html?tabId=<n>`로 받는다(`readPanelTabId`).
  주소에 탭이 없으면 고를 방이 없어 P00이다.
- **`sidePanel.open`은 클릭 활성화 안에서만 열린다**(`openTabPanel`). 크롬이 인정하는 구간은 처리기의
  동기 구간과 거기서 부른 확장 API **콜백 한 단계**까지다. `await`·프로미스 `.then`·콜백 두 단계는
  거절된다(실측). 그래서 넘김(`room-pairs.ts` `handOff`)은 짝 읽기와 예비 탭 만들기를 처리기 안에서
  콜백 형으로 함께 시작한다 — 여기에 `await`를 끼우면 패널이 열리지 않는다. 시험 대역
  `src/test/fake-handoff.ts`가 같은 규칙으로 `sidePanel.open`을 거절한다.
- 툴바 아이콘: 패널을 켠 탭은 크롬이 여닫고, 켜지 않은 탭은 `action.onClicked`로 그 탭에만 켠다
  (`start-background.ts`). 방과 짝이 없는 탭의 패널은 P00이다.
- 영상을 한 번 찾은(`player/state`) 탭이 재생 화면(`/watch/<번호>`) 밖 — 넷플릭스 홈·작품 소개·다른 사이트 —
  으로 가면 패널이 방 짝을 지우고 스스로 닫는다(`lib/leave-player.ts`, `window.close()`). 연결은 패널 문서와 함께
  끊긴다. 영상을 찾기 전(로그인·프로필·회차 여는 중)에는 닫지 않고 못 찾음 안내가 남는다.
- e2e는 진짜 사이드 패널을 페이지로 잡지 못한다. 패널 문서는 서비스 워커의
  `chrome.runtime.getContexts({ contextTypes: ['SIDE_PANEL'] })`로 센다(`e2e/handoff.spec.ts`).
  방 화면이 필요한 시험은 `sidepanelUrl(extensionId, tabId)`로 그 탭의 패널 주소를 탭으로 연다.

## 웹 채팅 화면이 복사해 쓰는 코드

확장을 쓸 수 없는 환경(휴대폰·사파리·파이어폭스)의 웹 채팅 화면은 이 레포의 채팅·실시간 연결·방 상태 코드를
**같은 파일 이름으로 복사해** 쓴다. 정본: `yris-docs/story/fdh-344-확장-없이-채팅-참여/`(ARCH-FDH-344 LD-1 ·
SPEC-FDH-344-chat-web §3.1).

- **아래 자리를 고치면 `yris-core-web`의 사본도 함께 본다** — 버그 수정·규칙 변경은 두 레포에 같이 넣는다(웹
  `CLAUDE.md`에 반대 방향 규칙이 있다). 웹은 확장 API(`wxt/browser`)와 패널 전용 화면만 빼고, 바꾼 곳을 그
  자리에 주석으로 적는다.
- 복사한 파일의 단위 테스트도 웹에 함께 있다 — 동작을 바꾸면 두 벌의 시험을 같이 고친다.

| 확장                                                                              | 웹(`yris-core-web`)                                         |
| --------------------------------------------------------------------------------- | ----------------------------------------------------------- |
| `src/realtime/`                                                                   | `src/lib/cowatch/realtime/`                                 |
| `src/lib/chat/`                                                                   | `src/lib/cowatch/chat/`                                     |
| `src/components/chat/`                                                            | `src/components/cowatch/chat/`(`ChatHeader` 뺌)             |
| `src/lib/room/`                                                                   | `src/lib/cowatch/room/`                                     |
| `src/stores/room-state-store.ts`·`open-rooms-store.ts`                            | 같은 경로                                                   |
| `src/schemas/room-snapshot.ts`·`room-events.ts`·`account.ts`                      | 같은 경로                                                   |
| `src/sync/engine/sync-store.ts`·`schemas.ts`·`types.ts`, `src/sync/bar/format.ts` | `src/lib/cowatch/sync/`                                     |
| `src/lib/theme.ts`·`src/hooks/use-theme.ts`                                       | `src/lib/cowatch/theme.ts`·`src/hooks/use-cowatch-theme.ts` |
| `src/lib/jwt.ts`                                                                  | `src/lib/cowatch/jwt.ts`                                    |

`lib/api-fetch.ts`·`lib/account.ts`·`lib/auth/get-access-token.ts`·`lib/visitor-id.ts`·`lib/env.ts`는 웹에 같은
이름·모양으로 있지만 내용은 웹 세션·요청 함수다 — 이름이나 돌려주는 모양을 바꾸면 웹도 맞춘다.

## 스텁 표기 규약

다른 조각 몫의 자리는 고정 서식으로 적는다(core-web과 같음):

```
// STUB(<소유 스토리 키>): <무엇이 미결인가> · 회수조건: <무엇이 도착하면 걷는가>
```

`no-warning-comments`가 이를 `warn`으로 센다. 스텁 위에서 테스트가 초록인 것은 계약 정합의 증거가 아니다.

## 테스트 주의

- Node 25는 전역 `localStorage`를 가짜 객체로 노출해 jsdom Storage를 가린다 — `src/test/setup.ts`의
  메모리 Storage 셤이 막는다. CI는 Node 24다.
- ext-room 시험은 `src/test/room-testbed.ts`(SPEC §4 고정값·`FakeRealtime`·떼기·짝 지우기 기록)와
  P01 조립 대역 `src/test/PanelStandIn.tsx`를 쓴다.
- `fakeBrowser`에 없는 크롬 API(`cookies`·`sidePanel`·`i18n.getUILanguage`·포트·탭 수명)는
  `src/test/fake-chrome.ts`. 크롬처럼 이벤트를 마이크로태스크 뒤에 보낸다.
- 모듈 싱글턴(계정 신호·연 방 목록·i18n·챗봇 화면 상태와 조회 캐시)은 `setup.ts` `afterEach`에서 되돌린다.
  새로 만들면 거기 더한다.
- 실시간 연결 단위 시험은 `src/test/realtime-harness.ts`(가짜 소켓·STOMP 프레임·가짜 시계·계정 신호)를 쓴다.
  통합 시험 파일은 `*.itest.ts`라 기본 `npm test`에 들지 않는다.
- 싱크 결선 시험은 `src/sync/engine/test-ports.ts`(가짜 SyncTransport·RoomContext·PlayerChannel — 골격의 못 찾음
  수명을 흉내 냄, `GET …/sync`는 방마다 MSW)를 쓴다. 싱크 바 C 시험은 `src/sync/bar/test-render.tsx`.
  패널 배치 B 시험(`e2e/sync-bar.spec.ts`)은 cowatch REST·STOMP를 Playwright가 가로채고 계정·방 짝을 `storage.session`에 둔다.
- 챗봇 탭 C 시험은 `src/test/chatbot-panel.tsx`(`mountRoom` — P01을 가짜 연결로 띄우고 요청은 진짜 `apiFetch` + MSW)와
  `src/test/chatbot-fixtures.ts`(NDJSON 줄·전송/재연결/조회 응답 — core-web `test/chat-fixtures.ts`를 옮긴 것)를 쓴다.
  패널에서 묻기 e2e는 `e2e/chatbot.spec.ts`(core·챗봇 응답까지 가로챔).
- WXT는 빌드 때 `.env.<모드>`를 `process.env`에 싣는다. 한 프로세스에서 두 모드를 빌드하면 사이에 `VITE_*`를 비운다.

## 플레이어 어댑터(ext-player)

- 정본: `yris-docs/story/fdh-234-확장-설치와-복귀/fdh-280-넷플릭스-영상-연동/spec.md`, 메시지는
  ARCH §5.6 → `src/schemas/player-messages.ts`.
- `src/player/**`는 `textContent`·`innerText`·`innerHTML`·쿠키·페이지 저장소·`aria-label` 읽기가
  린트 오류다(NFR-8, `eslint.config.ts`).
- [비공개] 넷플릭스 위치 이동·본편 시각 읽기·광고 판정·이름표(선택자)와 그 시험 대역·실측 스크립트는 플랫폼 내부
  구현이라 공개 저장소에서 제외했습니다.

## TVING 탭(FDH-409)

- 정본: `yris-docs/story/fdh-409-같이보기-tving-지원/fdh-413-tving-탭-연동/spec.md`. 어댑터 경계는
  `src/player/platform.ts` — OTT마다 다른 것은 회차 코드·영상·시각·이동·광고·입력 분류·틱 훅뿐이고, 주소
  판정(`providerOf`·`isWatchUrl`·`watchUrlOf`)은 `src/lib/ott/providers.ts` 한 곳이다.
- TVING은 표준 `<video>`로 읽고 옮긴다(`standard-video.ts`). 앱 안 회차 바뀜·건너뛰기는 패널 엔진이 판정한다
  (`sync/engine/episode-links.ts`).
- [비공개] 잠금 통과 선택자·페이지 데이터 구간 읽기와 그 시험 대역·e2e 픽스처·실측 스크립트는 플랫폼 내부 구현이라
  공개 저장소에서 제외했습니다.
- TVING 코드는 회차 `E`+9자리와 영화 `M`+1~9자리 두 꼴이다(`providers.ts`, SD-40 — `M38433`처럼 짧은 번호도 그대로 쓰임). 영화 방은 회차 하나·종료 회차라
  앱 안 회차 바뀜은 시리즈 마지막 화처럼 영화 주소로 되돌린다.

## 쿠팡플레이 탭(cowatch-extension#66)

- 정본: 이 레포 이슈 #66과 레포 간 계약서 §8(SDD 문서 없음). 어댑터 경계·주소 판정은
  TVING과 같다(`platform.ts`·`lib/ott/providers.ts`). 회차 코드는 소문자 UUID, 재생 화면 `/play/<UUID>/episode`.
- 시각·이동은 표준 `<video>`(`standard-video.ts`, TVING과 공유). 광고 중 동작은 넷플릭스 광고 경로 그대로(`adPlaying`,
  이동 보류).
- 회차 입력은 막지 않는다 — 앱 안 다음 화(같은 문서, 주소만 바뀌고 `<video>` 새로)는 패널 엔진이 링크 방 규칙으로
  판정한다(`sync-engine.ts` `isLinkRoom` — 넷플릭스 밖 OTT는 TVING과 같은 규칙).
- [비공개] 영상 선택자·잠금 통과 선택자·광고 표지와 그 시험 대역·e2e 픽스처는 플랫폼 내부 구현이라 공개 저장소에서
  제외했습니다.
