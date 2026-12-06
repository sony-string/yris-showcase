import '@testing-library/jest-dom/vitest'
import { afterAll, afterEach, beforeAll, beforeEach } from 'vitest'
import { cleanup } from '@testing-library/react'
import { server } from '@/mocks/server'
import { resetMockAuthState, resetMockRecallState } from '@/mocks/handlers'
import { resetMockBlockedUsers } from '@/mocks/blocked-users'
import { resetMockChat } from '@/mocks/chat'
import { resetMockCowatchRooms } from '@/mocks/cowatch-rooms'
import { resetMockSchedule } from '@/mocks/cowatch-schedule'
import { resetMockGuideRequests } from '@/mocks/guide-requests'
import { resetMockEventComments } from '@/mocks/event-comments'
import { resetMockEventKurumi } from '@/mocks/event-kurumi'
import { resetMockMainBanners } from '@/mocks/main-banners'
import { resetMockNoticeSnackbar } from '@/mocks/notice-snackbar'
import { resetMockAnimeLikes } from '@/mocks/anime-like'
import { resetDeviceKindForTest } from '@/lib/device-kind'
import { resetMockTierLists } from '@/mocks/tier-list'
import { clearVisitorId } from '@/lib/visitor-id'
import { resetMockVisitorCookie } from '@/mocks/visitor'
import {
  resetMockCowatchTitles,
  resetMockParticipations,
} from '@/mocks/cowatch-catalog'
import { resetMockCowatchChat } from '@/mocks/cowatch-chat'
import { resetFakeExtension } from '@/test/fake-extension'
import {
  installIntersectionObserverStub,
  resetIntersectionObserverStub,
} from '@/test/intersection-observer'
import { resetAnalyticsForTest } from '@/lib/analytics'
import { resetApiClient, setRefreshRetryDelayForTest } from '@/lib/api-client'
import { resetBootSession } from '@/lib/boot-session'
import { resetReconsentGate } from '@/lib/reconsent-gate'
import { resetSearchAnalyticsForTest } from '@/lib/search-analytics'
import { resetAuthStore } from '@/stores/auth-store'
import { resetGuestSessionStore } from '@/stores/guest-session-store'
import { resetAuthModalStore } from '@/stores/auth-modal-store'
import { resetChatPanelStore } from '@/stores/chat-panel-store'
import { resetChannelTalkStore } from '@/stores/channel-talk-store'
import { resetNoticeSnackbarStore } from '@/stores/notice-snackbar-store'
import { resetSignupFunnelStore } from '@/stores/signup-funnel-store'
import { resetAccountSignal } from '@/lib/cowatch/account'
import { resetPanelRealtime } from '@/lib/cowatch/realtime/react'
import { resetRoomRuntime } from '@/lib/cowatch/room/runtime'
import { clearTheme } from '@/lib/cowatch/theme'
import { resetOpenRoomsStore } from '@/stores/open-rooms-store'
import { resetScheduleWatchStore } from '@/stores/schedule-watch-store'
import { resetTimeZoneForTest } from '@/test/cowatch/time-zone'
import { installDialogStub } from '@/test/dom-stubs'
import {
  installFocusVisibleStub,
  resetFocusVisibleStub,
} from '@/test/focus-visible'
import { installMatchMediaStub, resetMatchMediaStub } from '@/test/match-media'
import {
  installFakeWebSockets,
  resetFakeSockets,
} from '@/test/cowatch/fake-sockets'

// Node 25는 전역 `localStorage`를 기본 노출하는데, `--localstorage-file` 없이는 그 값이
// **프로토타입이 Object인 빈 객체**다(`getItem`조차 없다). vitest jsdom 환경에서 이 Node 전역이
// jsdom의 진짜 `Storage`를 가려서, 저장소를 만지는 순간 전 테스트가
// `window.localStorage.getItem is not a function`으로 죽는다(실측 2026-07-27 · Node v25.2.1 —
// CI는 Node 24 고정이라 초록이고 로컬만 빨갛다). 형태가 성립하지 않을 때만 메모리 Storage로 덮는다.
if (typeof window.localStorage?.getItem !== 'function') {
  const entries = new Map<string, string>()
  const memoryStorage: Storage = {
    get length() {
      return entries.size
    },
    key: (index) => [...entries.keys()][index] ?? null,
    getItem: (key) => entries.get(key) ?? null,
    setItem: (key, value) => void entries.set(key, String(value)),
    removeItem: (key) => void entries.delete(key),
    clear: () => entries.clear(),
  }
  Object.defineProperty(window, 'localStorage', {
    configurable: true,
    value: memoryStorage,
  })
}

// jsdom은 window.matchMedia를 구현하지 않는다. Astryx의 useTheme → useMediaQuery가
// 이를 호출하므로 컴포넌트 렌더 자체가 막힌다. 기본은 라이트 모드(=쿼리 미매치)이고, 쿼리별 값은
// `test/match-media.ts`로 준다.
installMatchMediaStub()

