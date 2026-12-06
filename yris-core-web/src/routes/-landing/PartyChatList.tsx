import { useTranslation } from 'react-i18next'
import type { PartyMessage } from './party-demo-data'
import { CrownIcon, ShieldIcon } from './PartyIcons'
import { PartyAvatar } from './PartyParts'

interface PartyChatListProps {
  messages: readonly PartyMessage[]
}

// 화면에 남기는 최근 메시지 수 — 좁은 화면 3개, 넓은 화면 5개. 패널 높이에 다 들어가는 수라 옛 메시지가
// 반쯤 잘린 채 걸리지 않는다(가림 그라데이션을 쓰지 않는다). Tailwind가 찾게 통째로 적는다.
const RECENT_ONLY =
  'max-lg:[&>li:nth-last-child(n+4)]:hidden lg:[&>li:nth-last-child(n+6)]:hidden'

/**
 * 같이보기 패널의 채팅 — 새 메시지는 아래에 붙고, 옛 메시지는 최근 몇 개만 남기고 걷힌다.
 *
 * 자동으로 흐르는 데모라 라이브 영역(`role="log"`)으로 두지 않는다 — 스크린리더를 도배한다.
 * 새 메시지는 아래에서 떠오른다(움직임 줄이기면 그냥 보인다). 이름·왕관·내 메시지 바탕은 전부 중립이다.
 */
export function PartyChatList({ messages }: PartyChatListProps) {
  const { t } = useTranslation()

  return (
    <div className="relative min-h-0 flex-1 overflow-hidden">
      <ol
        aria-label={t('landing.cowatch.player.chatList')}
        className={`flex h-full flex-col justify-end gap-3 px-4 py-3 ${RECENT_ONLY}`}
      >
        {messages.map((message) => (
          <PartyChatRow key={message.id} message={message} />
        ))}
      </ol>
    </div>
  )
}

function PartyChatRow({ message }: { message: PartyMessage }) {
  const { t } = useTranslation()

  const isMine = message.author === 'me'
  const name = t(`landing.cowatch.nick.${message.author}`)

  return (
    <li
      className={`motion-safe:animate-landing-rise flex items-start gap-2.5 ${isMine ? 'bg-landing-screen-raised -mx-2 rounded-sm px-2 py-1.5' : ''}`}
    >
      <PartyAvatar member={message.author} />
      <p className="min-w-0 text-base leading-snug break-keep">
        <span
          className={`mr-1.5 inline-flex items-center gap-1 font-bold ${isMine ? 'text-on-landing-screen' : 'text-on-landing-screen-muted'}`}
        >
          {name}
          {message.author === 'host' && <CrownIcon className="size-3" />}
        </span>
        {message.textKey === undefined ? (
          <span className="border-landing-screen-line text-on-landing-screen-muted inline-flex items-center gap-1 rounded-sm border border-dashed px-1.5 py-0.5">
            <ShieldIcon className="size-3.5 shrink-0" />
            {t('landing.cowatch.player.masked')}
          </span>
        ) : (
          <span className="text-on-landing-screen">{t(message.textKey)}</span>
        )}
      </p>
    </li>
  )
}
