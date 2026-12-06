import { describe, expect, it } from 'vitest'
import type { TierComment, TierReply } from '@/schemas/tier-list'
import {
  appendReplies,
  bumpReplyCount,
  countUnseen,
  hiddenReplyCount,
  newestTopId,
  prependComments,
  removeComment,
  repliesCursor,
  type TierCommentsData,
} from './tier-comments'

function reply(id: number, parentId: number): TierReply {
  return {
    id,
    parentId,
    author: { name: 'ㅇㅇ', member: false },
    body: `답글 ${id}`,
    deleted: false,
    mine: false,
    createdAt: '2026-10-29T00:00:00Z',
  }
}

function comment(
  id: number,
  replies: TierReply[] = [],
  replyCount = replies.length,
): TierComment {
  return {
    ...reply(id, 0),
    parentId: null,
    body: `댓글 ${id}`,
    replyCount,
    replies,
  }
}

function data(...comments: TierComment[]): TierCommentsData {
  return { pages: [{ comments, nextBefore: null }], pageParams: [null] }
}

function firstPage(value: TierCommentsData): TierComment[] {
  return value.pages[0]?.comments ?? []
}

describe('새 댓글', () => {
  it('최상위 이벤트 2 · 답글 이벤트 1이면 새 댓글 2개, 부모 답글 수 +1', () => {
    const list = data(comment(10, [reply(11, 10)]))
    const unseen = new Set([20, 21])

    expect(countUnseen(unseen, list)).toBe(2)
    expect(firstPage(bumpReplyCount(list, 10))[0]?.replyCount).toBe(2)
  })

  it('내가 쓴 댓글은 응답을 붙이는 순간 새 댓글 수에서 빠진다', () => {
    const unseen = new Set([20])
    const posted = prependComments(data(comment(10)), [comment(20)])

    expect(countUnseen(unseen, posted)).toBe(0)
    expect(newestTopId(posted)).toBe(20)
  })

  it('새 댓글은 첫 쪽 맨 위에 최신순으로 붙고, 이미 있는 id는 다시 붙지 않는다', () => {
    const list = prependComments(data(comment(10)), [
      comment(12),
      comment(10),
      comment(13),
    ])

    expect(firstPage(list).map((c) => c.id)).toEqual([13, 12, 10])
  })
})

describe('삭제 반영', () => {
  it('답글 있는 최상위 댓글을 지우면 「삭제된 댓글」로 남는다', () => {
    const list = removeComment(data(comment(10, [reply(11, 10)])), {
      id: 10,
      parentId: null,
    })

    expect(firstPage(list)[0]).toMatchObject({
      id: 10,
      deleted: true,
      author: null,
      body: null,
    })
    expect(firstPage(list)[0]?.replies).toHaveLength(1)
  })

  it('답글 없는 최상위 댓글은 목록에서 빠지고, 답글을 지우면 부모 답글 수가 하나 준다', () => {
    const list = data(
      comment(10),
      comment(20, [reply(21, 20), reply(22, 20)], 5),
    )

    expect(
      firstPage(removeComment(list, { id: 10, parentId: null })).map(
        (c) => c.id,
      ),
    ).toEqual([20])
    const parent = firstPage(removeComment(list, { id: 21, parentId: 20 }))[1]
    expect(parent?.replies.map((r) => r.id)).toEqual([22])
    expect(parent?.replyCount).toBe(4)
  })

  it('답글 n개 더 보기의 n은 서버 답글 수에서 보인 답글 수를 뺀 값이다', () => {
    expect(
      hiddenReplyCount(
        comment(10, [reply(11, 10), reply(12, 10), reply(13, 10)], 5),
      ),
    ).toBe(2)
  })
})

describe('답글 더 보기', () => {
  it('이 화면에서 단 답글은 기준에서 빼서, 그 사이에 숨은 답글을 받는다', () => {
    const parent = comment(10, [reply(11, 10), reply(12, 10), reply(13, 10)], 6)
    const list = appendReplies(data(parent), 10, [reply(40, 10)])
    const withMine = firstPage(list)[0]

    expect(withMine && repliesCursor(withMine, new Set([40]))).toBe(13)
    const loaded = firstPage(
      appendReplies(list, 10, [reply(14, 10), reply(15, 10), reply(40, 10)]),
    )[0]
    expect(loaded?.replies.map((r) => r.id)).toEqual([11, 12, 13, 14, 15, 40])
  })

  it('받은 답글이 없으면 처음부터 받는다(null)', () => {
    expect(
      repliesCursor(comment(10, [reply(40, 10)], 2), new Set([40])),
    ).toBeNull()
    expect(repliesCursor(comment(10, [], 1), new Set())).toBeNull()
  })
})
