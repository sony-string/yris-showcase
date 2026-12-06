/**
 * 포스터 칸의 자르기·내보내기 — 같이보기 두 칸(목록 포스터·메인 배너)과 가이드 커버 칸이 같이 쓴다.
 *
 * 크기 계산(`centeredArea`·`posterOutputSize`·`webpFileName`)은 화면과 떼어 둔 순수 함수다. 원본을
 * 읽고 캔버스에 그리는 곳은 `PosterCanvas` 하나뿐이다 — jsdom에는 이미지 디코더도 캔버스도 없어서
 * 테스트는 이것만 갈아 끼우고(`setPosterCanvas`), 품질을 낮춰 다시 만드는 규칙과 파일 이름은 실물
 * 그대로 지난다.
 */

export type PosterKind =
  | 'cover'
  | 'banner'
  | 'anime-cover'
  | 'tier-poster'
  | 'main-banner-pc'
  | 'main-banner-mobile'

export interface Size {
  width: number
  height: number
}

/** 원본 이미지 픽셀 좌표의 영역. */
export interface PixelArea extends Size {
  x: number
  y: number
}

interface PosterFrame {
  /** 자르기 틀 비율(가로 ÷ 세로). */
  aspect: number
  /** 내보낼 크기 — 고른 영역의 원본 픽셀이 이보다 작으면 원본 크기 그대로다. */
  output: Size
}

/**
 * 목록 포스터는 16:9 · 1280×720, 메인 배너는 5:2 · 1860×744다. 배너는 사용자 웹 메인 큰 카드(928×372)의
 * 두 배 언저리에서 정확히 5:2가 되게 폭을 잡았다 — 고른 영역이 늘거나 줄지 않고 그대로 그려진다.
 * 가이드 커버는 2:3 · 800×1200이다 — 사용자 웹에서 가장 큰 커버 자리(가이드 머리 180×254)를 두 배로
 * 그려도 남고, TMDB 포스터 `w780` 단계와 거의 같은 폭이다.
 * 메인 공지 배너(SPEC-FDH-391 §5)는 PC 5:2 · 1860×744(같이보기 메인 배너와 같은 값)와 모바일 4:3 · 1200×900이다.
 */
export const POSTER_FRAMES: Record<PosterKind, PosterFrame> = {
  cover: { aspect: 16 / 9, output: { width: 1280, height: 720 } },
  banner: { aspect: 5 / 2, output: { width: 1860, height: 744 } },
  'anime-cover': { aspect: 2 / 3, output: { width: 800, height: 1200 } },
  // 티어표 작품 포스터는 가이드 커버와 같은 틀이다 — 티어표 칸의 포스터도 2:3이다(시안 AdminItemModal).
  'tier-poster': { aspect: 2 / 3, output: { width: 800, height: 1200 } },
  'main-banner-pc': { aspect: 5 / 2, output: { width: 1860, height: 744 } },
  'main-banner-mobile': { aspect: 4 / 3, output: { width: 1200, height: 900 } },
}

/** 서버가 받는 포스터 파일 상한(같이보기 포스터·가이드 작품 커버 모두 5MB). */
export const MAX_POSTER_UPLOAD_BYTES = 5 * 1024 * 1024

/** 처음 품질로 만든 결과가 상한을 넘으면 한 번만 낮춰 다시 만든다. */
const POSTER_QUALITIES = [0.9, 0.8] as const

/** 원본 가운데에서 틀 비율로 가장 크게 잡은 영역 — 자르기 창의 처음 위치(가운데·틀 가득)다. */
export function centeredArea(image: Size, aspect: number): PixelArea {
  const width = Math.min(image.width, Math.round(image.height * aspect))
  const height = Math.min(image.height, Math.round(width / aspect))
  return {
    x: Math.round((image.width - width) / 2),
    y: Math.round((image.height - height) / 2),
    width,
    height,
  }
}

/**
 * 고른 영역을 내보낼 크기. 영역의 원본 픽셀이 칸의 출력 크기보다 좁으면 늘리지 않고 그 폭 그대로
 * 틀 비율을 지켜 그린다 — 그때 `isSmall`이 참이고 창이 「원본이 작아 흐릴 수 있다」를 보인다.
 */
export function posterOutputSize(
  area: Size,
  kind: PosterKind,
): Size & { isSmall: boolean } {
  const { aspect, output } = POSTER_FRAMES[kind]
  if (area.width >= output.width) return { ...output, isSmall: false }
  const width = Math.max(1, Math.round(area.width))
  return {
    width,
    height: Math.max(1, Math.round(width / aspect)),
    isSmall: true,
  }
}

/** 원래 이름에서 확장자만 `.webp`로 바꾼다. 확장자가 없으면 붙인다. */
export function webpFileName(name: string): string {
  return `${name.replace(/\.[^./\\]*$/, '')}.webp`
}

