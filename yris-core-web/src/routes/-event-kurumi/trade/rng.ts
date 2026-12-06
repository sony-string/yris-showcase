/**
 * 시드 난수(mulberry32) — 상태가 32비트 정수 하나라 엔진 상태에 값으로 싣는다. 같은 시드면 같은 시장이 나와
 * 테스트가 판 하나를 끝까지 그대로 다시 돌릴 수 있다.
 */

/** 상태 하나에서 [0, 1) 값 하나와 다음 상태를 낸다. */
export function nextRandom(state: number): [value: number, next: number] {
  const next = (state + 0x6d2b79f5) | 0
  let mixed = next
  mixed = Math.imul(mixed ^ (mixed >>> 15), mixed | 1)
  mixed ^= mixed + Math.imul(mixed ^ (mixed >>> 7), mixed | 61)
  return [((mixed ^ (mixed >>> 14)) >>> 0) / 4294967296, next]
}

export interface Random {
  next: () => number
  range: (min: number, max: number) => number
  /** 표준 정규분포(Box–Muller). */
  gaussian: () => number
  pick: <T>(items: readonly T[]) => T
  /** 지금까지 뽑고 난 상태 — 엔진 상태에 다시 싣는다. */
  state: () => number
}

/** 상태에서 이어 뽑는 꾸러미 — 한 틱 안에서만 쓰고 끝난 상태를 돌려 싣는다. */
export function createRandom(seed: number): Random {
  let state = seed | 0
  function next(): number {
    const [value, following] = nextRandom(state)
    state = following
    return value
  }
  return {
    next,
    range: (min, max) => min + (max - min) * next(),
    gaussian: () => {
      const u = Math.max(next(), Number.EPSILON)
      const v = next()
      return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * v)
    },
    pick: (items) => items[Math.floor(next() * items.length)],
    state: () => state,
  }
}

/**
 * 시드·틱·이름으로 정하는 고르기 — 대사처럼 시장 난수를 쓰면 안 되는 곳(누른 버튼에 따라 시장이 바뀌면
 * 안 된다)에서 쓴다.
 */
export function hashIndex(
  seed: number,
  tick: number,
  salt: string,
  count: number,
): number {
  let hash = (seed ^ Math.imul(tick + 1, 0x9e3779b1)) | 0
  for (let index = 0; index < salt.length; index += 1) {
    hash = Math.imul(hash ^ salt.charCodeAt(index), 0x01000193)
  }
  const [value] = nextRandom(hash)
  return Math.floor(value * count)
}
