import '@testing-library/jest-dom/vitest'
import { afterAll, afterEach, beforeAll, beforeEach } from 'vitest'
import { cleanup } from '@testing-library/react'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { server } from '@/mocks/server'
import { installFakeChrome } from '@/test/fake-chrome'
import { resetRoomRuntime } from '@/lib/room/runtime'
import { resetAccountSignal } from '@/lib/account'
import { chatbotQueryClient } from '@/lib/chatbot/query-client'
import { resetChatbotStore } from '@/stores/chatbot-store'
import { resetNoticeSnackbarStore } from '@/stores/notice-snackbar-store'
import { resetOpenRoomsStore } from '@/stores/open-rooms-store'
import { i18n } from '@/lib/i18n'
import { resetPanelRealtime } from '@/realtime/react'
import { resetVisitorIdForTest } from '@/lib/visitor-id'
import { resetRejoinWaitForTest } from '@/lib/handoff/rejoin-wait'
import { resetWebLoginTabForTest } from '@/lib/handoff/web-lobby'
import { resetTimeZoneForTest } from '@/test/time-zone'

// 매니페스트 테스트(`// @vitest-environment node`)는 DOM이 없어 아래 DOM 스텁을 건너뛴다.
if (typeof window !== 'undefined') installDomStubs()

// 전체 테스트 동안 MSW 서버를 켜 두고, 각 테스트 전후로 크롬 대역·핸들러·DOM을 초기화한다.
beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
beforeEach(() => {
  fakeBrowser.reset()
  installFakeChrome()
})
afterEach(() => {
  server.resetHandlers()
  // ext-room(방 상태)은 계정 신호·연 방 목록을 구독하므로 그 둘보다 먼저 걷는다.
  resetRoomRuntime()
  // 패널 모듈 싱글턴(계정 신호·연 방 목록)은 테스트 사이에 값이 새면 순서 의존 실패가 난다.
  // **패널 모듈 상태를 새로 만들면 여기에 리셋을 추가한다.**
  // 실시간 연결(ext-connection)은 계정 신호·목록을 구독하므로 그 둘보다 먼저 닫는다.
  resetPanelRealtime()
  resetAccountSignal()
  resetOpenRoomsStore()
  // 챗봇(가이드 챗봇 탭)의 화면 상태와 조회 캐시 — 캐시를 비우면 진행 중인 조회 · 재시도도 걷힌다.
  resetChatbotStore()
  chatbotQueryClient.clear()
  // 설문 공지 띠(core-web #237)의 받은 공지와 닫은 판.
  resetNoticeSnackbarStore()
  // 방문자 번호 캐시(패널·서비스 워커 공용 모듈)와 시험이 고정한 시간대.
  resetVisitorIdForTest()
  resetTimeZoneForTest()
  // 방 고르기의 「웹에서 다시 참여 기다림」 표시(P00 자리)와 비회원 「로그인」으로 연 웹 탭 기억.
  resetRejoinWaitForTest()
  resetWebLoginTabForTest()
  // 패널 언어는 i18next 싱글턴이다 — 기본(ko)으로 되돌린다.
  void i18n.changeLanguage('ko')
  if (typeof window === 'undefined') return
  cleanup()
  window.localStorage.clear()
  document.documentElement.lang = ''
  delete document.documentElement.dataset.theme
})
afterAll(() => server.close())

function installDomStubs(): void {
  // Node 25는 전역 `localStorage`를 기본 노출하는데, `--localstorage-file` 없이는 그 값이
  // **프로토타입이 Object인 빈 객체**다(`getItem`조차 없다). vitest jsdom 환경에서 이 Node 전역이
  // jsdom의 진짜 `Storage`를 가려서, 저장소를 만지는 순간 전 테스트가 죽는다(core-web 실측
  // 2026-07-27 · Node v25.2.1 — CI는 Node 24 고정이라 초록이고 로컬만 빨갛다). 형태가 성립하지
  // 않을 때만 메모리 Storage로 덮는다.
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

  // ── Astryx jsdom 스텁 3종(core-web `src/test/setup.ts`에서 옮김) ──

  // jsdom은 window.matchMedia를 구현하지 않는다. Astryx의 useTheme → useMediaQuery가
  // 이를 호출하므로 컴포넌트 렌더 자체가 막힌다. 라이트 모드(=쿼리 미매치) 기준으로 채운다.
  if (!window.matchMedia) {
    window.matchMedia = (query: string): MediaQueryList =>
      ({
        matches: false,
        media: query,
        onchange: null,
        addEventListener: () => {},
        removeEventListener: () => {},
        addListener: () => {},
        removeListener: () => {},
        dispatchEvent: () => false,
      }) as MediaQueryList
  }

  // jsdom은 canvas 렌더링 컨텍스트를 구현하지 않는다. Astryx Spinner가 캔버스로 그려서 렌더할
  // 때마다 "Not implemented" 노이즈가 뜬다. 그림은 테스트 관심사가 아니므로 무조건 덮어쓴다.
  HTMLCanvasElement.prototype.getContext = (() =>
    null) as typeof HTMLCanvasElement.prototype.getContext

  // jsdom은 HTMLDialogElement의 show/showModal/close를 구현하지 않는다(속성 `open`만 반영).
  // Astryx Dialog가 마운트 시 showModal()을 호출해 렌더 자체가 막히므로 `open` 토글로 메운다.
  if (typeof HTMLDialogElement.prototype.showModal !== 'function') {
    HTMLDialogElement.prototype.show = function (this: HTMLDialogElement) {
      this.open = true
    }
    HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
      this.open = true
      // 네이티브 showModal은 포커스를 다이얼로그 안으로 옮긴다.
      const focusable = this.querySelector<HTMLElement>(
        'button, [href], input, select, textarea, [tabindex]',
      )
      if (focusable) {
        focusable.focus()
      } else {
        this.tabIndex = -1
        this.focus()
      }
    }
    HTMLDialogElement.prototype.close = function (
      this: HTMLDialogElement,
      returnValue?: string,
    ) {
      if (returnValue !== undefined) {
        this.returnValue = returnValue
      }
      this.open = false
      this.dispatchEvent(new Event('close'))
    }
  }
}
