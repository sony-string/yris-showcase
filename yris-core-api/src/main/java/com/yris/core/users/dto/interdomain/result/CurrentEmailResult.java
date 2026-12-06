package com.yris.core.users.dto.interdomain.result;

/**
 * 계정의 현재 이메일 행 — 가리킬 id 하나다.
 *
 * <p>주소를 함께 싣지 않는다: 회신처는 행을 가리키는 것으로 정해지고, 주소가 필요한 곳(어드민 표시·답장 발송)은 그때 그 행을 읽는다. 여기서 값을 복사하면 주소가 바뀐
 * 뒤에도 옛 주소가 다른 도메인에 남는다.
 */
public record CurrentEmailResult(Long userEmailId) {}
