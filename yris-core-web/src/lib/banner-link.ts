import type { MouseEvent } from 'react'

/**
 * 사진 배너 링크 — 메인 공지 배너(SPEC-FDH-391 §6)와 그 배너를 카드로 보이는 이벤트 목록(`/event`, #179)이 같이 쓴다.
 * 배너의 `linkUrl`은 어드민이 적은 값이라 사이트 안 주소일 수도, 바깥 주소일 수도 있다.
 */

/**
 * 사이트 안 주소면 라우터로 옮길 경로를, 바깥이면 `null`을 준다 — `/`로 시작하는 상대 경로이거나
 * 호스트가 지금 페이지와 같으면 안쪽이다(SPEC-FDH-391 §6 · US-3 2).
 */
export function internalPath(linkUrl: string): string | null {
  if (linkUrl.startsWith('/') && !linkUrl.startsWith('//')) return linkUrl
  try {
    const url = new URL(linkUrl)
    return url.host === window.location.host
      ? `${url.pathname}${url.search}${url.hash}`
      : null
  } catch {
    return null
  }
}

/**
 * 보조 키 없는 왼쪽 클릭인가 — 이때만 라우터로 옮긴다. 가운데 클릭·Ctrl/⌘ 클릭(새 탭)은 브라우저에 맡긴다.
 */
export function isPlainClick(event: MouseEvent): boolean {
  return (
    event.button === 0 &&
    !event.metaKey &&
    !event.ctrlKey &&
    !event.shiftKey &&
    !event.altKey
  )
}
