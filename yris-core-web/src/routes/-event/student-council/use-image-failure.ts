import { useState } from 'react'

/**
 * 그림을 못 받았는가 — 실패한 주소를 기억한다. 같은 자리에 다른 캐릭터가 오면 그 그림은 다시 받아 본다.
 */
export function useImageFailure(url: string) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null)

  function handleImageError() {
    setFailedUrl(url)
  }

  return { isFailed: failedUrl === url, handleImageError }
}
