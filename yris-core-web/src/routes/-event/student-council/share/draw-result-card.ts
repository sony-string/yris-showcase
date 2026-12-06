import {
  canvasToPng,
  font,
  loadFonts,
  loadImage,
  roundRect,
  wrap,
} from '@/lib/canvas-card'
import type { HeroineId } from '../quiz-data'
import { STUDENT_COUNCIL_THEME } from '../sc-theme'
import type { ResultCard } from './result-card'

/**
 * 결과 카드를 canvas로 그려 PNG로 만든다(세로 1080×1350, 인스타 피드 4:5) — 화면 「학생회실 만화 팝」과 같은 흰 종이,
 * 굵은 먹 테두리, 번지지 않는 색 그림자, 5색 띠.
 *
 * 배치: 위 줄(Yris 로고 · 작품 이름 노랑 알약) → 5색 띠 → 흰 카드(「당신의 취향 히로인은」 · 큰 이름 · 탄만 반전 문구
 * · 왼쪽 장면 컷과 오른쪽 직책 알약·「~한 타입에 약한 사람」 상자 · 분홍 판정 한 줄) → 아래 「나도 해 보기 →」 알약 ·
 * 주소 · 출처 줄. 카드는 띠와 아래 줄 사이 가운데에 둔다.
 *
 * 글꼴은 이 페이지 전용 subset(`SC Black Han Sans`·`SC Gothic A1`, `use-student-council-fonts.ts`)이라 카드에 그리는
 * 글자도 subset에 들어 있어야 한다 — 문구를 바꾸면 `scripts/event-fonts/subset-student-council.py`를 다시 돌린다.
 * 글꼴을 못 받으면 실패로 끝낸다(시스템 글꼴로 그린 카드를 내보내지 않는다). 관계도 그림은 이미지 서버가 CORS를
 * 열지 않아 canvas에 못 싣고, 같은 사이트의 장면 컷(320×320)을 거의 원래 크기로 쓴다.
 */

export const RESULT_CARD_WIDTH = 1080
export const RESULT_CARD_HEIGHT = 1350

const DISPLAY = "'SC Black Han Sans', 'SC Gothic A1', sans-serif"
const BODY = "'SC Gothic A1', sans-serif"

const MARGIN = 60
const CARD_X = MARGIN
const CARD_SHADOW = 14
const CARD_W = RESULT_CARD_WIDTH - MARGIN * 2 - CARD_SHADOW
const CARD_PAD_X = 52
const CARD_PAD_Y = 50
const INNER_W = CARD_W - CARD_PAD_X * 2
const STRIP_Y = 128
const STRIP_H = 30
/** 카드를 둘 자리 — 띠 아래부터 아래 줄(「나도 해 보기」 알약) 위까지. */
const AREA_TOP = STRIP_Y + STRIP_H + 24
const CTA_Y = 1146
const AREA_BOTTOM = CTA_Y - 28
const STILL = 340
const COLUMN_GAP = 46

/** 장면 컷 그림자 색 — 화면 육각형 틀(`HEROINE_FILL`)과 같은 히로인 색. */
const HEROINE_COLOR: Record<HeroineId, string> = {
  hisako: 'yellow',
  arisu: 'blue',
  komaro: 'pink',
  satomi: 'purple',
  tan: 'teal',
}

const STRIP_COLORS = ['pink', 'teal', 'yellow', 'blue', 'purple'] as const

function color(name: string): string {
  return (STUDENT_COUNCIL_THEME as Record<string, string>)[`--sc-${name}`]
}

interface BoxStyle {
  fill: string
  border: number
  radius: number
  /** 번지지 않는 그림자 — 없으면 그리지 않는다. */
  shadow?: { size: number; color: string }
}

/** 스티커 상자 — 색 그림자 → 바탕 → 먹 테두리. */
function box(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  style: BoxStyle,
) {
  if (style.shadow !== undefined) {
    roundRect(
      ctx,
      x + style.shadow.size,
      y + style.shadow.size,
      w,
      h,
      style.radius,
    )
    ctx.fillStyle = style.shadow.color
    ctx.fill()
  }
  roundRect(ctx, x, y, w, h, style.radius)
  ctx.fillStyle = style.fill
  ctx.fill()
  ctx.lineWidth = style.border
  ctx.strokeStyle = color('ink')
  ctx.stroke()
}

/** `(cx, cy)`를 축으로 `degrees`만큼 기울여 그린다. */
function tilted(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  degrees: number,
  draw: () => void,
) {
  ctx.save()
  ctx.translate(cx, cy)
  ctx.rotate((degrees * Math.PI) / 180)
  ctx.translate(-cx, -cy)
  draw()
  ctx.restore()
}

