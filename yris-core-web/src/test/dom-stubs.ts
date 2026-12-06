/**
 * 창마다 까는 jsdom 대역 — `setup.ts`가 테스트 창에 깔고, 채팅 띄우기 테스트의 가짜 창(iframe)에도 깐다. 창마다
 * 생성자가 달라(SPEC-FDH-344-popout §4) 테스트 창의 프로토타입을 고친 것이 그 창에는 닿지 않는다.
 */

type View = Window & typeof globalThis

/**
 * jsdom은 HTMLDialogElement의 show/showModal/close 메서드를 구현하지 않는다(속성 `open`만
 * 반영된다). Astryx Dialog가 마운트 시 showModal()을 호출해 렌더 자체가 막히므로 `open` 토글로
 * 메운다. 모달의 실거동(백드롭·포커스 트랩·inert)은 여기 없다 — 그 검증은 E2E 몫이고, 이
 * 스텁이 지는 것은 "열림/닫힘 상태 전이와 내용 렌더"까지다. ESC 닫힘은 네이티브 cancel 이벤트가
 * 아니라 Astryx 자체 keydown 핸들러라 이 스텁 위에서도 성립한다.
 */
export function installDialogStub(view: View = window): void {
  const prototype = view.HTMLDialogElement.prototype
  if (typeof prototype.showModal === 'function') return
  prototype.show = function (this: HTMLDialogElement) {
    this.open = true
  }
  prototype.showModal = function (this: HTMLDialogElement) {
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
  prototype.close = function (this: HTMLDialogElement, returnValue?: string) {
    if (returnValue !== undefined) {
      this.returnValue = returnValue
    }
    this.open = false
    // 네이티브 규약대로 close 이벤트를 낸다 — 리스너 기반 정리 로직이 있으면 그쪽도 돈다.
    this.dispatchEvent(new Event('close'))
  }
}