// jsdom은 canvas 렌더링 컨텍스트를 구현하지 않는다(`canvas` npm 패키지 필요).
// Astryx Spinner가 캔버스로 애니메이션을 그려서 렌더할 때마다 "Not implemented" 노이즈가 뜬다.
// 그림은 테스트 관심사가 아니므로 no-op 컨텍스트를 돌려준다 — 렌더 자체는 그대로 성립한다.
// jsdom은 getContext를 "정의는 하되 호출하면 not-implemented를 찍고 null을 주는" 형태라
// 존재 여부로 가드하면 스텁이 안 걸린다 — 무조건 덮어쓴다.
HTMLCanvasElement.prototype.getContext = (() =>
  null) as typeof HTMLCanvasElement.prototype.getContext

// jsdom은 window.scrollTo를 구현하지 않는다("Not implemented" 노이즈). 라우터가 이동·해시
// 복원 때마다 부르므로 no-op으로 덮는다 — 스크롤 도달 검증은 E2E 몫이다(SPEC §4 계층 표기).
window.scrollTo = () => {}

// jsdom은 HTMLDialogElement의 show/showModal/close 메서드를 구현하지 않는다(`test/dom-stubs.ts`).
installDialogStub()

// jsdom 31은 `:focus-visible`을 `:focus`와 똑같이 맞춘다 — 포인터로 옮긴 초점을 빼는 판정을 되살린다
// (`test/focus-visible.ts`).
installFocusVisibleStub()

// jsdom 에는 레이아웃이 없어 Range 의 사각형 API 자체가 구현돼 있지 않다(호출하면 TypeError).
// 본문 선택 칩이 선택 영역의 사각형으로 위치를 잡으므로, 없으면 칩 코드가 닿는 테스트가 전부
// 죽는다. 기본값은 "잴 수 없음"(빈 목록·0 사각형)이고, 위치를 검증하는 테스트가 값을 덮는다.
if (typeof Range.prototype.getClientRects !== 'function') {
  Range.prototype.getClientRects = () =>
    Object.assign([], { item: () => null }) as unknown as DOMRectList
  Range.prototype.getBoundingClientRect = () =>
    ({
      x: 0,
      y: 0,
      top: 0,
      left: 0,
      right: 0,
      bottom: 0,
      width: 0,
      height: 0,
      toJSON: () => ({}),
    }) as DOMRect
}

// jsdom에는 IntersectionObserver가 없다. 로비 무한 스크롤이 목록 끝 감시에 쓰므로, 테스트가 교차를
// 발화할 수 있는 스텁을 둔다(`@/test/intersection-observer`의 `setIntersecting`).
installIntersectionObserverStub()

// jsdom에는 ResizeObserver도 없다. Astryx Carousel이 가드 없이 만들어서, 없으면 메인 블록이 든
// 메인 화면 전체가 오류 화면으로 떨어진다. 크기 변화는 테스트 관심사가 아니라 no-op이다.
if (typeof window.ResizeObserver !== 'function') {
  window.ResizeObserver = class {
    observe(): void {}
    unobserve(): void {}
    disconnect(): void {}
  }
}

