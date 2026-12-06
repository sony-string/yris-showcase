/**
 * TMDB 이미지 원본 받기 — 같이보기 배경(SPEC-FDH-230-web §3.5, SD-34)과 가이드 커버 포스터
 * (SPEC-FDH-135-form)의 고르기 창과 기본 포스터·기본 커버가 쓴다.
 *
 * 화면이 `image.tmdb.org`에서 직접 받는다(ARCH-FDH-230 LD-11) — 서버는 목록만 주고 이미지를 만지지 않는다.
 * TMDB 이미지 CDN은 `Access-Control-Allow-Origin: *`를 주고(ARCH §5.3), 쿠키 없이 받은 `Blob`이라
 * 캔버스가 더럽혀지지 않는다. 받은 원본은 파일 고르기와 같은 흐름(사전 검사 → 크기 읽기 → 자르기·
 * 내보내기)으로 넘긴다. 화면 쪽 시간 제한은 없다.
 */

/** 원본을 받지 못했다 — 2xx가 아니거나, 본문이 이미지가 아니거나, 네트워크가 끊겼다. */
export class TmdbImageError extends Error {
  readonly filePath: string

  constructor(filePath: string, cause?: unknown) {
    super(`TMDB 이미지를 받지 못했다: ${filePath}`, { cause })
    this.name = 'TmdbImageError'
    this.filePath = filePath
  }
}

/** `/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg` → `rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg`. */
export function backdropFileName(filePath: string): string {
  return filePath.split('/').filter(Boolean).at(-1) ?? 'tmdb-image'
}

/** TMDB 이미지 한 장 — 배경 목록·포스터 목록 항목이 둘 다 이 모양을 갖는다. */
export interface TmdbImage {
  filePath: string
  imageUrl: string
}

/**
 * 원본을 `File`로 받는다 — 이름은 `filePath`의 파일 이름, 형식은 응답 형식이다. 본문은 바이트로
 * 읽어 새 `File`로 감싼다(받은 `Blob`을 그대로 넘기지 않는다 — 테스트 환경의 `File`이 다른 구현의
 * `Blob`을 내용으로 읽지 못한다).
 */
export async function fetchTmdbImage(backdrop: TmdbImage): Promise<File> {
  let response: Response
  try {
    response = await fetch(backdrop.imageUrl, { credentials: 'omit' })
  } catch (error) {
    throw new TmdbImageError(backdrop.filePath, error)
  }
  const type = (response.headers.get('content-type') ?? '')
    .split(';')[0]
    .trim()
    .toLowerCase()
  if (!response.ok || !type.startsWith('image/')) {
    throw new TmdbImageError(backdrop.filePath)
  }
  try {
    const bytes = await response.arrayBuffer()
    return new File([bytes], backdropFileName(backdrop.filePath), { type })
  } catch (error) {
    throw new TmdbImageError(backdrop.filePath, error)
  }
}
