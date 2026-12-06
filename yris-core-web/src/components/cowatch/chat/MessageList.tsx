import {
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react'
import type { TFunction } from 'i18next'
import { Trans, useTranslation } from 'react-i18next'
import {
  useChatRoomContext,
  type ChatRoomValue,
} from '@/components/cowatch/chat/ChatRoom'
import crownIcon from '@/components/cowatch/chat/crown.svg'
import {
  Items,
  ProfileMenuContent,
  type MenuItem,
} from '@/components/cowatch/chat/ProfileMenu'
import shieldMask from '@/components/cowatch/chat/shield-mask.svg'
import { useLongPress } from '@/hooks/use-long-press'
import { MessageTime, type ChatMessage } from '@/lib/cowatch/chat/chat-codec'
import type { Notice, Row } from '@/lib/cowatch/chat/chat-store'
import { nickStyle } from '@/lib/cowatch/chat/nick-color'
import { playbackTimeText } from '@/lib/cowatch/chat/playback-notice'

/**
 * 채팅 목록(SPEC-FDH-237-chat-ui §2 「표시」·「메시지 메뉴」 · Figma `FDH237/MessageRow`·`SystemLine`,
 * `FDH239/MoreMenu`·`ProfileMenu`, `FDH240/MaskPill`). 행은 시각·닉네임·본문 한 줄이고 본문·닉네임은
 * 텍스트로만 그린다. 메뉴 항목은 신고(FDH-239)·차단(FDH-243)이고, 띄울 항목이 없는 행엔 「•••」가 없다.
 * 내가 방장이면 프로필 메뉴 끝에 「방장」 묶음의 「내보내기」가 붙는다(PRD-FDH-253 US-3-2 — Figma에 없어
 * 시안 C8KdyaC4bfrhznGiQ8FbZ6 K1).
 *
 * 웹 휴대폰 배치(SPEC-FDH-344-chat-web §2 「화면 배치」)는 `onLongPress`를 준다 — 「•••」 대신 남의 메시지를
 * 0.5초 길게 누르면 그 메시지와 메뉴 항목을 넘긴다(시트는 채팅 화면이 그린다).
 *
 * 입장 알림 메시지(`message.kind === 'join'`)는 메시지 행이지만 `JoinLine`으로 그린다 — 메뉴·닉네임 누름·
 * 클린챗 가림이 없다(SPEC-FDH-237-join-ui §3.2).
 */

type MessageRow = Extract<Row, { kind: 'message' }>
type OpenMenu = { key: string; kind: 'profile' | 'more' }

/** 길게 누른 메시지 — 시트의 머리(닉네임·태그·시각·본문)와 메뉴 항목. */
export interface MessageAction {
  label: string
  nicknameCode: string | null
  timeMs: number
  text: string
  items: MenuItem[]
  /** 누른 메시지 줄 — 모달이 닫히면 여기로 포커스를 돌려준다. */
  opener: HTMLElement
}

const STICK_PX = 40

const PLAYBACK_KEYS = {
  paused: 'panel.chat.playback.paused',
  resumed: 'panel.chat.playback.resumed',
  'skipped-intro': 'panel.chat.playback.skippedIntro',
  'skipped-recap': 'panel.chat.playback.skippedRecap',
} as const

/** 알림 줄 문구 — 방 종료·방장 변경·회차 바뀜·방장 재생 조작(SPEC-FDH-376 §3). */
function noticeText(notice: Notice, t: TFunction, language: string): string {
  switch (notice.type) {
    case 'ended':
      return t('panel.chat.roomEnded')
    case 'episode-changed':
      // 웹 채팅 화면의 회차 바뀜 줄(SPEC-FDH-344-chat-web §2 「재생 카드」).
      return t('cowatch.chat.episodeChangedLine', { episode: notice.label })
    case 'host-changed':
      return t('panel.chat.hostChanged', {
        nickname: notice.nickname ?? t('panel.chat.unknown'),
      })
    case 'playback':
      return notice.line === 'seeked'
        ? t('panel.chat.playback.seeked', {
            time: playbackTimeText(notice.positionMs ?? 0, language),
          })
        : t(PLAYBACK_KEYS[notice.line])
  }
}

export function MessageList({
  visible,
  onLongPress,
}: {
  visible: boolean
  onLongPress?: (action: MessageAction) => void
}) {
  const { t, i18n } = useTranslation()
  const room = useChatRoomContext()
  const { rows } = room
  const scrollRef = useRef<HTMLDivElement>(null)
  const stickRef = useRef(true)
  const [openMenu, setOpenMenu] = useState<OpenMenu | null>(null)

  // 행이 목록에서 사라지면(상한·교체·차단 숨김) 그 메뉴도 닫힌 것으로 본다.
  const open =
    openMenu && rows.some((row) => row.key === openMenu.key) ? openMenu : null

  // 자동 스크롤은 표시 목록 기준 — 숨긴 메시지가 도착해도 움직이지 않는다(FDH-243 §2 「숨김」).
  // 「챗봇」 탭을 보는 동안에는 목록이 숨어 높이가 없다 — 그사이 온 메시지는 다시 보일 때(`visible`)
  // 따라 내려간다. 숨기 직전에 맨 아래가 아니었으면 그대로 둔다(SPEC-ext-chatbot-tab §2).
  useLayoutEffect(() => {
    const el = scrollRef.current
    if (el && stickRef.current) el.scrollTop = el.scrollHeight
  }, [rows, visible])

  const onScroll = () => {
    const el = scrollRef.current
    if (el)
      stickRef.current =
        el.scrollHeight - el.scrollTop - el.clientHeight <= STICK_PX
  }

  const toggle = (key: string, kind: OpenMenu['kind']) =>
    setOpenMenu((prev) =>
      prev?.key === key && prev.kind === kind ? null : { key, kind },
    )

  return (
    <div
      ref={scrollRef}
      onScroll={onScroll}
      data-chat-scroll=""
      className="flex min-h-0 flex-1 flex-col overflow-y-auto [mask-image:linear-gradient(transparent,#000_51px)] pt-4 pb-3"
    >
      <div role="log" aria-label={t('panel.chat.list')} className="mt-auto">
        {rows.map((row) =>
          row.kind === 'notice' ? (
            <div
              key={row.key}
              className="text-secondary flex items-center gap-2.5 px-5 py-2.5 text-[12px] leading-[18px] font-medium tracking-[0.24px]"
            >
              <span className="bg-border h-px flex-1" />
              {noticeText(row.notice, t, i18n.language)}
              <span className="bg-border h-px flex-1" />
            </div>
          ) : 'messageId' in row.message && row.message.kind === 'join' ? (
            <JoinLine key={row.key} nickname={row.message.nickname} />
          ) : (
            <MessageLine
              key={row.key}
              row={row}
              room={room}
              open={open?.key === row.key ? open.kind : null}
              onToggle={(kind) => toggle(row.key, kind)}
              onClose={() => setOpenMenu(null)}
              onLongPress={onLongPress}
            />
          ),
        )}
      </div>
    </div>
  )
}

/** 입장 알림 줄 — 채팅 줄과 같은 왼쪽 여백의 아이콘 + 회색 한 줄, 닉네임만 진하게. 양옆 선이 없어 방장 변경·종료 줄과 갈린다. */
function JoinLine({ nickname }: { nickname: string | null }) {
  const { t } = useTranslation()
  const name = nickname ?? t('panel.chat.unknown')

  return (
    <p className="text-secondary flex items-center gap-1.5 px-5 py-1.5 text-[12px] leading-[18px]">
      <svg
        aria-hidden
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth={2}
        strokeLinecap="round"
        strokeLinejoin="round"
        className="size-[13px] shrink-0"
      >
        <path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4" />
        <path d="M10 17l5-5-5-5" />
        <path d="M15 12H3" />
      </svg>
      <span>
        <Trans
          i18nKey="panel.chat.joined"
          components={{
            nick: <b className="text-primary font-medium">{name}</b>,
          }}
        />
      </span>
    </p>
  )
}

interface MessageLineProps {
  row: MessageRow
  room: ChatRoomValue
  open: OpenMenu['kind'] | null
  onToggle(kind: OpenMenu['kind']): void
  onClose(): void
  onLongPress?: (action: MessageAction) => void
}

function MessageLine({
  row,
  room,
  open,
  onToggle,
  onClose,
  onLongPress,
}: MessageLineProps) {
  const { t, i18n } = useTranslation()
  const message: ChatMessage | null =
    'messageId' in row.message ? row.message : null
  const label =
    (message ? message.nickname : room.myNickname) ?? t('panel.chat.unknown')
  const failed = row.state === 'failed' || row.state === 'failed-final'
  const masked = room.isMasked(row)
  const opener = useRef<HTMLButtonElement | null>(null)

  const withMessage = message ? { ...row, message } : null
  const kickable = withMessage !== null && room.canKick(withMessage)

  // 「신고」·「차단」 — 두 메뉴가 같은 규칙을 쓴다(SPEC-FDH-239-report-ui · SPEC-FDH-243-block-ui §2).
  const items: MenuItem[] = []
  if (withMessage) {
    const report = room.reportState(row)
    if (report !== 'hidden')
      items.push({
        id: 'report',
        label:
          report === 'reported'
            ? t('panel.chat.report.reported')
            : t('panel.chat.report.menu'),
        tone: report === 'reported' ? 'disabled' : 'danger',
        onSelect: (from) => room.openReport(withMessage, from),
      })
    if (room.canBlock(withMessage))
      items.push({
        id: 'block',
        label: t('panel.chat.block.menu'),
        tone: 'danger',
        onSelect: (from) => room.openBlock(withMessage, from),
      })
    else if (room.canBlockLocked(withMessage))
      items.push({
        id: 'block',
        label: t('panel.chat.block.menu'),
        tone: 'danger',
        onSelect: () => {},
        locked: {
          hint: t('panel.chat.block.locked'),
          loginLabel: t('panel.guest.login'),
          onLogin: room.loginToBlock,
        },
      })
  }
  // 남의 확정 메시지만 닉네임을 누를 수 있다. 「•••」는 더보기에 띄울 항목이 있을 때만.
  const menuOf = !row.mine && message ? message : null
  const more = menuOf !== null && items.length > 0 && !onLongPress
  const press = useLongPress(
    menuOf !== null && items.length > 0 && onLongPress
      ? (element) =>
          onLongPress({
            label,
            nicknameCode: menuOf.nicknameCode,
            timeMs: row.timeMs,
            text: menuOf.text,
            items,
            opener: element,
          })
      : null,
  )

  return (
    <div
      {...press}
      className={`group relative flex items-baseline gap-2 py-[7px] pr-11 pl-5 ${onLongPress ? 'select-none [-webkit-touch-callout:none]' : ''}`}
    >
      <time className="text-border-strong shrink-0 text-[11px] leading-[19px] font-medium tracking-[0.22px] tabular-nums">
        {MessageTime.hhmm(row.timeMs, i18n.language)}
      </time>
      {room.isHostRow(row) && (
        // 올리면 브라우저 기본 풍선(title)으로 「방장」 — 목록이 스크롤 상자라 직접 그린 풍선은 가장자리에서 잘린다.
        <img
          src={crownIcon}
          alt={t('panel.chat.host')}
          title={t('panel.chat.host')}
          className="-mr-1 size-[13px] shrink-0"
        />
      )}
      {menuOf ? (
        <button
          type="button"
          data-chat-trigger=""
          aria-haspopup="menu"
          aria-expanded={open === 'profile'}
          onClick={(event) => {
            opener.current = event.currentTarget
            onToggle('profile')
          }}
          style={nickStyle(label)}
          className={`shrink-0 cursor-pointer text-[15px] leading-[22.5px] font-bold tracking-[-0.15px] decoration-1 underline-offset-[3px] hover:underline ${open === 'profile' ? 'underline' : ''}`}
        >
          {label}
        </button>
      ) : (
        <span
          style={nickStyle(label)}
          className="shrink-0 text-[15px] leading-[22.5px] font-bold tracking-[-0.15px]"
        >
          {label}
        </span>
      )}
      {masked && message ? (
        <span className="min-w-0 flex-1">
          <button
            type="button"
            aria-label={t('panel.chat.cleanbot.maskedAction')}
            onClick={() => room.reveal(message.messageId)}
            className="bg-mask-bg text-mask-text hover:bg-hover hover:text-primary inline-flex items-center gap-[5px] rounded-[6px] py-px pr-2 pl-1.5 align-baseline text-[13.5px] leading-[1.5] font-medium tracking-[0.135px]"
          >
            <img src={shieldMask} alt="" className="size-3" />
            {t('panel.chat.cleanbot.masked')}
          </button>
        </span>
      ) : (
        <p
          className={`min-w-0 flex-1 text-[15px] leading-[22.5px] font-medium [overflow-wrap:anywhere] ${failed ? 'text-secondary' : 'text-primary'}`}
        >
          {row.message.text}
          {failed && (
            <span className="border-brand-coral text-brand-coral ml-2 inline-block rounded-full border px-[7px] py-px align-[1px] text-[11px] leading-[17px]">
              {t('panel.chat.failed')}
            </span>
          )}
        </p>
      )}
      {more && (
        <button
          type="button"
          data-chat-trigger=""
          aria-label={t('panel.chat.more')}
          aria-haspopup="menu"
          aria-expanded={open === 'more'}
          onClick={(event) => {
            opener.current = event.currentTarget
            onToggle('more')
          }}
          // 웹 — 누르는 곳은 44px, 보이는 상자는 확장과 같은 26px다(SPEC-FDH-344-chat-web §2 「화면 배치」).
          className={`group/more absolute -top-1.5 right-0.5 flex size-11 items-center justify-center group-hover:opacity-100 focus-visible:opacity-100 ${open === 'more' ? 'text-primary opacity-100' : 'text-secondary opacity-0'}`}
        >
          <span
            aria-hidden
            className={`group-hover/more:bg-hover group-hover/more:text-primary flex size-[26px] items-center justify-center rounded-[7px] text-[15px] leading-[26px] ${open === 'more' ? 'bg-hover' : ''}`}
          >
            •••
          </span>
        </button>
      )}
      {more && open === 'more' && (
        <Menu side="right" onClose={onClose}>
          <Items items={items} opener={opener} onClose={onClose} />
        </Menu>
      )}
      {menuOf && open === 'profile' && (
        <Menu side="left" onClose={onClose}>
          <ProfileMenuContent
            label={label}
            nicknameCode={menuOf.nicknameCode}
            items={items}
            hostItems={
              kickable && withMessage
                ? [
                    {
                      id: 'kick',
                      label: t('panel.chat.kick.menu'),
                      tone: 'danger',
                      onSelect: (from) => room.openKick(withMessage, from),
                    },
                  ]
                : []
            }
            opener={opener}
            onClose={onClose}
          />
        </Menu>
      )}
    </div>
  )
}

/** 누른 요소 아래에 열고, 목록 아래 공간이 모자라면 위로 연다. 바깥 누름·Esc로 닫힌다. */
function Menu({
  side,
  onClose,
  children,
}: {
  side: 'left' | 'right'
  onClose(): void
  children: ReactNode
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [up, setUp] = useState(false)

  useLayoutEffect(() => {
    const el = ref.current
    const list = el?.closest('[data-chat-scroll]')
    if (!el || !list) return
    const measure = () => {
      // 위로 연 뒤에는 다시 재지 않는다 — 위치가 바뀌면 아래 넘침 판정도 바뀌어 오락가락한다.
      if (
        el.getBoundingClientRect().bottom > list.getBoundingClientRect().bottom
      )
        setUp(true)
    }
    measure()
    // 잠긴 「차단」을 펼치면 메뉴가 늘어난다 — 아래로 넘치면 위로 다시 연다.
    if (typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(measure)
    observer.observe(el)
    return () => observer.disconnect()
  }, [])

  useEffect(() => {
    // 웹 — 띄운 창에 그려져도 그 창에서 닫히게 메뉴가 있는 문서에 건다(SPEC-FDH-344-popout §3.2).
    const doc = ref.current?.ownerDocument ?? document
    const onDown = (event: PointerEvent) => {
      const target = event.target as Element
      if (target.closest('[data-chat-menu], [data-chat-trigger]')) return
      onClose()
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    doc.addEventListener('pointerdown', onDown)
    doc.addEventListener('keydown', onKey)
    return () => {
      doc.removeEventListener('pointerdown', onDown)
      doc.removeEventListener('keydown', onKey)
    }
  }, [onClose])

  return (
    <div
      ref={ref}
      role="menu"
      data-chat-menu=""
      className={`bg-elevated border-border-elevated absolute z-10 rounded-[12px] border p-1.5 shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.13)] ${side === 'left' ? `left-5 w-[190px] ${up ? 'bottom-full' : 'top-full'}` : `right-3 w-[150px] ${up ? 'bottom-[34px]' : 'top-[34px]'}`}`}
    >
      {children}
    </div>
  )
}
