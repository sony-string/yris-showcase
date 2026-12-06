import {
  canvasToPng,
  font,
  loadFonts,
  loadImage,
  wrap,
} from '@/lib/canvas-card'
import {
  BODY,
  candle,
  color,
  DISPLAY,
  photo,
  pill,
  sticker,
} from './canvas-kit'
import type { ShareCard } from './share-card'

/**
 * 결과 공유 카드를 canvas로 직접 그려 PNG로 만든다(세로 1080×1350). 화면을 찍는 라이브러리 대신 직접 그리는 이유:
 * 이 페이지 글꼴은 한글을 조각(unicode-range) 수백 개로 나눠 받는데, DOM 복제식 라이브러리는 그 조각을 모두
 * 받아 박고 iOS 사파리의 foreignObject 그림 버그도 탄다. canvas는 `document.fonts.load(글꼴, 글자)`로 카드에
 * 쓰인 글자의 조각만 받아 그리고, 받지 못하면 실패로 끝낸다(`@/lib/canvas-card`의 `loadFonts`).
 *
 * 배치: 위 줄무늬 띠(Yris 로고 · 이벤트 이름) → 흰 스티커 카드(꼬리표 · 인물 그림 + 「내 결과」·큰 제목·알약 ·
 * 크림 상자 · 기록 칸) → 아래 「나도 해 보기 →」 알약 · 주소 · 출처 줄. 카드는 띠와 아래 줄 사이 가운데에 둔다.
 */

export const SHARE_CARD_WIDTH = 1080
export const SHARE_CARD_HEIGHT = 1350

const BAND = 132
const CARD_X = 56
const CARD_W = SHARE_CARD_WIDTH - CARD_X * 2
const PAD = 48
const INNER_X = CARD_X + PAD
const INNER_W = CARD_W - PAD * 2
const PHOTO = 320
const COLUMN_X = INNER_X + PHOTO + 36
const COLUMN_W = INNER_X + INNER_W - COLUMN_X
/** 카드가 놓일 세로 범위 — 띠 아래부터 「나도 해 보기」 알약 위까지. */
const AREA_TOP = BAND + 36
const CTA_TOP = SHARE_CARD_HEIGHT - 236
const AREA_BOTTOM = CTA_TOP - 36
const BOX_PAD = 30
const STAT_H = 124

interface Layout {
  headlineSize: number
  headline: string[]
  boxText: string[]
  boxDetail: string[]
  rowH: number
  boxH: number
  cardH: number
}

/** 줄 간격 — 큰 제목은 1.2배로 여유 있게. */
const lineHeight = (size: number) => Math.round(size * 1.2)

function measure(
  ctx: CanvasRenderingContext2D,
  card: ShareCard,
  headlineSize: number,
): Layout {
  ctx.font = font(400, headlineSize, DISPLAY)
  const headline = wrap(ctx, card.headline, COLUMN_W - 12)
  ctx.font = font(900, 46, BODY)
  const boxText = wrap(ctx, card.box.text, INNER_W - BOX_PAD * 2)
  ctx.font = font(700, 26, BODY)
  const boxDetail =
    card.box.detail === undefined
      ? []
      : wrap(ctx, card.box.detail, INNER_W - BOX_PAD * 2).slice(0, 3)
  const columnH = 36 + 10 + headline.length * lineHeight(headlineSize) + 16 + 50
  const rowH = Math.max(PHOTO, columnH)
  const boxH =
    BOX_PAD * 2 +
    34 +
    6 +
    boxText.length * 58 +
    (boxDetail.length > 0 ? 8 + boxDetail.length * 36 : 0)
  const statsH = card.stats.length > 0 ? 20 + STAT_H : 0
  const cardH = PAD + 54 + 24 + rowH + 28 + boxH + statsH + PAD
  return { headlineSize, headline, boxText, boxDetail, rowH, boxH, cardH }
}

/** 카드가 범위를 넘으면 큰 제목을 줄여 맞춘다(영어처럼 긴 제목). */
function layoutOf(ctx: CanvasRenderingContext2D, card: ShareCard): Layout {
  let layout = measure(ctx, card, 72)
  while (layout.cardH > AREA_BOTTOM - AREA_TOP && layout.headlineSize > 52) {
    layout = measure(ctx, card, layout.headlineSize - 4)
  }
  return layout
}

