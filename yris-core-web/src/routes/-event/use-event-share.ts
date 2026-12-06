import { useEffect, useRef, useState } from 'react'
import type { RefObject } from 'react'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { track } from '@/lib/analytics'
import type { ShareEventId, ShareMethod } from '@/lib/analytics'
import {
  isKakaoShareEnabled,
  loadKakaoSdk,
  sendKakaoFeed,
} from '@/lib/kakao-share'
import type { KakaoFeed } from '@/lib/kakao-share'
import { xShareUrl } from '@/lib/share-link'

/**
 * 공유 안내 줄 — 복사했는지·복사가 막혔는지, 카카오톡을 못 열었는지, 이미지를 내려받았는지·못 만들었는지. 공유 창을
 * 연 것은 따로 알리지 않는다.
 */
export type EventShareStatus =
  'idle' | 'copied' | 'failed' | 'kakaoFailed' | 'imageSaved' | 'imageFailed'

interface EventShareInput {
  /** 공유할 주소. */
  url: string
  /** 공유 창에 실을 제목. */
  title: string
  /** 공유 창에 실을 문구 — 결과별 문구처럼 화면마다 다르게 줄 수 있다. */
  text: string
  /** X 글쓰기 창에 실을 문구 — 없으면 `text`. */
  xText?: string
  /** 카카오톡 메시지 — 카카오 키가 없는 빌드에서는 쓰지 않는다. */
  kakaoFeed: KakaoFeed
  /** 방문 분석 `event_share`에 싣는 이벤트와 결과 — 결과 전 화면이면 결과가 없다. */
  analytics: { eventId: ShareEventId; resultType?: string }
}

export interface EventShare {
  status: EventShareStatus
  /** 주소 칸에 단다 — 복사가 막히면 이 칸을 전체 선택해 직접 복사하게 한다. */
  addressRef: RefObject<HTMLInputElement | null>
  /** 「공유하기」를 둘까 — 휴대폰이고 기기 공유 창이 있을 때만. 그 밖에서는 「링크 복사」와 같은 일이라 두지 않는다. */
  canShare: boolean
  /** 「카카오톡」을 둘까 — 카카오 키가 있는 빌드에서만. */
  canKakao: boolean
  /** 「X」가 여는 글쓰기 창 주소. */
  xHref: string
  /** 「X」를 눌렀을 때 — 이동은 링크가 하고 여기서는 공유를 센다. */
  onX: () => void
  /** 「공유하기」 — 기기의 공유 창. 못 열면 복사로 대신한다. */
  share: () => Promise<void>
  /** 「링크 복사」 — 늘 복사한다. */
  copy: () => Promise<void>
  /** 「카카오톡」 — 카카오톡 메시지를 보낸다. SDK를 못 받으면 링크 복사를 권하는 안내를 띄운다. */
  kakao: () => Promise<void>
  /**
   * 「이미지 저장」 — 파일을 실을 수 있는 기기(휴대폰)는 공유 창에 파일로 넘기고(사진 저장으로 이어진다), 안 되면
   * 내려받는다. 공유 창은 누른 직후에만 열리므로(특히 iOS) 다 만든 파일을 받아 기다리지 않고 바로 부른다.
   */
  saveImage: (file: File) => void
  /** 이미지를 만들지 못했음을 안내 줄로 알린다. */
  failImage: () => void
}

/** 내려받기가 시작된 뒤 파일 주소를 걷는 시간 — 바로 걷으면 일부 브라우저가 빈 파일을 받는다. */
const REVOKE_DELAY_MS = 60_000

function isShareCancelled(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError'
}

function canShareFile(data: ShareData): boolean {
  return (
    typeof navigator.share === 'function' &&
    typeof navigator.canShare === 'function' &&
    navigator.canShare(data)
  )
}

/** 보이지 않는 `<a download>`를 눌러 파일 이름 그대로 저장하게 한다. */
function download(file: File) {
  const href = URL.createObjectURL(file)
  const anchor = document.createElement('a')
  anchor.href = href
  anchor.download = file.name
  anchor.rel = 'noopener'
  document.body.append(anchor)
  anchor.click()
  anchor.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), REVOKE_DELAY_MS)
}

/**
 * 이벤트 공유 동작 — 그리는 것은 페이지 몫이고 이 훅은 동작과 상태만 진다(이벤트마다 생김새가 달라서).
 *
 * 「공유하기」는 휴대폰(터치 기기)의 기기 공유 창(`navigator.share`)을 연다 — 사용자가 창을 닫으면 아무 일도 없던
 * 것으로 두고, 창을 못 열면 복사로 대신한다. 복사가 거부되면 안내 상태로 바꾸고 주소 칸을 전체 선택해 직접
 * 복사하게 한다(같이보기 방 만들기 완료 화면과 같은 방식). 카카오톡은 키가 있는 빌드에서만 SDK를 미리 받아 둔다
 * — 누른 뒤에 받기 시작하면 휴대폰에서 카카오톡을 여는 동작이 클릭과 떨어져 막힐 수 있다.
 *
 * 공유는 방문 분석 `event_share`로 센다 — 복사는 누를 때마다, 공유 창·카카오톡은 연 때만, 이미지는 저장했거나 공유 창에
 * 넘긴 때, X는 누를 때(`onX`).
 */
export function useEventShare({
  url,
  title,
  text,
  xText = text,
  kakaoFeed,
  analytics,
}: EventShareInput): EventShare {
  const isPhone = usePhoneLayout()
  const addressRef = useRef<HTMLInputElement>(null)
  const [status, setStatus] = useState<EventShareStatus>('idle')
  const canShare = isPhone && typeof navigator.share === 'function'
  const canKakao = isKakaoShareEnabled()

  useEffect(() => {
    if (canKakao) void loadKakaoSdk()
  }, [canKakao])

  function record(method: ShareMethod) {
    track('event_share', {
      event_id: analytics.eventId,
      result_type: analytics.resultType,
      share_method: method,
    })
  }

  async function copy() {
    record('copy')
    try {
      await navigator.clipboard.writeText(url)
      setStatus('copied')
    } catch {
      setStatus('failed')
      addressRef.current?.focus()
      addressRef.current?.select()
    }
  }

  async function share() {
    if (!canShare) {
      await copy()
      return
    }
    try {
      await navigator.share({ title, text, url })
      record('native')
      setStatus('idle')
    } catch (error) {
      // 사용자가 공유 창을 닫은 것이다 — 아무 일도 없던 것으로 둔다.
      if (isShareCancelled(error)) return
      // 공유 창을 못 연 것(권한·지원 안 하는 형식)은 복사로 대신한다.
      await copy()
    }
  }

  async function kakao() {
    const isSent = await sendKakaoFeed(kakaoFeed)
    if (isSent) record('kakao')
    setStatus(isSent ? 'idle' : 'kakaoFailed')
  }

  function saveImage(file: File) {
    const data: ShareData = { files: [file], title }
    if (!isPhone || !canShareFile(data)) {
      download(file)
      record('image')
      setStatus('imageSaved')
      return
    }
    navigator.share(data).then(
      () => {
        record('image')
        setStatus('idle')
      },
      (error: unknown) => {
        if (isShareCancelled(error)) return
        // 공유 창을 열지 못했다 — 내려받기로 넘어간다.
        download(file)
        record('image')
        setStatus('imageSaved')
      },
    )
  }

  return {
    status,
    addressRef,
    canShare,
    canKakao,
    xHref: xShareUrl(xText, url),
    onX: () => record('x'),
    share,
    copy,
    kakao,
    saveImage,
    failImage: () => setStatus('imageFailed'),
  }
}
