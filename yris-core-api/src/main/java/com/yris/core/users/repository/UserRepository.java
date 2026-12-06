package com.yris.core.users.repository;

import com.yris.core.users.entity.User;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * 조회는 모두 <b>활성 화이트리스트</b>({@code deletedAt IS NULL})를 명시한다 — soft delete의 조회 규범(backend-module §4).
 * {@code findById}를 그대로 쓰면 탈퇴 계정이 조용히 섞인다.
 */
public interface UserRepository extends JpaRepository<User, Long> {

  Optional<User> findByIdAndDeletedAtIsNull(Long id);

  /** 토큰 {@code sub}(uid)의 내부 id 환산 + 활성 검사 (§6 D-10) — 인증 경계가 매 요청 부르는 조회라 엔티티를 통째로 싣지 않는다. */
  @Query("select u.id from User u where u.uid = :uid and u.deletedAt is null")
  Optional<Long> findActiveIdByUid(UUID uid);

  /**
   * {@code uid} 발급의 충돌 확인 (§6 D-10).
   *
   * <p>탈퇴 계정까지 본다 — 유니크 제약이 활성 여부를 가리지 않기 때문이다.
   */
  boolean existsByUid(UUID uid);

  /**
   * 세션 갱신의 활성 검사 — 내부 id와 계정 종류를 함께 읽는다(ARCH-FDH-336 LD-7).
   *
   * <p>{@link #findActiveIdByUid}와 조건이 같고 칸 하나가 더 있다. 매 요청 인증 경계는 그쪽을 그대로 쓴다.
   */
  @Query(
      "select new com.yris.core.users.repository.ActiveUserKindRow(u.id, u.kind) from User u"
          + " where u.uid = :uid and u.deletedAt is null")
  Optional<ActiveUserKindRow> findActiveKindByUid(UUID uid);

  /** 시스템 계정 첫 RT의 발급 판정 — 활성 시스템 계정이 있는지 하나다(SD-3·SD-15). */
  @Query(
      "select count(u) > 0 from User u where u.uid = :uid"
          + " and u.kind = com.yris.core.common.UserKind.SYSTEM and u.deletedAt is null")
  boolean existsActiveSystemByUid(UUID uid);

  /**
   * 시스템 계정 첫 RT를 거절한 사유 — 종류와 지움 시각을 읽는다(SPEC-FDH-336-core-be §3.3).
   *
   * <p><b>활성 화이트리스트 규범의 예외</b>다({@link #existsByUid}와 같은 사정) — 지운 행까지 봐야 「지움」과 「없음」을 가른다. 그래서 거절
   * 로그의 사유에만 쓰고 발급 판정에는 쓰지 않는다.
   */
  @Query(
      "select new com.yris.core.users.repository.UserKindStateRow(u.kind, u.deletedAt) from User u"
          + " where u.uid = :uid")
  Optional<UserKindStateRow> findKindStateByUid(UUID uid);
}
