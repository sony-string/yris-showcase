import type { TierBoard } from '@/schemas/tier-list'
import { BUTTON, TABLE } from '../-cowatch-titles/ui'
import { relativeTime } from '../-cowatch-titles/display'
import { TIER_MESSAGES } from './messages'
import { BoardLink, DANGER_SMALL } from './ui'

/**
 * 티어표 표 — 받은 순서(최신순) 그대로 그린다. 제목 사후 수정은 「멋진 티어표로 바꾸기」가 주 단추이고,
 * 「직접 입력」은 그 옆의 덜 눈에 띄는 보조 단추다. 「삭제」는 작품 표와 같은 위험 단추다.
 */
export function BoardTable({
  boards,
  busyIds,
  onDefaultTitle,
  onInputTitle,
  onDelete,
}: {
  boards: TierBoard[]
  busyIds: ReadonlySet<string>
  onDefaultTitle: (board: TierBoard) => void
  onInputTitle: (board: TierBoard) => void
  onDelete: (board: TierBoard) => void
}) {
  return (
    <table className={TABLE.table} aria-label="티어표">
      <thead>
        <tr className={TABLE.headRow}>
          <th scope="col" className={TABLE.th}>
            제목
          </th>
          <th scope="col" className={`${TABLE.th} w-16`}>
            댓글
          </th>
          <th scope="col" className={`${TABLE.th} w-20`}>
            만든 때
          </th>
          <th scope="col" className={`${TABLE.th} w-[220px] text-right`}>
            제목 바꾸기
          </th>
          <th scope="col" className={`${TABLE.th} w-16 text-right`}>
            삭제
          </th>
        </tr>
      </thead>
      <tbody>
        {boards.map((board) => {
          const isBusy = busyIds.has(board.boardId)
          return (
            <tr
              key={board.boardId}
              aria-label={board.title}
              className={TABLE.row}
            >
              <td className={TABLE.td}>
                <BoardLink boardId={board.boardId} boardTitle={board.title} />
              </td>
              <td className={`${TABLE.td} text-secondary`}>
                {board.commentCount}
              </td>
              <td className={`${TABLE.td} text-secondary whitespace-nowrap`}>
                {relativeTime(board.createdAt)}
              </td>
              <td className={`${TABLE.td} text-right`}>
                <div className="flex justify-end gap-1.5">
                  <button
                    type="button"
                    className={BUTTON.smallDark}
                    disabled={isBusy}
                    onClick={() => onDefaultTitle(board)}
                  >
                    {TIER_MESSAGES.defaultTitle}
                  </button>
                  <button
                    type="button"
                    className={BUTTON.small}
                    disabled={isBusy}
                    onClick={() => onInputTitle(board)}
                  >
                    {TIER_MESSAGES.inputTitle}
                  </button>
                </div>
              </td>
              <td className={`${TABLE.td} text-right`}>
                <button
                  type="button"
                  className={DANGER_SMALL}
                  disabled={isBusy}
                  onClick={() => onDelete(board)}
                >
                  삭제
                </button>
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}
