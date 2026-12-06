package com.yris.core.users.dto.interdomain.query;

import java.util.Set;
import java.util.UUID;

/**
 * 표시 이름 일괄 조회 입력 — 다른 서비스가 사용자 대외 식별자 목록으로 닉네임·코드를 묻는다.
 *
 * @param uids 중복을 합친 사용자 대외 식별자. 개수 상한은 웹 경계가 끊는다
 */
public record DisplayNamesQuery(Set<UUID> uids) {}
