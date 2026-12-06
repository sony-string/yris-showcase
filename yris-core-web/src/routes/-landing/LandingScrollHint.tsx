import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { ThinChevronIcon } from '@/components/CowatchIcons'
import { scrollRemains } from '@/lib/scroll-hint'
import { useIsScrollLocked } from './use-scroll-lock'

/** 아래로 버튼이 한 번에 내려가는 거리 — 화면 높이의 85%. 앞 화면 끝이 조금 남아 어디서 이어지는지 보인다. */
const SCROLL_STEP = 0.85

/** 삼성 인터넷의 사용자 에이전트 표식(삼성 개발자 문서 「User-Agent String Format」). */
const SAMSUNG_INTERNET = /SamsungBrowser\//

/**
 * 랜딩 화면 아래 스크롤 힌트 — 페이지 끝에 닿기 전까지 「아래가 이어진다」를 알린다(PRD-FDH-351 FR-1·FR-4).
 *
 * - 그늘: 아래 가장자리를 어둡게(다크는 밝게) 깐다. 모바일 구성에만 그린다(`hasShade` — SD-2). 장식이라
 *   스크린리더에서 숨기고 터치는 아래 내용으로 통과시킨다(NFR-1).
 * - 아래로 버튼: 아래 가운데에 뜬 반투명 원 안의 꺾쇠(SD-5). 누르면 한 화면쯤 내려가고, 처음 세 번 까딱인다.
 *
 * 끝에 닿거나 경계 데모가 스크롤을 잠근 동안(SD-6)은 둘 다 투명해지고 버튼은 `inert`로 누를 수도 초점을 받을
 * 수도 없다. 채팅 입력바(z-20) 아래에 깔린다.
 *
 * 모바일 삼성 인터넷은 스크롤하면 아래 가운데에 자체 「맨 위로」 버튼을 띄워 아래로 버튼과 겹친다 — 페이지가
 * 끄거나 옮길 수 없어서 아래로 버튼은 맨 위(스크롤 전)에서만 보이고, 그늘은 그대로 둔다(SD-7).
 */
export function LandingScrollHint({ hasShade }: { hasShade: boolean }) {
  const { t } = useTranslation()
  const { hasScrolled, hasMoreBelow } = usePageRemains()
  const isScrollLocked = useIsScrollLocked()
  const isReducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)')
  const isSamsungInternet =
    hasShade && SAMSUNG_INTERNET.test(navigator.userAgent)
  const isShown = hasMoreBelow && !isScrollLocked
  const isButtonShown = isShown && !(isSamsungInternet && hasScrolled)
  const fade = 'transition-opacity duration-300 motion-reduce:transition-none'

  return (
    <>
      {hasShade && (
        <div
          aria-hidden
          className={`via-scroll-shade-mid to-scroll-shade-end pointer-events-none fixed inset-x-0 bottom-0 z-10 h-48 bg-linear-to-b from-transparent via-55% ${fade} ${isShown ? '' : 'opacity-0'}`}
        />
      )}
      <button
        type="button"
        aria-label={t('landing.common.scrollDown')}
        inert={!isButtonShown}
        onClick={() =>
          window.scrollBy({
            top: window.innerHeight * SCROLL_STEP,
            behavior: isReducedMotion ? 'auto' : 'smooth',
          })
        }
        className={`${hasShade ? 'bg-scroll-glass' : 'bg-scroll-glass-bare'} text-text-primary shadow-scroll-glass fixed bottom-[calc(1.25rem+env(safe-area-inset-bottom))] left-1/2 z-10 grid size-11 -translate-x-1/2 cursor-pointer place-items-center rounded-full backdrop-blur-sm ${fade} ${isButtonShown ? '' : 'opacity-0'}`}
      >
        <ThinChevronIcon
          direction="down"
          className="motion-safe:animate-scroll-bob h-2 w-4"
        />
      </button>
    </>
  )
}

/** 페이지를 맨 위에서 내렸는가 · 아래에 더 볼 내용이 남았는가. */
function usePageRemains(): { hasScrolled: boolean; hasMoreBelow: boolean } {
  const [hasScrolled, setHasScrolled] = useState(false)
  const [hasMoreBelow, setHasMoreBelow] = useState(true)

  useEffect(() => {
    function update() {
      const { before, after } = scrollRemains(
        window.scrollY,
        window.innerHeight,
        document.documentElement.scrollHeight,
      )
      setHasScrolled(before)
      setHasMoreBelow(after)
    }
    update()
    window.addEventListener('scroll', update, { passive: true })
    window.addEventListener('resize', update)
    return () => {
      window.removeEventListener('scroll', update)
      window.removeEventListener('resize', update)
    }
  }, [])

  return { hasScrolled, hasMoreBelow }
}
