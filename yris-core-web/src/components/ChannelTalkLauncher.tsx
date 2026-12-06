import { useTranslation } from 'react-i18next'
import { openChannelMessenger } from '@/lib/channel-talk'
import { useChannelTalkStore } from '@/stores/channel-talk-store'

/** 안 읽은 수를 숫자로 다 쓰는 상한 — 넘으면 `99+`다. */
const MAX_BADGE_COUNT = 99

/**
 * 버튼 그림 — 보라 원 안의 고양이 말풍선. 받은 원본(1254px, 흰 바탕)에서 원만 잘라 192px로 줄이고 원 바깥을
 * 투명하게 했다. 버튼 지름(56 · 좁으면 48)의 3배 남짓이라 고해상도 화면에서도 흐리지 않다.
 */
const ICON_SRC = '/images/support-chat-icon.png'

/**
 * 채널톡 상담 버튼 — 채널톡 기본 버튼 대신 셸이 그린다(`lib/channel-talk.ts`). 부팅에 성공한 뒤에 서고, 유럽
 * 방문자처럼 부팅을 미뤄 둔 경우에는 처음부터 서서 누를 때 싣는다.
 *
 * 평소에는 화면 오른쪽 아래다. 가이드에서는 챗봇과 자리를 나눈다 — 셸(`group/shell`)이 품은 챗봇 부품의
 * 표시(`data-chat-*`)를 보고 CSS만으로 옮겨 간다(가이드의 2단 배치를 `data-page`로 가르는 것과 같은 방식).
 * - 넓은 화면: 챗봇 패널이 열리면 패널 폭만큼 왼쪽으로 비켜선다. 폭은 끌어서 바뀌므로 패널이 내는
 *   `--chat-panel-width`를 그대로 본다 — 끄는 동안에도 패널 경계를 따라온다.
 * - 좁은 화면: 오른쪽 아래는 입력바의 보내기 버튼 자리라 입력바 위에 선다. 첫 강조 말풍선이 뜨면 말풍선 위로,
 *   시트가 열리면 시트 위로 올라가고, 사라지면 돌아온다. 입력바가 푸터에 밀려 숨는 동안은 오른쪽 아래로 내려온다.
 *
 * 이벤트 「내 애니 시청 유형」(`data-page=event-watch-type`)에서는 서지 않는다 — 공유로 들어온 사람에게 서비스
 * 화면이 아니라 콘텐츠로 보이게 하려는 화면이다.
 */
export function ChannelTalkLauncher() {
  const { t } = useTranslation()
  const status = useChannelTalkStore((state) => state.status)
  const isMessengerOpen = useChannelTalkStore((state) => state.isMessengerOpen)
  const unread = useChannelTalkStore((state) => state.unread)
  const alert = useChannelTalkStore((state) => state.alert)

  // 메신저가 열려 있는 동안은 물러선다 — 채널톡이 메신저 아래 오른쪽에 자기 닫기 버튼을 띄우고, 메신저 자리는
  // SDK가 정해 옮길 수 없다. 챗봇 패널이 열린 가이드에서 이 버튼이 남으면 닫기 수단이 두 개로 보인다.
  if (status === 'off' || isMessengerOpen) return null

  const label =
    alert > 0
      ? t('channelTalk.launcherWithCount', { count: alert })
      : unread > 0
        ? t('channelTalk.launcherWithUnread')
        : t('channelTalk.launcher')
  return (
    <button
      type="button"
      onClick={openChannelMessenger}
      aria-label={label}
      aria-busy={status === 'booting' || undefined}
      // 좁은 화면의 자리 셋 — 입력바(아래 16 · 높이 52) 위 12px, 말풍선(아래 82 · 높이는 `ChatInputBar`가 낸다) 위
      // 12px, 시트 위 12px. 말풍선이 떠 있으면 입력바도 함께 있어 두 규칙이 같이 걸리므로 말풍선 쪽을 `!`로 앞세운다.
      // 시트가 열리면 입력바와 말풍선은 사라진다. 위아래로만 미끄러진다 — 패널 폭을 끄는 동안 좌우가 늦게 따라오지 않게.
      className="fixed right-4 bottom-4 z-20 flex size-12 rounded-full shadow-[0_2px_8px_0_var(--color-shadow)] transition-[bottom] duration-200 group-has-[[data-page=event-watch-type]]/shell:hidden hover:opacity-90 motion-reduce:transition-none max-lg:group-has-[[data-chat-input-bar]:not([inert])]/shell:bottom-20 max-lg:group-has-[[data-chat-nudge]:not([inert])]/shell:bottom-[calc(var(--chat-nudge-height,0px)+5.875rem)]! max-lg:group-has-[[data-chat-panel]]/shell:bottom-[calc(var(--spacing-chat-sheet)+0.75rem)] lg:right-[calc(var(--chat-panel-width,0px)+1.5rem)] lg:bottom-6 lg:size-14 pointer-coarse:group-has-[[data-page=cowatch-chat]]/shell:hidden pointer-coarse:group-has-[[data-page=tier-board]]/shell:hidden"
    >
      {/* 이름은 버튼의 `aria-label`이 진다 — 그림은 꾸밈이다. */}
      <img
        src={ICON_SRC}
        alt=""
        draggable={false}
        className="size-full rounded-full"
      />
      {alert > 0 ? (
        <span
          aria-hidden
          className="bg-error text-on-error absolute -top-1 -right-1 flex h-5 min-w-5 items-center justify-center rounded-full px-1 text-xs leading-none font-bold"
        >
          {alert > MAX_BADGE_COUNT ? `${MAX_BADGE_COUNT}+` : alert}
        </span>
      ) : unread > 0 ? (
        <span
          aria-hidden
          className="bg-error absolute top-0 right-0 size-3 rounded-full"
        />
      ) : null}
    </button>
  )
}
