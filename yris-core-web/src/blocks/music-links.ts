/**
 * 삽입곡 외부 링크의 종류 판별 (SPEC-FDH-149-web §3 · ARCH-FDH-149 §6 D-2).
 *
 * 06 뷰 계약은 `youtubeLink`·`spotifyLink`를 항상 채운다 — 검수 승인 링크가 없으면 결정론
 * fallback 검색 URL을 넣는다. 그 생성 규칙의 정본은 계약 파일
 * `yris-guide-generator/contracts/fe-view/06-music-releases.schema.json`의 두 필드 description이다:
 *   YouTube `https://www.youtube.com/results?search_query=<가수>+<곡명>`
 *   Spotify `https://open.spotify.com/search/<가수> <곡명>`(percent-encoding)
 * 아래 대조식은 그 문면과 1:1이다 — 계약이 바뀌면 여기와 테스트가 같은 변경에 묶인다.
 *
 * 판별 결과는 접근성 이름(FR-9)과 검색 URL 로고 토글(FR-10)에만 쓰인다 — 보이는 모양은 같다.
 */
export type Provider = 'youtube' | 'spotify'
export type LinkKind = 'approved' | 'search'

export function linkKindOf(provider: Provider, url: string): LinkKind {
  const { hostname, pathname } = new URL(url)
  if (provider === 'youtube') {
    return hostname === 'www.youtube.com' && pathname === '/results'
      ? 'search'
      : 'approved'
  }
  return hostname === 'open.spotify.com' && pathname.startsWith('/search/')
    ? 'search'
    : 'approved'
}
