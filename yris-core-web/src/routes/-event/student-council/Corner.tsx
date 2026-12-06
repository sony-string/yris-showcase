import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { BODY_FONT, FOCUS_RING } from './sc-theme'

/**
 * 머리 구석 — 이 이벤트는 사이트 머리줄 없이 작품 분위기의 별개 화면이라, 왼쪽 위 작은 Yris 로고와 오른쪽
 * 「Yris로 가기 →」만 둔다. 둘 다 메인(`/`)으로 간다.
 *
 * 로고 글자 「YRIS」는 사이트 워드마크와 같은 사이트 글꼴이다(시안의 Noto Sans KR은 사이트 글꼴 자리표시).
 */
export function Corner() {
  const { t } = useTranslation()

  return (
    <div className="flex h-15 items-center justify-between gap-4 px-4 py-3 lg:px-8">
      <Link
        to="/"
        aria-label="YRIS"
        className={`flex items-center gap-1.5 rounded-md ${FOCUS_RING}`}
      >
        <img
          src="/images/yris-logo.png"
          alt=""
          width={26}
          height={26}
          draggable={false}
          className="size-6.5 shrink-0 object-contain"
        />
        <span className="font-heading text-primary text-[16px] leading-none font-medium">
          YRIS
        </span>
      </Link>
      <Link
        to="/"
        className={`rounded-full border-2 border-(--sc-ink) bg-(--sc-paper) px-3 py-1.25 text-[13px] leading-[1.4] font-black whitespace-nowrap text-(--sc-ink) ${BODY_FONT} ${FOCUS_RING}`}
      >
        {t('event.studentCouncil.goToYris')}
      </Link>
    </div>
  )
}

/** 5색 띠 — 폭 전체를 다섯 칸으로 같게 나눈다. 칸 사이 먹선은 한 줄이다. */
export function Strip() {
  return (
    <div
      aria-hidden="true"
      className="flex h-4 border-y-[2.5px] border-(--sc-ink)"
    >
      {STRIP_COLORS.map((color) => (
        <span
          key={color}
          className={`flex-1 border-l-[2.5px] border-(--sc-ink) first:border-l-0 ${color}`}
        />
      ))}
    </div>
  )
}

const STRIP_COLORS = [
  'bg-(--sc-pink)',
  'bg-(--sc-teal)',
  'bg-(--sc-yellow)',
  'bg-(--sc-blue)',
  'bg-(--sc-purple)',
] as const
