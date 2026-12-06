import { afterEach, describe, expect, it } from 'vitest'
import {
  MAX_POSTER_UPLOAD_BYTES,
  PosterReadError,
  PosterTooLargeError,
  centeredArea,
  exportPoster,
  isUsableArea,
  posterOutputSize,
  readPosterSize,
  setPosterCanvas,
  webpFileName,
} from './poster-export'
import type { PixelArea, Size } from './poster-export'

/**
 * 포스터 자르기·내보내기의 계산 — 화면 명세의 케이스 105c다.
 *
 * 크기 계산은 순수 함수라 그대로 본다. 내보내기는 그리는 부분(`PosterCanvas`)만 갈아 끼워, 품질을
 * 낮춰 다시 만드는 규칙과 파일 이름·형식을 본다 — jsdom에는 캔버스가 없다.
 */

afterEach(() => setPosterCanvas(undefined))

function webpOf(bytes: number) {
  return new Blob([new Uint8Array(bytes)], { type: 'image/webp' })
}

describe('posterOutputSize', () => {
  it('원본 4000×3000을 16:9로 가득 고르면 1280×720으로 그린다', () => {
    const area = centeredArea({ width: 4000, height: 3000 }, 16 / 9)

    expect(area).toStrictEqual({ x: 0, y: 375, width: 4000, height: 2250 })
    expect(posterOutputSize(area, 'cover')).toStrictEqual({
      width: 1280,
      height: 720,
      isSmall: false,
    })
  })

  it('고른 영역이 800×450이면 그 크기 그대로 그리고 작음 경고다', () => {
    expect(
      posterOutputSize({ width: 800, height: 450 }, 'cover'),
    ).toStrictEqual({ width: 800, height: 450, isSmall: true })
  })

  it('배너 원본 영역 2000×800은 1860×744로 그린다', () => {
    expect(
      posterOutputSize({ width: 2000, height: 800 }, 'banner'),
    ).toStrictEqual({ width: 1860, height: 744, isSmall: false })
  })

  it('작은 배너 영역은 폭을 지키고 5:2로 그린다', () => {
    expect(
      posterOutputSize({ width: 1000, height: 400 }, 'banner'),
    ).toStrictEqual({ width: 1000, height: 400, isSmall: true })
  })
})

describe('centeredArea', () => {
  it('가로로 긴 원본은 세로를 가득 채우고 가운데에 둔다', () => {
    expect(centeredArea({ width: 3000, height: 800 }, 5 / 2)).toStrictEqual({
      x: 500,
      y: 0,
      width: 2000,
      height: 800,
    })
  })
})

describe('webpFileName', () => {
  it('확장자만 webp로 바꾸고 없으면 붙인다', () => {
    expect(webpFileName('poster.png')).toBe('poster.webp')
    expect(webpFileName('frieren.key.visual.jpeg')).toBe(
      'frieren.key.visual.webp',
    )
    expect(webpFileName('poster')).toBe('poster.webp')
  })
})

describe('isUsableArea', () => {
  it('이미지를 다 읽기 전의 0·NaN 영역은 쓰지 않는다', () => {
    expect(isUsableArea({ x: 0, y: 0, width: 0, height: 0 })).toBe(false)
    expect(isUsableArea({ x: NaN, y: 0, width: NaN, height: NaN })).toBe(false)
    expect(isUsableArea({ x: 0, y: 375, width: 4000, height: 2250 })).toBe(true)
  })
})

describe('exportPoster', () => {
  const source = new File([new Uint8Array(16)], 'poster.png', {
    type: 'image/png',
  })
  const area: PixelArea = { x: 0, y: 375, width: 4000, height: 2250 }

  it('출력 크기·품질 0.9로 그린 WebP를 원래 이름의 .webp 파일로 낸다', async () => {
    const calls: { size: Size; quality: number }[] = []
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 4000, height: 3000 }),
      encode: (_file, _area, size, quality) => {
        calls.push({ size, quality })
        return Promise.resolve(webpOf(1000))
      },
    })

    const poster = await exportPoster(source, area, 'cover')

    expect(poster.name).toBe('poster.webp')
    expect(poster.type).toBe('image/webp')
    expect(calls).toStrictEqual([
      { size: { width: 1280, height: 720, isSmall: false }, quality: 0.9 },
    ])
  })

  it('5MB를 넘으면 품질 0.8로 한 번 더 만든다', async () => {
    const qualities: number[] = []
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 4000, height: 3000 }),
      encode: (_file, _area, _size, quality) => {
        qualities.push(quality)
        return Promise.resolve(
          webpOf(quality === 0.9 ? MAX_POSTER_UPLOAD_BYTES + 1 : 2000),
        )
      },
    })

    const poster = await exportPoster(source, area, 'cover')

    expect(qualities).toStrictEqual([0.9, 0.8])
    expect(poster.size).toBe(2000)
  })

  it('0.8로도 5MB를 넘으면 만든 이름과 크기를 담아 거부한다', async () => {
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 4000, height: 3000 }),
      encode: () => Promise.resolve(webpOf(MAX_POSTER_UPLOAD_BYTES + 10)),
    })

    const exported = exportPoster(source, area, 'banner')

    await expect(exported).rejects.toBeInstanceOf(PosterTooLargeError)
    await expect(exported).rejects.toMatchObject({
      fileName: 'poster.webp',
      size: MAX_POSTER_UPLOAD_BYTES + 10,
    })
  })

  it('그리기에 실패하면 원래 파일 이름을 담아 읽기 실패로 던진다', async () => {
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 4000, height: 3000 }),
      encode: () => Promise.reject(new Error('toBlob null')),
    })

    const exported = exportPoster(source, area, 'cover')

    await expect(exported).rejects.toBeInstanceOf(PosterReadError)
    await expect(exported).rejects.toMatchObject({ fileName: 'poster.png' })
  })
})

describe('readPosterSize', () => {
  it('원본을 읽지 못하면 읽기 실패로 던진다', async () => {
    setPosterCanvas({
      measure: () => Promise.reject(new Error('decode failed')),
      encode: () => Promise.resolve(webpOf(1)),
    })

    await expect(
      readPosterSize(new File([], 'broken.png', { type: 'image/png' })),
    ).rejects.toBeInstanceOf(PosterReadError)
  })
})
