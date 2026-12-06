import { InternationalizationProvider } from '@astryxdesign/core/i18n'
import { BlockStoreProvider } from '@/components/chat/BlockStoreProvider'
import { PanelBody } from '@/components/PanelBody'
import { useLanguage } from '@/hooks/use-language'
import { usePanelStartup } from '@/hooks/use-panel-startup'
import { RealtimeProvider } from '@/realtime/react'

/**
 * 사이드 패널 틀(SPEC-FDH-234-ext-shell §3.1 · ARCH §3). 본문은 계정 상태와 연 방 목록이 고르는
 * 화면 하나(§5.2). 언어 선택란은 채팅 머리줄의 설정 패널에 있다(`ChatHeader`).
 */
export function PanelShell() {
  const { language } = useLanguage()
  usePanelStartup()

  return (
    <InternationalizationProvider locale={language}>
      <div className="bg-body flex h-screen flex-col">
        {/* ext-connection(FDH-278)의 RealtimeProvider가 이 본문을 감싼다(SPEC-FDH-234-ext-connection §6). */}
        <main className="flex min-h-0 flex-1 flex-col overflow-y-auto">
          <RealtimeProvider>
            {/* 차단 목록은 방 화면보다 위 — 방을 옮겨도 남는다(SPEC-FDH-243-block-ui §3.4). */}
            <BlockStoreProvider>
              <PanelBody />
            </BlockStoreProvider>
          </RealtimeProvider>
        </main>
      </div>
    </InternationalizationProvider>
  )
}