/** 알약(글자 가운데) — 폭은 글자에 맞춘다. 그린 폭을 돌려준다. */
function pill(
  ctx: CanvasRenderingContext2D,
  text: string,
  x: number,
  y: number,
  options: { size: number; height: number; fill: string },
): number {
  ctx.font = font(900, options.size, BODY)
  const width = ctx.measureText(text).width + options.height * 0.9
  box(ctx, x, y, width, options.height, {
    fill: options.fill,
    border: 4,
    radius: options.height / 2,
  })
  ctx.fillStyle = color('ink')
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillText(text, x + width / 2, y + options.height / 2 + 1)
  return width
}

function pillWidth(
  ctx: CanvasRenderingContext2D,
  text: string,
  size: number,
  height: number,
): number {
  ctx.font = font(900, size, BODY)
  return ctx.measureText(text).width + height * 0.9
}

/** 큰 이름 글자 크기 — 폭(테두리 포함)에 맞춰 줄인다. */
function nameSize(ctx: CanvasRenderingContext2D, name: string): number {
  let size = 104
  ctx.font = font(400, size, DISPLAY)
  while (size > 60 && ctx.measureText(name).width + size * 0.2 > INNER_W) {
    size -= 2
    ctx.font = font(400, size, DISPLAY)
  }
  return size
}

/** 화면 제목과 같은 글자 — 분홍 글자에 먹 테두리(글자 뒤에 칠한다)와 번지지 않는 먹 그림자. */
function popText(
  ctx: CanvasRenderingContext2D,
  text: string,
  x: number,
  y: number,
  size: number,
) {
  const stroke = Math.round(size * 0.13)
  const offset = Math.round(size * 0.08)
  ctx.font = font(400, size, DISPLAY)
  ctx.textAlign = 'center'
  ctx.textBaseline = 'top'
  ctx.lineJoin = 'round'
  ctx.lineWidth = stroke
  ctx.strokeStyle = color('ink')
  ctx.fillStyle = color('ink')
  ctx.strokeText(text, x + offset, y + offset)
  ctx.fillText(text, x + offset, y + offset)
  ctx.strokeText(text, x, y)
  ctx.fillStyle = color('pink')
  ctx.fillText(text, x, y)
}

function drawBackground(ctx: CanvasRenderingContext2D) {
  ctx.fillStyle = color('paper')
  ctx.fillRect(0, 0, RESULT_CARD_WIDTH, RESULT_CARD_HEIGHT)
  const circles = [
    ['pink-mist', 1070, 330, 170],
    ['teal-mist', 0, 780, 140],
    ['yellow-mist', 1060, 1110, 120],
    ['purple-mist', 40, 1270, 100],
  ] as const
  for (const [name, x, y, r] of circles) {
    ctx.beginPath()
    ctx.arc(x, y, r, 0, Math.PI * 2)
    ctx.fillStyle = color(name)
    ctx.fill()
  }
}

/** 위 줄 — 왼쪽 Yris 로고, 오른쪽 작품 이름 알약, 그 아래 5색 띠. */
function drawTop(
  ctx: CanvasRenderingContext2D,
  card: ResultCard,
  logo: HTMLImageElement,
) {
  ctx.drawImage(logo, MARGIN, 44, 56, 56)
  ctx.font = font(900, 36, BODY)
  ctx.fillStyle = color('ink')
  ctx.textAlign = 'left'
  ctx.textBaseline = 'middle'
  ctx.fillText('YRIS', MARGIN + 70, 74)
  const right = RESULT_CARD_WIDTH - MARGIN
  pill(ctx, card.work, right - pillWidth(ctx, card.work, 26, 56), 44, {
    size: 26,
    height: 56,
    fill: color('yellow'),
  })

  const cell = RESULT_CARD_WIDTH / STRIP_COLORS.length
  STRIP_COLORS.forEach((name, index) => {
    ctx.fillStyle = color(name)
    ctx.fillRect(index * cell, STRIP_Y, cell, STRIP_H)
  })
  ctx.fillStyle = color('ink')
  ctx.fillRect(0, STRIP_Y - 2, RESULT_CARD_WIDTH, 4)
  ctx.fillRect(0, STRIP_Y + STRIP_H - 2, RESULT_CARD_WIDTH, 4)
  for (let index = 1; index < STRIP_COLORS.length; index += 1) {
    ctx.fillRect(index * cell - 2, STRIP_Y, 4, STRIP_H)
  }
}

