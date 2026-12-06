import {
  badMatchOf,
  goodMatchOf,
  tagsOf,
  type WatchType,
} from './watch-type-data'

/**
 * 결과 이미지(인스타 스토리 9:16, 1080×1920) — 브라우저 캔버스로 그린다. 서버가 없어도 되고, 그림·글꼴은 이미
 * 화면에 있는 것(유형 그림·Gothic A1)을 쓴다.
 *
 * 짜임: 「나의 애니 시청 유형은」 → 호칭 → 한 줄 → 유형 그림 → 태그 넷 → 자주 듣는 말 → 잘 맞는/안 맞는 유형 →
 * 「나도 해 보기 · 주소」. 잘 맞는/안 맞는 유형을 싣는 건 본 친구가 「나는 뭐지?」 하고 들어오게 하려는 것이다.
 */

export const STORY_WIDTH = 1080
export const STORY_HEIGHT = 1920

const FONT = '"Gothic A1", "Apple SD Gothic Neo", sans-serif'
const INK = '#1f1f2e'
const INK_SOFT = '#6b6f85'
const LINE = '#e4e6ef'
const SURFACE = '#f6f7fb'
const ACCENT = '#3d4df5'
const HIGHLIGHT = '#fff3b0'

/** 글자가 `maxWidth`에 들어갈 때까지 크기를 줄인다(최소 `minSize`). */
function fitFont(
  ctx: CanvasRenderingContext2D,
  text: string,
  weight: number,
  size: number,
  minSize: number,
  maxWidth: number,
): number {
  let current = size
  ctx.font = `${weight} ${current}px ${FONT}`
  while (current > minSize && ctx.measureText(text).width > maxWidth) {
    current -= 2
    ctx.font = `${weight} ${current}px ${FONT}`
  }
  return current
}

function roundRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  width: number,
  height: number,
  radius: number,
): void {
  ctx.beginPath()
  ctx.roundRect(x, y, width, height, radius)
}

/** 가운데 맞춤 알약들 한 줄 — 태그 넷. */
function drawChips(
  ctx: CanvasRenderingContext2D,
  labels: readonly string[],
  centerY: number,
): void {
  ctx.font = `700 38px ${FONT}`
  const padX = 28
  const gap = 16
  const height = 68
  const widths = labels.map((label) => ctx.measureText(label).width + padX * 2)
  const total =
    widths.reduce((sum, w) => sum + w, 0) + gap * (labels.length - 1)
  let x = (STORY_WIDTH - total) / 2
  labels.forEach((label, index) => {
    const width = widths[index] ?? 0
    ctx.fillStyle = SURFACE
    roundRect(ctx, x, centerY - height / 2, width, height, height / 2)
    ctx.fill()
    ctx.fillStyle = INK_SOFT
    ctx.textAlign = 'center'
    ctx.fillText(label, x + width / 2, centerY + 13)
    x += width + gap
  })
}

/**
 * 그림을 받아 둔다. `decode()`는 쓰지 않는다 — 탭이 가려져 있으면 끝나지 않고 멈출 때가 있다. 같은 출처의
 * 정적 그림이라 캔버스가 오염되지 않는다.
 */
function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image()
    image.onload = () => resolve(image)
    image.onerror = () => reject(new Error(`유형 그림을 못 받았다: ${src}`))
    image.src = src
  })
}

/** 결과 이미지를 그린 캔버스. 캔버스를 못 쓰는 환경이면 `null`. */
export async function drawStoryCard(
  type: WatchType,
  siteHost: string,
): Promise<HTMLCanvasElement | null> {
  const canvas = document.createElement('canvas')
  canvas.width = STORY_WIDTH
  canvas.height = STORY_HEIGHT
  const ctx = canvas.getContext('2d')
  if (ctx === null) return null
  // 글꼴이 늦게 오면 캔버스는 대체 글꼴로 그려 버린다 — 쓰는 굵기를 먼저 받아 둔다.
  await Promise.all([
    document.fonts.load(`900 120px ${FONT}`),
    document.fonts.load(`700 40px ${FONT}`),
  ]).catch(() => undefined)
  const art = await loadImage(type.image)
  const center = STORY_WIDTH / 2
  const maxText = STORY_WIDTH - 140

  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, STORY_WIDTH, STORY_HEIGHT)
  ctx.textAlign = 'center'

  ctx.fillStyle = ACCENT
  ctx.font = `700 44px ${FONT}`
  ctx.fillText('나의 애니 시청 유형은', center, 170)

  ctx.fillStyle = INK
  fitFont(ctx, type.name, 900, 120, 80, maxText)
  ctx.fillText(type.name, center, 310)

  ctx.fillStyle = INK_SOFT
  fitFont(ctx, type.tagline, 700, 46, 34, maxText)
  ctx.fillText(type.tagline, center, 405)

  const artSize = 820
  const artX = (STORY_WIDTH - artSize) / 2
  const artY = 475
  ctx.save()
  roundRect(ctx, artX, artY, artSize, artSize, 56)
  ctx.clip()
  ctx.drawImage(art, artX, artY, artSize, artSize)
  ctx.restore()
  ctx.strokeStyle = LINE
  ctx.lineWidth = 4
  roundRect(ctx, artX, artY, artSize, artSize, 56)
  ctx.stroke()

  drawChips(
    ctx,
    tagsOf(type).map((tag) => `#${tag}`),
    1350,
  )

  ctx.fillStyle = INK_SOFT
  ctx.font = `700 34px ${FONT}`
  ctx.fillText('주변에서 자주 듣는 말', center, 1470)
  const quote = `“${type.quote}”`
  const quoteSize = fitFont(ctx, quote, 900, 52, 36, maxText - 60)
  const quoteWidth = ctx.measureText(quote).width
  ctx.fillStyle = HIGHLIGHT
  roundRect(
    ctx,
    center - quoteWidth / 2 - 28,
    1500,
    quoteWidth + 56,
    quoteSize + 40,
    18,
  )
  ctx.fill()
  ctx.fillStyle = INK
  ctx.fillText(quote, center, 1500 + quoteSize + 8)

  const good = goodMatchOf(type)
  const bad = badMatchOf(type)
  ctx.font = `700 36px ${FONT}`
  ctx.fillStyle = INK
  ctx.fillText(
    `잘 맞는 유형 ${good.name}  ·  안 맞는 유형 ${bad.name}`,
    center,
    1680,
  )

  ctx.fillStyle = ACCENT
  ctx.font = `900 40px ${FONT}`
  ctx.fillText(`나도 해 보기 → ${siteHost}/event/watch-type`, center, 1810)

  return canvas
}

export function canvasToPng(canvas: HTMLCanvasElement): Promise<Blob | null> {
  return new Promise((resolve) => {
    canvas.toBlob(resolve, 'image/png')
  })
}
