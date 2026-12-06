import { AlertIcon } from '@/components/chatbot/ChatIcons'
import { ChatButton } from '@/components/chatbot/ChatButton'

/**
 * 안내 상자 — 끊긴 답변 · 못 보냄 · 전송 거절에 같은 모양을 쓴다(Figma `FDH12/InlineNotice` 4056:856).
 * 버튼이 없으면 문구만 선다.
 */
export function ChatNotice({
  message,
  action,
}: {
  message: string
  action?: { label: string; onClick: () => void; isDisabled?: boolean }
}) {
  return (
    <div
      role="alert"
      className="border-border flex w-full items-center gap-2 rounded-md border py-1.5 pr-1.5 pl-3"
    >
      <AlertIcon className="text-error size-4 shrink-0" />
      <p className="text-primary min-w-0 flex-1 text-sm leading-5 font-medium">
        {message}
      </p>
      {action ? (
        <ChatButton
          className="h-9"
          onClick={action.onClick}
          disabled={action.isDisabled}
        >
          {action.label}
        </ChatButton>
      ) : null}
    </div>
  )
}
