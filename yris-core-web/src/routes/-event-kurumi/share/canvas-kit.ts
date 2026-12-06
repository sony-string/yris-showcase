import { font, roundRect } from '@/lib/canvas-card'
import { KURUMI_THEME } from '../kurumi-theme'

/**
 * 공유 카드 canvas 그리기 도구 — 테마 색, 스티커 상자·알약·사진·꾸밈 캔들. 글꼴 받기·줄 나누기 같은 공용 도구는
 * `@/lib/canvas-card`에 있고, 카드 배치는 `draw-share-card.ts`가 정한다.
 */

/** 큰 제목만 Bagel Fat One, 나머지는 Gothic A1 800·900 — 화면과 같은 규칙. */
export const DISPLAY = "'Bagel Fat One', sans-serif"
export const BODY = "'Gothic A1', sans-serif"

export function color(name: string): string {
  return (KURUMI_THEME as Record<string, string>)[`--ku-${name}`]
}

interface BoxStyle {
  fill: string
  border: number
  radius: number
  /** 번지지 않는 먹 그림자 거리 — 0이면 없다. */
  shadow?: number
}

/** 시안의 스티커 상자 — 먹 그림자 → 바탕 → 먹 테두리. */
export function sticker(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  style: BoxStyle,
) {
  const ink = color('ink')
  if (style.shadow !== undefined && style.shadow > 0) {
    roundRect(ctx, x + style.shadow, y + style.shadow, w, h, style.radius)
    ctx.fillStyle = ink
    ctx.fill()
  }
  roundRect(ctx, x, y, w, h, style.radius)
  ctx.fillStyle = style.fill
  ctx.fill()
  ctx.lineWidth = style.border
  ctx.strokeStyle = ink
  ctx.stroke()
}

/** 알약 글자를 폭에 맞춘다 — 넘치면 글자를 줄인다(최소 `min`). */
function fitFont(
  ctx: CanvasRenderingContext2D,
  text: string,
  weight: number,
  size: number,
  maxWidth: number,
  min: number,
): number {
  let current = size
  ctx.font = font(weight, current, BODY)
  while (current > min && ctx.measureText(text).width > maxWidth) {
    current -= 1
    ctx.font = font(weight, current, BODY)
  }
  return current
}

/** 알약 하나(글자 가운데) — 폭은 글자에 맞추고 `maxWidth`를 넘지 않는다. 그린 폭을 돌려준다. */
export function pill(
  ctx: CanvasRenderingContext2D,
  text: string,
  x: number,
  y: number,
  options: { size: number; height: number; fill: string; maxWidth: number },
): number {
  const padding = Math.round(options.height * 0.45)
  const size = fitFont(
    ctx,
    text,
    800,
    options.size,
    options.maxWidth - padding * 2,
    18,
  )
  const width = Math.min(
    options.maxWidth,
    ctx.measureText(text).width + padding * 2,
  )
  sticker(ctx, x, y, width, options.height, {
    fill: options.fill,
    border: 4,
    radius: options.height / 2,
  })
  ctx.save()
  ctx.fillStyle = color('ink')
  ctx.font = font(800, size, BODY)
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillText(text, x + width / 2, y + options.height / 2 + 1, width)
  ctx.restore()
  return width
}

/**
 * 그림을 정사각 칸에 가득 채워(가운데 자르기) 둥근 모서리로 그린다. `grayscale`이면 그 칸의 화소를 밝기로 바꾼다
 * — `ctx.filter`는 사파리가 늦게 받아 화소를 직접 바꾼다(같은 사이트 그림이라 읽을 수 있다). 칸 모서리 밖은 흰
 * 카드 바탕이라 흑백으로 바꿔도 그대로다.
 */
export function photo(
  ctx: CanvasRenderingContext2D,
  image: HTMLImageElement,
  x: number,
  y: number,
  size: number,
  grayscale = false,
) {
  ctx.save()
  roundRect(ctx, x, y, size, size, 32)
  ctx.clip()
  const scale = Math.max(size / image.naturalWidth, size / image.naturalHeight)
  const sw = size / scale
  const sh = size / scale
  ctx.drawImage(
    image,
    (image.naturalWidth - sw) / 2,
    (image.naturalHeight - sh) / 2,
    sw,
    sh,
    x,
    y,
    size,
    size,
  )
  ctx.restore()
  if (grayscale) toGrayscale(ctx, x, y, size)
  roundRect(ctx, x, y, size, size, 32)
  ctx.lineWidth = 6
  ctx.strokeStyle = color('ink')
  ctx.stroke()
}

/** 정사각 칸의 화소를 밝기(BT.601)로 바꾼다 — 투명도는 그대로. */
function toGrayscale(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  size: number,
) {
  const left = Math.floor(x)
  const top = Math.floor(y)
  const side = Math.ceil(size) + 1
  const pixels = ctx.getImageData(left, top, side, side)
  const { data } = pixels
  for (let index = 0; index < data.length; index += 4) {
    const luma = Math.round(
      0.299 * data[index] + 0.587 * data[index + 1] + 0.114 * data[index + 2],
    )
    data[index] = luma
    data[index + 1] = luma
    data[index + 2] = luma
  }
  ctx.putImageData(pixels, left, top)
}

/** 바탕 꾸밈 캔들 하나 — 먹 심지와 몸통(오름 핑크·내림 청록). */
export function candle(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  body: number,
  isUp: boolean,
) {
  ctx.fillStyle = color('ink')
  ctx.fillRect(x + 9, y - 22, 4, body + 44)
  sticker(ctx, x, y, 22, body, {
    fill: color(isUp ? 'primary' : 'secondary'),
    border: 4,
    radius: 5,
  })
}
