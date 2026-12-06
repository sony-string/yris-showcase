import type { InfiniteData } from '@tanstack/react-query'
import type {
  TierComment,
  TierCommentPage,
  TierReply,
} from '@/schemas/tier-list'

/**
 * 댓글 캐시 계산 — 쪽 묶음(`InfiniteData`)을 값으로만 고친다(SPEC-FDH-392-social-web §5).
 *
 * 새 댓글 대기는 이벤트로 받은 최상위 id 집합이고, 보이는 수는 목록에 아직 없는 것만 센다 — 내가 쓴 댓글은
 * 응답을 붙이는 순간 빠진다. 답글 수는 실시간 이벤트가 올리고, 내 삭제는 이 함수들이 반영한다.
 */

export type TierCommentsData = InfiniteData<TierCommentPage>

function topComments(data: TierCommentsData | undefined): TierComment[] {
  return data?.pages.flatMap((page) => page.comments) ?? []
}

/** 새 댓글 N — 이벤트로 받은 최상위 id 가운데 목록에 없는 것. */
export function countUnseen(
  unseen: ReadonlySet<number>,
  data: TierCommentsData | undefined,
): number {
  const loaded = new Set(topComments(data).map((comment) => comment.id))
  return [...unseen].filter((id) => !loaded.has(id)).length
}

/** 목록의 가장 새 최상위 댓글 id — 없으면 null. */
export function newestTopId(data: TierCommentsData | undefined): number | null {
  const ids = topComments(data).map((comment) => comment.id)
  return ids.length === 0 ? null : Math.max(...ids)
}

function mapComments(
  data: TierCommentsData,
  update: (comments: TierComment[]) => TierComment[],
): TierCommentsData {
  return {
    ...data,
    pages: data.pages.map((page) => ({
      ...page,
      comments: update(page.comments),
    })),
  }
}

/** 새 최상위 댓글을 첫 쪽 맨 위에 붙인다 — 이미 있는 id는 뺀다. 최신순을 지킨다. */
export function prependComments(
  data: TierCommentsData,
  comments: readonly TierComment[],
): TierCommentsData {
  const loaded = new Set(topComments(data).map((comment) => comment.id))
  const fresh = comments
    .filter((comment) => !loaded.has(comment.id))
    .sort((a, b) => b.id - a.id)
  if (fresh.length === 0) return data
  const [first, ...rest] = data.pages
  if (first === undefined) return data
  return {
    ...data,
    pages: [{ ...first, comments: [...fresh, ...first.comments] }, ...rest],
  }
}

function updateParent(
  data: TierCommentsData,
  parentId: number,
  update: (parent: TierComment) => TierComment,
): TierCommentsData {
  return mapComments(data, (comments) =>
    comments.map((comment) =>
      comment.id === parentId ? update(comment) : comment,
    ),
  )
}

/** 답글 이벤트 — 목록에 있는 부모의 답글 수를 하나 올린다. */
export function bumpReplyCount(
  data: TierCommentsData,
  parentId: number,
): TierCommentsData {
  return updateParent(data, parentId, (parent) => ({
    ...parent,
    replyCount: parent.replyCount + 1,
  }))
}

/** 받은(또는 쓴) 답글을 부모의 답글에 붙인다 — 이미 있는 id는 빼고 오래된순(id 순)을 지킨다. */
export function appendReplies(
  data: TierCommentsData,
  parentId: number,
  replies: readonly TierReply[],
): TierCommentsData {
  return updateParent(data, parentId, (parent) => {
    const shown = new Set(parent.replies.map((reply) => reply.id))
    const fresh = replies.filter((reply) => !shown.has(reply.id))
    return fresh.length === 0
      ? parent
      : {
          ...parent,
          replies: [...parent.replies, ...fresh].sort((a, b) => a.id - b.id),
        }
  })
}

/**
 * 「답글 더 보기」의 기준 id — 목록에서 받은 답글 가운데 마지막이다. 방금 이 화면에서 단 답글은 아직 받지 않은 답글보다
 * 뒤에 있어 기준에서 뺀다(빼지 않으면 그 사이 답글을 영영 못 받는다). 받은 답글이 없으면 처음부터 받는다.
 */
export function repliesCursor(
  comment: TierComment,
  posted: ReadonlySet<number>,
): number | null {
  return (
    comment.replies.filter((reply) => !posted.has(reply.id)).at(-1)?.id ?? null
  )
}

/**
 * 삭제 반영 — 답글이 남은 최상위 댓글은 「삭제된 댓글」로 두고, 답글 없는 최상위 댓글은 빼고, 답글은 빼면서 부모의
 * 답글 수를 하나 내린다(ARCH §5 「댓글」의 목록 규칙과 같다).
 */
export function removeComment(
  data: TierCommentsData,
  target: { id: number; parentId: number | null },
): TierCommentsData {
  if (target.parentId !== null) {
    return updateParent(data, target.parentId, (parent) => ({
      ...parent,
      replyCount: Math.max(0, parent.replyCount - 1),
      replies: parent.replies.filter((reply) => reply.id !== target.id),
    }))
  }
  return mapComments(data, (comments) =>
    comments.flatMap((comment) => {
      if (comment.id !== target.id) return [comment]
      if (comment.replyCount === 0) return []
      return [{ ...comment, deleted: true, author: null, body: null }]
    }),
  )
}

/** 「답글 n개 더 보기」의 n — 서버 답글 수에서 보인 답글 수를 뺀다. */
export function hiddenReplyCount(comment: TierComment): number {
  return Math.max(0, comment.replyCount - comment.replies.length)
}
