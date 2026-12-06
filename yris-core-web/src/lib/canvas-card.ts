/**
 * 이벤트 결과 카드 canvas 그리기의 공용 도구 — 글꼴 문자열·글꼴 받기·그림 받기·둥근 사각형·줄 나누기·PNG 만들기.
 * 이벤트마다 색·배치가 달라 카드 그리기 자체는 각 이벤트가 맡는다(쿠루미 `-event-kurumi/share/`, 학생회
 * `-event/student-council/share/`).
 */

export function font(weight: number, size: number, family: string): string {
  return `${weight} ${size}px ${family}`
}

/**
 * 글꼴 받기 — `[글꼴, 그 글꼴로 그릴 글자]`마다 그 글자를 덮는 글꼴을 받는다. 하나라도 맞는 글꼴이 없으면
 * 실패다(시스템 글꼴로 그린 카드를 내보내지 않는다).
 */
export async function loadFonts(
  specs: readonly (readonly [string, string])[],
): Promise<void> {
  const loaded = await Promise.all(
    specs.map(([spec, text]) => document.fonts.load(spec, text)),
  )
  if (loaded.some((faces) => faces.length === 0)) {
    throw new Error('공유 카드 글꼴을 받지 못했다')
  }
}

/** 같은 사이트 그림만 넘긴다 — 교차 출처 그림은 canvas를 오염시켜 PNG로 내보낼 수 없다. */
export async function loadImage(src: string): Promise<HTMLImageElement> {
  const image = new Image()
  image.src = src
  await image.decode()
  return image
}

export function roundRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

/** 낱말 단위로 줄을 나눈다(한국어 `break-keep`처럼) — 한 낱말이 줄보다 길 때만 글자 단위로 끊는다. */
export function wrap(
  ctx: CanvasRenderingContext2D,
  text: string,
  maxWidth: number,
): string[] {
  const lines: string[] = []
  let line = ''
  for (const word of text.split(/\s+/).filter((part) => part !== '')) {
    const candidate = line === '' ? word : `${line} ${word}`
    if (ctx.measureText(candidate).width <= maxWidth) {
      line = candidate
      continue
    }
    if (line !== '') lines.push(line)
    line = ''
    for (const char of word) {
      if (line !== '' && ctx.measureText(line + char).width > maxWidth) {
        lines.push(line)
        line = char
      } else {
        line += char
      }
    }
  }
  if (line !== '') lines.push(line)
  return lines
}

export function canvasToPng(canvas: HTMLCanvasElement): Promise<Blob> {
  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (blob === null) reject(new Error('공유 카드를 PNG로 만들지 못했다'))
      else resolve(blob)
    }, 'image/png')
  })
}
