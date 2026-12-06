import { Link } from '@tanstack/react-router'
import { BUTTON } from '../-cowatch-titles/ui'
import { BOT_MESSAGES } from './messages'

/** 404 안내 — 상세·설정 바꾸기가 같이 쓴다. 다시 받기는 조회 옵션이 멈춘다. */
export function BotNotFound() {
  return (
    <section className="flex flex-col items-start gap-3 py-16">
      <p className="text-primary text-[14px] font-bold">
        {BOT_MESSAGES.botNotFound}
      </p>
      <Link to="/cowatch/bots" className={BUTTON.outline}>
        {BOT_MESSAGES.backToList}
      </Link>
    </section>
  )
}

/** 봇 서버 연결 실패 안내 — 「새로고침」·「봇 방 목록으로」만(상세·설정 바꾸기). */
export function BotServerUnreachable({ onRefresh }: { onRefresh: () => void }) {
  return (
    <section role="status" className="flex flex-col items-start gap-3 py-16">
      <p className="text-primary text-[14px] font-bold">
        {BOT_MESSAGES.unreachable}
      </p>
      <div className="flex gap-2">
        <button type="button" className={BUTTON.outline} onClick={onRefresh}>
          {BOT_MESSAGES.refresh}
        </button>
        <Link to="/cowatch/bots" className={BUTTON.outline}>
          {BOT_MESSAGES.backToList}
        </Link>
      </div>
    </section>
  )
}
