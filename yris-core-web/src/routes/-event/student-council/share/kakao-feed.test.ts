import { beforeAll, describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import { heroineById } from '../quiz-data'
import { studentCouncilKakaoFeed } from './kakao-feed'

const PATH = '/event/student-council'
const TITLE = '학생회에도 구멍은 있다! 내 취향 히로인은?'
const DESCRIPTION = '7문항, 1분이면 끝.'
const SITE_IMAGE = 'https://yris.live/og-image.jpg'

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('studentCouncilKakaoFeed', () => {
  it('결과 전 메시지는 사이트 기본 그림에 이벤트 제목·설명을 싣고 「해 보기」가 시작 주소(utm_source=kakao)를 연다', () => {
    const feed = studentCouncilKakaoFeed(i18n.t, {
      path: PATH,
      title: TITLE,
      description: DESCRIPTION,
    })
    const start = 'https://yris.moe/event/student-council?utm_source=kakao'

    expect(feed.content).toEqual({
      title: TITLE,
      description: DESCRIPTION,
      imageUrl: SITE_IMAGE,
      imageWidth: 1200,
      imageHeight: 630,
      link: { webUrl: start, mobileWebUrl: start },
    })
    expect(feed.buttons).toEqual([
      { title: '해 보기', link: { webUrl: start, mobileWebUrl: start } },
    ])
  })

  it('결과 메시지는 「내 취향 히로인은 ○○!」 제목과 받는 친구에게 권하는 한 줄에 「결과 보기」(?t=)·「나도 해 보기」 버튼을 단다', () => {
    const feed = studentCouncilKakaoFeed(i18n.t, {
      path: PATH,
      title: TITLE,
      description: DESCRIPTION,
      heroine: heroineById('arisu'),
    })
    const result =
      'https://yris.moe/event/student-council?t=arisu&utm_source=kakao'
    const start = 'https://yris.moe/event/student-council?utm_source=kakao'

    expect(feed.content.title).toBe(
      '학생회에도 구멍은 있다! 내 취향 히로인은 테루이 아리스!',
    )
    expect(feed.content.description).toBe(
      '너는 누구에게 약할까? 7문항으로 알아보기',
    )
    expect(feed.content.imageUrl).toBe(SITE_IMAGE)
    expect(feed.content.link).toEqual({ webUrl: result, mobileWebUrl: result })
    expect(feed.buttons).toEqual([
      { title: '결과 보기', link: { webUrl: result, mobileWebUrl: result } },
      { title: '나도 해 보기', link: { webUrl: start, mobileWebUrl: start } },
    ])
  })
})
