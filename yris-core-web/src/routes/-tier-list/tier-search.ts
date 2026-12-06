import { disassemble, getChoseong } from 'es-hangul'

/** 견줄 꼴 — NFC·소문자로 바꾸고 글자·숫자가 아닌 것(띄어쓰기·문장부호)을 뺀다. */
function compact(text: string): string {
  return text
    .normalize('NFC')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]/gu, '')
}

/** 거를 검색어인가 — 글자·숫자가 하나라도 있어야 한다. 문장부호·띄어쓰기뿐이면 거르지 않는다. */
export function isTierQuery(query: string): boolean {
  return compact(query) !== ''
}

/** 호환 자모의 자음(ㄱ~ㅎ)으로만 된 검색어 — 초성 검색이다. */
const CHOSEONG_ONLY = /^[ㄱ-ㅎ]+$/

/**
 * 미선정 칸 검색의 맞음 판정(SPEC-FDH-392-board-web §2 「미선정 칸 검색」).
 *
 * 띄어쓰기·문장부호를 뺀 제목에 검색어가 그대로 들어 있거나, 둘 다 자모로 풀었을 때 들어 있으면(한글 조합 중인
 * 「진겨」 → 「진격의 거인」) 맞다. 검색어가 초성만이면 제목 초성에 들어 있을 때 맞다. 글자·숫자가 없는 검색어는
 * 거르지 않는다.
 */
export function matchesTierQuery(title: string, query: string): boolean {
  const needle = compact(query)
  if (needle === '') return true
  const haystack = compact(title)
  if (haystack.includes(needle)) return true
  if (CHOSEONG_ONLY.test(needle)) return getChoseong(haystack).includes(needle)
  return disassemble(haystack).includes(disassemble(needle))
}
