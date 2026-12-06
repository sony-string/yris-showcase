import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { useNoticeSnackbarMode } from '@/hooks/use-notice-snackbar'
import { useVisualViewport } from '@/hooks/use-visual-viewport'
import { CowatchChatScreen } from './CowatchChatScreen'
import { PlaybackCard } from './PlaybackCard'
import { RoomInfoCard } from './RoomInfoCard'

/**
 * 휴대폰 배치(시안 Main) — 채팅 화면이 창 전체를 쓴다(사이트 헤더·푸터·상담 버튼은 셸이 `data-page`로 숨긴다).
 * 높이를 보이는 화면에 맞춰 키보드가 올라와도 입력 영역이 키보드 바로 위에 남는다. 보이는 화면을 모르는 브라우저는
 * 창 높이(`100dvh`)를 쓴다.
 */
export function PhoneChatLayout() {
  const box = useVisualViewport()

  return (
    <div
      className="fixed inset-x-0 top-0 z-30 h-dvh"
      style={box ? { top: box.top, height: box.height } : undefined}
    >
      <CowatchChatScreen place="phone" />
    </div>
  )
}

/**
 * PC 배치(시안 PcChat) — 사이트 헤더 아래 왼쪽 열(「같이보기 목록」 링크·방 정보·큰 재생 카드·띄우기 카드)과
 * 오른쪽 채팅 열(폭 최대 420px)을 나란히 두고, lg(1024px) 미만이면 위아래로 쌓는다. 채팅을 띄운 동안은 채팅 열
 * 자리에 `notice`(어디서 보고 있는지·돌려놓기)를 둔다(SPEC-FDH-344-popout).
 *
 * lg 이상에서는 오른쪽에 상담 버튼 자리를 비운다 — 버튼(창 오른쪽 24 · 폭 56)과 간격 12를 더한 92px 안으로 채팅
 * 열이 들어오지 않게, 본문 여백(48)에 더해 44px를 남긴다. 가운데 정렬로 남는 여백이 그보다 크면(넓은 화면) 그대로다.
 *
 * 설문 공지(#237)는 다른 웹 화면과 같은 왼쪽 아래 카드로 켠다(셸은 이 라우트에서 카드를 기본으로 숨긴다) — 오른쪽
 * 아래는 상담 버튼, 채팅 열 오른쪽 92px도 그 자리다.
 */
export function PcChatLayout({
  popoutCard,
  notice,
}: {
  popoutCard: ReactNode
  notice: ReactNode
}) {
  const { t } = useTranslation()
  useNoticeSnackbarMode({ mode: 'floating' })

  return (
    <div className="mx-auto flex w-full max-w-[1200px] flex-col gap-6 lg:mr-[max(calc((100%_-_1200px)/2),2.75rem)] lg:w-auto lg:flex-row lg:items-start">
      <div className="flex min-w-0 flex-col gap-4 lg:flex-1">
        <Link
          to="/cowatch"
          className="text-secondary hover:text-primary inline-flex min-h-11 items-center gap-1 self-start text-sm"
        >
          <Icon icon="chevronLeft" size="sm" />
          {t('panel.toLobby')}
        </Link>
        <RoomInfoCard />
        <PlaybackCard variant="large" />
        {popoutCard}
      </div>
      <div
        data-chat-column=""
        className={`h-[760px] w-full max-w-[420px] min-w-0 lg:shrink-0 ${notice ? '' : 'border-border bg-surface overflow-hidden rounded-lg border'}`}
      >
        {notice || <CowatchChatScreen place="tab" />}
      </div>
    </div>
  )
}
