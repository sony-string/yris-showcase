/**
 * jsdom 31은 `:focus-visible`을 `:focus`와 똑같이 맞춘다 — 마우스·터치로 옮긴 초점을 빼는 브라우저 판정이 없다
 * (jsdom 30까지 쓰던 선택자 엔진에는 있었다). 그러면 키보드 초점에만 멈추는 화면(메인 배너 자동 넘김·인기 순위
 * 펼침)이 누른 버튼에 남은 초점까지 키보드 초점으로 받아 멈춘다. 마지막 입력이 포인터면 글자 입력칸이 아닌
 * 요소의 `:focus-visible`을 거짓으로 돌려 브라우저 판정에 맞춘다.
 */

const TEXT_ENTRY =
  'input:not([type=button], [type=checkbox], [type=color], [type=file], [type=image], [type=radio], [type=range], [type=reset], [type=submit]), textarea, [contenteditable]:not([contenteditable=false])'

let lastInputIsPointer = false

export function installFocusVisibleStub(): void {
  document.addEventListener('keydown', () => (lastInputIsPointer = false), true)
  document.addEventListener(
    'pointerdown',
    () => (lastInputIsPointer = true),
    true,
  )
  const nativeMatches = Element.prototype.matches
  Element.prototype.matches = function (this: Element, selectors: string) {
    if (
      selectors === ':focus-visible' &&
      lastInputIsPointer &&
      !nativeMatches.call(this, TEXT_ENTRY)
    ) {
      return false
    }
    return nativeMatches.call(this, selectors)
  } as typeof nativeMatches
}

/** 앞 테스트의 마지막 포인터 입력이 다음 테스트의 초점 판정으로 새지 않게 키보드 쪽으로 되돌린다. */
export function resetFocusVisibleStub(): void {
  lastInputIsPointer = false
}
