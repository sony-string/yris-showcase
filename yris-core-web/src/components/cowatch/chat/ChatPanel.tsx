import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import { Composer } from '@/components/cowatch/chat/Composer'
import {
  MessageList,
  type MessageAction,
} from '@/components/cowatch/chat/MessageList'

/** 불러오는 동안 목록 자리에 그리는 자리 줄의 본문 폭(px). */
const SKELETON_WIDTHS = [
  160, 200, 130, 180, 120, 210, 150, 190, 100, 160, 140, 200, 120, 170,
]

/**
 * P01 채팅 화면(SPEC-FDH-237-chat-ui · ARCH-FDH-237 §3 ChatPanel). `RoomFrame` 본문 자리에 들고,
 * 상태는 바깥 `ChatRoom`이 준다.
 *
 * 차단 목록을 받기 전엔 목록 자리에 문구만 두고 입력창을 잠근다 — 차단한 사람의 메시지가 잠깐이라도
 * 보이지 않게(SPEC-FDH-243-block-ui §2 「불러오기 전 화면」). 그동안에도 채팅 구독·조회는 그대로 간다.
 *
 * `visible`은 방 화면의 탭이 이 본문을 보이고 있는지다 — 「챗봇」 탭을 보는 동안에는 마운트된 채
 * 숨어 있다(SPEC-ext-chatbot-tab §2). 목록이 다시 보일 때 맨 아래를 맞추는 데 쓴다.
 *
 * 웹 채팅 화면(SPEC-FDH-344-chat-web §2 「화면 배치」)이 더한 자리 셋 — `beforeComposer`(목록과 입력 영역 사이,
 * 휴대폰 배치의 재생 카드), `composerLeading`(입력창 왼쪽, ⋯ 방 메뉴), `onMessageLongPress`(휴대폰 배치의
 * 길게 누름).
 */
export function ChatPanel({
  visible = true,
  beforeComposer,
  composerLeading,
  onMessageLongPress,
}: {
  visible?: boolean
  beforeComposer?: ReactNode
  composerLeading?: ReactNode
  onMessageLongPress?: (action: MessageAction) => void
}) {
  const { t } = useTranslation()
  const { blockState } = useChatRoomContext()

  return (
    <div className="bg-surface flex h-full min-h-0 flex-col">
      {blockState === 'ready' ? (
        <MessageList visible={visible} onLongPress={onMessageLongPress} />
      ) : (
        // 목록 올 자리에 자리 줄을 은은하게 깜빡이고 가운데에 도는 표시를 둔다 — Figma에 없어 시안
        // C8KdyaC4bfrhznGiQ8FbZ6 L1·L2. 동작 줄이기 설정이면 멈춘다.
        <div className="relative flex min-h-0 flex-1 flex-col justify-end overflow-hidden pt-4 pb-3">
          <div
            aria-hidden
            className="flex flex-col [mask-image:linear-gradient(transparent,#000_51px)] motion-safe:animate-pulse"
          >
            {SKELETON_WIDTHS.map((width, index) => (
              <div
                key={index}
                className="flex items-center gap-2 py-[11px] pr-11 pl-5"
              >
                <span className="bg-hover h-2.5 w-7 shrink-0 rounded-full" />
                <span className="bg-hover h-3.5 w-10 shrink-0 rounded-full" />
                <span
                  className="bg-hover h-3.5 rounded-full"
                  style={{ width }}
                />
              </div>
            ))}
          </div>
          <p
            role="status"
            className="bg-elevated border-border text-secondary absolute top-1/2 left-1/2 flex max-w-[calc(100%-40px)] -translate-x-1/2 -translate-y-1/2 items-center gap-2 rounded-[14px] border px-3.5 py-2 text-[13.5px] leading-[1.5] font-medium shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.08)]"
          >
            <span
              aria-hidden
              className="border-border size-3.5 shrink-0 rounded-full border-2 border-t-[var(--color-text-secondary)] motion-safe:animate-spin"
            />
            {blockState === 'loading'
              ? t('panel.chat.loading')
              : t('panel.chat.loadRetrying')}
          </p>
        </div>
      )}
      {beforeComposer}
      <Composer leading={composerLeading} />
    </div>
  )
}
