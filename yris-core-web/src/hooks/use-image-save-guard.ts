import { useEffect } from 'react'

/**
 * 이미지 저장 방지 — 화면의 이미지를 우클릭 메뉴·끌어 내리기·선택 영역 복사로 가져가지 못한다.
 *
 * 작품 커버·인물 사진은 권리자 자산이라 손쉬운 저장 경로를 닫는다. 닫는 것은 쉬운 길뿐이다 —
 * 개발자 도구·화면 캡처와 브라우저가 페이지보다 먼저 여는 메뉴(Firefox의 Shift+우클릭)는 막지
 * 못한다. 이미지마다 속성을 달지 않고 문서에서 한 번 거르므로 새로 생기는 이미지도 빠지지 않는다.
 * 모바일의 길게 누르기 메뉴는 이벤트로 막을 수 없어 `styles.css`의 `img` 규칙이 맡는다.
 */
export function useImageSaveGuard() {
  useEffect(() => {
    // 누른 자리에 이미지가 **겹쳐 있기만 해도** 막는다 — 이미지 위에 다른 요소가 덮여 있거나
    // 브라우저가 버튼 안쪽 클릭을 버튼의 것으로 돌려도(Firefox) 이미지 메뉴가 뜨는 길이 남지 않는다.
    const handlePointerEvent = (event: MouseEvent) => {
      const isImage = (element: EventTarget | null) =>
        element instanceof HTMLImageElement
      const underPointer =
        // 키보드로 연 메뉴는 좌표가 없다 — jsdom에는 이 메서드 자체가 없다.
        typeof document.elementsFromPoint === 'function'
          ? document.elementsFromPoint(event.clientX, event.clientY)
          : []
      if (isImage(event.target) || underPointer.some(isImage)) {
        event.preventDefault()
      }
    }
    // 본문을 긁어 복사할 때 선택 영역에 이미지가 끼어 있으면 글만 내보낸다.
    const handleCopy = (event: ClipboardEvent) => {
      const selection = document.getSelection()
      if (!selection || selection.rangeCount === 0 || !event.clipboardData) {
        return
      }
      const hasImage = Array.from(
        { length: selection.rangeCount },
        (_, index) => selection.getRangeAt(index).cloneContents(),
      ).some((fragment) => fragment.querySelector('img') !== null)
      if (!hasImage) return
      event.clipboardData.setData('text/plain', selection.toString())
      event.preventDefault()
    }
    document.addEventListener('contextmenu', handlePointerEvent)
    document.addEventListener('dragstart', handlePointerEvent)
    document.addEventListener('copy', handleCopy)
    document.addEventListener('cut', handleCopy)
    return () => {
      document.removeEventListener('contextmenu', handlePointerEvent)
      document.removeEventListener('dragstart', handlePointerEvent)
      document.removeEventListener('copy', handleCopy)
      document.removeEventListener('cut', handleCopy)
    }
  }, [])
}
