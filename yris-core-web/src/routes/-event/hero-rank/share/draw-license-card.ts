import {
  canvasToPng,
  font,
  loadFonts,
  loadImage,
  roundRect,
} from '@/lib/canvas-card'
import type { Grade } from '../hero-rank-data'
import type { LicenseCard } from './license-card'

/**
 * 회원증 이미지를 canvas로 그려 PNG로 만든다(세로 1080×1350, 인스타 피드 4:5) — 화면의 회원증과 같은 빨간 머리띠·
 * 사진 칸·등급 도장에, 아래로 능력치 오각형과 재해 레벨·사이타마 비교를 붙인다.
 *
 * 배치: 위 노랑 알약(이벤트 이름) → 회원증 카드 → 왼쪽 능력치·오른쪽 재해 레벨 두 칸 → 아래 「나도 시험 보기 →」
 * 알약과 주소. 바탕은 화면처럼 종이색 위 노란 집중선이다.
 *
 * 글꼴은 `index.html`이 받는 Gothic A1이다. 고정 문구의 글꼴을 못 받으면 실패로 끝낸다(시스템 글꼴로 그린 카드를
 * 내보내지 않는다). 사람이 적은 이름은 어떤 글자가 올지 몰라 받기를 시도만 하고, 없는 글자는 기기 글꼴로 그린다.
 * 사진 칸에는 같은 사이트의 히어로 얼굴(TMDB 공식 그림)을 싣고, 카드 아래에 그 출처와 권리 표기를 한 줄 적는다.
 */

export const LICENSE_CARD_WIDTH = 1080
export const LICENSE_CARD_HEIGHT = 1350

const FAMILY = "'Gothic A1', sans-serif"

const INK = '#1d1d1f'
const INK_SOFT = '#5c5c66'
const RED = '#e63946'
const YELLOW = '#ffd23f'
const PAPER = '#fffaf0'
const WHITE = '#ffffff'

const PORTRAIT_COLOR: Record<Grade, string> = {
  S: RED,
  A: '#2f6fed',
  B: YELLOW,
  C: '#9fe39a',
  fail: '#d9d9de',
}

const SHADOW = 14
const CARD_X = 80
const CARD_Y = 150
const CARD_W = 906
const CARD_H = 700
const PANEL_Y = CARD_Y + CARD_H + 40
const PANEL_W = 436
const PANEL_H = 290

type Ctx = CanvasRenderingContext2D

/** 먹 테두리와 번지지 않는 먹 그림자를 단 상자. */
function box(
  ctx: Ctx,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
  fill: string,
  border = 6,
  shadow = 0,
) {
  if (shadow > 0) {
    ctx.fillStyle = INK
    roundRect(ctx, x + shadow, y + shadow, w, h, r)
    ctx.fill()
  }
  ctx.fillStyle = fill
  roundRect(ctx, x, y, w, h, r)
  ctx.fill()
  ctx.lineWidth = border
  ctx.strokeStyle = INK
  ctx.stroke()
}

function text(
  ctx: Ctx,
  value: string,
  x: number,
  y: number,
  weight: number,
  size: number,
  color: string,
  align: CanvasTextAlign = 'left',
) {
  ctx.font = font(weight, size, FAMILY)
  ctx.fillStyle = color
  ctx.textAlign = align
  ctx.fillText(value, x, y)
}

/** 줄 너비를 넘으면 글자 크기를 줄여 한 줄에 맞춘다. */
function fitText(
  ctx: Ctx,
  value: string,
  x: number,
  y: number,
  weight: number,
  size: number,
  color: string,
  maxWidth: number,
  align: CanvasTextAlign = 'left',
) {
  let current = size
  ctx.font = font(weight, current, FAMILY)
  while (current > 14 && ctx.measureText(value).width > maxWidth) {
    current -= 2
    ctx.font = font(weight, current, FAMILY)
  }
  text(ctx, value, x, y, weight, current, color, align)
}

