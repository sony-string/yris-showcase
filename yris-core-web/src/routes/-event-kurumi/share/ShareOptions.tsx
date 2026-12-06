import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { KAKAO_SHARE_ICON_SRC, isKakaoShareEnabled } from '@/lib/kakao-share'
import type { KakaoFeed } from '@/lib/kakao-share'
import { xShareUrl } from '@/lib/share-link'
import { FOCUS_RING } from '../kurumi-theme'
import type { LinkShare } from './use-link-share'

interface ShareOptionsProps {
  /** 공유 주소(yris.moe). */
  url: string
  /** 기기 공유 시트의 제목이자 X 글 문구. */
  title: string
  /** 카카오톡 메시지 — 사이트 기본 그림에 결과·이벤트 제목과 설명을 싣는다(`siteImageFeed`). */
  kakaoFeed: KakaoFeed
  link: LinkShare
  /** 수단을 고르면 부른다 — 창을 닫는다. */
  onPick: () => void
}

/**
 * 공유 수단 한 줄 — 카카오톡 · X · 링크 복사 · 다른 앱. 아이콘만으로는 무슨 버튼인지 몰라 아래에 이름을 단다.
 * 고르면 창을 닫고 그 수단을 연다.
 *
 * - 카카오톡: 카카오 키가 있는 빌드에서만 선다(`isKakaoShareEnabled`). 아이콘은 카카오 공식 그림 그대로다.
 * - X: 공식 글쓰기 인텐트를 새 창으로 연다.
 * - 다른 앱: 휴대폰이고 기기 공유 시트가 있을 때만 — 인스타·문자 등으로 보내는 길이다. PC에서는 링크 복사와 같은
 *   일이 되어 두지 않는다.
 */
export function ShareOptions({
  url,
  title,
  kakaoFeed,
  link,
  onPick,
}: ShareOptionsProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const canDeviceShare = isPhone && typeof navigator.share === 'function'

  function handleKakaoClick() {
    onPick()
    void link.kakao(kakaoFeed)
  }

  function handleXClick() {
    onPick()
    link.record('x')
  }

  function handleCopyClick() {
    onPick()
    void link.copy(url)
  }

  function handleDeviceClick() {
    onPick()
    void link.share(url, title)
  }

  return (
    <ul className="m-0 flex list-none items-start justify-center gap-3 p-0">
      {isKakaoShareEnabled() && (
        <li>
          <button type="button" onClick={handleKakaoClick} className={ITEM}>
            <img
              src={KAKAO_SHARE_ICON_SRC}
              alt=""
              width={48}
              height={48}
              draggable={false}
              className="size-12"
            />
            {t('event.kurumi.share.kakao')}
          </button>
        </li>
      )}
      <li>
        <a
          href={xShareUrl(title, url)}
          target="_blank"
          rel="noopener noreferrer"
          onClick={handleXClick}
          className={ITEM}
        >
          <span
            aria-hidden="true"
            className={`${CIRCLE} bg-(--ku-ink) text-(--ku-surface)`}
          >
            <svg viewBox="0 0 24 24" className="size-5" fill="currentColor">
              <path d="M18.24 2.25h3.31l-7.23 8.26 8.5 11.24h-6.65l-5.21-6.82-5.97 6.82H1.68l7.73-8.84L1.25 2.25h6.83l4.71 6.23Zm-1.16 17.52h1.83L7.08 4.13H5.12Z" />
            </svg>
          </span>
          {t('event.kurumi.share.x')}
        </a>
      </li>
      <li>
        <button type="button" onClick={handleCopyClick} className={ITEM}>
          <span aria-hidden="true" className={`${CIRCLE} bg-(--ku-surface)`}>
            <svg viewBox="0 0 24 24" className={ICON_STROKE}>
              <path d="M10 14a4 4 0 0 0 5.66 0l3-3a4 4 0 0 0-5.66-5.66l-1 1" />
              <path d="M14 10a4 4 0 0 0-5.66 0l-3 3a4 4 0 0 0 5.66 5.66l1-1" />
            </svg>
          </span>
          {t('event.kurumi.share.copy')}
        </button>
      </li>
      {canDeviceShare && (
        <li>
          <button type="button" onClick={handleDeviceClick} className={ITEM}>
            <span
              aria-hidden="true"
              className={`${CIRCLE} bg-(--ku-highlight)`}
            >
              <svg viewBox="0 0 24 24" className={ICON_STROKE}>
                <path d="M12 15V3m-5 5 5-5 5 5M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6" />
              </svg>
            </span>
            {t('event.kurumi.share.device')}
          </button>
        </li>
      )}
    </ul>
  )
}

/** 아이콘 한 칸 — 그림 위, 이름 아래. 누르면 살짝 내려앉는다. */
const ITEM = `flex min-w-14 flex-col items-center gap-1.5 rounded-xl text-xs leading-[1.3] font-extrabold whitespace-nowrap text-(--ku-ink) transition-transform duration-100 active:translate-x-px active:translate-y-px motion-reduce:transition-none ${FOCUS_RING}`

/** 둥근 스티커 아이콘 — 2 먹 테두리, 3,3 그림자(카카오톡은 공식 그림을 그대로 둔다). */
const CIRCLE =
  'flex size-12 items-center justify-center rounded-full border-2 border-(--ku-ink) shadow-(--ku-shadow-3)'

const ICON_STROKE =
  'size-5.5 fill-none stroke-(--ku-ink) stroke-2 [stroke-linecap:round] [stroke-linejoin:round]'
