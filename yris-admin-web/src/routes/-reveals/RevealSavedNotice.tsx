import { Link } from '@tanstack/react-router'
import { REVEAL_MESSAGES, savedRevisitTail } from './messages'

/**
 * 저장 뒤 안내 막대 — 챗봇은 바로, 가이드는 반영 실행 때 바뀐다는 것과 반영 실행 자리를 알린다. 다음
 * 저장·쪽 이동·종류 전환 전까지 남는다.
 */
export function RevealSavedNotice({
  animeId,
  adminEdited,
}: {
  animeId: number
  adminEdited: number
}) {
  return (
    <div className="border-success/40 bg-success-muted/40 flex flex-wrap items-center justify-between gap-3 rounded-[10px] border px-4 py-3">
      <p
        role="status"
        className="text-success flex items-center gap-2 text-[13px] font-bold"
      >
        <span
          aria-hidden="true"
          className="bg-success inline-block h-[8px] w-[8px] rounded-full"
        />
        {REVEAL_MESSAGES.saved}
        {savedRevisitTail(adminEdited)}
      </p>
      <Link
        to="/anime/$animeId/overviews"
        params={{ animeId: String(animeId) }}
        className="text-brand-coral text-[13px] font-bold"
      >
        {REVEAL_MESSAGES.applyLink}
      </Link>
    </div>
  )
}
