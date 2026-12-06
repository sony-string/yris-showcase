package com.yris.admin.auth.repository;

import com.yris.admin.auth.entity.AdminAccount;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 계정 조회 창구.
 *
 * <p>조회 메서드를 더하지 않는다 — 로그인이 쓰는 것은 {@code id} 단건 조회 하나뿐이고, 그래서 계정 표의 인덱스도 기본 키 하나다.
 *
 * <p>가시 상태를 거르는 조건이 없는 것도 의도다. 이 표에는 상태 컬럼이 없다.
 */
public interface AdminAccountRepository extends JpaRepository<AdminAccount, String> {}