function drawBand(
  ctx: CanvasRenderingContext2D,
  card: ShareCard,
  logo: HTMLImageElement,
) {
  ctx.fillStyle = color('stripe')
  ctx.fillRect(0, 0, SHARE_CARD_WIDTH, BAND)
  const logoH = 64
  const logoW = (logo.naturalWidth / logo.naturalHeight) * logoH
  ctx.drawImage(logo, 64, (BAND - logoH) / 2, logoW, logoH)
  ctx.fillStyle = color('ink')
  ctx.font = font(800, 40, BODY)
  ctx.textBaseline = 'middle'
  ctx.fillText('Yris', 64 + logoW + 14, BAND / 2 + 2)
  ctx.textBaseline = 'top'
  ctx.font = font(800, 28, BODY)
  const brandW = Math.min(560, ctx.measureText(card.brand).width + 52)
  pill(ctx, card.brand, SHARE_CARD_WIDTH - 64 - brandW, (BAND - 60) / 2, {
    size: 28,
    height: 60,
    fill: color('surface'),
    maxWidth: brandW,
  })
}

function drawCard(
  ctx: CanvasRenderingContext2D,
  card: ShareCard,
  layout: Layout,
  image: HTMLImageElement,
) {
  const ink = color('ink')
  const top =
    AREA_TOP + Math.max(0, (AREA_BOTTOM - AREA_TOP - layout.cardH) / 2)
  sticker(ctx, CARD_X, top, CARD_W, layout.cardH, {
    fill: color('surface'),
    border: 6,
    radius: 44,
    shadow: 12,
  })
  let y = top + PAD
  pill(ctx, card.eyebrow, INNER_X, y, {
    size: 26,
    height: 54,
    fill: color('highlight'),
    maxWidth: INNER_W,
  })
  y += 54 + 24

  // 인물 그림 + 오른쪽 글 — 글이 그림보다 짧으면 세로 가운데.
  photo(ctx, image, INNER_X, y, PHOTO, card.grayscale === true)
  const columnH =
    36 + 10 + layout.headline.length * lineHeight(layout.headlineSize) + 16 + 50
  let cy = y + Math.max(0, (layout.rowH - columnH) / 2)
  ctx.fillStyle = color('ink-soft')
  ctx.font = font(800, 28, BODY)
  ctx.fillText(card.caption, COLUMN_X, cy + 2)
  cy += 36 + 10
  ctx.font = font(400, layout.headlineSize, DISPLAY)
  ctx.lineJoin = 'round'
  ctx.lineWidth = 12
  ctx.strokeStyle = ink
  ctx.fillStyle = color(card.headlineColor)
  for (const line of layout.headline) {
    const baseY =
      cy + (lineHeight(layout.headlineSize) - layout.headlineSize) / 2
    ctx.strokeText(line, COLUMN_X + 4, baseY)
    ctx.fillText(line, COLUMN_X + 4, baseY)
    cy += lineHeight(layout.headlineSize)
  }
  cy += 16
  pill(ctx, card.tag, COLUMN_X, cy, {
    size: 26,
    height: 50,
    fill: color('bg'),
    maxWidth: COLUMN_W,
  })
  y += layout.rowH + 28

  // 크림 상자 — 칭호(게임 1) · 한 줄 독설(게임 2).
  sticker(ctx, INNER_X, y, INNER_W, layout.boxH, {
    fill: color('surface-tint'),
    border: 5,
    radius: 28,
  })
  let by = y + BOX_PAD
  ctx.fillStyle = color('ink-soft')
  ctx.font = font(800, 26, BODY)
  ctx.fillText(card.box.label, INNER_X + BOX_PAD, by + 2)
  by += 34 + 6
  ctx.fillStyle = ink
  ctx.font = font(900, 46, BODY)
  for (const line of layout.boxText) {
    ctx.fillText(line, INNER_X + BOX_PAD, by + 4)
    by += 58
  }
  if (layout.boxDetail.length > 0) {
    by += 8
    ctx.font = font(700, 26, BODY)
    for (const line of layout.boxDetail) {
      ctx.fillText(line, INNER_X + BOX_PAD, by + 4)
      by += 36
    }
  }
  y += layout.boxH

  // 기록 칸 — 게임 1만.
  if (card.stats.length > 0) {
    y += 20
    const gap = 20
    const w = (INNER_W - gap * (card.stats.length - 1)) / card.stats.length
    card.stats.forEach((stat, index) => {
      const x = INNER_X + index * (w + gap)
      sticker(ctx, x, y, w, STAT_H, {
        fill: color('surface'),
        border: 4,
        radius: 24,
      })
      ctx.fillStyle = color('ink-soft')
      ctx.font = font(800, 26, BODY)
      ctx.fillText(stat.label, x + 26, y + 22, w - 52)
      ctx.fillStyle = ink
      ctx.font = font(900, 44, BODY)
      ctx.fillText(stat.value, x + 26, y + 58, w - 52)
    })
  }
}

