import { describe, expect, it } from 'vitest'
import type { InfiniteData } from '@tanstack/react-query'
import type { FactPage, FactSubject } from '@/schemas/fact-list'
import { mergeFactPage } from './use-fact-subject-refresh'

function subject(subjectKey: string, labelEn = subjectKey): FactSubject {
  return {
    block: 'clue-board',
    subjectKey,
    labelEn,
    labelKo: null,
    foldKeys: [subjectKey],
    hasRisk: false,
    firstEpisode: 1,
    facts: [],
  }
}

function page(
  subjects: FactSubject[],
  summary: Partial<FactPage['summary']> = {},
): FactPage {
  return {
    subjects,
    entityNames: {},
    requiredBlockFacts: {},
    summary: {
      pendingSourceCommandCount: 4,
      failedSourceCommandCount: 1,
      readOnlyHiddenCount: 2,
      ...summary,
    },
    nextCursor: null,
  }
}

const data: InfiniteData<FactPage, string | null> = {
  pages: [page([subject('a'), subject('b')]), page([subject('c')])],
  pageParams: [null, 'cursor-2'],
}

describe('mergeFactPage', () => {
  it('그 대상이 든 쪽에서 대상을 바꾸고 다른 쪽 대상은 그대로 둔다', () => {
    const fresh = page([subject('c', 'C renamed')], {
      pendingSourceCommandCount: 3,
    })

    const merged = mergeFactPage(data, fresh, {
      block: 'clue-board',
      subjectKey: 'c',
    })

    expect(merged.pages[1].subjects[0].labelEn).toBe('C renamed')
    expect(merged.pages[0].subjects[0]).toBe(data.pages[0].subjects[0])
  })

  it('새 응답이 비면 그 대상을 뺀다', () => {
    const merged = mergeFactPage(data, page([]), {
      block: 'clue-board',
      subjectKey: 'b',
    })

    expect(
      merged.pages[0].subjects.map((item) => item.subjectKey),
    ).toStrictEqual(['a'])
  })

  it('대기·소화 실패 수 두 칸만 모든 쪽에 쓰고 숨긴 곡 수는 원래 쪽 값을 둔다', () => {
    const fresh = page([], {
      pendingSourceCommandCount: 3,
      failedSourceCommandCount: 0,
      readOnlyHiddenCount: 0,
    })

    const merged = mergeFactPage(data, fresh, null)

    expect(merged.pages.map((item) => item.summary)).toStrictEqual([
      {
        pendingSourceCommandCount: 3,
        failedSourceCommandCount: 0,
        readOnlyHiddenCount: 2,
      },
      {
        pendingSourceCommandCount: 3,
        failedSourceCommandCount: 0,
        readOnlyHiddenCount: 2,
      },
    ])
  })

  it('이름·필수 블록 수는 그 대상이 든 쪽에만 합친다', () => {
    const fresh: FactPage = {
      ...page([subject('a')]),
      entityNames: { x: { en: 'X', ko: null } },
      requiredBlockFacts: { '1:timeline': { active: 1, pendingRemoval: 0 } },
    }

    const merged = mergeFactPage(data, fresh, {
      block: 'clue-board',
      subjectKey: 'a',
    })

    expect(merged.pages[0].entityNames).toStrictEqual({
      x: { en: 'X', ko: null },
    })
    expect(merged.pages[1].entityNames).toStrictEqual({})
    expect(merged.pages[1].requiredBlockFacts).toStrictEqual({})
  })
})