/** 자르기 창이 고른 영역으로 쓸 수 있는 값인가 — 이미지를 다 읽기 전에는 0·NaN 영역이 온다. */
export function isUsableArea(area: PixelArea): boolean {
  return (
    [area.x, area.y, area.width, area.height].every(Number.isFinite) &&
    area.width > 0 &&
    area.height > 0
  )
}

/** 원본을 읽지 못했거나(깨진 파일) 캔버스가 결과 파일을 만들지 못했다. */
export class PosterReadError extends Error {
  readonly fileName: string

  constructor(fileName: string, cause?: unknown) {
    super(`이미지를 읽지 못했다: ${fileName}`, { cause })
    this.name = 'PosterReadError'
    this.fileName = fileName
  }
}

/** 품질을 낮춰 다시 만들어도 서버 상한을 넘었다. `fileName`은 만든 `….webp` 이름이다. */
export class PosterTooLargeError extends Error {
  readonly fileName: string
  readonly size: number

  constructor(fileName: string, size: number) {
    super(`포스터가 5MB를 넘는다: ${fileName} (${size}바이트)`)
    this.name = 'PosterTooLargeError'
    this.fileName = fileName
    this.size = size
  }
}

/** 원본을 읽고 그리는 부분 — 이 화면에서 브라우저 이미지 디코더와 캔버스를 만지는 곳은 여기뿐이다. */
export interface PosterCanvas {
  /** 원본의 픽셀 크기. 못 읽으면 던진다. */
  measure: (file: Blob) => Promise<Size>
  /** 원본의 `area`를 `size`로 그려 WebP로 만든다. 못 만들면 던진다. */
  encode: (
    file: Blob,
    area: PixelArea,
    size: Size,
    quality: number,
  ) => Promise<Blob>
}

const browserPosterCanvas: PosterCanvas = {
  async measure(file) {
    const bitmap = await createImageBitmap(file)
    const size = { width: bitmap.width, height: bitmap.height }
    bitmap.close()
    return size
  },

  async encode(file, area, size, quality) {
    const bitmap = await createImageBitmap(file)
    try {
      const canvas = document.createElement('canvas')
      canvas.width = size.width
      canvas.height = size.height
      const context = canvas.getContext('2d')
      if (context === null) throw new Error('캔버스를 만들지 못했다')
      context.imageSmoothingEnabled = true
      context.imageSmoothingQuality = 'high'
      context.drawImage(
        bitmap,
        area.x,
        area.y,
        area.width,
        area.height,
        0,
        0,
        size.width,
        size.height,
      )
      const blob = await new Promise<Blob | null>((resolve) =>
        canvas.toBlob(resolve, 'image/webp', quality),
      )
      // WebP로 굽지 못하는 브라우저는 조용히 PNG를 준다 — 이름과 형식이 어긋나므로 실패로 본다.
      if (blob === null || blob.type !== 'image/webp') {
        throw new Error('WebP로 만들지 못했다')
      }
      return blob
    } finally {
      bitmap.close()
    }
  },
}

let canvasOverride: PosterCanvas | undefined

/** 그리기 부분을 갈아 끼운다. `undefined`를 주면 브라우저 캔버스로 돌아간다. */
export function setPosterCanvas(canvas: PosterCanvas | undefined): void {
  canvasOverride = canvas
}

function currentCanvas(): PosterCanvas {
  return canvasOverride ?? browserPosterCanvas
}

/** 고른 파일의 픽셀 크기 — 자르기 창을 열기 전에 읽어 깨진 파일을 거른다. */
export async function readPosterSize(file: File): Promise<Size> {
  try {
    const size = await currentCanvas().measure(file)
    if (!(size.width > 0 && size.height > 0)) throw new Error('크기가 없다')
    return size
  } catch (error) {
    throw new PosterReadError(file.name, error)
  }
}

/**
 * 고른 영역을 그 칸의 출력 크기로 그린 WebP 파일. 품질 0.9로 만든 결과가 서버 상한을 넘으면 0.8로 한
 * 번 더 만들고, 그래도 넘으면 `PosterTooLargeError`다. 그리기에 실패하면 `PosterReadError`다.
 */
export function exportPoster(
  file: File,
  area: PixelArea,
  kind: PosterKind,
): Promise<File> {
  return encodeWebp(file, area, posterOutputSize(area, kind))
}

async function encodeWebp(
  file: File,
  area: PixelArea,
  size: Size,
): Promise<File> {
  const name = webpFileName(file.name)
  let lastSize = 0
  for (const quality of POSTER_QUALITIES) {
    let blob: Blob
    try {
      blob = await currentCanvas().encode(file, area, size, quality)
    } catch (error) {
      throw new PosterReadError(file.name, error)
    }
    if (blob.size <= MAX_POSTER_UPLOAD_BYTES) {
      return new File([blob], name, { type: 'image/webp' })
    }
    lastSize = blob.size
  }
  throw new PosterTooLargeError(name, lastSize)
}
