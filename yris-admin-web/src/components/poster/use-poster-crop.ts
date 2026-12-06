import { useState } from 'react'
import {
  POSTER_REJECTION_DETAIL,
  posterRejection,
  posterRejectionTitle,
  tmdbImageFailure,
} from './poster-files'
import {
  PosterTooLargeError,
  exportPoster,
  readPosterSize,
} from './poster-export'
import type { PixelArea, PosterKind, Size } from './poster-export'
import { fetchTmdbImage } from './tmdb-image'
import type { TmdbImage } from './tmdb-image'

/** 머리 아래 빨간 배너로 펴는 포스터 안내 — 제목·본문, 그리고 그 칸에 붙는 짧은 줄. */
export interface PosterNotice {
  kind: PosterKind
  title: string
  detail: string
  short: string
}

/** 자르기 창에 띄운 원본 — 창을 닫을 때 미리보기 주소를 놓는다. */
interface PosterCropping {
  file: File
  /** 자르기 창 미리보기용 `blob:` 주소. */
  imageUrl: string
  /** 원본 픽셀 크기 — 창의 처음 영역(가운데·틀 가득)을 여기서 잡는다. */
  image: Size
}

export const UNCHANGED = '지금 포스터는 그대로다'
const SHORT_REJECTED = '거부 — 지금 포스터 그대로'

function readFailure(kind: PosterKind, fileName: string): PosterNotice {
  return {
    kind,
    title: `이미지를 읽지 못했다 · ${fileName}`,
    detail: `다른 파일을 골라 달라. ${UNCHANGED}`,
    short: SHORT_REJECTED,
  }
}

function exportFailure(
  kind: PosterKind,
  error: unknown,
  fileName: string,
): PosterNotice {
  if (!(error instanceof PosterTooLargeError))
    return readFailure(kind, fileName)
  return {
    kind,
    title: posterRejectionTitle({
      name: error.fileName,
      type: 'image/webp',
      size: error.size,
    }),
    detail: `잘라 만든 파일이 5MB를 넘는다. 다른 파일을 골라 달라. ${UNCHANGED}`,
    short: SHORT_REJECTED,
  }
}

interface UsePosterCropOptions {
  onNotice: (notice: PosterNotice | null) => void
  /** 잘라 만든 WebP — 칸이 그 칸의 경로로 올린다. */
  onExported: (poster: File) => void
}

/** 고른 TMDB 이미지 원본을 받지 못했다(요청 전) — 지금 포스터는 그대로다. */
function tmdbFetchFailure(kind: PosterKind, filePath: string): PosterNotice {
  // 같이보기 두 칸만 TMDB 배경에서 고른다 — 가이드 커버·티어표 포스터는 TMDB 포스터다.
  const what = kind === 'cover' || kind === 'banner' ? '배경' : '포스터'
  return { kind, ...tmdbImageFailure(filePath, what), short: SHORT_REJECTED }
}

/**
 * 포스터 칸 하나의 고르기 → 자르기 → 내보내기. 어느 단계에서 멈추든 요청은 나가지 않고 지금
 * 포스터는 그대로다. 원본은 파일 고르기(`pick`)이거나 TMDB 이미지 고르기(`pickTmdbImage` — 같이보기
 * 배경 FDH-230 SD-34 · 가이드 커버 포스터 FDH-135 SD-4)다 — 원본을 받아 `File`로 만든 뒤 같은
 * `pick`으로 넘긴다.
 *
 * 1. 형식·크기 사전 검사 — 걸리면 거부 안내.
 * 2. 원본을 읽어 픽셀 크기를 안다 — 깨진 파일은 자르기 창을 열기 전에 거른다.
 * 3. 자르기 창에서 「적용」하면 출력 크기의 WebP를 만든다 — 실패하면 읽기 실패나 거부 안내.
 */
export function usePosterCrop(kind: PosterKind, options: UsePosterCropOptions) {
  const { onNotice, onExported } = options
  const [isReading, setReading] = useState(false)
  const [cropping, setCropping] = useState<PosterCropping | null>(null)
  const [isExporting, setExporting] = useState(false)
  const [isFetching, setFetching] = useState(false)

  async function pick(file: File) {
    const rejected = posterRejection(file)
    if (rejected !== null) {
      onNotice({
        kind,
        title: rejected,
        detail: POSTER_REJECTION_DETAIL,
        short: SHORT_REJECTED,
      })
      return
    }
    onNotice(null)
    setReading(true)
    try {
      const image = await readPosterSize(file)
      setCropping({ file, image, imageUrl: URL.createObjectURL(file) })
    } catch {
      onNotice(readFailure(kind, file.name))
    } finally {
      setReading(false)
    }
  }

  /** 고른 TMDB 이미지의 원본을 받아 파일 고르기와 같은 흐름으로 넘긴다. 못 받으면 요청 없이 안내. */
  async function pickTmdbImage(image: TmdbImage) {
    onNotice(null)
    setFetching(true)
    let file: File
    try {
      file = await fetchTmdbImage(image)
    } catch {
      onNotice(tmdbFetchFailure(kind, image.filePath))
      return
    } finally {
      setFetching(false)
    }
    await pick(file)
  }

  function close() {
    if (cropping !== null) URL.revokeObjectURL(cropping.imageUrl)
    setCropping(null)
  }

  async function apply(area: PixelArea) {
    if (cropping === null) return
    setExporting(true)
    try {
      const poster = await exportPoster(cropping.file, area, kind)
      close()
      onExported(poster)
    } catch (error) {
      close()
      onNotice(exportFailure(kind, error, cropping.file.name))
    } finally {
      setExporting(false)
    }
  }

  /** 미리보기가 원본을 그리지 못했다 — 읽기 실패와 같다. */
  function failImage() {
    if (cropping === null) return
    close()
    onNotice(readFailure(kind, cropping.file.name))
  }

  return {
    isReading,
    isFetching,
    cropping,
    isExporting,
    pick,
    pickTmdbImage,
    cancel: close,
    apply,
    failImage,
  }
}
