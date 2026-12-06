import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { BODY_FONT, DISPLAY_FONT } from './sc-theme'

interface TagProps {
  children: ReactNode
}

/** 노란 알약 — 작품 이름(화면 맨 위)과 결과 직책이 같이 쓴다. */
export function Tag({ children }: TagProps) {
  return (
    <p
      className={`m-0 inline-flex w-fit items-center rounded-full border-[2.5px] border-(--sc-ink) bg-(--sc-yellow) px-3.5 py-1.25 text-[14px] leading-[1.4] font-black break-keep text-(--sc-ink) ${BODY_FONT}`}
    >
      {children}
    </p>
  )
}

/**
 * 제목 크기 — 시작은 크게 두 줄, 문항·결과는 작게(휴대폰은 한 줄). 휴대폰 영어는 문구가 길어 시안처럼 한 단계
 * 줄인다(시작 34 · 문항·결과 28).
 */
const TITLE_SIZES = {
  start:
    'text-[46px] max-lg:[&:lang(en)]:text-[34px] [&:lang(ko)]:max-w-[6em] [-webkit-text-stroke:5px_var(--sc-ink)] text-shadow-[4px_4px_0_var(--sc-ink)] lg:[&:lang(ko)]:max-w-none lg:text-[64px] lg:[-webkit-text-stroke:6px_var(--sc-ink)] lg:text-shadow-[6px_6px_0_var(--sc-ink)] xl:text-[76px]',
  question:
    'text-[30px] max-lg:[&:lang(en)]:text-[28px] [-webkit-text-stroke:4px_var(--sc-ink)] text-shadow-[3px_3px_0_var(--sc-ink)] lg:text-[52px] lg:[&:lang(ko)]:max-w-[6em] lg:[-webkit-text-stroke:5px_var(--sc-ink)] lg:text-shadow-[5px_5px_0_var(--sc-ink)]',
  result:
    'text-[30px] max-lg:[&:lang(en)]:text-[28px] [-webkit-text-stroke:4px_var(--sc-ink)] text-shadow-[3px_3px_0_var(--sc-ink)] lg:text-[40px] lg:text-shadow-[4px_4px_0_var(--sc-ink)]',
} as const

type TitleSize = keyof typeof TITLE_SIZES

interface ScreenHeaderProps {
  size: TitleSize
  /** 작품 이름과 제목 사이 — PC에서 화면마다 다르다. */
  className?: string
}

/**
 * 화면 머리 — 작품 이름 알약과 이벤트 제목. 시작·문항·결과 화면이 늘 맨 위(PC는 왼쪽 칸 맨 위)에 둔다.
 * `<header>`로 두지 않는다 — 사이트 머리줄이 없는 화면이라 보조 기술이 이것을 사이트 머리(banner)로 읽는다.
 */
export function ScreenHeader({ size, className = '' }: ScreenHeaderProps) {
  const { t } = useTranslation()

  return (
    <div className={`flex flex-col items-start gap-5 ${className}`}>
      <Tag>{t('event.studentCouncil.work')}</Tag>
      <EventTitle size={size}>{t('event.studentCouncil.title')}</EventTitle>
    </div>
  )
}

interface EventTitleProps {
  size: TitleSize
  children: ReactNode
}

/**
 * 이벤트 제목 — 분홍 글자에 먹 글자 테두리와 번지지 않는 그림자. 테두리는 글자 뒤에 칠해(`paint-order`)
 * 획 안쪽을 먹지 않게 하고, 그래서 시안 두께의 두 배를 건다.
 *
 * 한국어 두 줄 크기는 폭을 글자 크기 기준(`6em`)으로 묶어 「내 취향 / 히로인은?」에서 꺾이게 한다 —
 * 문구는 번역 파일 그대로 두고 줄바꿈 문자를 넣지 않는다. 영어는 칸 폭대로 꺾는다(`:lang`은 `<html lang>`).
 */
function EventTitle({ size, children }: EventTitleProps) {
  return (
    <h1
      className={`m-0 leading-[1.12] break-keep text-(--sc-pink) [paint-order:stroke_fill] ${DISPLAY_FONT} ${TITLE_SIZES[size]}`}
    >
      {children}
    </h1>
  )
}
