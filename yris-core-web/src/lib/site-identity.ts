/**
 * 사이트 이름 정보(WebSite 구조화 데이터) — 구글이 검색 결과에 보여 줄 사이트 이름을 고를 때 쓰고,
 * 한글 이름 「이리스」를 같은 사이트로 묶는다. 구글은 홈에 단 것만 읽는다.
 *
 * 화면에 나가는 문구가 아니라 표시 언어와 상관없이 고정이다 — 그래서 번역 키가 아니라 여기 둔다.
 */
export const SITE_NAME = 'Yris'
export const SITE_ALTERNATE_NAMES = ['이리스']

export function websiteStructuredData(origin: string): Record<string, unknown> {
  return {
    '@context': 'https://schema.org',
    '@type': 'WebSite',
    name: SITE_NAME,
    alternateName: SITE_ALTERNATE_NAMES,
    url: `${origin}/`,
  }
}