interface Layout {
  nameSize: number
  weakLines: string[]
  kickerLines: string[]
  /** 장면 컷 오른쪽 칸(직책 알약 + 약한 타입 상자)의 높이. */
  columnHeight: number
  rowHeight: number
  height: number
}

const HEADING = { size: 40, line: 48 }
const TWIST = { size: 34, line: 42, pill: 60 }
const ROLE = { size: 30, height: 58 }
const WEAK = { size: 34, line: 46, pad: 26 }
const KICKER = { size: 30, line: 40 }
const COLUMN_W = INNER_W - STILL - COLUMN_GAP - 6

function layoutOf(ctx: CanvasRenderingContext2D, card: ResultCard): Layout {
  const size = nameSize(ctx, card.name)
  ctx.font = font(900, WEAK.size, BODY)
  const weakLines = wrap(ctx, card.weakFor, COLUMN_W - WEAK.pad * 2)
  ctx.font = font(900, KICKER.size, BODY)
  const kickerLines = wrap(ctx, card.kicker, INNER_W)
  const columnHeight =
    ROLE.height + 20 + weakLines.length * WEAK.line + WEAK.pad * 2
  const rowHeight = Math.max(STILL + 20, columnHeight)
  const twistHeight =
    card.twist === undefined ? 0 : 18 + TWIST.line + 14 + TWIST.pill
  const height =
    CARD_PAD_Y +
    HEADING.line +
    12 +
    Math.round(size * 1.12) +
    twistHeight +
    34 +
    rowHeight +
    30 +
    kickerLines.length * KICKER.line +
    CARD_PAD_Y
  return {
    nameSize: size,
    weakLines,
    kickerLines,
    columnHeight,
    rowHeight,
    height,
  }
}

/** 반전 문구 — 「(참고: 남자입니다)」와 살짝 기운 노랑 알약 한 줄. 그린 아래 끝을 돌려준다. */
function drawTwist(
  ctx: CanvasRenderingContext2D,
  twist: NonNullable<ResultCard['twist']>,
  center: number,
  top: number,
): number {
  ctx.font = font(900, TWIST.size, BODY)
  ctx.fillStyle = color('ink')
  ctx.textAlign = 'center'
  ctx.textBaseline = 'top'
  ctx.fillText(twist.note, center, top)
  const pillTop = top + TWIST.line + 14
  const width = pillWidth(ctx, twist.line, 32, TWIST.pill)
  tilted(ctx, center, pillTop + TWIST.pill / 2, -2, () => {
    pill(ctx, twist.line, center - width / 2, pillTop, {
      size: 32,
      height: TWIST.pill,
      fill: color('yellow'),
    })
  })
  return pillTop + TWIST.pill
}

/** 가운데 줄 — 왼쪽 기운 장면 컷, 오른쪽 직책 알약과 「~한 타입에 약한 사람」 상자. */
function drawRow(
  ctx: CanvasRenderingContext2D,
  card: ResultCard,
  layout: Layout,
  still: HTMLImageElement,
  top: number,
) {
  const stillX = CARD_X + CARD_PAD_X + 6
  const stillY = top + (layout.rowHeight - STILL) / 2
  tilted(ctx, stillX + STILL / 2, stillY + STILL / 2, -3, () => {
    box(ctx, stillX, stillY, STILL, STILL, {
      fill: color('paper'),
      border: 6,
      radius: 24,
      shadow: { size: 12, color: color(HEROINE_COLOR[card.heroineId]) },
    })
    ctx.save()
    roundRect(ctx, stillX + 3, stillY + 3, STILL - 6, STILL - 6, 21)
    ctx.clip()
    ctx.drawImage(still, stillX + 3, stillY + 3, STILL - 6, STILL - 6)
    ctx.restore()
    roundRect(ctx, stillX, stillY, STILL, STILL, 24)
    ctx.lineWidth = 6
    ctx.strokeStyle = color('ink')
    ctx.stroke()
  })

  const columnX = stillX + STILL + COLUMN_GAP
  const columnY = top + (layout.rowHeight - layout.columnHeight) / 2
  pill(ctx, card.role, columnX, columnY, {
    size: ROLE.size,
    height: ROLE.height,
    fill: color('yellow'),
  })
  const boxY = columnY + ROLE.height + 20
  const boxH = layout.weakLines.length * WEAK.line + WEAK.pad * 2
  box(ctx, columnX, boxY, COLUMN_W, boxH, {
    fill: color('paper'),
    border: 4,
    radius: 16,
    shadow: { size: 8, color: color('teal') },
  })
  ctx.font = font(900, WEAK.size, BODY)
  ctx.fillStyle = color('ink')
  ctx.textAlign = 'left'
  ctx.textBaseline = 'top'
  layout.weakLines.forEach((line, index) => {
    ctx.fillText(
      line,
      columnX + WEAK.pad,
      boxY + WEAK.pad + index * WEAK.line + (WEAK.line - WEAK.size) / 2,
    )
  })
}

