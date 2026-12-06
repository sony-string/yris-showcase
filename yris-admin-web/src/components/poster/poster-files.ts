/**
 * 포스터 칸 표기·사전 검사 — 같이보기 포스터 칸과 가이드 커버 칸이 같이 쓴다.
 */
import type { PosterKind } from './poster-export'

/** 포스터 칸 이름과 틀 비율 — 칸 머리와 자르기 창이 같이 쓴다. 가이드 커버(2:3)도 같은 부품을 쓴다(SPEC-FDH-135-form). */
export const POSTER_LABELS: Record<
  PosterKind,
  { name: string; ratio: string }
> = {
  cover: { name: '목록 포스터', ratio: '16:9' },
  banner: { name: '메인 배너', ratio: '5:2' },
  'anime-cover': { name: '커버', ratio: '2:3' },
  'tier-poster': { name: '포스터', ratio: '2:3' },
  'main-banner-pc': { name: 'PC 사진', ratio: '5:2' },
  'main-banner-mobile': { name: '모바일 사진', ratio: '4:3' },
}

export const POSTER_ACCEPT = 'image/jpeg,image/png,image/webp'
const POSTER_TYPES = POSTER_ACCEPT.split(',')
/**
 * 고를 수 있는 원본 상한. 화면이 잘라 WebP로 새로 만들어 올리므로 서버 상한(5MB)보다 큰 원본도
 * 받는다 — 20MB는 브라우저가 무리 없이 읽어 그릴 수 있는 선이다.
 */
export const MAX_POSTER_SOURCE_BYTES = 20 * 1024 * 1024

/** 「포스터를 올리지 못했다 · {이름} ({형식} · {n.n}MB)」 — 형식은 MIME 하위 이름을 대문자로. */
export function posterRejectionTitle(file: {
  name: string
  type: string
  size: number
}): string {
  const format = file.type.split('/')[1]?.toUpperCase() || '형식 모름'
  const megabytes = (file.size / 1024 / 1024).toFixed(1)
  return `포스터를 올리지 못했다 · ${file.name} (${format} · ${megabytes}MB)`
}

/** 통과면 null, 아니면 거부 제목. */
export function posterRejection(file: {
  name: string
  type: string
  size: number
}): string | null {
  if (
    POSTER_TYPES.includes(file.type) &&
    file.size <= MAX_POSTER_SOURCE_BYTES
  ) {
    return null
  }
  return posterRejectionTitle(file)
}

export const POSTER_REJECTION_DETAIL =
  'JPEG·PNG·WebP, 20MB 이하 파일만 고를 수 있다. 지금 포스터는 그대로다'

/**
 * 고른 TMDB 이미지 원본을 받지 못했다 — 요청은 나가지 않았고 지금 포스터는 그대로다.
 *
 * @param what 고른 것의 이름 — 같이보기는 배경, 가이드 커버는 포스터다
 */
export function tmdbImageFailure(
  filePath: string,
  what: '배경' | '포스터' = '배경',
): { title: string; detail: string } {
  return {
    title: `TMDB 이미지를 받지 못했다 · ${filePath}`,
    detail: `다른 ${what}을 고르거나 파일로 올린다. 지금 포스터는 그대로다`,
  }
}
