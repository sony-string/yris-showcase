/**
 * 라디오 항목의 클릭 면적을 항목 상자 전체로 넓힌다.
 *
 * Astryx는 라벨 글자에만 `<label>`을 걸어 두어 상자의 여백·설명 줄을 눌러도 선택되지 않는다.
 * 라벨의 가짜 요소를 상자 크기로 늘려 덮개로 쓰면, 상자 어디를 눌러도 라벨을 누른 것이 되어
 * 네이티브 라디오 동작(선택·키보드 포커스·역할)이 그대로 산다 — 컨테이너에 클릭 핸들러를
 * 달지 않는 이유가 이것이다.
 *
 * 덮개는 라디오 동그라미보다 뒤에 그려진다. 동그라미를 한 겹 올려 두지 않으면 그것을 직접
 * 겨눈 클릭까지 덮개가 가로채, 실제 동작은 같아도 도구가 「가려져 있다」로 읽는다.
 */
export const RADIO_HIT_AREA_CLASS =
  "relative cursor-pointer [&_div:has(input)]:z-10 [&_label]:after:absolute [&_label]:after:inset-0 [&_label]:after:content-['']"