function background(ctx: Ctx) {
  ctx.fillStyle = PAPER
  ctx.fillRect(0, 0, LICENSE_CARD_WIDTH, LICENSE_CARD_HEIGHT)
  const cx = LICENSE_CARD_WIDTH / 2
  const cy = -120
  ctx.fillStyle = 'rgba(255, 210, 63, 0.35)'
  for (let index = 0; index < 30; index += 1) {
    const from = (index / 30) * Math.PI * 2
    ctx.beginPath()
    ctx.moveTo(cx, cy)
    ctx.arc(cx, cy, 2000, from, from + Math.PI / 40)
    ctx.closePath()
    ctx.fill()
  }
  const fade = ctx.createLinearGradient(0, 0, 0, LICENSE_CARD_HEIGHT)
  fade.addColorStop(0.35, 'rgba(255, 250, 240, 0)')
  fade.addColorStop(0.75, PAPER)
  ctx.fillStyle = fade
  ctx.fillRect(0, 0, LICENSE_CARD_WIDTH, LICENSE_CARD_HEIGHT)
}

/** 협회 문장 — 화면 `Emblem`(32×36)과 같은 방패와 별. */
function emblem(ctx: Ctx, x: number, y: number, scale: number) {
  ctx.save()
  ctx.translate(x, y)
  ctx.scale(scale, scale)
  ctx.lineJoin = 'round'
  ctx.fillStyle = YELLOW
  ctx.strokeStyle = INK
  ctx.lineWidth = 2.5
  const shield = new Path2D(
    'M16 2 29 7v10c0 8-5.5 13.5-13 17C8.5 30.5 3 25 3 17V7Z',
  )
  ctx.fill(shield)
  ctx.stroke(shield)
  const star = new Path2D(
    'm16 9 2.3 4.8 5.2.7-3.8 3.6.9 5.2L16 20.8l-4.6 2.5.9-5.2-3.8-3.6 5.2-.7Z',
  )
  ctx.fillStyle = RED
  ctx.lineWidth = 1.5
  ctx.fill(star)
  ctx.stroke(star)
  ctx.restore()
}

function barcode(
  ctx: Ctx,
  code: string,
  x: number,
  y: number,
  w: number,
  h: number,
) {
  const widths = [...`HA${code}`].flatMap((character) => {
    const value = character.charCodeAt(0)
    return [1 + (value % 3), 1 + ((value >> 2) % 2), 1 + ((value >> 3) % 3)]
  })
  const unit = w / widths.reduce((sum, width) => sum + width, 0)
  let cursor = x
  ctx.fillStyle = INK
  widths.forEach((width, index) => {
    if (index % 2 === 0) ctx.fillRect(cursor, y, width * unit, h)
    cursor += width * unit
  })
}

