import { screen, within } from '@testing-library/react'
import { beforeAll, describe, expect, it } from 'vitest'
import { preloadRouteChunks, renderApp } from '@/test/test-utils'
import { RESULT_ART } from './trade-art'

/**
 * 친구가 공유한 결과(`/event/kurumi/trade?r=`)의 인물 표시 — 쿠루미 아닌 인물은 공유 코드 여섯째 조각에 인물
 * 키가 붙는다. 다섯 조각 옛 주소는 쿠루미 결과로 예전과 똑같이 그린다.
 */

const TRADE = '/event/kurumi/trade'

async function openFriendResult(code: string) {
  await renderApp({ initialPath: `${TRADE}?r=${code}` })
  const article = screen.getByRole('article')
  return { article, friend: within(article) }
}

beforeAll(async () => {
  await preloadRouteChunks('/event/kurumi', TRADE)
})

describe('TradeFriendResult 인물 결과', () => {
  it.each([
    {
      character: '모치코',
      code: 'r.1000.42.123456789.audGod.mochiko',
      headline: '개부자 등극',
      tag: '미국달러/엔 · 1000배',
      title: '달러의 신',
      desc: '1분도 안 돼서 1억 엔. 억만장자 데뷔가 너무 빨랐어요.',
      image: '/images/event/kurumi/quiz/mochiko.webp',
      alt: '곁눈질로 1억 엔을 확인하는 모치코',
      isFaded: false,
    },
    {
      character: '메부키',
      code: 'r.500.170.21000000.recovered.mebuki',
      headline: '개부자 등극',
      tag: '파운드/엔 · 500배',
      title: '부자 되기 시합 우승',
      desc: '2,000만 엔 달성! 다음 달 100만 엔이 아니라 이번 달 2,000만 엔이에요.',
      image: '/images/event/kurumi/quiz/mebuki.webp',
      alt: '눈을 반짝이며 활짝 웃는 메부키',
      isFaded: false,
    },
    {
      character: '야스코',
      code: 'l.25.95.61000.busted.yasuko',
      headline: '강제 청산 당했습니다',
      tag: '유로/달러 · 25배',
      title: '메부키에게 끌려감',
      desc: '못 본 척에 실패해서 같이 롱을 눌렀고, 그게 끝의 시작이었어요.',
      image: '/images/event/kurumi/quiz/yasuko.webp',
      alt: '흑백으로 바랜 채 눈물을 글썽이는 야스코',
      isFaded: true,
    },
  ])(
    '$character 결과 주소(여섯 조각)는 인물 이름·통화쌍·레버리지와 그 인물의 칭호 문구, 얼굴 그림(청산이면 흑백)을 보인다',
    async ({
      character,
      code,
      headline,
      tag,
      title,
      desc,
      image,
      alt,
      isFaded,
    }) => {
      const { friend } = await openFriendResult(code)

      expect(friend.getByText('친구의 결과')).toBeInTheDocument()
      expect(
        friend.getByRole('heading', { level: 1, name: headline }),
      ).toBeInTheDocument()
      expect(friend.getByText(character)).toBeInTheDocument()
      expect(friend.getByText(tag)).toBeInTheDocument()
      expect(friend.getByText(title)).toBeInTheDocument()
      expect(friend.getByText(desc)).toBeInTheDocument()
      const art = friend.getByRole('img', { name: alt })
      expect(art).toHaveAttribute('src', image)
      if (isFaded) expect(art).toHaveClass('grayscale')
      else expect(art).not.toHaveClass('grayscale')
    },
  )

  it('다섯 조각 옛 결과 주소는 인물 고르기 전과 똑같이 쿠루미 결과로 그린다 — 멘붕 그림·호주달러/엔 알약·공용 칭호, 인물 이름 알약 없음', async () => {
    const { friend } = await openFriendResult('l.1000.8.412000.speedrun')

    expect(
      friend.getByRole('heading', { level: 1, name: '강제 청산 당했습니다' }),
    ).toBeInTheDocument()
    expect(friend.getByText('호주달러/엔 · 1000배')).toBeInTheDocument()
    expect(friend.getByText('3초 컷 전사')).toBeInTheDocument()
    expect(
      friend.getByText('10초도 안 돼서 강제 청산. 손이 시장보다 빨랐어요.'),
    ).toBeInTheDocument()
    const art = friend.getByRole('img', {
      name: '머리를 감싸 쥐고 비명을 지르는 쿠루미',
    })
    expect(art).toHaveAttribute('src', RESULT_ART.liquidated)
    expect(art).not.toHaveClass('grayscale')
    expect(friend.queryByText('쿠루미')).not.toBeInTheDocument()
  })
})
