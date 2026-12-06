import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { storeUrl } from '@/lib/cowatch-extension-update'
import { landingButtonClass } from './landing-accent'

/** 링크 모양 — 어두운 면의 보조 알약(`button`) · 글줄 사이 글자 링크(`text`, 표시 방식은 놓는 쪽이 `className`으로 정한다). */
type CowatchStoreLinkLook = 'button' | 'text'

// 통째로 적는다(Tailwind). 글자 링크는 CTA 옆 보조 글자(조건 문구)와 같은 굵기·크기에 늘 밑줄을 둔다.
const LOOK: Record<CowatchStoreLinkLook, string> = {
  button: landingButtonClass('screenSecondary'),
  text: 'text-on-landing-screen lg:text-landing-label focus-visible:outline-on-landing-screen items-center gap-2 rounded-sm text-base font-bold whitespace-nowrap underline underline-offset-4 focus-visible:outline-2 focus-visible:outline-offset-4',
}

/**
 * 크롬 웹 스토어 아이콘(가방 위 크롬 로고) — 사용자가 준 1280×1112 원본을 72×62로 줄인 것(표시 24px 상자의 3배).
 * 글자 라벨이 있어 장식이다.
 */
const STORE_ICON_SRC = '/images/chrome-web-store.png'

interface CowatchStoreLinkProps {
  look: CowatchStoreLinkLook
  /** 배치 클래스. */
  className?: string
}

/**
 * 같이보기 확장 「YRIS 같이보기」의 크롬 웹 스토어 상세로 가는 링크 — 새 탭으로 연다.
 *
 * 주소는 설치 안내 화면과 같은 `storeUrl()`(배포 env의 확장 ID로 조립, 공유 꼬리표 없음)이고, ID가 비면
 * 그리지 않는다. 글씨에 「PC 크롬」을 넣어 모바일에서는 설치할 수 없다는 조건이 보이게 하고, 새 탭으로
 * 열린다는 말은 접근 가능한 이름에만 붙인다. 글자 앞에 크롬 웹 스토어 아이콘을 24px 상자에 둔다(R9 · 사용자 요청).
 */
export function CowatchStoreLink({
  look,
  className = '',
}: CowatchStoreLinkProps) {
  const { t } = useTranslation()
  const href = storeUrl()
  const label = t('landing.cowatch.store.link')

  if (href === null) return null
  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      onClick={() => track('extension_store_click', { click_from: 'landing' })}
      // 이름은 보이는 글씨로 시작해야 한다(WCAG 2.5.3) — 그 뒤에 「새 탭에서 열림」만 덧붙인다.
      aria-label={`${label} (${t('landing.common.newTab')})`}
      className={`${LOOK[look]} ${className}`}
    >
      <img
        src={STORE_ICON_SRC}
        alt=""
        width={72}
        height={62}
        loading="lazy"
        decoding="async"
        draggable={false}
        className="size-6 shrink-0 object-contain"
      />
      {label}
    </a>
  )
}
