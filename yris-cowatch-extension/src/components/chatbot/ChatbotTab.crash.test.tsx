import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { ChatbotTab } from '@/components/chatbot/ChatbotTab'

/**
 * 챗봇 본문의 오류 경계(SPEC-ext-chatbot-tab §2 「오류 격리」 · PRD-ext-chatbot NFR-2). 렌더 예외는 조회 ·
 * 전송 실패와 달리 화면이 스스로 그리지 못하므로, 챗봇 화면 자리에 던지는 대역을 세워 경계만 본다.
 */

const session = vi.hoisted(() => ({ crashes: true }))
vi.mock('@/components/chatbot/ChatPanelSession', () => ({
  ChatPanelSession: () => {
    if (session.crashes) throw new Error('챗봇 화면 렌더 예외')
    return <p>챗봇 화면</p>
  },
}))

describe('<ChatbotTab /> 오류 경계', () => {
  it('챗봇 본문 렌더 중 예외가 나면 그 자리에만 오류 문구와 「다시 시도」를 그린다', async () => {
    // React가 경계가 잡은 예외를 console.error로 남긴다 — 이 케이스가 일부러 낸 것이다.
    vi.spyOn(console, 'error').mockImplementation(() => {})
    render(
      <>
        <p>채팅 자리</p>
        <ChatbotTab
          animeId={9}
          current={{ season: 2, episode: 5 }}
          animeTitle="진격의 거인"
          onLogin={() => {}}
        />
      </>,
    )

    expect(screen.getByRole('alert')).toHaveTextContent(
      '답변을 가져오지 못했어요. 잠시 뒤 다시 시도해 주세요.',
    )
    expect(screen.getByText('채팅 자리')).toBeInTheDocument()

    session.crashes = false
    await userEvent.click(screen.getByRole('button', { name: '다시 시도' }))

    expect(screen.getByText('챗봇 화면')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).toBeNull()
    vi.restoreAllMocks()
  })
})