function licenseCard(ctx: Ctx, card: LicenseCard, portrait: HTMLImageElement) {
  box(ctx, CARD_X, CARD_Y, CARD_W, CARD_H, 40, WHITE, 7, SHADOW)

  // 머리띠 — 카드 모서리 안으로 잘라 그린다.
  ctx.save()
  roundRect(ctx, CARD_X, CARD_Y, CARD_W, CARD_H, 40)
  ctx.clip()
  ctx.fillStyle = RED
  ctx.fillRect(CARD_X, CARD_Y, CARD_W, 124)
  ctx.restore()
  ctx.lineWidth = 7
  ctx.strokeStyle = INK
  roundRect(ctx, CARD_X, CARD_Y, CARD_W, CARD_H, 40)
  ctx.stroke()
  emblem(ctx, CARD_X + 34, CARD_Y + 22, 2.2)
  text(
    ctx,
    'HERO ASSOCIATION',
    CARD_X + 120,
    CARD_Y + 52,
    900,
    24,
    'rgba(255,255,255,0.9)',
  )
  text(ctx, card.title, CARD_X + 120, CARD_Y + 100, 900, 44, WHITE)
  ctx.lineWidth = 4
  ctx.strokeStyle = 'rgba(255,255,255,0.8)'
  roundRect(ctx, CARD_X + CARD_W - 168, CARD_Y + 40, 132, 46, 10)
  ctx.stroke()
  text(
    ctx,
    'MEMBER',
    CARD_X + CARD_W - 102,
    CARD_Y + 72,
    900,
    22,
    WHITE,
    'center',
  )

  // 사진 칸 — 같은 등급 히어로의 얼굴(정사각 그림의 가운데를 4:5로 잘라 채운다)과 아래 이름·등급 꼬리표.
  const px = CARD_X + 40
  const py = CARD_Y + 160
  const pw = 180
  const ph = 222
  ctx.save()
  roundRect(ctx, px, py, pw, ph, 22)
  ctx.clip()
  ctx.fillStyle = PORTRAIT_COLOR[card.grade]
  ctx.fillRect(px, py, pw, ph)
  const sourceW = (portrait.naturalHeight * pw) / ph
  ctx.drawImage(
    portrait,
    (portrait.naturalWidth - sourceW) / 2,
    0,
    sourceW,
    portrait.naturalHeight,
    px,
    py,
    pw,
    ph,
  )
  ctx.restore()
  ctx.lineWidth = 6
  ctx.strokeStyle = INK
  roundRect(ctx, px, py, pw, ph, 22)
  ctx.stroke()
  fitText(
    ctx,
    card.portrait.name,
    px + pw / 2,
    py + ph + 30,
    900,
    22,
    INK,
    pw,
    'center',
  )
  fitText(
    ctx,
    card.portrait.tag,
    px + pw / 2,
    py + ph + 56,
    900,
    18,
    RED,
    pw,
    'center',
  )

  // 오른쪽 — 이름·등급·회원 번호·발급일.
  const rx = px + 216
  const rw = CARD_X + CARD_W - 40 - rx
  text(ctx, card.nameLabel, rx, py + 30, 700, 26, INK_SOFT)
  if (card.name === '')
    fitText(ctx, card.noName, rx, py + 96, 900, 54, '#a0a0aa', rw)
  else fitText(ctx, card.name, rx, py + 96, 900, 58, INK, rw)
  ctx.save()
  ctx.setLineDash([10, 8])
  ctx.lineWidth = 3
  ctx.strokeStyle = 'rgba(29,29,31,0.35)'
  ctx.beginPath()
  ctx.moveTo(rx, py + 116)
  ctx.lineTo(rx + rw, py + 116)
  ctx.stroke()
  ctx.restore()
  fitText(ctx, card.gradeLabel, rx, py + 190, 900, 72, RED, rw)
  text(ctx, card.numberLabel, rx, py + 236, 700, 24, INK_SOFT)
  text(ctx, card.issuedLabel, rx + 300, py + 236, 700, 24, INK_SOFT)
  text(ctx, card.number, rx, py + 276, 900, 36, INK)
  text(ctx, card.issued, rx + 300, py + 276, 900, 36, INK)

  // 특기·보완 과제 상자.
  const sy = py + 290
  box(ctx, px, sy, CARD_W - 80, 116, 20, PAPER, 5)
  text(ctx, card.bestLabel, px + 28, sy + 48, 900, 26, RED)
  fitText(ctx, card.best, px + 200, sy + 48, 700, 32, INK, CARD_W - 320)
  text(ctx, card.worstLabel, px + 28, sy + 94, 900, 26, INK_SOFT)
  fitText(ctx, card.worst, px + 200, sy + 94, 700, 32, INK, CARD_W - 320)

  // 바코드·활동 조건, 오른쪽 아래 등급 도장.
  barcode(ctx, card.number, px, sy + 144, 300, 46)
  fitText(ctx, card.duty, px, sy + 230, 700, 26, INK_SOFT, 560)
  const isPass = card.grade !== 'fail'
  const stampColor = isPass ? RED : INK
  ctx.save()
  ctx.translate(CARD_X + CARD_W - 120, sy + 172)
  ctx.rotate((-8 * Math.PI) / 180)
  ctx.fillStyle = 'rgba(255,255,255,0.85)'
  ctx.beginPath()
  ctx.arc(0, 0, 70, 0, Math.PI * 2)
  ctx.fill()
  ctx.lineWidth = 10
  ctx.strokeStyle = stampColor
  ctx.stroke()
  if (isPass) {
    text(ctx, card.stamp, 0, 18, 900, 72, stampColor, 'center')
    text(ctx, 'CLASS', 0, 46, 900, 20, stampColor, 'center')
  } else {
    text(ctx, card.stamp, 0, 12, 900, 34, stampColor, 'center')
  }
  ctx.restore()
}

