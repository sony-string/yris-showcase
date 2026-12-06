import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import type { ShareEventId, ShareMethod } from '@/lib/analytics'
import { loadKakaoSdk, sendKakaoFeed } from '@/lib/kakao-share'
import type { KakaoFeed } from '@/lib/kakao-share'
import type { NotifyKurumi } from '../use-kurumi-snackbar'

/** 사용자가 공유 시트를 닫은 것인가 — 실패가 아니라 아무 알림도 내지 않는다. */
export function isShareCancelled(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError'
}

/** 공유를 셀 때 싣는 값 — 어느 화면(`kurumi`·`kurumi_trade`·`kurumi_quiz`)의 어떤 결과인지. */
export interface ShareAnalytics {
  eventId: ShareEventId
  /** 결과 — FX는 청산·개부자, 성향은 닮은 인물 키. 표지에는 없다. */
  resultType?: string
}

/**
 * 링크 공유 — 카카오톡 메시지, 기기 공유 시트, 주소 복사. 복사가 거부되면(권한·비보안 문맥) `fallbackUrl`에 주소를
 * 남겨, 부르는 쪽이 버튼 아래에 읽기 전용 칸(`ShareFallbackField`)으로 펼치게 한다.
 *
 * 카카오 SDK는 공유 버튼이 뜰 때 미리 불러 둔다 — 누른 뒤에 받기 시작하면 휴대폰에서 카카오톡을 여는 동작이 사용자
 * 클릭과 떨어져 막힐 수 있다(`lib/kakao-share.ts`). 키가 없는 빌드(목 dev·테스트)에서는 아무것도 싣지 않는다.
 *
 * 공유는 방문 분석 `event_share`로 센다 — 복사는 누를 때마다, 기기 공유 시트와 카카오톡은 연 때만. X·이미지 저장은
 * 부르는 쪽이 `record`로 센다.
 */
export function useLinkShare(
  onNotify: NotifyKurumi,
  { eventId, resultType }: ShareAnalytics,
) {
  const { t } = useTranslation()
  const [fallbackUrl, setFallbackUrl] = useState<string | null>(null)

  const record = useCallback(
    (method: ShareMethod) =>
      track('event_share', {
        event_id: eventId,
        result_type: resultType,
        share_method: method,
      }),
    [eventId, resultType],
  )

  useEffect(() => {
    void loadKakaoSdk()
  }, [])

  const copy = useCallback(
    async (url: string) => {
      record('copy')
      try {
        await navigator.clipboard.writeText(url)
        setFallbackUrl(null)
        onNotify({ text: t('event.kurumi.share.copied'), tone: 'success' })
      } catch {
        setFallbackUrl(url)
        onNotify({ text: t('event.kurumi.share.copyFailed') })
      }
    },
    [onNotify, record, t],
  )

  const share = useCallback(
    async (url: string, title: string) => {
      if (typeof navigator.share === 'function') {
        try {
          await navigator.share({ title, url })
          record('native')
          return
        } catch (error) {
          if (isShareCancelled(error)) return
          // 공유 시트를 열지 못했다 — 복사로 넘어간다.
        }
      }
      await copy(url)
    },
    [copy, record],
  )

  const kakao = useCallback(
    async (feed: KakaoFeed) => {
      const isSent = await sendKakaoFeed(feed)
      if (isSent) record('kakao')
      else onNotify({ text: t('event.kurumi.share.kakaoFailed') })
    },
    [onNotify, record, t],
  )

  return { fallbackUrl, share, copy, kakao, record }
}

export type LinkShare = ReturnType<typeof useLinkShare>
