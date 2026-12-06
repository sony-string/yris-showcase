package com.yris.core.users.repository;

import com.yris.core.users.entity.UserEmail;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 현재 행 조회는 모두 {@code replacedAt IS NULL}을 명시한다 — 옛 행이 이력으로 남아 있어 조건 없이 찾으면 섞인다. */
public interface UserEmailRepository extends JpaRepository<UserEmail, Long> {

  /** 로그인 동기화용 — 자격 증명당 현재 행이 하나라는 것은 부분 유니크 인덱스가 보장한다. */
  @Query("select e from UserEmail e where e.credential.id = :credentialId and e.replacedAt is null")
  Optional<UserEmail> findCurrentByCredentialId(@Param("credentialId") Long credentialId);

  /**
   * 내 정보 조회용 — 계정의 현재 행 전부.
   *
   * <p>목록으로 돌려주는 것은 개수 이상을 호출부가 드러내게 하기 위해서다. 계정당 자격 증명이 하나라 정상이면 한 행이고, 0개나 2개 이상은 불변식이 깨진 상태다.
   */
  @Query("select e from UserEmail e where e.user.id = :userId and e.replacedAt is null")
  List<UserEmail> findCurrentByUserId(@Param("userId") Long userId);
}
