/**
 * 게임에 나오는 속보·대사의 목록 — 문구는 locales `event.kurumi.trade.news.<id>`·`event.kurumi.trade.line.<분류>.<n>`에
 * 있고 여기는 이름·개수·시장에 주는 힘만 둔다(엔진이 화면 없이 돌아가게).
 *
 * 속보의 `bias`는 호주달러/엔이 갈 쪽의 힌트다(+1 오름 · −1 내림 · 0 모름). 힌트대로 갈 때가 많지만 늘 그렇지는
 * 않다(`NEWS_HINT_ODDS`). 마감 속보 셋은 정해진 시각에만 뜬다.
 */
export const NEWS = [
  { id: 'rbaMood', bias: 0 },
  { id: 'koalaStrike', bias: -1 },
  { id: 'fakeIntervention', bias: 0 },
  { id: 'mochikoCall', bias: 0 },
  { id: 'kangarooBuying', bias: 1 },
  { id: 'ironOre', bias: 1 },
  { id: 'safeHaven', bias: -1 },
  { id: 'bojMaybe', bias: 1 },
  { id: 'operaFlag', bias: 1 },
  { id: 'bbqCancel', bias: -1 },
  { id: 'antsCut', bias: -1 },
  { id: 'whale', bias: 1 },
  { id: 'analyst', bias: 0 },
  { id: 'onigiri', bias: 1 },
  { id: 'seagull', bias: -1 },
] as const

/** 대형 속보 — 판마다 한 번, 두~네 번째 속보 자리에 뜬다. 어느 쪽으로 튈지 힌트가 없다. */
export const ROCKET_NEWS = { id: 'rocket', bias: 0 } as const

/** 마감 속보 — 2:40 「10초 전」, 2:47 「3초 전」, 2:50 발표. */
export const FINAL_NEWS = ['nfpCountdown', 'nfpWarning', 'nfpNow'] as const

export type MarketNewsId = (typeof NEWS)[number]['id']
export type NewsId =
  MarketNewsId | typeof ROCKET_NEWS.id | (typeof FINAL_NEWS)[number]

/** 힌트 쪽으로 튈 확률 — 속보를 읽고 재빨리 누르면 이길 때가 더 많다. */
export const NEWS_HINT_ODDS = 0.8

/**
 * 대사 분류와 분류마다 몇 줄인가(locales 키 `…line.<분류>.1`부터, 쿠루미 아닌 인물은 `…line.<인물>.<분류>.1`).
 * 능력 대사 — `prophecyUp`·`prophecyDown`은 메부키의 외침, `autoCut`은 야스코의 칼손절에만 나온다.
 */
export const LINE_COUNTS = {
  start: 3,
  idle: 3,
  open: 3,
  jackpot: 3,
  hopeful: 3,
  uneasy: 3,
  horrified: 3,
  meltdown: 3,
  average: 3,
  takeProfit: 3,
  cutLoss: 3,
  news: 3,
  dad: 2,
  dadSlip: 2,
  dadHidden: 2,
  final: 2,
  auto: 1,
  prophecyUp: 3,
  prophecyDown: 3,
  autoCut: 3,
} as const

export type LineCategory = keyof typeof LINE_COUNTS
