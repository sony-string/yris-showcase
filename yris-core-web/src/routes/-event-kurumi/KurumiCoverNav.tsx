import type { Ref } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import {
  BODY_FONT,
  CARD,
  FOCUS_RING,
  HEAVY_FONT,
  LINK_PRESS,
  STRONG_FONT,
} from './kurumi-theme'

type KurumiGamePath = '/event/kurumi/trade' | '/event/kurumi/quiz'

interface CoverGame {
  to: KurumiGamePath
  title: string
  sub: string
  /** 「GAME n」 딱지와 화살표 동그라미 색. */
  tone: string
}

interface KurumiCoverNavProps {
  /** 게임 고르기 카드 줄 — 설문 공지가 카드를 덮지 않게 표지가 자리를 잰다. */
  gamesRef?: Ref<HTMLUListElement>
}

/**
 * 표지의 게임 고르기 — 게임 1 「청산이냐 개부자냐」(FX 시뮬레이터)와 게임 2 「내 투자 성향, 누구랑 닮았을까?」로
 * 가는 큰 버튼 둘. 물결 아래 민트 띠에 휴대폰·데스크톱 모두 두 칸으로 나란히 선다. 버튼마다 「GAME n」 딱지와 화살표 ·
 * 제목 · 짧은 부제. 누르면 그 게임 주소로 옮겨 간다(뒤로 가기로 표지에 돌아온다).
 */
export function KurumiCoverNav({ gamesRef }: KurumiCoverNavProps) {
  const { t } = useTranslation()
  const games: CoverGame[] = [
    {
      to: '/event/kurumi/trade',
      title: t('event.kurumi.cover.trade.title'),
      sub: t('event.kurumi.cover.trade.sub'),
      tone: 'bg-(--ku-primary)',
    },
    {
      to: '/event/kurumi/quiz',
      title: t('event.kurumi.quiz.title'),
      sub: t('event.kurumi.cover.quiz.sub'),
      tone: 'bg-(--ku-secondary)',
    },
  ]

  return (
    <div className="flex-1 bg-(--ku-band) px-4 py-3 md:pt-8 md:pb-12">
      <ul
        ref={gamesRef}
        className="m-0 mx-auto grid w-full max-w-260 list-none grid-cols-2 gap-3 p-0 md:gap-5"
      >
        {games.map(({ to, title, sub, tone }, index) => (
          <li key={to} className="flex">
            <Link
              to={to}
              className={`flex flex-1 flex-col items-start gap-1.5 p-3 text-left md:gap-2 md:p-6 ${CARD} ${FOCUS_RING} ${LINK_PRESS}`}
            >
              <span className="flex w-full items-center justify-between gap-2">
                <span
                  className={`rounded-full border-2 border-(--ku-ink) px-2 py-0.5 text-[11px] leading-[1.3] md:text-[13px] ${tone} ${STRONG_FONT}`}
                >
                  {t('event.kurumi.cover.gameTag', { number: index + 1 })}
                </span>
                <span
                  aria-hidden="true"
                  className={`flex size-6 items-center justify-center rounded-full border-2 border-(--ku-ink) text-xs leading-none md:size-9 md:text-base ${tone}`}
                >
                  →
                </span>
              </span>
              <span
                className={`text-[17px] leading-[1.2] break-keep md:text-[26px] ${HEAVY_FONT}`}
              >
                {title}
              </span>
              <span
                className={`text-xs leading-[1.4] font-bold break-keep text-(--ku-ink-soft) md:text-[15px] ${BODY_FONT}`}
              >
                {sub}
              </span>
            </Link>
          </li>
        ))}
      </ul>
    </div>
  )
}