function statsPanel(ctx: Ctx, card: LicenseCard) {
  const x = CARD_X
  box(ctx, x, PANEL_Y, PANEL_W, PANEL_H, 32, WHITE, 6, 10)
  text(ctx, card.statsTitle, x + 30, PANEL_Y + 50, 900, 30, INK)
  const cx = x + PANEL_W / 2
  const cy = PANEL_Y + 172
  const radius = 92
  const point = (index: number, ratio: number): [number, number] => {
    const angle = -Math.PI / 2 + (index * 2 * Math.PI) / card.stats.length
    return [
      cx + Math.cos(angle) * radius * ratio,
      cy + Math.sin(angle) * radius * ratio,
    ]
  }
  const shape = (ratioAt: (index: number) => number) => {
    ctx.beginPath()
    card.stats.forEach((_, index) => {
      const [px, py] = point(index, ratioAt(index))
      if (index === 0) ctx.moveTo(px, py)
      else ctx.lineTo(px, py)
    })
    ctx.closePath()
  }
  for (const level of [0.25, 0.5, 0.75, 1]) {
    shape(() => level)
    ctx.lineWidth = level === 1 ? 4 : 2
    ctx.strokeStyle = level === 1 ? INK : 'rgba(29,29,31,0.2)'
    if (level === 1) {
      ctx.fillStyle = PAPER
      ctx.fill()
    }
    ctx.stroke()
  }
  shape((index) => Math.max(0.04, card.stats[index].ratio))
  ctx.fillStyle = 'rgba(230,57,70,0.45)'
  ctx.fill()
  ctx.lineWidth = 5
  ctx.lineJoin = 'round'
  ctx.strokeStyle = RED
  ctx.stroke()
  card.stats.forEach((stat, index) => {
    const [lx, ly] = point(index, 1.3)
    text(ctx, stat.label, lx, ly + 8, 900, 22, INK, 'center')
  })
}

function disasterPanel(ctx: Ctx, card: LicenseCard) {
  const x = CARD_X + CARD_W - PANEL_W
  box(ctx, x, PANEL_Y, PANEL_W, PANEL_H, 32, WHITE, 6, 10)
  fitText(
    ctx,
    card.disasterTitle,
    x + 30,
    PANEL_Y + 50,
    900,
    28,
    INK,
    PANEL_W - 60,
  )
  const cellW = (PANEL_W - 60 - 4 * 8) / 5
  card.disasters.forEach((entry, index) => {
    const cellX = x + 30 + index * (cellW + 8)
    box(
      ctx,
      cellX,
      PANEL_Y + 74,
      cellW,
      56,
      12,
      entry.isReached ? RED : PAPER,
      4,
    )
    text(
      ctx,
      entry.label,
      cellX + cellW / 2,
      PANEL_Y + 110,
      900,
      20,
      entry.isReached ? WHITE : INK_SOFT,
      'center',
    )
  })
  fitText(
    ctx,
    card.disasterNote,
    x + 30,
    PANEL_Y + 172,
    700,
    24,
    INK_SOFT,
    PANEL_W - 60,
  )
  ctx.strokeStyle = 'rgba(29,29,31,0.15)'
  ctx.lineWidth = 2
  ctx.beginPath()
  ctx.moveTo(x + 30, PANEL_Y + 200)
  ctx.lineTo(x + PANEL_W - 30, PANEL_Y + 200)
  ctx.stroke()
  fitText(ctx, card.saitama, x + 30, PANEL_Y + 254, 900, 30, INK, PANEL_W - 60)
}

