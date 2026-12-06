import { describe, expect, it } from 'vitest'
import { kakaoShareUrl, shareUrl, xShareUrl } from '@/lib/share-link'

describe('shareUrl', () => {
  it('앱 경로 앞에 yris.moe 오리진을 붙인다', () => {
    expect(shareUrl('/cowatch/rooms/abc')).toBe(
      'https://yris.moe/cowatch/rooms/abc',
    )
  })

  it('쿼리는 그대로 둔다', () => {
    expect(shareUrl('/anime?q=frieren')).toBe(
      'https://yris.moe/anime?q=frieren',
    )
  })

  it('지금 열린 오리진을 따르지 않는다', () => {
    expect(shareUrl('/')).not.toContain(window.location.origin)
  })
})

describe('kakaoShareUrl', () => {
  it('쿼리가 없으면 utm_source=kakao를 붙인다', () => {
    expect(kakaoShareUrl('/event/student-council')).toBe(
      'https://yris.moe/event/student-council?utm_source=kakao',
    )
  })

  it('쿼리가 있으면 그 뒤에 잇는다', () => {
    expect(kakaoShareUrl('/event/kurumi/quiz?t=kurumi')).toBe(
      'https://yris.moe/event/kurumi/quiz?t=kurumi&utm_source=kakao',
    )
  })
})

describe('xShareUrl', () => {
  it('공식 글쓰기 인텐트에 문구와 주소를 인코딩해 싣는다', () => {
    const url = new URL(
      xShareUrl(
        '내 취향 히로인은 아리스! 너는?',
        'https://yris.moe/event/student-council?t=arisu',
      ),
    )

    expect(url.origin + url.pathname).toBe('https://x.com/intent/tweet')
    expect(url.searchParams.get('text')).toBe('내 취향 히로인은 아리스! 너는?')
    expect(url.searchParams.get('url')).toBe(
      'https://yris.moe/event/student-council?t=arisu',
    )
  })
})
