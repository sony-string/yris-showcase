import { useEffect, useMemo, useRef } from 'react'
import { DISPLAY_FONT } from '../kurumi-theme'
import { createRandom } from './rng'
import { play } from './trade-fx'

/** 쏟아지는 엔화 수 — 30~50개 안. */
export const COIN_COUNT = 40

interface Coin {
  kind: 'coin' | 'bill'
  /** 가로 자리(%). */
  left: number
  delay: number
  duration: number
  /** 떨어지며 옆으로 흐르는 거리(px). */
  drift: number
  spin: number
}

/** 판 시드로 정하는 동전 자리 — 같은 판이면 같은 모양(렌더 중 `Math.random`을 쓰지 않는다). */
function coinsOf(seed: number): Coin[] {
  const random = createRandom(seed ^ 0x5bd1e995)
  return Array.from({ length: COIN_COUNT }, () => ({
    kind: random.next() < 0.3 ? 'bill' : 'coin',
    left: random.range(-4, 96),
    delay: random.range(0, 420),
    duration: random.range(880, 1220),
    drift: random.range(-48, 48),
    spin: random.range(-540, 540),
  }))
}

interface TradeFxCoinsProps {
  seed: number
}

/**
 * 개부자 순간 쏟아지는 엔화 — 동전(노랑 「¥」)과 지폐(크림)가 위에서 떨어지며 돈다. 다 떨어지는 데 1.6초가 안
 * 걸리고, 결과 화면으로 넘어가면 거래 화면과 함께 지워진다. 움직임 줄이기면 부르는 쪽이 그리지 않는다.
 */
export function TradeFxCoins({ seed }: TradeFxCoinsProps) {
  const rainRef = useRef<HTMLDivElement>(null)
  const coins = useMemo(() => coinsOf(seed), [seed])

  useEffect(() => {
    const items = rainRef.current?.children ?? []
    const animations = Array.from(items, (item, index) => {
      const coin = coins[index]
      return play(
        item,
        [
          { transform: 'translate3d(0, 0, 0) rotate(0deg)' },
          {
            transform: `translate3d(${coin.drift.toFixed(0)}px, calc(100vh + 120px), 0) rotate(${coin.spin.toFixed(0)}deg)`,
          },
        ],
        {
          duration: coin.duration,
          delay: coin.delay,
          easing: 'cubic-bezier(0.4, 0, 0.9, 0.7)',
          fill: 'both',
        },
      )
    })
    return () => animations.forEach((animation) => animation?.cancel())
  }, [coins])

  return (
    <div ref={rainRef} data-fx="coins" className="absolute inset-0">
      {coins.map((coin, index) => (
        <span
          key={index}
          data-fx="coin"
          className={`absolute -top-16 flex items-center justify-center border-(--ku-ink) leading-none text-(--ku-ink) ${coin.kind === 'coin' ? 'size-9 rounded-full border-[2.5px] bg-(--ku-highlight) text-lg' : 'h-7 w-14 rounded-md border-2 bg-(--ku-surface-tint) text-sm shadow-[inset_0_0_0_3px_var(--ku-surface-tint),inset_0_0_0_4px_var(--ku-ink)]'} ${DISPLAY_FONT}`}
          style={{ left: `${coin.left}%` }}
        >
          ¥
        </span>
      ))}
    </div>
  )
}