/** 카드 아래 출처 줄 — 일본어 권리 표기가 섞여 있어 글꼴 받기에 넣지 않고, 없는 글자는 기기 글꼴로 그린다. */
function credit(ctx: Ctx, card: LicenseCard) {
  fitText(
    ctx,
    card.credit,
    CARD_X,
    CARD_Y + CARD_H + 30,
    700,
    18,
    INK_SOFT,
    CARD_W,
  )
}

function footer(ctx: Ctx, card: LicenseCard) {
  ctx.font = font(900, 40, FAMILY)
  const ctaW = ctx.measureText(card.cta).width + 96
  const ctaX = (LICENSE_CARD_WIDTH - ctaW) / 2
  const ctaY = LICENSE_CARD_HEIGHT - 146
  box(ctx, ctaX, ctaY, ctaW, 84, 42, RED, 6, 8)
  text(
    ctx,
    card.cta,
    LICENSE_CARD_WIDTH / 2,
    ctaY + 56,
    900,
    40,
    WHITE,
    'center',
  )
  text(
    ctx,
    card.url,
    LICENSE_CARD_WIDTH / 2,
    LICENSE_CARD_HEIGHT - 22,
    700,
    28,
    INK_SOFT,
    'center',
  )
}

function heading(ctx: Ctx, card: LicenseCard) {
  ctx.font = font(900, 34, FAMILY)
  const w = ctx.measureText(card.heading).width + 72
  const x = (LICENSE_CARD_WIDTH - w) / 2
  box(ctx, x, 54, w, 66, 33, YELLOW, 5, 6)
  text(ctx, card.heading, LICENSE_CARD_WIDTH / 2, 99, 900, 34, INK, 'center')
}

/** 고정 문구 전부 — 글꼴 받기에 넘긴다(사람이 적은 이름은 뺀다). */
function fixedText(card: LicenseCard): string {
  return [
    'HERO ASSOCIATION MEMBER CLASS',
    card.heading,
    card.title,
    card.portrait.name,
    card.portrait.tag,
    card.nameLabel,
    card.noName,
    card.gradeLabel,
    card.numberLabel,
    card.number,
    card.issuedLabel,
    card.issued,
    card.bestLabel,
    card.best,
    card.worstLabel,
    card.worst,
    card.duty,
    card.stamp,
    card.statsTitle,
    ...card.stats.map((stat) => stat.label),
    card.disasterTitle,
    ...card.disasters.map((entry) => entry.label),
    card.disasterNote,
    card.saitama,
    card.cta,
    card.url,
  ].join(' ')
}

export async function drawLicenseCard(card: LicenseCard): Promise<Blob> {
  const fixed = fixedText(card)
  await loadFonts([
    [font(900, 40, FAMILY), fixed],
    [font(700, 40, FAMILY), fixed],
  ])
  if (card.name !== '') {
    // 이름에 Gothic A1에 없는 글자가 있으면 기기 글꼴로 그린다 — 실패로 치지 않는다.
    await document.fonts.load(font(900, 58, FAMILY), card.name).catch(() => [])
  }
  const portrait = await loadImage(card.portrait.src)
  const canvas = document.createElement('canvas')
  canvas.width = LICENSE_CARD_WIDTH
  canvas.height = LICENSE_CARD_HEIGHT
  const ctx = canvas.getContext('2d')
  if (ctx === null) throw new Error('canvas를 쓸 수 없다')
  ctx.textBaseline = 'alphabetic'
  background(ctx)
  heading(ctx, card)
  licenseCard(ctx, card, portrait)
  credit(ctx, card)
  statsPanel(ctx, card)
  disasterPanel(ctx, card)
  footer(ctx, card)
  return canvasToPng(canvas)
}
