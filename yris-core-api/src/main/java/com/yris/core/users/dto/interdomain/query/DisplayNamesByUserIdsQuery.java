package com.yris.core.users.dto.interdomain.query;

import java.util.Set;

/**
 * 표시 이름 일괄 조회 입력 — 같은 서버의 다른 도메인이 내부 계정 번호({@code users.id}) 목록으로 닉네임·코드를 묻는다.
 *
 * <p>대외 식별자로 묻는 {@link DisplayNamesQuery}와 나눈 것은 호출자가 가진 키가 다르기 때문이다. 이 서버의 표는 계정을 내부 번호로 들고 있어, 대외
 * 식별자로 바꿔 묻게 하면 조회가 한 번 더 든다.
 *
 * @param userIds 중복을 합친 내부 계정 번호. 비어 있으면 결과도 비어 있다
 */
public record DisplayNamesByUserIdsQuery(Set<Long> userIds) {}
