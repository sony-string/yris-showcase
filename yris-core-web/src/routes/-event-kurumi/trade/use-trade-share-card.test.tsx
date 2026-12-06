import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeAll, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/lib/i18n'
import { ResultShare } from '../share/ResultShare'
import type { CreateShareImage, ShareCard } from '../share/share-card'
import { RESULT_ART } from './trade-art'
import type { TradeRecord } from './trade-result'
import { useTradeShareCard } from './use-trade-share-card'

/**
 * 게임 1 결과 공유 이미지에 싣는 내용 — jsdom은 canvas로 그리지 못해 `ResultShare.test.tsx`처럼 이미지
 * 만들기를 가짜로 넘기고, 「결과 공유」 창이 열릴 때 그 가짜가 받은 카드 내용을 본다.
 */

const PNG = new Blob(['png'], { type: 'image/png' })

function Harness({
  record,
  createImage,
}: {
  record: TradeRecord
  createImage: CreateShareImage
}) {
  const card = useTradeShareCard(record)

  return (
    <ResultShare
      path="/event/kurumi/trade?r=test"
      gamePath="/event/kurumi/trade"
      title="공유 제목"
      kakaoDescription="공유 설명"
      fileName="kurumi-trade-result.png"
      analytics={{ eventId: 'kurumi_trade', resultType: record.outcome }}
      card={card}
      createImage={createImage}
      onNotify={() => {}}
    />
  )
}

/** 결과 공유 창을 열고 이미지 만들기가 받은 카드를 돌려준다. */
async function sharedCardOf(record: TradeRecord): Promise<ShareCard> {
  const createImage = vi.fn<CreateShareImage>(() => Promise.resolve(PNG))
  const user = userEvent.setup()
  render(<Harness record={record} createImage={createImage} />)
  await user.click(screen.getByRole('button', { name: '결과 공유' }))
  expect(createImage).toHaveBeenCalledTimes(1)
  return createImage.mock.calls[0][0]
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('useTradeShareCard 결과 공유 이미지 내용', () => {
  it('쿠루미 결과의 공유 이미지는 인물 고르기 전과 같다 — 멘붕 그림·「호주달러/엔 · 1000배」 알약·공용 칭호, 흑백 없음', async () => {
    const card = await sharedCardOf({
      character: 'kurumi',
      mode: 'classic',
      outcome: 'liquidated',
      leverage: 1000,
      seconds: 8,
      peak: 412_000,
      title: 'speedrun',
    })

    expect(card).toMatchObject({
      eyebrow: 'GAME 1 · 청산이냐 개부자냐',
      image: RESULT_ART.liquidated,
      credit: '그림 출처: TMDB · 저작권은 각 권리사',
      headline: '강제 청산 당했습니다',
      tag: '호주달러/엔 · 1000배',
      box: { text: '3초 컷 전사' },
    })
    expect(card).not.toHaveProperty('grayscale')
  })

  it('메부키 개부자 결과의 공유 이미지는 메부키 얼굴과 「메부키 · 파운드/엔 · 500배」 알약, 메부키 칭호를 싣는다', async () => {
    const card = await sharedCardOf({
      character: 'mebuki',
      mode: 'classic',
      outcome: 'rich',
      leverage: 500,
      seconds: 170,
      peak: 21_000_000,
      title: 'recovered',
    })

    expect(card).toMatchObject({
      eyebrow: 'GAME 1 · 청산이냐 개부자냐',
      image: '/images/event/kurumi/quiz/mebuki.webp',
      headline: '개부자 등극',
      tag: '메부키 · 파운드/엔 · 500배',
      box: {
        text: '부자 되기 시합 우승',
        detail:
          '2,000만 엔 달성! 다음 달 100만 엔이 아니라 이번 달 2,000만 엔이에요.',
      },
    })
    expect(card).not.toHaveProperty('grayscale')
  })

  it('야스코 청산 결과의 공유 이미지는 야스코 얼굴을 흑백으로 싣는다', async () => {
    const card = await sharedCardOf({
      character: 'yasuko',
      mode: 'classic',
      outcome: 'liquidated',
      leverage: 25,
      seconds: 95,
      peak: 61_000,
      title: 'busted',
    })

    expect(card).toMatchObject({
      image: '/images/event/kurumi/quiz/yasuko.webp',
      grayscale: true,
      tag: '야스코 · 유로/달러 · 25배',
      box: { text: '메부키에게 끌려감' },
    })
  })
})
