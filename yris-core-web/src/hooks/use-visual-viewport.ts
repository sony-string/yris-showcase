import { useEffect, useState } from 'react'

export type ViewportBox = { top: number; height: number }

function readViewport(): ViewportBox | null {
  const viewport = window.visualViewport
  return viewport ? { top: viewport.offsetTop, height: viewport.height } : null
}

/**
 * 보이는 화면(`visualViewport`)의 위치와 높이 — 키보드가 올라오면 줄어든다. 없는 브라우저는 `null`이다.
 * 같이보기 채팅 화면(휴대폰)과 티어표 미선정 칸(휴대폰 검색)이 키보드 위에 남으려고 쓴다.
 */
export function useVisualViewport(): ViewportBox | null {
  const [box, setBox] = useState(readViewport)
  useEffect(() => {
    const viewport = window.visualViewport
    if (!viewport) return
    const handleChange = () => setBox(readViewport())
    viewport.addEventListener('resize', handleChange)
    viewport.addEventListener('scroll', handleChange)
    return () => {
      viewport.removeEventListener('resize', handleChange)
      viewport.removeEventListener('scroll', handleChange)
    }
  }, [])
  return box
}