function drawCard(
  ctx: CanvasRenderingContext2D,
  card: ResultCard,
  layout: Layout,
  still: HTMLImageElement,
) {
  const area = AREA_BOTTOM - AREA_TOP
  const y = AREA_TOP + Math.max(0, (area - layout.height - CARD_SHADOW) / 2)
  const center = CARD_X + CARD_W / 2
  box(ctx, CARD_X, y, CARD_W, layout.height, {
    fill: color('paper'),
    border: 6,
    radius: 28,
    shadow: { size: CARD_SHADOW, color: color('pink') },
  })

  let cursor = y + CARD_PAD_Y
  ctx.font = font(900, HEADING.size, BODY)
  ctx.fillStyle = color('ink')
  ctx.textAlign = 'center'
  ctx.textBaseline = 'top'
  ctx.fillText(card.heading, center, cursor + (HEADING.line - HEADING.size) / 2)
  cursor += HEADING.line + 12
  popText(ctx, card.name, center, cursor, layout.nameSize)
  cursor += Math.round(layout.nameSize * 1.12)
  if (card.twist !== undefined) {
    cursor = drawTwist(ctx, card.twist, center, cursor + 18)
  }
  cursor += 34
  drawRow(ctx, card, layout, still, cursor)
  cursor += layout.rowHeight + 30

  ctx.font = font(900, KICKER.size, BODY)
  ctx.fillStyle = color('pink')
  ctx.textAlign = 'center'
  ctx.textBaseline = 'top'
  layout.kickerLines.forEach((line, index) => {
    ctx.fillText(line, center, cursor + index * KICKER.line)
  })
}

/** 아래 줄 — 분홍 「나도 해 보기 →」 알약, 주소, 출처 줄. */
function drawBottom(ctx: CanvasRenderingContext2D, card: ResultCard) {
  const center = RESULT_CARD_WIDTH / 2
  const height = 76
  ctx.font = font(400, 36, DISPLAY)
  const width = ctx.measureText(card.cta).width + 96
  box(ctx, center - width / 2, CTA_Y, width, height, {
    fill: color('pink'),
    border: 5,
    radius: height / 2,
    shadow: { size: 7, color: color('ink') },
  })
  ctx.fillStyle = color('paper')
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillText(card.cta, center, CTA_Y + height / 2 + 2)

  ctx.font = font(700, 30, BODY)
  ctx.fillStyle = color('ink')
  ctx.textBaseline = 'top'
  ctx.fillText(card.url, center, CTA_Y + height + 22)
  ctx.font = font(500, 20, BODY)
  ctx.fillStyle = color('ink-dim')
  ctx.fillText(card.credit, center, RESULT_CARD_HEIGHT - 52)
}

/** 카드에 쓰는 글꼴과 그 글꼴로 그릴 글자 — 그리기 전에 모두 받는다. */
function fontSpecs(card: ResultCard): [string, string][] {
  const heavy = [
    'YRIS',
    card.work,
    card.heading,
    card.role,
    card.weakFor,
    card.kicker,
    card.twist?.note ?? '',
    card.twist?.line ?? '',
    card.cta,
  ].join(' ')
  return [
    [font(400, 104, "'SC Black Han Sans'"), `${card.name} ${card.cta}`],
    [font(900, 34, "'SC Gothic A1'"), heavy],
    [font(700, 30, "'SC Gothic A1'"), card.url],
    [font(500, 20, "'SC Gothic A1'"), card.credit],
  ]
}

/**
 * 결과 카드 PNG — canvas가 없으면(옛 브라우저·jsdom) 기다리지 않고 바로 실패한다. 글꼴·그림을 다 받은 뒤
 * 그린다.
 */
export async function drawResultCard(card: ResultCard): Promise<Blob> {
  const canvas = document.createElement('canvas')
  canvas.width = RESULT_CARD_WIDTH
  canvas.height = RESULT_CARD_HEIGHT
  const ctx = canvas.getContext('2d')
  if (ctx === null) throw new Error('canvas를 쓸 수 없다')

  const [still, logo] = await Promise.all([
    loadImage(card.stillSrc),
    loadImage('/images/yris-logo.png'),
    loadFonts(fontSpecs(card)),
  ])

  drawBackground(ctx)
  drawTop(ctx, card, logo)
  drawCard(ctx, card, layoutOf(ctx, card), still)
  drawBottom(ctx, card)
  return canvasToPng(canvas)
}
