/** 한글 자모·호환 자모·완성형 음절. 원천 사실은 영어로 저장돼 서버가 이 글자를 거절한다. */
const HANGUL = /[ᄀ-ᇿ㄰-㆏가-힣]/

/**
 * 값 어디에든 한글이 섞였는가 — 글은 그대로, 그 밖의 값은 JSON으로 펼쳐 본다.
 *
 * 배열·객체 속 글까지 한 번에 보려고 펼친다. 서버도 고칠 값 전체를 문자열로 보고 거절하므로
 * 화면과 목업이 같은 판정을 쓴다.
 */
export function containsHangul(value: unknown) {
  const text = typeof value === 'string' ? value : JSON.stringify(value)
  return text !== undefined && HANGUL.test(text)
}
