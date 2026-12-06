import { useCallback, useRef, useState } from 'react'
import type { CreateShareImage, ShareCard } from './share-card'

export type ShareImageStatus = 'idle' | 'pending' | 'ready' | 'failed'

type ShareImage =
  { status: 'idle' | 'pending' | 'failed' } | { status: 'ready'; blob: Blob }

const IDLE: ShareImage = { status: 'idle' }

/**
 * 공유 카드 PNG를 미리 만들어 둔다 — 「결과 공유」 창이 열릴 때 `prepare`를 부르고, 「이미지 저장」은 다 만든
 * 값(`ready`)만 쓴다. `navigator.share`는 누른 직후에만 되므로(특히 iOS) 누른 뒤에 만들기를 기다리면 거절된다.
 *
 * 만든 값은 카드 내용마다 하나 — 같은 결과로 창을 다시 열면 다시 만들지 않고, 결과가 바뀌면(다시 하기) 새로
 * 만든다. 실패하면 `onFail`을 한 번 부르고, 다음 `prepare`가 다시 시도한다.
 */
export function useShareImage(
  card: ShareCard,
  createImage: CreateShareImage,
  onFail: () => void,
) {
  const key = JSON.stringify(card)
  const [entry, setEntry] = useState<{ key: string; image: ShareImage }>({
    key,
    image: IDLE,
  })
  // 마지막 요청 번호 — 늦게 끝난 옛 요청이 새 결과를 덮지 않게 한다.
  const requestRef = useRef(0)
  const image = entry.key === key ? entry.image : IDLE

  const prepare = useCallback(() => {
    if (image.status === 'ready' || image.status === 'pending') return
    requestRef.current += 1
    const request = requestRef.current
    setEntry({ key, image: { status: 'pending' } })
    createImage(card).then(
      (blob) => {
        if (requestRef.current !== request) return
        setEntry({ key, image: { status: 'ready', blob } })
      },
      () => {
        if (requestRef.current !== request) return
        setEntry({ key, image: { status: 'failed' } })
        onFail()
      },
    )
  }, [card, createImage, image.status, key, onFail])

  return {
    status: image.status,
    blob: image.status === 'ready' ? image.blob : null,
    prepare,
  }
}
