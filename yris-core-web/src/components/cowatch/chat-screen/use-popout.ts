import { useEffect, useState } from 'react'
import { useCowatchTheme } from '@/hooks/use-cowatch-theme'
import { track } from '@/lib/analytics'
import {
  applyPopoutTheme,
  closePopout,
  openPopout,
  preparePopoutDocument,
  type PopoutKind,
} from '@/lib/cowatch/popout'

export interface Popout {
  kind: PopoutKind
  window: Window
}

/**
 * 채팅 띄우기 상태(SPEC-FDH-344-popout §2 · §5) — `null`이면 원래 탭에 채팅이 있다. 띄운 창이 닫히면(`pagehide` —
 * 닫음·`close()`·새 창 새로고침) 원래 탭으로 돌아오고, 원래 탭이 닫히거나(`pagehide`) 채팅 화면을 떠나면 띄운
 * 창을 닫는다. 띄운 창의 `data-theme`은 원래 탭 테마를 따른다(「다크 모드」·기기 설정).
 */
export function usePopout(title: string) {
  const [popout, setPopout] = useState<Popout | null>(null)
  const { theme } = useCowatchTheme()

  /** 클릭 처리기에서 곧바로 부른다 — 창을 여는 것이 첫 일이다. 열지 못하면 아무것도 바꾸지 않는다. */
  async function open(kind: PopoutKind): Promise<void> {
    if (popout !== null) return
    const opened = await openPopout(kind)
    // 방문 분석 — 띄우기를 누른 수와 브라우저가 막은 수(팝업 차단·PiP 거절).
    track('cowatch_chat_popout', {
      open_method: kind,
      open_result: opened === null ? 'blocked' : 'opened',
    })
    if (opened === null) return
    preparePopoutDocument(opened, kind === 'window' ? title : null)
    setPopout({ kind, window: opened })
  }

  useEffect(() => {
    if (popout === null) return
    const popup = popout.window
    const handleClosed = () => {
      setPopout(null)
      // 새 창을 새로 고치면 창이 남는다.
      closePopout(popup)
    }
    const handleLeave = () => closePopout(popup)
    popup.addEventListener('pagehide', handleClosed)
    window.addEventListener('pagehide', handleLeave)
    return () => {
      popup.removeEventListener('pagehide', handleClosed)
      window.removeEventListener('pagehide', handleLeave)
      closePopout(popup)
    }
  }, [popout])

  useEffect(() => {
    if (popout !== null) applyPopoutTheme(popout.window, theme)
  }, [popout, theme])

  return {
    popout,
    open,
    /** 「이 탭으로 돌려놓기」 — 창을 닫기만 한다. 돌아오는 것은 닫힘 처리가 한다. */
    restore() {
      if (popout !== null) closePopout(popout.window)
    },
  }
}
