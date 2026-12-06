import { describe, expect, it } from 'vitest'
import { internalPath } from '@/lib/banner-link'

/**
 * 사진 배너 링크의 안·밖 판정 — 메인 공지 배너(SPEC-FDH-391 §6)와 이벤트 목록(#179)이 같이 쓴다.
 * 테스트 주소의 호스트는 `localhost:3000`이다.
 */
describe('internalPath', () => {
  it('/로 시작하는 상대 경로는 그대로 안쪽이다', () => {
    expect(internalPath('/event/watch-type?utm_source=x')).toBe(
      '/event/watch-type?utm_source=x',
    )
  })

  it('지금 페이지와 호스트가 같은 절대 주소는 경로·쿼리·해시만 남긴 안쪽이다', () => {
    expect(
      internalPath('http://localhost:3000/event/kurumi/quiz?a=1#top'),
    ).toBe('/event/kurumi/quiz?a=1#top')
  })

  it('호스트가 다른 주소·//로 시작하는 주소·주소가 아닌 값은 바깥이다', () => {
    expect(internalPath('https://x.com/yris_live')).toBeNull()
    expect(internalPath('//x.com/yris_live')).toBeNull()
    expect(internalPath('event/watch-type')).toBeNull()
  })
})
