import { useCallback, useEffect, useState } from 'react'
import {
  setEpisodePicker,
  type EpisodePickerRequest,
  type EpisodePickerResult,
} from '@/lib/episode-picker'
import { track } from '@/lib/analytics'
import type { EpisodeRef } from '@/lib/reading-history'
import { EpisodeSelectDialog } from './EpisodeSelectDialog'

type PendingRequest = EpisodePickerRequest & {
  resolve: (next: EpisodePickerResult | null) => void
}

/**
 * picker 포트의 구현체 등록 호스트 (FDH-100 — STUB(FDH-100) 회수 · SPEC ED-a·ED-b·ED-h).
 *
 * 셸(`__root`)에 한 번 마운트되어 `setEpisodePicker`로 포트를 채운다 — 소비자(목록·큐레이션
 * 카드·가이드 헤더·비로그인 배너)는 등록 여부만 보고 트리거를 켠다. `open`은 작품 컨텍스트
 * 요청을 state로 밀어 Dialog를 열고, CTA 확정·취소가 promise를 resolve한다(취소 = null —
 * FR-6 무동작의 원천).
 */
export function EpisodePickerHost() {
  const [request, setRequest] = useState<PendingRequest | null>(null)

  useEffect(() => {
    setEpisodePicker({
      open: (nextRequest) =>
        new Promise((resolve) => {
          track('episode_dialog_open', {
            anime_id: nextRequest.animeId,
            open_from: nextRequest.openFrom,
          })
          setRequest({ ...nextRequest, resolve })
        }),
    })
    return () => setEpisodePicker(null)
  }, [])

  // 모달이 회차 추론 대화에 넘기는 콜백이 렌더마다 바뀌지 않게 고정한다.
  const handleSelect = useCallback(
    (next: EpisodeRef, method: EpisodePickerResult['method']) => {
      request?.resolve({ ...next, method })
      setRequest(null)
    },
    [request],
  )
  const handleClose = useCallback(() => {
    request?.resolve(null)
    setRequest(null)
  }, [request])

  if (request === null) return null

  return (
    <EpisodeSelectDialog
      animeId={request.animeId}
      title={request.title}
      coverAssetUrl={request.coverAssetUrl}
      current={request.current}
      openFrom={request.openFrom}
      isOpen
      onSelect={handleSelect}
      onClose={handleClose}
    />
  )
}
