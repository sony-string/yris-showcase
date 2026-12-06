import { describe, expect, it } from 'vitest'
import { galleryIdFromReferrer, pickLandingDemoSlug } from './pick-landing-demo'

describe('출발 갤러리로 데모 작품을 고른다', () => {
  it('PC 마이너 갤러리 글 주소에서 갤러리 id를 읽는다', () => {
    expect(
      galleryIdFromReferrer(
        'https://gall.dcinside.com/mgallery/board/view/?id=chainsaw&no=1',
      ),
    ).toBe('chainsaw')
  })

  it('PC 정식 갤러리 목록 주소에서 갤러리 id를 읽는다', () => {
    expect(
      galleryIdFromReferrer(
        'https://gall.dcinside.com/board/lists/?id=comic_new6',
      ),
    ).toBe('comic_new6')
  })

  it('모바일 갤러리·미니 갤러리 주소에서 갤러리 id를 읽는다', () => {
    expect(
      galleryIdFromReferrer('https://m.dcinside.com/board/joosool/123'),
    ).toBe('joosool')
    expect(
      galleryIdFromReferrer('https://m.dcinside.com/mini/hospital/1'),
    ).toBe('hospital')
  })

  it('디시 홈·빈 리퍼러·디시가 아닌 사이트는 갤러리가 없다', () => {
    expect(galleryIdFromReferrer('https://www.dcinside.com/')).toBeNull()
    expect(galleryIdFromReferrer('')).toBeNull()
    expect(galleryIdFromReferrer('https://google.com/?id=chainsaw')).toBeNull()
    expect(
      galleryIdFromReferrer(
        'https://evil-dcinside.com/board/lists/?id=chainsaw',
      ),
    ).toBeNull()
  })

  it('엣지러너 갤러리에서 오면 엣지러너 데모다', () => {
    expect(
      pickLandingDemoSlug({
        referrer:
          'https://gall.dcinside.com/mgallery/board/lists/?id=edgerunners2077',
        demoParam: null,
        stored: null,
      }),
    ).toBe('edgerunners')
  })

  it('데모가 없는 갤러리에서 오면 프리렌이다', () => {
    expect(
      pickLandingDemoSlug({
        referrer: 'https://gall.dcinside.com/mgallery/board/lists/?id=bleach',
        demoParam: null,
        stored: null,
      }),
    ).toBe('frieren')
  })

  it('주소의 demo 값이 리퍼러보다 앞선다', () => {
    expect(
      pickLandingDemoSlug({
        referrer: 'https://m.dcinside.com/board/chainsaw/1',
        demoParam: 'jujutsu-kaisen',
        stored: null,
      }),
    ).toBe('jujutsu-kaisen')
  })

  it('같은 세션에서 다시 오면 기억한 데모를 쓴다', () => {
    expect(
      pickLandingDemoSlug({
        referrer: 'https://yris.live/anime',
        demoParam: null,
        stored: 'chainsaw-man',
      }),
    ).toBe('chainsaw-man')
  })

  it('기억한 값이 데모 이름이 아니면 프리렌이다', () => {
    expect(
      pickLandingDemoSlug({
        referrer: '',
        demoParam: 'nope',
        stored: 'nope',
      }),
    ).toBe('frieren')
  })
})
