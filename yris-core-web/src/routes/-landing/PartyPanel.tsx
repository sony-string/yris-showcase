import { useTranslation } from 'react-i18next'
import { ArrowUpIcon } from '@/components/chat/ChatIcons'
import { UsersIcon } from '@/components/CowatchIcons'
import { PARTY_MEMBERS, PARTY_MESSAGES } from './party-demo-data'
import { PartyChatList } from './PartyChatList'

interface PartyPanelProps {
  /** 보이는 메시지 수. */
  count: number
  /** 입력창에 지금까지 친 글씨. */
  typed: string
}

/**
 * YRIS 같이보기 사이드 패널 목업 — 방 정보, 채팅, 입력창.
 *
 * 실제 확장의 용어를 따른다(「n명 시청 중」·「재생 중」·「클린챗이 가린 메시지」·「메시지 보내기」).
 * 색은 중립이고 코랄은 「재생 중 · 방장」 실시간 점 하나뿐이다(accent 예산 — `temp/landing/STYLE.md`).
 * 입력창은 흉내일 뿐이라 보조 기술에 감추고, 채팅 목록과 방 정보는 읽힌다.
 */
export function PartyPanel({ count, typed }: PartyPanelProps) {
  const { t } = useTranslation()

  const hostName = t('landing.cowatch.nick.host')

  return (
    <div className="bg-landing-screen text-on-landing-screen border-landing-screen-line flex size-full flex-col border-t lg:border-t-0 lg:border-l">
      <div className="border-landing-screen-line flex flex-col gap-2 border-b px-4 pt-4 pb-3">
        <p className="text-on-landing-screen-muted text-landing-ui flex items-center gap-2 font-bold">
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-5 rounded-sm object-contain"
          />
          {t('landing.cowatch.player.brand')}
        </p>
        <p className="font-heading text-lg leading-tight font-bold">
          {t('landing.cowatch.player.room')}
        </p>
        <p className="text-on-landing-screen-muted text-landing-ui">
          {t('landing.cowatch.player.meta')}
          {' · '}
          {t('landing.cowatch.player.public')}
        </p>
        <p className="text-on-landing-screen-muted text-landing-ui flex flex-wrap items-center gap-x-3 gap-y-1">
          <span className="text-on-landing-screen inline-flex items-center gap-1.5 font-bold">
            <span
              aria-hidden
              className="bg-landing-screen-coral size-1.5 rounded-full"
            />
            {t('landing.cowatch.player.status', { nickname: hostName })}
          </span>
          <span className="inline-flex items-center gap-1">
            <UsersIcon className="size-3.5" />
            {t('landing.cowatch.player.viewers', {
              count: PARTY_MEMBERS.length,
            })}
          </span>
        </p>
      </div>
      <PartyChatList messages={PARTY_MESSAGES.slice(0, count)} />
      <div aria-hidden className="border-landing-screen-line border-t p-3">
        <div className="bg-landing-screen-raised flex h-10 items-center gap-2 rounded-full pr-1.5 pl-4">
          <span className="min-w-0 flex-1 truncate text-base">
            {typed === '' ? (
              <span className="text-on-landing-screen-muted">
                {t('landing.cowatch.player.placeholder')}
              </span>
            ) : (
              <>
                {typed}
                <span className="bg-on-landing-screen motion-safe:animate-landing-caret ml-px inline-block h-4 w-0.5 translate-y-0.5" />
              </>
            )}
          </span>
          <span
            className={`grid size-7 shrink-0 place-items-center rounded-full transition-colors duration-(--duration-fast) ${typed === '' ? 'bg-on-landing-screen/10 text-on-landing-screen-muted' : 'bg-on-landing-screen text-landing-screen'}`}
          >
            <ArrowUpIcon className="size-4" />
          </span>
        </div>
      </div>
    </div>
  )
}
