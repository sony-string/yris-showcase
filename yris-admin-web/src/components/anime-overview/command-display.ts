/**
 * 검수 명령 종류의 화면 표기.
 *
 * 계약이 값을 늘릴 수 있는 자리라 닫힌 매핑으로 두지 않는다 — 모르는 종류는 받은 슬러그를
 * 그대로 그려서 행이 살아 있게 한다.
 */
const COMMAND_TYPE_LABELS: Record<string, string> = {
  block_regen: '블록 재생성',
  delta_correct: '값 교정',
  soft_hide: '숨김',
  soft_hide_release: '숨김 해제',
  retranslate: '재번역',
  glossary_correct: '표기 교정',
  enrich_promote: '보강 채택',
  enrich_reject: '보강 반려',
  mapping_correct: '매핑 교정',
  song_link_confirm: '삽입곡 링크 확정',
  song_link_reject: '삽입곡 링크 반려',
  source_mapping_correct: '소스 매핑 교정',
  subtitle_absence_confirm: '자막 부재 확정',
  entity_merge: '인물 묶기',
  entity_unmerge: '인물 묶음 풀기',
  cast_designate: '출연 목록 지정',
  cast_designate_clear: '출연 목록 지정 해제',
  portrait_reveal: '초상 공개 회차',
  portrait_reveal_clear: '초상 공개 회차 해제',
  entity_split: '회차 기준 나누기',
  entity_split_clear: '나누기 해제',
}

export function describeCommandType(commandType: string) {
  return COMMAND_TYPE_LABELS[commandType] ?? commandType
}