function drawFooter(ctx: CanvasRenderingContext2D, card: ShareCard) {
  // 알약 양옆 꾸밈 캔들 — 시안 A 「캔디 차트」.
  const candles: [number, number, boolean][] = [
    [92, 46, true],
    [136, 70, false],
    [180, 38, true],
    [878, 58, false],
    [922, 34, true],
    [966, 74, true],
  ]
  for (const [x, body, isUp] of candles) {
    candle(ctx, x, CTA_TOP + 42 - body / 2, body, isUp)
  }
  ctx.font = font(900, 40, BODY)
  const ctaW = Math.min(560, ctx.measureText(card.cta).width + 96)
  const ctaX = (SHARE_CARD_WIDTH - ctaW) / 2
  sticker(ctx, ctaX, CTA_TOP, ctaW, 84, {
    fill: color('primary'),
    border: 5,
    radius: 42,
    shadow: 6,
  })
  ctx.save()
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillStyle = color('ink')
  ctx.fillText(card.cta, SHARE_CARD_WIDTH / 2, CTA_TOP + 44, ctaW - 48)
  ctx.font = font(800, 32, BODY)
  ctx.fillText(card.url, SHARE_CARD_WIDTH / 2, SHARE_CARD_HEIGHT - 100)
  ctx.fillStyle = color('ink-soft')
  ctx.font = font(500, 22, BODY)
  ctx.fillText(card.credit, SHARE_CARD_WIDTH / 2, SHARE_CARD_HEIGHT - 44)
  ctx.restore()
}

/** 카드에 쓰는 글꼴과 그 글꼴로 그릴 글자 — 그리기 전에 이 조합의 글꼴 조각을 모두 받는다. */
function fontSpecs(card: ShareCard): [string, string][] {
  const strong = [
    card.brand,
    card.eyebrow,
    card.caption,
    card.tag,
    card.box.label,
    card.url,
    'Yris',
    ...card.stats.map((stat) => stat.label),
  ].join(' ')
  const heavy = [
    card.box.text,
    card.cta,
    ...card.stats.map((stat) => stat.value),
  ].join(' ')
  const specs: [string, string][] = [
    [font(400, 72, DISPLAY), card.headline],
    [font(800, 30, BODY), strong],
    [font(900, 46, BODY), heavy],
    [font(500, 22, BODY), card.credit],
  ]
  if (card.box.detail !== undefined) {
    specs.push([font(700, 26, BODY), card.box.detail])
  }
  return specs
}

/**
 * 공유 카드 PNG — canvas가 없으면(옛 브라우저·jsdom) 기다리지 않고 바로 실패한다. 글꼴·그림을 다 받은 뒤
 * 그린다.
 */
export async function drawShareCard(card: ShareCard): Promise<Blob> {
  const canvas = document.createElement('canvas')
  canvas.width = SHARE_CARD_WIDTH
  canvas.height = SHARE_CARD_HEIGHT
  const ctx = canvas.getContext('2d')
  if (ctx === null) throw new Error('canvas를 쓸 수 없다')

  const [image, logo] = await Promise.all([
    loadImage(card.image),
    loadImage('/images/yris-logo.png'),
    loadFonts(fontSpecs(card)),
  ])

  ctx.fillStyle = color('bg')
  ctx.fillRect(0, 0, SHARE_CARD_WIDTH, SHARE_CARD_HEIGHT)
  ctx.textBaseline = 'top'
  drawBand(ctx, card, logo)
  drawCard(ctx, card, layoutOf(ctx, card), image)
  drawFooter(ctx, card)
  return canvasToPng(canvas)
}
