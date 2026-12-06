import { useTranslation } from 'react-i18next'
import { KAKAO_SHARE_ICON_SRC } from '@/lib/kakao-share'
import type { EventShare } from '../../use-event-share'
import { BODY_FONT, FOCUS_RING } from '../sc-theme'

interface ShareButtonsProps {
  share: EventShare
}

/** 한 칸 — 둥근 그림 아래 이름. 칸은 같은 폭(최대 5.5rem)으로 가운데에 모은다 — 칸 수가 빌드·기기마다 2~4개다. */
const ITEM = `group flex min-w-0 flex-col items-center gap-1.5 rounded-[10px] text-center text-[13px] leading-[1.3] font-black break-keep text-(--sc-ink) ${BODY_FONT} ${FOCUS_RING}`

/** 둥근 그림 — 먹 테두리와 번지지 않는 먹 그림자, 누르면 내려앉는다. */
const CIRCLE =
  'flex size-13 items-center justify-center rounded-full border-[2.5px] border-(--sc-ink) shadow-[3px_3px_0_var(--sc-ink)] transition-transform duration-100 group-active:translate-x-0.5 group-active:translate-y-0.5 motion-reduce:transition-none'

/**
 * 공유 수단 줄 — 카카오톡 · 공유하기(기기 공유 창) · X · 링크 복사. 카카오톡은 카카오 키가 있는 빌드에서만,
 * 공유하기는 기기 공유 창이 있는 휴대폰에서만 둔다(`useEventShare`).
 *
 * 카카오톡 그림은 카카오 공식 공유 아이콘 원본 그대로다(변형 금지). 나머지 그림은 장식이라 읽지 않고 아래 이름이
 * 버튼 이름이 된다.
 */
export function ShareButtons({ share }: ShareButtonsProps) {
  const { t } = useTranslation()

  return (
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
            className="size-13 transition-transform duration-100 group-active:translate-x-0.5 group-active:translate-y-0.5 motion-reduce:transition-none"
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
          <span aria-hidden="true" className={`${CIRCLE} bg-(--sc-teal)`}>
            <svg viewBox="0 0 24 24" className="size-6" fill="none">
              <path
                d="M12 15V3.5m0 0L7.5 8M12 3.5 16.5 8M6 11H5v9.5h14V11h-1"
                stroke="currentColor"
                strokeWidth="2.4"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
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
          className={`${CIRCLE} bg-(--sc-ink) text-(--sc-paper)`}
        >
          <svg viewBox="0 0 24 24" className="size-5" fill="currentColor">
            <path d="M18.244 2.25h3.308l-7.227 8.26 8.502 11.24H16.17l-5.214-6.817L4.99 21.75H1.68l7.73-8.835L1.254 2.25H8.08l4.713 6.231zm-1.161 17.52h1.833L7.084 4.126H5.117z" />
          </svg>
        </span>
        {t('event.share.x')}
      </a>
      <button type="button" onClick={() => void share.copy()} className={ITEM}>
        <span aria-hidden="true" className={`${CIRCLE} bg-(--sc-yellow)`}>
          <svg viewBox="0 0 24 24" className="size-6" fill="none">
            <path
              d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1.2 1.2M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.2-1.2"
              stroke="currentColor"
              strokeWidth="2.4"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
        </span>
        {t('event.share.copy')}
      </button>
    </div>
  )
}
