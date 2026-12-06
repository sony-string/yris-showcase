import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { HandoffScreen } from '@/components/handoff/HandoffScreen'
import { goToWebRoomTab } from '@/lib/handoff/web-lobby'

/** 원 안의 체크(로그인을 마쳤다). */
function CheckCircleIcon({ className }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
    >
      <circle cx="12" cy="12" r="10" />
      <path d="m7.5 12.5 3 3 6-6.5" />
    </svg>
  )
}

/**
 * 비회원이 안내의 「로그인」으로 웹에서 로그인한 뒤, 보던 방에 회원으로 다시 참여하기를 기다리는 화면 — P00 자리에
 * 소개 화면 대신 그린다(넷플릭스 탭과 방의 짝은 남아 있다). 웹에서 「참여하기」를 누르면(공개방이면 웹이 알아서)
 * 넘김이 와 이 탭이 그 방으로 돌아간다.
 *
 * 방 제목은 마지막으로 본 방 정보에서 따로 한 줄(굵게)로 보이고 모르면 그 줄이 없다 — 문장은 「이 방으로」라
 * 제목에 조사를 붙이지 않는다. 「YRIS 탭으로 가기」는 「로그인」으로 열었던 웹 탭으로 옮기고, 그 탭이 없으면 그
 * 방 페이지를 새 탭으로 연다.
 */
export function RejoinWaitScreen({
  roomId,
  title,
}: {
  roomId: string
  title: string | null
}) {
  const { t } = useTranslation()

  return (
    <HandoffScreen code={t('panel.rejoin.title')} centered>
      <CheckCircleIcon className="text-brand-violet size-14" />
      <h1 className="text-primary text-center text-lg leading-6 font-bold">
        {t('panel.rejoin.title')}
      </h1>
      {title !== null && (
        <p className="text-primary text-center text-base leading-6 font-bold break-keep">
          {title}
        </p>
      )}
      <p className="text-secondary text-center text-base leading-6 font-medium break-keep">
        {t('panel.rejoin.body')}
      </p>
      <Button
        label={t('panel.rejoin.cta')}
        variant="primary"
        width="100%"
        onClick={() => void goToWebRoomTab(roomId)}
      />
    </HandoffScreen>
  )
}
