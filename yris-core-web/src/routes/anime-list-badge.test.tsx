import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import styles from '@/styles.css?raw'

/** 카드 한 장 — `extra`에 없는 선택 키는 응답에서 아예 빠진다(구서버 응답). */
function card(
  animeId: number,
  title: string,
  extra: Record<string, unknown> = {},
) {
  return {
    animeId,
    title,
    coverAssetUrl: `https://cdn.yris.test/covers/${animeId}.jpg`,
    genreCode: null,
    totalEpisodes: null,
    recentView: null,
    ...extra,
  }
}

function givenAnime(...items: ReturnType<typeof card>[]) {
  server.use(http.get('*/v1/anime', () => HttpResponse.json({ items })))
}

async function findCard(title: string) {
  const heading = await screen.findByRole('heading', { name: title })
  const article = heading.closest('article')
  if (article === null) throw new Error('카드를 찾지 못했다')
  return within(article)
}

/** styles.css에서 변수 선언 값을 모두 찾는다. */
function declarations(name: string): string[] {
  const pattern = new RegExp(`${name}:\\s*([^;]+);`, 'g')
  return [...styles.matchAll(pattern)].map((match) => (match[1] ?? '').trim())
}

describe('AnimePage 목록 강조', () => {
  it('NEW·UPDATE 카드에는 포스터 위에 탭이 서고 글자 NEW·UPDATE가 보인다', async () => {
    givenAnime(
      card(1, '단다단', { hasViewableGuide: true, listBadge: 'update' }),
      card(2, '사카모토 데이즈', { hasViewableGuide: true, listBadge: 'new' }),
    )
    await renderApp({ initialPath: '/anime' })

    const dandadan = await findCard('단다단')
    expect(dandadan.getByText('UPDATE')).toBeInTheDocument()
    expect(dandadan.queryByText('NEW')).not.toBeInTheDocument()
    const sakamoto = await findCard('사카모토 데이즈')
    expect(sakamoto.getByText('NEW')).toBeInTheDocument()
    expect(sakamoto.queryByText('UPDATE')).not.toBeInTheDocument()
  })

  it('강조가 null이거나 키가 없는 카드에는 탭이 없다', async () => {
    givenAnime(
      card(1, '괴수 8호', { hasViewableGuide: true, listBadge: null }),
      card(2, '나 혼자만 레벨업'),
    )
    await renderApp({ initialPath: '/anime' })

    for (const title of ['괴수 8호', '나 혼자만 레벨업']) {
      const each = await findCard(title)
      expect(each.queryByText('NEW')).not.toBeInTheDocument()
      expect(each.queryByText('UPDATE')).not.toBeInTheDocument()
      expect(
        each.getByRole('button', { name: '가이드 보기', description: title }),
      ).toBeInTheDocument()
    }
  })

  it('볼 수 있는 가이드가 없다고 확정된 카드는 강조 값이 와도 탭을 그리지 않는다', async () => {
    givenAnime(
      card(21, '【최애의 아이】', {
        hasViewableGuide: false,
        listBadge: 'new',
      }),
    )
    await renderApp({ initialPath: '/anime' })

    const oshi = await findCard('【최애의 아이】')
    expect(oshi.getByText('준비 중')).toBeInTheDocument()
    expect(oshi.queryByText('NEW')).not.toBeInTheDocument()
    expect(
      await oshi.findByRole('button', {
        name: '가이드 요청',
        description: '【최애의 아이】',
      }),
    ).toBeInTheDocument()
  })

  it('탭 글자가 카드 버튼 설명의 제목 앞에 읽히고 버튼 이름은 동작 문구 그대로다', async () => {
    givenAnime(
      card(1, '단다단', { hasViewableGuide: true, listBadge: 'update' }),
      card(2, '사카모토 데이즈', { hasViewableGuide: null, listBadge: 'new' }),
    )
    await renderApp({ initialPath: '/anime' })

    const dandadan = await findCard('단다단')
    expect(
      dandadan.getByRole('button', {
        name: '가이드 보기',
        description: 'UPDATE 단다단',
      }),
    ).toBeInTheDocument()
    // 판정하지 못한 작품(null)은 평소 카드라 강조도 그대로 선다
    const sakamoto = await findCard('사카모토 데이즈')
    expect(
      sakamoto.getByRole('button', {
        name: '가이드 보기',
        description: 'NEW 사카모토 데이즈',
      }),
    ).toBeInTheDocument()
  })

  it('검색 결과의 카드에도 탭이 선다', async () => {
    // 기본 목 — 진격의 거인은 NEW, 진격의 거인: 최종장은 강조 없음
    await renderApp({ initialPath: '/anime?q=%EC%A7%84%EA%B2%A9' })

    const titan = await findCard('진격의 거인')
    expect(
      titan.getByRole('button', {
        name: '가이드 보기',
        description: 'NEW 진격의 거인',
      }),
    ).toBeInTheDocument()
    const finalSeason = await findCard('진격의 거인: 최종장')
    expect(finalSeason.queryByText('NEW')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: '강철의 연금술사' }),
    ).not.toBeInTheDocument()
  })

  it('영어 화면에서도 탭 글자는 영문 대문자 NEW·UPDATE다', async () => {
    givenAnime(
      card(1, 'Dandadan', { hasViewableGuide: true, listBadge: 'update' }),
      card(2, 'Sakamoto Days', { hasViewableGuide: true, listBadge: 'new' }),
    )
    await renderApp({ initialPath: '/anime', language: 'en' })

    expect((await findCard('Dandadan')).getByText('UPDATE')).toBeInTheDocument()
    expect(
      (await findCard('Sakamoto Days')).getByRole('button', {
        name: 'View guide',
        description: 'NEW Sakamoto Days',
      }),
    ).toBeInTheDocument()
  })

  it('탭 색은 포스터 위라 모드와 무관한 고정값 토큰이다', async () => {
    // jsdom은 Tailwind를 적용하지 않아 계산된 색을 볼 수 없다 — 쓰는 토큰과 그 선언을 나눠 본다.
    givenAnime(
      card(1, '단다단', { hasViewableGuide: true, listBadge: 'update' }),
      card(2, '사카모토 데이즈', { hasViewableGuide: true, listBadge: 'new' }),
    )
    await renderApp({ initialPath: '/anime' })

    expect((await findCard('단다단')).getByText('UPDATE')).toHaveClass(
      'bg-list-badge-update',
      'text-on-list-badge-update',
    )
    expect((await findCard('사카모토 데이즈')).getByText('NEW')).toHaveClass(
      'bg-list-badge-new',
      'text-on-list-badge-new',
    )
    expect(declarations('--color-list-badge-new')).toStrictEqual(['#7b5bd6'])
    expect(declarations('--color-on-list-badge-new')).toStrictEqual(['#ffffff'])
    expect(declarations('--color-list-badge-update')).toStrictEqual(['#ff9a3d'])
    expect(declarations('--color-on-list-badge-update')).toStrictEqual([
      '#1b1b1b',
    ])
  })
})
