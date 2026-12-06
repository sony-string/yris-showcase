import { afterEach, describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { resetCurationMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { ApiError } from '@/lib/fetch-client'
import {
  applyPublishedSet,
  createCurationSection,
  fetchCurationReleases,
  fetchCurations,
  saveCurationSection,
} from './curation'

const NEW_SECTION = {
  slug: 'new-section',
  title: { ko: '새 큐레이션', en: null },
  subtitle: { ko: null, en: null },
  items: [],
}

afterEach(() => {
  resetCurationMocks()
})

describe('fetchCurations', () => {
  it('게시 중을 순서대로 앞에, 보관을 뒤에 둔 서버 정렬을 그대로 받는다', async () => {
    const { sections } = await fetchCurations()

    expect(sections.map((section) => section.publishedOrder)).toStrictEqual([
      1,
      2,
      null,
      null,
    ])
  })

  it('계약에 없는 모양의 응답이면 throw 한다', async () => {
    server.use(
      http.get('*/v1/curations', () =>
        HttpResponse.json({ sections: [{ sectionId: 1 }] }),
      ),
    )

    await expect(fetchCurations()).rejects.toThrow()
  })
})

describe('fetchCurationReleases', () => {
  it('반영 이벤트를 시간 역순으로 받는다', async () => {
    const { items } = await fetchCurationReleases()

    expect(items.map((event) => event.eventId)).toStrictEqual([55, 54, 53])
  })

  it('서버 오류면 throw 한다', async () => {
    server.use(
      http.get(
        '*/v1/curation-releases',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await expect(fetchCurationReleases()).rejects.toThrow()
  })
})

describe('createCurationSection', () => {
  it('보관 상태로 만들어진 섹션을 본문째 돌려준다', async () => {
    const created = await createCurationSection(NEW_SECTION)

    expect(created.publishedOrder).toBeNull()
    expect(created.slug).toBe('new-section')
  })

  it('슬러그가 겹치면 카탈로그 슬러그를 실은 오류를 던진다', async () => {
    await expect(
      createCurationSection({ ...NEW_SECTION, slug: 'weekly-picks' }),
    ).rejects.toThrow(ApiError)

    const error = await createCurationSection({
      ...NEW_SECTION,
      slug: 'weekly-picks',
    }).catch((thrown: unknown) => thrown)

    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).type).toBe('slug-conflict')
  })
})

describe('saveCurationSection', () => {
  it('게시 중 섹션의 슬러그 변경을 거절한 사유를 실어 던진다', async () => {
    const error = await saveCurationSection(41, {
      ...NEW_SECTION,
      slug: 'renamed-slug',
      title: { ko: '이번 주 신작 픽', en: null },
    }).catch((thrown: unknown) => thrown)

    expect((error as ApiError).type).toBe('section-published')
  })
})

describe('applyPublishedSet', () => {
  it('배열 순서를 그대로 실어 보내고 게시 순서로 반영된다', async () => {
    await applyPublishedSet([7, 41])

    const { sections } = await fetchCurations()
    expect(
      sections
        .filter((section) => section.publishedOrder !== null)
        .map((section) => section.sectionId),
    ).toStrictEqual([7, 41])
  })

  it('빈 배열도 반영되어 게시 구성이 비워진다', async () => {
    await applyPublishedSet([])

    const { sections } = await fetchCurations()
    expect(sections.every((section) => section.publishedOrder === null)).toBe(
      true,
    )
  })

  it('사라진 섹션이 섞이면 전체를 거절한다', async () => {
    const error = await applyPublishedSet([41, 999]).catch(
      (thrown: unknown) => thrown,
    )

    expect((error as ApiError).status).toBe(400)
  })
})
