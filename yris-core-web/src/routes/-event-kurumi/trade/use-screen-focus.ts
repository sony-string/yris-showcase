import { useEffect, useRef } from 'react'

/**
 * 화면이 바뀌면 새 화면 제목으로 초점을 옮긴다 — 버튼을 눌러 넘어온 때만(처음 주소로 들어왔을 때는 그대로 둔다).
 * 제목은 `tabIndex={-1}`이어야 한다.
 */
export function useScreenFocus<T extends HTMLElement>(shouldFocus: boolean) {
  const ref = useRef<T>(null)
  useEffect(() => {
    if (shouldFocus) ref.current?.focus()
  }, [shouldFocus])
  return ref
}
