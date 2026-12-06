import type { CommentResultText } from './comment-result'

interface CommentResultTagProps {
  text: CommentResultText
}

/**
 * 게임 결과 한 줄 — 게임 이름 꼬리표(결과 카드의 레버리지 꼬리표와 같은 모양)와 그 결과. 두 게임 훈수가 한 목록에
 * 모이므로 꼬리표로 어느 게임 결과인지 가른다. 훈수 줄과 쓰기 칸의 안내가 같이 쓴다.
 */
export function CommentResultTag({ text }: CommentResultTagProps) {
  return (
    <p className="m-0 flex flex-wrap items-center gap-x-1.5 gap-y-1 text-xs leading-snug font-bold text-(--ku-ink)">
      <span className="rounded-md border-2 border-(--ku-ink) bg-(--ku-bg) px-1.5 py-0.5 leading-none font-extrabold">
        {text.game}
      </span>
      <span className="break-keep">{text.detail}</span>
    </p>
  )
}
