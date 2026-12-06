import { describe, expect, it } from 'vitest'
import { typeBySlug } from './watch-type-data'
import { kakaoFeedOf, shareUrlOf } from './watch-type-layout'

const afterglow = typeBySlug('afterglow-keeper')
if (afterglow === null) throw new Error('afterglow-keeper 유형이 없다')

describe('시청 유형 공유 주소·카카오톡 메시지', () => {
  it('공유 주소는 결과 주소의 공유 링크(yris.moe)에 유입 꼬리표 하나(utm_source)만 단다 — 카카오톡으로 보낸 것은 utm_source=kakao로 가른다', () => {
    expect(shareUrlOf(afterglow)).toBe(
      'https://yris.moe/event/watch-type/afterglow-keeper?utm_source=share',
    )
    expect(shareUrlOf(afterglow, 'kakao')).toBe(
      'https://yris.moe/event/watch-type/afterglow-keeper?utm_source=kakao',
    )
  })

  it('카카오톡 메시지는 결과별 미리보기 그림·호칭·참여 권유 한 줄과 「결과 보기」「나도 해 보기」(보낸 사람과의 궁합) 버튼을 싣는다', () => {
    const feed = kakaoFeedOf(afterglow)

    expect(feed.content.title).toBe(`내 애니 시청 유형은 “${afterglow.name}”`)
    expect(feed.content.description).toBe(
      '너는 어떤 유형이야? 12문항으로 알아보기',
    )
    expect(feed.content.imageUrl).toBe(
      'https://yris.live/event/watch-type/og/afterglow-keeper.png',
    )
    expect(feed.buttons.map((button) => button.title)).toEqual([
      '결과 보기',
      '나도 해 보기',
    ])
    const tryMine = new URL(feed.buttons[1].link.webUrl)
    expect(tryMine.pathname).toBe('/event/watch-type')
    expect(tryMine.searchParams.get('with')).toBe('afterglow-keeper')
    expect(tryMine.search).toBe('?with=afterglow-keeper&utm_source=kakao')
  })
})
