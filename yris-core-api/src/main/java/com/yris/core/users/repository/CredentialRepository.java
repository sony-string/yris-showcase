package com.yris.core.users.repository;

import com.yris.core.common.AuthProvider;
import com.yris.core.users.entity.Credential;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CredentialRepository extends JpaRepository<Credential, Long> {

  /**
   * 활성 자격 증명 조회 — 계정 식별의 진입점이다.
   *
   * <p><b>활성 판정이 부모 조인</b>인 것이 요점이다(§6 D-1): credential에는 상태 컬럼이 없어 탈퇴 여부를 {@code users.deleted_at}
   * 하나로만 판정한다. 그래서 탈퇴 계정의 행이 남아 있어도 재로그인은 자동으로 신규 가입 분기(ⓑ)로 간다(FR-13).
   *
   * <p>{@code join fetch}로 user까지 끌어오는 것은 OSIV off(AD-4) 때문이다: 호출부가 트랜잭션 밖에서 {@code
   * getUser().getId()}를 만지는 순간 lazy 로딩 예외가 난다.
   */
  @Query(
      """
      select c from Credential c
        join fetch c.user u
       where c.provider = :provider
         and c.providerUserId = :providerUserId
         and u.deletedAt is null
      """)
  Optional<Credential> findActive(
      @Param("provider") AuthProvider provider, @Param("providerUserId") String providerUserId);

  /**
   * 계정의 자격 증명 — 로그인 동기화가 이메일 행을 찾는 데 쓴다.
   *
   * <p>계정마다 자격 증명은 정확히 하나다: 가입이 둘을 한 벌로 만들고, 탈퇴 후 재가입은 새 계정 행이다.
   */
  Optional<Credential> findByUserId(Long userId);
}
