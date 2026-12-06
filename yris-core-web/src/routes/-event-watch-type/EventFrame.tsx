import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { EventNoticeRoom } from '../-event/EventNoticeRoom'
import { EventCredit } from './EventCredit'
import { WATCH_TYPE_PATH } from './watch-type-layout'

interface EventFrameProps {
  children: ReactNode
  /** PC에서 넓은 카드(결과 2단·도감 4열). 휴대폰에서는 늘 한 단이다. */
  isWide?: boolean
  /** 띠 오른쪽의 행동 하나 — 화면마다 그 자리에서 가장 필요한 것(`EV_HEADER_ACTION` 모양의 링크). 없으면 비운다. */
  headerAction?: ReactNode
  /** 바닥줄을 둘지 — 문항을 푸는 동안(문항·분석 중)은 걷는다. 휴대폰에서 문항 바로 아래 큰 버튼이 테스트를 가린다. */
  hasCredit?: boolean
}

// Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
const WIDTH_CLASS = {
  narrow: 'max-w-104',
  wide: 'max-w-104 lg:max-w-240',
} as const

/**
 * 이벤트 화면의 바깥 틀 — 흰 바탕, 맨 위 얇은 띠, 본문 한 단, 맨 아래 바닥줄(`EventCredit`).
 *
 * 띠 왼쪽은 테스트 이름이고 누르면 첫 화면으로 간다 — 공유 링크로 결과부터 본 사람이 「이게 뭐지」를 바로 푼다.
 * 오른쪽은 화면이 정한 행동 하나(친구 결과면 「나도 해 보기」, 내 결과면 「16가지 유형」…)다.
 *
 * 사이트 머리줄·바닥줄은 `EVENT_PAGE_PATHS`로 셸이 걷고, 상담 버튼은 `data-page=event-watch-type`을 보고
 * 스스로 숨는다(`ChannelTalkLauncher`). 사이트로 가는 길은 띠에 두지 않는다 — 이벤트가 서비스
 * 홍보처럼 보이지 않게, 결과의 추천작·닮은 캐릭터 가이드와 바닥줄에서만 만난다. 바닥줄은 위쪽 선으로 본문과 가르고
 * 폭은 띠·본문과 같게 맞춘다 — 사이트의 바닥줄처럼 읽혀야 따로 떠 있는 광고로 보이지 않는다.
 *
 * PC(1024px 이상)에서는 바깥을 옅은 색으로 깔고 본문을 가운데 흰 카드로 띄운다 — 휴대폰 폭 한 단이 흰 화면
 * 가운데 덩그러니 놓여 「휴대폰 화면을 늘린」 느낌이 나지 않게. 결과·도감은 `isWide`로 카드를 넓혀 2단·4열을 쓴다.
 * 휴대폰 화면은 바뀌지 않는다.
 *
 * 줄바꿈은 낱말 단위다(`break-keep`) — 기본값은 한글을 글자 사이에서 끊어 「봤/는데」처럼 낱말이 갈린다.
 */
export function EventFrame({
  children,
  isWide = false,
  headerAction,
  hasCredit = true,
}: EventFrameProps) {
  const { t } = useTranslation()
  const width = WIDTH_CLASS[isWide ? 'wide' : 'narrow']

  return (
    <div
      data-page="event-watch-type"
      className="bg-ev-surface text-ev-ink font-ev-body flex min-h-screen w-full flex-col break-keep"
    >
      <header className="bg-ev-bg border-ev-line border-b">
        <div
          className={`${width} mx-auto flex min-h-12 w-full items-center justify-between gap-3 px-4 py-2`}
        >
          <Link
            to={WATCH_TYPE_PATH}
            search={{}}
            className="text-ev-ink focus-visible:outline-ev-accent rounded-full text-sm font-black focus-visible:outline-2 focus-visible:outline-offset-2"
          >
            {t('event.watchType.frame.title')}
          </Link>
          {headerAction}
        </div>
      </header>
      <div className="bg-ev-bg lg:bg-ev-surface flex-1 lg:px-6">
        <div
          className={`${width} lg:bg-ev-bg lg:shadow-ev-card mx-auto flex w-full flex-col gap-8 px-5 py-8 lg:my-10 lg:rounded-3xl lg:px-10 lg:py-12`}
        >
          {children}
        </div>
      </div>
      {hasCredit && (
        <footer className="bg-ev-surface border-ev-line border-t">
          <div className={`${width} mx-auto w-full px-5 pt-6 pb-10 lg:px-4`}>
            <EventCredit />
          </div>
        </footer>
      )}
      <EventNoticeRoom />
    </div>
  )
}
