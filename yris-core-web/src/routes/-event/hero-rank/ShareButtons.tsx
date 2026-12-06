import { useTranslation } from 'react-i18next'
import { KAKAO_SHARE_ICON_SRC } from '@/lib/kakao-share'
import type { EventShare } from '../use-event-share'
import { CARD, FOCUS_RING } from './hr-theme'

interface ShareButtonsProps {
  share: EventShare
}

const ITEM = `group flex min-w-0 flex-col items-center gap-1.5 rounded-xl text-center text-[13px] leading-tight font-black break-keep text-(--hr-ink) ${FOCUS_RING}`
const CIRCLE =
  'flex size-13 items-center justify-center rounded-full border-[3px] border-(--hr-ink) shadow-[3px_3px_0_var(--hr-ink)] transition-transform duration-100 group-active:translate-x-0.5 group-active:translate-y-0.5 motion-reduce:transition-none'

/**
 * 결과 공유 — 카카오톡 · 공유하기(기기 공유 창) · X · 링크 복사. 카카오톡은 카카오 키가 있는 빌드에서만, 공유하기는
 * 기기 공유 창이 있는 휴대폰에서만 둔다(`useEventShare`). 카카오톡 그림은 카카오 공식 아이콘 원본 그대로다.
 */
export function ShareButtons({ share }: ShareButtonsProps) {
  const { t } = useTranslation()

  return (
    <section
      aria-labelledby="hero-rank-share"
      className={`${CARD} flex flex-col items-center gap-4 px-5 py-5`}
    >
      <h2 id="hero-rank-share" className="text-lg font-black">
        {t('event.heroRank.share.title')}
      </h2>
      <div className="grid auto-cols-[minmax(0,5.5rem)] grid-flow-col items-start justify-center gap-2">
        {share.canKakao && (
          <button
            type="button"
            onClick={() => void share.kakao()}
            className={ITEM}
          >
            <img
              src={KAKAO_SHARE_ICON_SRC}
              alt=""
              width={52}
              height={52}
              draggable={false}
              className="size-13"
            />
            {t('event.share.kakao')}
          </button>
        )}
        {share.canShare && (
          <button
            type="button"
            onClick={() => void share.share()}
            className={ITEM}
          >
            <span
              aria-hidden="true"
              className={`${CIRCLE} bg-(--hr-sky) text-white`}
            >
              ⤴
            </span>
            {t('event.share.share')}
          </button>
        )}
        <a
          href={share.xHref}
          target="_blank"
          rel="noopener noreferrer"
          onClick={share.onX}
          className={ITEM}
        >
          <span
            aria-hidden="true"
            className={`${CIRCLE} bg-(--hr-ink) text-white`}
          >
            X
          </span>
          {t('event.share.x')}
        </a>
        <button
          type="button"
          onClick={() => void share.copy()}
          className={ITEM}
        >
          <span aria-hidden="true" className={`${CIRCLE} bg-(--hr-yellow)`}>
            🔗
          </span>
          {t('event.share.copy')}
        </button>
      </div>
      <p role="status" className="min-h-4 text-xs font-bold text-(--hr-red)">
        {share.status === 'copied' && t('event.share.copied')}
        {share.status === 'failed' && t('event.share.copyFailed')}
        {share.status === 'kakaoFailed' && t('event.share.kakaoFailed')}
      </p>
    </section>
  )
}
