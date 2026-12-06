import { useEffect, useState } from 'react'
import { roomShareUrl } from '@/lib/cowatch/share-link'

/** 「방 링크 복사」 결과 안내를 보이는 시간 — 확장 채팅 머리줄과 같다. */
const COPY_NOTICE_MS = 3000

export type CopyLinkResult = 'copied' | 'failed'

/**
 * ⋯ 방 메뉴의 「방 링크 복사」 — 그 방의 공유 링크(`roomShareUrl`)를 클립보드에 넣고 결과를 3초 들고 있는다.
 * 누를 때마다 새 결과라 같은 결과가 이어져도 3초를 처음부터 센다.
 *
 * 클립보드는 누른 창(`view`)의 것을 쓴다 — 띄운 창(PiP·새 창)에서 눌러도 이 코드는 원래 탭에서 돌지만, 클립보드
 * 쓰기는 초점을 가진 문서여야 해서 그 창의 `navigator`로 부른다. 누른 처리기 안에서 바로(첫 `await` 전) 부른다.
 * 클립보드가 없거나(보안 연결이 아님) 브라우저가 거절하면 실패다.
 */
export function useCopyRoomLink(roomId: string) {
  const [notice, setNotice] = useState<{ result: CopyLinkResult } | null>(null)

  useEffect(() => {
    if (!notice) return
    const timer = setTimeout(() => setNotice(null), COPY_NOTICE_MS)
    return () => clearTimeout(timer)
  }, [notice])

  async function copy(view: Window) {
    try {
      await view.navigator.clipboard.writeText(roomShareUrl(roomId))
      setNotice({ result: 'copied' })
    } catch {
      setNotice({ result: 'failed' })
    }
  }

  return { notice, copy }
}
