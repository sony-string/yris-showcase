/**
 * 파일명·주소에서 언어 힌트를 추정한다 (SPEC-FDH-142-web §5 — PRD 이연분 확정).
 *
 * 서버는 언어 정보를 싣지 않는다 — 계약 표면에 언어가 없어 화면이 표기에서 추정할 뿐이다(SD-3).
 * 그래서 이 값은 「힌트」다: 정식 검증이 아니고, 화이트리스트 밖 언어는 힌트 없음으로 남는다.
 */

/** 채택하는 언어 코드 — 목록 밖 2자 코드는 제목 영단어(`it`·`no`·`is` 류) 오탐이라 버린다. */
const LANGUAGE_WHITELIST = ['ja', 'en', 'ko', 'zh']

/** 단독 언어 코드, 또는 그 코드로 시작하는 2자 지역 결합(`ja-jp`)만 매치한다. */
const HINT_PATTERN = new RegExp(
  `^(?:${LANGUAGE_WHITELIST.join('|')})(?:-[a-z0-9]{2})?$`,
)

/**
 * 언어 힌트 목록 — 등장순, 중복 제거. 매치 0이면 빈 목록이고 표기(「없음」)는 부르는 쪽 몫이다.
 *
 * 원천은 파일명 우선, 빈 값이면 주소의 마지막 경로 세그먼트다(수기 행은 파일명이 합성 키라 빈
 * 문자열로 온다 — 주소가 실질 원천이다).
 */
export function extractLanguageHints(
  file: string | null,
  fileUrl: string | null,
): string[] {
  const source = file?.trim() ? file : (fileNameFromUrl(fileUrl) ?? '')
  // 하이픈은 토큰 안에 남긴다 — 지역 결합(`ja-jp`)이 한 토큰이어야 규칙이 성립한다.
  const tokens = source.toLowerCase().split(/[^a-z0-9-]+/)
  return [...new Set(tokens.filter((token) => HINT_PATTERN.test(token)))]
}

/**
 * 주소의 마지막 경로 세그먼트 — 수기 행의 파일명 자리다(SPEC §2. 합성 키 `manual:{n}`은 정보가
 * 없어 표시하지 않는다).
 */
export function fileNameFromUrl(fileUrl: string | null): string | null {
  if (!fileUrl) return null
  const segment = fileUrl.split('/').pop() ?? ''
  try {
    return decodeURIComponent(segment)
  } catch {
    // 잘못된 퍼센트 시퀀스 — 디코딩 실패는 표시 실패가 아니다. 원문 그대로 보인다.
    return segment
  }
}
