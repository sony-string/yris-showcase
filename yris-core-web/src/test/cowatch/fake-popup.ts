import { act } from '@testing-library/react'
import { vi, type MockInstance } from 'vitest'
import { installDialogStub } from '@/test/dom-stubs'
import { installMatchMediaStub } from '@/test/match-media'

/**
 * 채팅 띄우기 테스트의 가짜 창(SPEC-FDH-344-popout §4) — 테스트 문서에 붙인 `<iframe>`의 창이라 문서·`defaultView`·
 * 생성자가 테스트 창과 따로다. `close()`는 기록하고 `closed`를 참으로 바꾼다 — 닫힘 이벤트(`pagehide`)는 테스트가
 * 낸다. `setup.ts`가 테스트 창에 까는 대역을 이 창에도 깐다. 테스트 뒤 `removeFakePopups()`로 걷는다.
 */

export interface FakePopup {
  window: Window & typeof globalThis
  close: MockInstance<() => void>
  /** 그 창의 `pagehide` — 닫힘·새로고침. */
  hide(): void
}

const frames: HTMLIFrameElement[] = []

export function createFakePopup(): FakePopup {
  const frame = document.createElement('iframe')
  document.body.append(frame)
  frames.push(frame)
  const view = frame.contentWindow as Window & typeof globalThis
  installDialogStub(view)
  installMatchMediaStub(view)
  let closed = false
  Object.defineProperty(view, 'closed', {
    configurable: true,
    get: () => closed,
  })
  const close = vi.spyOn(view, 'close').mockImplementation(() => {
    closed = true
  })
  return {
    window: view,
    close,
    hide() {
      act(() => {
        view.dispatchEvent(new Event('pagehide'))
      })
    },
  }
}

export function removeFakePopups(): void {
  frames.splice(0).forEach((frame) => frame.remove())
}
