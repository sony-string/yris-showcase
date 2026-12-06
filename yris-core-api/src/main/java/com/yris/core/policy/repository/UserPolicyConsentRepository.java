package com.yris.core.policy.repository;

import com.yris.core.policy.entity.UserPolicyConsent;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 동의 이력 저장소 — <b>append-only</b>(NFR-3 · ARCH §4 불변식).
 *
 * <p>{@code JpaRepository}를 상속하지 않는 것이 이 인터페이스의 요점이다. 상속하면 {@code delete*}·{@code deleteAll}이 딸려 와
 * "수정·삭제 경로를 만들지 않는다"는 불변식이 저장소 표면에서 깨진다. 필요한 연산(append·조회)만 직접 선언한다.
 */
public interface UserPolicyConsentRepository extends Repository<UserPolicyConsent, Long> {

  <S extends UserPolicyConsent> S save(S consent);

  <S extends UserPolicyConsent> List<S> saveAll(Iterable<S> consents);

  /** 동의 버전 판정용 — 버전·정책까지 함께 로딩한다(OSIV off라 트랜잭션 밖 lazy 로딩이 없어야 한다). */
  @Query(
      """
      select c from UserPolicyConsent c
        join fetch c.policyVersion pv
        join fetch pv.policy
       where c.userId = :userId
      """)
  List<UserPolicyConsent> findAllByUserId(@Param("userId") Long userId);
}
