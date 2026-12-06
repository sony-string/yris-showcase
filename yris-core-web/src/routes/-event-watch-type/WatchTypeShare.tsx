import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { isKakaoShareEnabled } from '@/lib/kakao-share'
import type { WatchType } from './watch-type-data'
import { WATCH_TYPE_EVENT_ID, shareUrlOf } from './watch-type-layout'
import { WatchTypeKakaoButton } from './WatchTypeKakaoButton'
import { WatchTypeSaveImage } from './WatchTypeSaveImage'

interface WatchTypeShareProps {
  type: WatchType
}

type ShareMethod = 'native' | 'kakao' | 'x' | 'copy'
type ShareStatus = 'idle' | 'copied' | 'failed' | 'kakaoFailed'

/**
 * 내 결과 공유하기 — 맨 위 「결과 이미지 저장하기」(스토리 카드), 그 아래 이름을 단 둥근 아이콘 버튼(카카오톡 ·
 * 기기 공유 · X · 링크 복사)과 안내 줄.
 *
 * 주소는 결과 주소의 공유 링크(`shareUrlOf`, `yris.moe`)다 — 빌드가 결과마다 미리보기 머리를 바꾼 사본을 그 주소에 두어
 * 메신저 카드가 유형별로 뜬다. 카카오톡 공유는 카카오 키가 있는 빌드에서만 선다(`WatchTypeKakaoButton`). 기기 공유가
 * 없는 환경(PC)에서는 기기 공유 버튼이 주소를 복사한다. X는 공식 문서의 글쓰기 웹 인텐트(`x.com/intent/tweet`)로 연다.
 *
 * 주소 칸은 복사가 막혔을 때만 보인다 — 평소엔 버튼만으로 충분하고 주소 줄은 화면을 어지럽힌다.
 */
export function WatchTypeShare({ type }: WatchTypeShareProps) {
  const { t } = useTranslation()
  const [status, setStatus] = useState<ShareStatus>('idle')
  const shareUrl = shareUrlOf(type)
  const shareText = t('event.watchType.share.text', {
    name: type.name,
    tagline: type.tagline,
  })

  // 복사가 막혀 주소 칸이 처음 뜰 때 골라 둔다 — 바로 길게 눌러 복사하게.
  const handleAddressMount = (input: HTMLInputElement | null) => {
    input?.focus()
    input?.select()
  }

  const sent = (method: ShareMethod) =>
    track('event_share', {
      event_id: WATCH_TYPE_EVENT_ID,
      result_type: type.slug,
      share_method: method,
    })

  const copyLink = async () => {
    try {
      await navigator.clipboard.writeText(shareUrl)
      setStatus('copied')
    } catch {
      setStatus('failed')
    }
    sent('copy')
  }

  const handleShareClick = async () => {
    if (typeof navigator.share !== 'function') {
      await copyLink()
      return
    }
    try {
      await navigator.share({
        title: shareText,
        text: shareText,
        url: shareUrl,
      })
      sent('native')
    } catch (error) {
      // 사용자가 공유 창을 닫은 것 — 아무 일도 없던 것으로 둔다.
      if (error instanceof DOMException && error.name === 'AbortError') return
      await copyLink()
    }
  }

  const xHref = `https://x.com/intent/tweet?${new URLSearchParams({
    text: shareText,
    url: shareUrl,
  }).toString()}`

  return (
    <section
      aria-labelledby="watch-type-share"
      className="flex flex-col items-center gap-3 text-center"
    >
      <h2 id="watch-type-share" className="text-base font-black">
        {t('event.watchType.share.title')}
      </h2>
      <WatchTypeSaveImage type={type} />
      {/* 아이콘만으로는 「⤴」·「🔗」가 무슨 버튼인지 모른다 — 아래에 이름을 붙인다. */}
      <div className="flex items-start gap-5">
        {isKakaoShareEnabled() && (
          <WatchTypeKakaoButton
            type={type}
            itemClass={ICON_ITEM}
            onSent={() => sent('kakao')}
            onFailed={() => setStatus('kakaoFailed')}
          />
        )}
        <button
          type="button"
          onClick={() => void handleShareClick()}
          className={ICON_ITEM}
        >
          <span
            aria-hidden="true"
            className={`${ICON_CIRCLE} bg-ev-accent text-ev-on-accent`}
          >
            ⤴
          </span>
          {t('event.watchType.share.share')}
        </button>
        <a
          href={xHref}
          target="_blank"
          rel="noopener noreferrer"
          onClick={() => sent('x')}
          className={ICON_ITEM}
        >
          <span
            aria-hidden="true"
            className={`${ICON_CIRCLE} bg-ev-ink text-ev-on-accent`}
          >
            X
          </span>
          {t('event.watchType.share.x')}
        </a>
        <button
          type="button"
          onClick={() => void copyLink()}
          className={ICON_ITEM}
        >
          <span
            aria-hidden="true"
            className={`${ICON_CIRCLE} bg-ev-surface text-ev-ink`}
          >
            🔗
          </span>
          {t('event.watchType.share.copy')}
        </button>
      </div>
      {status === 'failed' && (
        <label className="flex w-full flex-col gap-1">
          <span className="sr-only">{t('event.watchType.share.address')}</span>
          <input
            ref={handleAddressMount}
            type="text"
            readOnly
            value={shareUrl}
            className="bg-ev-surface text-ev-ink-soft w-full rounded-full px-4 py-2 text-center text-xs font-bold outline-none"
          />
        </label>
      )}
      <p role="status" className="text-ev-accent text-xs font-bold">
        {status === 'copied' && t('event.watchType.share.copied')}
        {status === 'failed' && t('event.watchType.share.copyFailed')}
        {status === 'kakaoFailed' && t('event.watchType.share.kakaoFailed')}
      </p>
    </section>
  )
}

const ICON_ITEM =
  'group text-ev-ink-soft focus-visible:outline-ev-accent flex flex-col items-center gap-1.5 rounded-xl text-xs font-bold focus-visible:outline-2 focus-visible:outline-offset-4'

const ICON_CIRCLE =
  'flex size-12 items-center justify-center rounded-full text-lg font-black transition-transform duration-(--duration-fast) group-hover:scale-105 motion-reduce:transition-none'
