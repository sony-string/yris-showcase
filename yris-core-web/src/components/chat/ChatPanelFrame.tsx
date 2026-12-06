import { useEffect } from 'react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatResizeHandle } from '@/components/chat/ChatResizeHandle'
import { useChatPanelStore } from '@/stores/chat-panel-store'

/**
 * 패널의 자리 — 데스크톱(`lg` 이상)은 화면 오른쪽에 붙은 도킹 패널, 그보다 좁으면 아래에서 올라온
 * 시트다(Figma `aside/가이드 챗봇` 2465:55995 · `sheet/가이드 챗봇` 2466:1285 · SD-9).
 *
 * 배치는 CSS만으로 가른다(뷰포트 폭을 JS로 읽지 않는다). 시트에는 폭 조절이 없고 스크림도 없다.
 */
// STUB(FDH-7): 가이드와 패널의 2단 레이아웃은 가이드 셸 소유인데(PRD-FDH-12 §16) 아직 자리가 없어, 패널을 화면에 고정하고 가이드 라우트가 `--chat-panel-width`만큼 오른쪽 여백을 두는 것으로 대신한다. · 회수조건: 가이드 셸이 2단 레이아웃을 내면 고정 배치와 아래 두 CSS 변수를 걷고 그 열에 넣는다.
export function ChatPanelFrame({ children }: { children: ReactNode }) {
  const { t } = useTranslation()
  const width = useChatPanelStore((state) => state.width)

  // 가이드 라우트의 오른쪽 여백과 패널 폭이 같은 변수를 본다.
  useEffect(() => {
    const root = document.documentElement
    root.style.setProperty('--chat-panel-width', `${width}px`)
    return () => {
      root.style.removeProperty('--chat-panel-width')
    }
  }, [width])

  // 셸 헤더가 고정이 아니라서, 헤더가 보이는 동안은 그 아래에서 시작하고 스크롤로 헤더가 사라지면
  // 화면 맨 위부터 채운다.
  useEffect(() => {
    const root = document.documentElement
    const header = document.querySelector('header')
    const update = () => {
      const top = Math.max(0, header?.getBoundingClientRect().bottom ?? 0)
      root.style.setProperty('--chat-panel-top', `${top}px`)
    }
    update()
    window.addEventListener('scroll', update, { passive: true })
    window.addEventListener('resize', update)
    return () => {
      window.removeEventListener('scroll', update)
      window.removeEventListener('resize', update)
      root.style.removeProperty('--chat-panel-top')
    }
  }, [])

  return (
    <aside
      aria-label={t('chat.title')}
      // 상담 버튼(`ChannelTalkLauncher`)이 이 표시를 보고 시트 위로 올라선다.
      data-chat-panel
      // 대화 상자가 닫힐 때 돌아갈 자리가 없으면 패널이 포커스를 받는다(`ChatOverlay`).
      tabIndex={-1}
      className="border-border bg-surface h-chat-sheet fixed inset-x-0 bottom-0 z-30 flex flex-col overflow-hidden rounded-t-xl border-t shadow-[0_2px_8px_0_var(--color-shadow)] outline-none lg:inset-x-auto lg:top-(--chat-panel-top) lg:right-0 lg:h-auto lg:w-(--chat-panel-width) lg:overflow-visible lg:rounded-none lg:border-t-0 lg:border-l lg:shadow-none"
    >
      <ChatResizeHandle />
      <div aria-hidden className="flex shrink-0 justify-center pt-2 lg:hidden">
        <span className="bg-border-strong h-1 w-9 rounded-full" />
      </div>
      {children}
    </aside>
  )
}
