import { render, screen, within } from '@testing-library/react'
import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import type { MockInstance } from 'vitest'
import { BlockContainer } from '@/blocks/BlockContainer'
import {
  MusicLinkButton,
  SEARCH_LINK_LOGO_ENABLED,
} from '@/blocks/MusicLinkButton'
import { MusicReleasesBlock } from '@/blocks/renderers'
import { i18n } from '@/lib/i18n'
import { blockViewFixtures } from '@/mocks/block-views'
import { musicReleasesSchema } from '@/schemas/blocks'

/**
 * SPEC-FDH-149-web §4 수용 기준 — 케이스 1~22·28. 판별(23~26)은 music-links.test.ts,
 * 좁은 폭(27)은 jsdom이 레이아웃을 재지 않아 flex-wrap 클래스 단언으로 대체한다.
 */

/** 계약 samples/06-music-releases.sample.json의 내용(레포가 달라 import 대신 옮겨 적음). */
const contractSample = {
  seasonId: 1,
  episodeId: 12,
  episodeAbsolute: 12,
  music: [
    {
      title: '안녕 또 언젠가 (晴る)',
      type: 'OP',
      youtubeLink: 'https://www.youtube.com/results?search_query=ヨルシカ+晴る',
      spotifyLink: 'https://open.spotify.com/search/ヨルシカ%20晴る',
    },
    {
      title: '용기 (勇者)',
      type: 'OP',
      youtubeLink: 'https://www.youtube.com/results?search_query=YOASOBI+勇者',
      spotifyLink: 'https://open.spotify.com/search/YOASOBI%20勇者',
    },
  ],
}

const fixture = musicReleasesSchema.parse(blockViewFixtures['music-releases'])
const [approvedSong, searchSong] = fixture.music

function cardOf(title: string) {
  const card = screen
    .getByRole('heading', { level: 3, name: title })
    .closest('li')
  if (!card) throw new Error(`곡 카드 없음: ${title}`)
  return within(card)
}

