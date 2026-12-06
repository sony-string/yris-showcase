import '@testing-library/jest-dom/vitest'
import { afterAll, afterEach, beforeAll } from 'vitest'
import { cleanup, configure } from '@testing-library/react'
import { server } from '@/mocks/server'

// 아래 세 스텁은 `yris-core-web/src/test/setup.ts`에서 이식한 것이다 — Astryx를 설치하는
// 이 슬라이스가 그 대가도 같이 낸다. 셸(FDH-156)이 Astryx 컴포넌트를 처음 렌더할 때
// 원인 모를 실패로 시작하지 않게 하는 것이 목적이다.

// jsdom은 window.matchMedia를 구현하지 않는다. Astryx의 useTheme → useMediaQuery가
// 이를 호출하므로 컴포넌트 렌더 자체가 막힌다. 라이트 모드(=쿼리 미매치) 기준으로 채운다.
// 어드민은 어차피 라이트 고정이라(SD-4) 이 기준이 실제 동작과도 일치한다.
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

// jsdom은 canvas 렌더링 컨텍스트를 구현하지 않는다(`canvas` npm 패키지 필요).
// Astryx Spinner가 캔버스로 애니메이션을 그려서 렌더할 때마다 "Not implemented" 노이즈가 뜬다.
// 그림은 테스트 관심사가 아니므로 no-op 컨텍스트를 돌려준다 — 렌더 자체는 그대로 성립한다.
// jsdom은 getContext를 "정의는 하되 호출하면 not-implemented를 찍고 null을 주는" 형태라
// 존재 여부로 가드하면 스텁이 안 걸린다 — 무조건 덮어쓴다.
HTMLCanvasElement.prototype.getContext = (() =>
  null) as typeof HTMLCanvasElement.prototype.getContext

// jsdom은 window.scrollTo를 구현하지 않는다("Not implemented" 노이즈). 라우터가 이동·해시
// 복원 때마다 부르므로 no-op으로 덮는다 — 스크롤 도달 검증은 E2E 몫이다.
window.scrollTo = () => {}

// jsdom은 HTMLDialogElement의 show/showModal/close 메서드를 구현하지 않는다(속성 `open`만
// 반영된다). Astryx Dialog가 마운트 시 showModal()을 호출해 렌더 자체가 막히므로 `open` 토글로
// 메운다. 모달의 실거동(백드롭·포커스 트랩·inert)은 여기 없다 — 그 검증은 E2E 몫이고, 이
// 스텁이 지는 것은 "열림/닫힘 상태 전이와 내용 렌더"까지다. ESC 닫힘은 네이티브 cancel 이벤트가
// 아니라 Astryx 자체 keydown 핸들러라 이 스텁 위에서도 성립한다.
if (typeof HTMLDialogElement.prototype.showModal !== 'function') {
  HTMLDialogElement.prototype.show = function (this: HTMLDialogElement) {
    this.open = true
  }
  HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
    this.open = true
    // 네이티브 showModal은 포커스를 다이얼로그 안으로 옮긴다. 이걸 빼먹으면 키 이벤트가
    // 트리거 버튼(바깥)에 머물러 Astryx의 ESC keydown 리스너(dialog에 부착)에 닿지 않는다.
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
    // 네이티브 규약대로 close 이벤트를 낸다 — 리스너 기반 정리 로직이 있으면 그쪽도 돈다.
    this.dispatchEvent(new Event('close'))
  }
}

// Astryx는 필드 오류 같은 알림 문구를 화면 밖 라이브 영역(`[data-astryx-live-region]`)에도
// 적는다(useAnnounce — 다음 프레임에 채운다). 그 프레임이 질의보다 먼저 오면 `getByText`가
// 같은 문구를 둘 찾아 깨진다. jsdom 31로 올린 뒤 전체 실행에서 거의 매번 이렇게 깨졌다.
// 텍스트 질의는 라이브 영역을 보지 않게 한다 — 알림 문구 자체를 확인하는 테스트는 없다.
configure({ defaultIgnore: 'script, style, [data-astryx-live-region]' })

// 전체 테스트 동안 MSW 서버를 켜 두고, 각 테스트 후 핸들러/DOM을 초기화한다.
beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  server.resetHandlers()
  cleanup()
})
afterAll(() => server.close())