// 전체 테스트 동안 MSW 서버를 켜 두고, 각 테스트 후 핸들러/DOM/스토어/저장소를 초기화한다.
beforeAll(() => {
  server.listen({ onUnhandledRequest: 'error' })
  // 채팅 화면이 만드는 실시간 연결이 진짜 소켓을 열지 않게 전역 `WebSocket`을 가짜로 둔다(SPEC-FDH-344-chat-web §4).
  // MSW가 `listen()`에서 전역 `WebSocket`을 자기 가로채기로 바꾸므로 그 뒤에 덮는다.
  installFakeWebSockets()
})
// 재발급 거절 뒤 재시도 대기(0.3초)를 0으로 둔다(SPEC-FDH-234-web-refresh §2 「테스트 대기」).
// 로그인 흔적이 있는 부팅(`setMockSignedIn(true)`가 흔적을 함께 남긴다)과 401 복구가 거절을 받으면
// 재시도를 탄다 — 대기가 실물이면 그 테스트마다 0.3초가 붙는다. 0.3초 자체를 재는 케이스만 되돌리고
// 가짜 시계를 쓴다.
beforeEach(() => {
  setRefreshRetryDelayForTest(0)
})
afterEach(() => {
  server.resetHandlers()
  cleanup()
  // Zustand 스토어는 모듈 싱글턴이라 테스트 사이에 값이 새면 순서 의존 실패가 난다(testing.md §4).
  // **스토어를 새로 만들면 여기에 리셋을 추가해야 한다** — 빠뜨려도 그 테스트는 대개 초록이고,
  // 나중에 실행 순서가 바뀔 때 무관한 테스트가 깨진다.
  //
  // auth 스토어는 초기 상태를 자기가 들고 있다(FDH-105 형태) — 액션 참조가 날아가지 않게
  // `setState(_, true)`가 아니라 전용 리셋 함수를 쓴다.
  resetAuthStore()
  // 같이보기 비회원 토큰도 회원 토큰과 같은 모듈 싱글턴이다(목 비회원 쿠키는 `resetMockAuthState`가 걷는다).
  resetGuestSessionStore()
  resetAuthModalStore()
  resetSignupFunnelStore()
  resetChatPanelStore()
  resetChannelTalkStore()
  // 지켜보는 편성 방 — 편성하기·시각 타이머가 더한 지켜보기가 다음 테스트의 로비에서 편성표를 다시 부른다.
  resetScheduleWatchStore()
  // 같이보기 채팅 화면(SPEC-FDH-344-chat-web)의 방 모듈·실시간 연결·계정 신호·연 방 목록·테마 속성도
  // 모듈 싱글턴이다. 방 모듈이 연결과 목록을 구독하므로 먼저 걷는다(확장 `test/setup.ts`와 같은 순서).
  resetRoomRuntime()
  resetPanelRealtime()
  resetFakeSockets()
  resetAccountSignal()
  resetOpenRoomsStore()
  clearTheme()
  resetTimeZoneForTest()
  // MSW 핸들러는 `resetHandlers()`로 되돌아가지만 **핸들러가 읽는 목 세션 상태는 별개**다 —
  // 가입·로그아웃 목이 뒤집어 놓은 로그인 여부가 다음 테스트로 샌다.
  resetMockAuthState()
  // 같이보기 목 방 배열도 같다 — 생성 목이 더한 방이 다음 테스트의 로비에 남는다.
  resetMockCowatchRooms()
  // 편성표 목도 같다 — 편성하기 목이 더한 편성과 「이번 주 1개」 표시가 다음 테스트에 남는다.
  resetMockSchedule()
  resetMockParticipations()
  resetMockCowatchTitles()
  resetMockCowatchChat()
  // 차단 목록 목도 같다 — 해제 · 차단 목이 바꾼 목록이 다음 테스트의 프로필 화면에 남는다.
  resetMockBlockedUsers()
  // 가이드 요청 목과 저장소가 막혔을 때 메모리에 둔 방문자 번호도 같다.
  resetMockGuideRequests()
  // 쿠루미 이벤트 댓글 목과 이벤트 공용 댓글 목도 같다 — 앞 테스트가 쓴·지운·가린 댓글이 다음 테스트의 목록에 남는다.
  resetMockEventKurumi()
  resetMockEventComments()
  // 메인 배너 목의 같이보기 섹션 스위치와 한 번 정해 둔 기기 판별도 같다.
  resetMockMainBanners()
  // 설문 공지 스낵바 목 장면(켬·긴 문구·고친 값·끔)도 같다.
  resetMockNoticeSnackbar()
  // 작품 좋아요 목도 같다.
  resetMockAnimeLikes()
  resetDeviceKindForTest()
  // 티어표 목 저장소(배치·좋아요·댓글)와 목 실시간 구독자도 같다.
  resetMockTierLists()
  resetMockVisitorCookie()
  clearVisitorId()
  // 가이드 챗봇 목의 대화·턴·사용량도 같다 — 앞 테스트의 대화가 「마지막 대화」로 열린다.
  resetMockChat()
  // 가짜 확장·지원 브라우저 판별·사용자 활성화 주입을 걷는다.
  resetFakeExtension()
  resetIntersectionObserverStub()
  resetMatchMediaStub()
  resetFocusVisibleStub()
  // fetch 래퍼가 공유하는 in-flight refresh promise·기다리는 재발급 재시도와 재동의 대기 큐도
  // 모듈 싱글턴이다.
  resetApiClient()
  resetBootSession()
  resetReconsentGate()
  resetMockRecallState()
  // 방문 분석 데이터 영역·마지막 사용자 속성·헤더 검색 표시도 모듈 상태다.
  resetAnalyticsForTest()
  resetSearchAnalyticsForTest()
  // 표시 언어(`yris.language`) 등 localStorage 잔존이 다음 테스트의 초기값을 바꾼다.
  window.localStorage.clear()
  // 설문 공지 스낵바 스토어는 닫힘 기억을 저장소에서 다시 읽는다 — 저장소를 비운 **뒤에** 걷는다(화면이 건 표시
  // 방식·띠 수도 함께 걷는다).
  resetNoticeSnackbarStore()
  // 같이보기 로그인 복귀 기록·만들기 입력값과 회차 추론 대화 메모는 같은 탭 저장소(sessionStorage)에
  // 있다. Node 25는 전역 `sessionStorage`를 **동작하는** Node 값으로 노출해 jsdom 것을 가리고, 그 값은
  // 테스트 파일 사이에도 남는다 — 매 테스트 뒤 비운다(SPEC-FDH-112-web §8).
  window.sessionStorage.clear()
})
afterAll(() => server.close())