/** 키 하나를 뺀 사본 — 필수 필드 누락 케이스 입력. */
function without<T extends object>(value: T, key: keyof T): Partial<T> {
  return Object.fromEntries(
    Object.entries(value).filter(([name]) => name !== key),
  ) as Partial<T>
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('삽입곡 스키마 (SPEC-FDH-149-web §4)', () => {
  it('케이스 1 — 계약 샘플이 파싱된다', () => {
    expect(musicReleasesSchema.safeParse(contractSample).success).toBe(true)
  })

  it('케이스 2 — 곡 항목의 미지 키를 거부한다', () => {
    const view = {
      ...fixture,
      music: [{ ...fixture.music[0], artist: 'YOASOBI' }],
    }
    expect(musicReleasesSchema.safeParse(view).success).toBe(false)
  })

  it('케이스 3 — 필수 링크 필드 누락을 거부한다', () => {
    const song = without(fixture.music[0], 'spotifyLink')
    expect(
      musicReleasesSchema.safeParse({ ...fixture, music: [song] }).success,
    ).toBe(false)
  })

  it('케이스 4 — 상위 메타 누락을 거부한다', () => {
    const view = without(fixture, 'episodeAbsolute')
    expect(musicReleasesSchema.safeParse(view).success).toBe(false)
  })
})

describe('삽입곡 블록 렌더 (SPEC-FDH-149-web §4)', () => {
  let consoleErrorSpy: MockInstance<(...args: unknown[]) => void>

  beforeEach(() => {
    consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
  })

  afterEach(() => {
    consoleErrorSpy.mockRestore()
  })

  it('케이스 5 — 파싱 실패 시 블록만 숨고 schema-mismatch 이벤트가 남는다', () => {
    render(
      <BlockContainer
        blocks={[
          {
            type: 'music-releases',
            view: { ...fixture, music: [{ ...fixture.music[0], artist: 'x' }] },
            fillerOverlay: null,
          },
        ]}
      />,
    )

    expect(screen.queryByRole('heading', { level: 2 })).not.toBeInTheDocument()
    expect(
      consoleErrorSpy.mock.calls.filter(
        (call) => call[0] === '[yris:block-anomaly]',
      ),
    ).toEqual([
      [
        '[yris:block-anomaly]',
        { type: 'music-releases', reason: 'schema-mismatch' },
      ],
    ])
  })

  it('케이스 6 — 곡마다 버튼이 둘 있다', () => {
    render(<MusicReleasesBlock view={fixture} />)

    for (const song of fixture.music) {
      expect(cardOf(song.title).getAllByRole('link')).toHaveLength(2)
    }
  })

  it('케이스 7 — 받은 순서대로 그린다', () => {
    const view = {
      ...fixture,
      music: [
        { ...approvedSong, title: '셋째' },
        { ...approvedSong, title: '첫째' },
        { ...approvedSong, title: '둘째' },
      ],
    }
    render(<MusicReleasesBlock view={view} />)

    expect(
      screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent),
    ).toEqual(['셋째', '첫째', '둘째'])
  })

  it('케이스 8 — 곡명·종류 칩 외 텍스트를 그리지 않는다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    const card = cardOf(approvedSong.title)
    const texts = [...card.getAllByText(/./)]
      .filter((el) => el.children.length === 0)
      .map((el) => el.textContent)
    expect(texts.toSorted()).toEqual(
      [
        approvedSong.title,
        approvedSong.type,
        'YouTube에서 듣기',
        'LISTEN ON SPOTIFY',
      ].toSorted(),
    )
  })

  it('케이스 9 — 종류 미지값을 그대로 보인다', () => {
    render(
      <MusicReleasesBlock
        view={{
          ...fixture,
          music: [{ ...approvedSong, type: 'character song' }],
        }}
      />,
    )

    expect(screen.getByText('character song')).toBeInTheDocument()
  })

  it('케이스 10 — Spotify 문구는 표시 언어와 무관하게 영문 원문이다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    expect(screen.getByText('LISTEN ON SPOTIFY')).toBeInTheDocument()
  })

  it('케이스 11 — 한국어면 YouTube 문구는 「YouTube에서 듣기」다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    expect(screen.getByText('YouTube에서 듣기')).toBeInTheDocument()
  })

  it('케이스 12 — 영어면 YouTube 문구는 「Listen on YouTube」다', async () => {
    await i18n.changeLanguage('en')
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    expect(screen.getByText('Listen on YouTube')).toBeInTheDocument()
    await i18n.changeLanguage('ko')
  })

  it('케이스 13·14 — 새 탭·noopener이고 href는 계약 URL 그대로다', () => {
    render(<MusicReleasesBlock view={fixture} />)

    for (const song of fixture.music) {
      const [youtube, spotify] = cardOf(song.title).getAllByRole('link')
      expect(youtube).toHaveAttribute('href', song.youtubeLink)
      expect(spotify).toHaveAttribute('href', song.spotifyLink)
      for (const link of [youtube, spotify]) {
        expect(link).toHaveAttribute('target', '_blank')
        expect(link.getAttribute('rel')).toContain('noopener')
        expect(link.getAttribute('rel')).toContain('noreferrer')
      }
    }
  })

  it('케이스 15 — 승인 링크의 접근성 이름은 「Spotify에서 듣기 — 곡명」이다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    expect(
      screen.getByRole('link', {
        name: `Spotify에서 듣기 — ${approvedSong.title}`,
      }),
    ).toBeInTheDocument()
  })

  it('케이스 16 — 검색 URL의 접근성 이름은 「YouTube에서 검색하기 — 곡명」이다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [searchSong] }} />)

    expect(
      screen.getByRole('link', {
        name: `YouTube에서 검색하기 — ${searchSong.title}`,
      }),
    ).toBeInTheDocument()
  })

  it('케이스 17 — 영어면 접근성 이름도 영어다', async () => {
    await i18n.changeLanguage('en')
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    expect(
      screen.getByRole('link', {
        name: `Listen on Spotify — ${approvedSong.title}`,
      }),
    ).toBeInTheDocument()
    await i18n.changeLanguage('ko')
  })

  it('케이스 18 — 한 카드의 두 이름이 다르고 카드 간 같은 플랫폼 이름도 다르다', () => {
    render(<MusicReleasesBlock view={fixture} />)

    const names = screen
      .getAllByRole('link')
      .map((link) => link.getAttribute('aria-label'))
    expect(new Set(names).size).toBe(names.length)
    expect(names).toHaveLength(4)
  })

  it('케이스 19 — 승인 링크와 검색 URL 버튼의 보이는 모양이 같다', () => {
    render(<MusicReleasesBlock view={fixture} />)

    const [approvedYt, approvedSp] = cardOf(approvedSong.title).getAllByRole(
      'link',
    )
    const [searchYt, searchSp] = cardOf(searchSong.title).getAllByRole('link')
    for (const [a, b] of [
      [approvedYt, searchYt],
      [approvedSp, searchSp],
    ]) {
      expect(a.className).toBe(b.className)
      expect(a.textContent).toBe(b.textContent)
      expect(a.querySelector('img')?.getAttribute('src')).toBe(
        b.querySelector('img')?.getAttribute('src'),
      )
    }
  })

  it('케이스 20 — 로고는 /brand/ 아래 원본 파일을 alt="" img로 놓는다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    const images = screen
      .getAllByRole('link')
      .map((link) => link.querySelector('img'))
    expect(images).toHaveLength(2)
    for (const img of images) {
      expect(img?.getAttribute('src')).toMatch(/^\/brand\/.+\.(svg|png)$/)
      expect(img).toHaveAttribute('alt', '')
    }
  })

  it('케이스 21 — 스위치를 끄면 검색 URL 버튼만 로고가 빠진다', () => {
    render(
      <>
        <MusicLinkButton
          provider="spotify"
          href="https://open.spotify.com/search/a"
          linkKind="search"
          ariaLabel="search"
          logo={<img src="/brand/x.svg" alt="" />}
          searchLogoEnabled={false}
        >
          검색
        </MusicLinkButton>
        <MusicLinkButton
          provider="spotify"
          href="https://open.spotify.com/track/a"
          linkKind="approved"
          ariaLabel="approved"
          logo={<img src="/brand/x.svg" alt="" />}
          searchLogoEnabled={false}
        >
          승인
        </MusicLinkButton>
      </>,
    )

    expect(
      screen.getByRole('link', { name: 'search' }).querySelector('img'),
    ).toBeNull()
    expect(
      screen.getByRole('link', { name: 'approved' }).querySelector('img'),
    ).not.toBeNull()
  })

  it('케이스 22 — 스위치 기본값은 켜짐이다', () => {
    expect(SEARCH_LINK_LOGO_ENABLED).toBe(true)
  })

  it('케이스 27·28 — 버튼 행은 줄바꿈되고 로고 높이는 Spotify 24px·YouTube 20px 클래스다', () => {
    render(<MusicReleasesBlock view={{ ...fixture, music: [approvedSong] }} />)

    const [youtube, spotify] = screen.getAllByRole('link')
    expect(youtube.parentElement?.className).toContain('flex-wrap')
    expect(youtube.querySelector('img')?.className).toContain('h-5')
    expect(spotify.querySelector('img')?.className).toContain('h-6')
    expect(youtube.className).toContain('min-h-11')
  })
})
