import { setupWorker } from 'msw/browser'
import { STORAGE_KEYS } from '@/lib/storage'
import { resetNoticeSnackbarStore } from '@/stores/notice-snackbar-store'
import { addMockShowcaseTitles, MOCK_REQUESTER } from './cowatch-catalog'
import { clearMockCowatchRooms } from './cowatch-rooms'
import { setMockSpotlightOn } from './main-banners'
import {
  setMockNoticeSnackbar,
  type MockNoticeScenario,
} from './notice-snackbar'
import {
  handlers,
  setMockAccessTokenIssuer,
  setMockRecallSearchDelay,
} from './handlers'

// 회차 추론 목의 대기 GET이 결과를 곧바로 주면 dev 화면에서 「지금 찾고있어요」를 볼 수 없다 —
// 브라우저에서만 검색 시간을 흉내 낸다(테스트는 0으로 결정적이다).
setMockRecallSearchDelay(1500)

/**
 * 재발급 토큰을 서명 없는 JWT 모양(목 요청자 U3, 1시간)으로 준다 — 같이보기 웹 채팅 화면이 확장에서 복사한 계정
 * 신호는 토큰 본문의 `sub`로 로그인을 읽는다(SPEC-FDH-344-chat-web §3.1). 목에는 실시간 서버가 없어 채팅 화면은
 * 다시 연결 중으로 남는다(§6). 목 핸들러는 `Bearer` 접두만 본다.
 */
setMockAccessTokenIssuer(() => {
  const encode = (value: object) =>
    btoa(JSON.stringify(value))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '')
  const iat = Math.floor(Date.now() / 1000)
  const claims = { sub: MOCK_REQUESTER.userId, iat, exp: iat + 3600 }
  return `${encode({ alg: 'none', typ: 'JWT' })}.${encode(claims)}.mock`
})

/** 같이보기 둘러보기 장면 — 같은 탭 새로고침에도 남도록 탭 보관소에 둔다. */
const COWATCH_SCENARIO_KEY = 'yris.mockCowatchScenario'

/**
 * 주소의 `?mock-cowatch=empty`로 열면 「열린 방 없음」 로비가 된다 — 목 방을 모두 비우고 빈 로비 작품 칸이
 * 펼치기까지 보이게 작품을 더한다. `?mock-cowatch=default`로 열면 기본 목으로 돌아간다.
 */
function cowatchScenario(): string | null {
  const requested = new URLSearchParams(window.location.search).get(
    'mock-cowatch',
  )
  try {
    if (requested === 'empty') {
      window.sessionStorage.setItem(COWATCH_SCENARIO_KEY, 'empty')
    } else if (requested === 'default') {
      window.sessionStorage.removeItem(COWATCH_SCENARIO_KEY)
    }
    return window.sessionStorage.getItem(COWATCH_SCENARIO_KEY)
  } catch {
    return requested
  }
}

if (cowatchScenario() === 'empty') {
  clearMockCowatchRooms()
  addMockShowcaseTitles()
}

/** 메인 맨 위 장면 — 같은 탭 새로고침에도 남도록 탭 보관소에 둔다. */
const SPOTLIGHT_SCENARIO_KEY = 'yris.mockSpotlight'

/**
 * 주소의 `?mock-spotlight=off`로 열면 같이보기 섹션 스위치가 꺼져 메인 맨 위 캐러셀이 칸에 넣은 배너가 된다.
 * `?mock-spotlight=on`으로 열면 기본(켬 — 같이보기 1~5위 방)으로 돌아간다.
 */
function spotlightScenario(): string | null {
  const requested = new URLSearchParams(window.location.search).get(
    'mock-spotlight',
  )
  try {
    if (requested === 'off') {
      window.sessionStorage.setItem(SPOTLIGHT_SCENARIO_KEY, 'off')
    } else if (requested === 'on') {
      window.sessionStorage.removeItem(SPOTLIGHT_SCENARIO_KEY)
    }
    return window.sessionStorage.getItem(SPOTLIGHT_SCENARIO_KEY)
  } catch {
    return requested
  }
}

if (spotlightScenario() === 'off') {
  setMockSpotlightOn(false)
}

/** 설문 공지 스낵바 장면 — 같은 탭 새로고침에도 남도록 탭 보관소에 둔다. */
const NOTICE_SCENARIO_KEY = 'yris.mockNotice'
const NOTICE_SCENARIOS: readonly MockNoticeScenario[] = [
  'on',
  'long',
  'updated',
  'off',
]

/**
 * 주소의 `?mock-notice=`로 설문 공지 스낵바 목을 바꾼다(GitHub #237) — `off`(꺼짐 204) · `long`(긴 문구) ·
 * `updated`(같은 칸을 고친 값 — 닫았던 공지가 다시 뜬다) · `on`(기본). `?mock-notice=reset`은 이 브라우저의 닫힘
 * 기억을 지우고 기본 장면으로 돌아간다. 이 파일은 dev 서버에서만 실린다(`main.tsx`) — 배포 빌드에 들지 않는다.
 *
 * 자동화 브라우저(Playwright e2e — `navigator.webdriver`)에서는 기본이 `off`다. 공지가 모든 화면에 떠 있으면 다른
 * 기능의 e2e가 공지의 「닫기」 버튼·가이드 위 띠까지 함께 잡는다. 공지를 보는 e2e는 `?mock-notice=on`으로 켠다.
 */
function noticeScenario(): MockNoticeScenario {
  const requested = new URLSearchParams(window.location.search).get(
    'mock-notice',
  )
  const fallback: MockNoticeScenario = navigator.webdriver ? 'off' : 'on'
  try {
    if (requested === 'reset') {
      window.localStorage.removeItem(STORAGE_KEYS.noticeSnackbarDismissed)
      window.sessionStorage.removeItem(NOTICE_SCENARIO_KEY)
      // 스토어는 라우트 모듈과 함께 먼저 실려 닫힘 기억을 이미 읽었다 — 지운 저장소를 다시 읽힌다.
      resetNoticeSnackbarStore()
    } else if (requested !== null) {
      window.sessionStorage.setItem(NOTICE_SCENARIO_KEY, requested)
    }
    const stored = window.sessionStorage.getItem(NOTICE_SCENARIO_KEY)
    return NOTICE_SCENARIOS.find((scenario) => scenario === stored) ?? fallback
  } catch {
    return (
      NOTICE_SCENARIOS.find((scenario) => scenario === requested) ?? fallback
    )
  }
}

setMockNoticeSnackbar(noticeScenario())

/** 브라우저(개발 모드)에서 네트워크를 가로채는 Service Worker. */
export const worker = setupWorker(...handlers)
