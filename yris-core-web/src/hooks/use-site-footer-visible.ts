import { useEffect, useState } from 'react'
import { SITE_FOOTER_ID } from '@/components/Footer'

/**
 * 사이트 푸터가 화면에 보이는가 — 가이드 하단에 고정된 챗봇 입력바는 푸터가 보이는 동안 숨고, 첫 강조는 그동안
 * 뜨지 않는다.
 */
export function useSiteFooterVisible(): boolean {
  const [isVisible, setIsVisible] = useState(false)

  useEffect(() => {
    const footer = document.getElementById(SITE_FOOTER_ID)
    if (!footer) return
    const observer = new IntersectionObserver((entries) =>
      setIsVisible(entries.some((entry) => entry.isIntersecting)),
    )
    observer.observe(footer)
    return () => observer.disconnect()
  }, [])

  return isVisible
}
