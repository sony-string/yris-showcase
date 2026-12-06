package com.yris.core.users.repository;

import com.yris.core.users.entity.UserProfile;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {

  /**
   * 사용자당 1행이다({@code UNIQUE (user_id)} — §6 D-11).
   *
   * <p>파생 쿼리로 쓰면 메서드명에 밑줄({@code findByUser_Id})이 필요해 checkstyle MethodName에 걸린다 — JPQL로 명시한다.
   * {@code join fetch}는 활성 검사와 계정 정보 조회가 부모 {@code users}를 읽기 때문이다(OSIV off).
   */
  @Query(
      """
      select p from UserProfile p
        join fetch p.user u
       where u.id = :userId
      """)
  Optional<UserProfile> findByUserId(@Param("userId") Long userId);

  /**
   * 대외 식별자 목록 중 활성 사용자의 프로필 — 탈퇴 표시가 있거나 없는 식별자는 결과에서 빠진다.
   *
   * <p>{@code join fetch}로 부모를 함께 읽어 쿼리 한 번에 끝낸다. 호출자가 항목마다 {@code getUser().getUid()}를 읽으므로 지연
   * 로딩이면 사용자 수만큼 쿼리가 더 나간다.
   */
  @Query(
      """
      select p from UserProfile p
        join fetch p.user u
       where u.uid in :uids
         and u.deletedAt is null
      """)
  List<UserProfile> findActiveByUids(@Param("uids") Collection<UUID> uids);

  /**
   * 내부 계정 번호 목록 중 활성 사용자의 프로필 — 탈퇴 표시가 있거나 없는 번호는 결과에서 빠진다. 쿼리 한 번인 이유는 {@link #findActiveByUids}와
   * 같다.
   */
  @Query(
      """
      select p from UserProfile p
        join fetch p.user u
       where u.id in :userIds
         and u.deletedAt is null
      """)
  List<UserProfile> findActiveByUserIds(@Param("userIds") Collection<Long> userIds);

  /**
   * 프로필 행을 잠그고 읽는다 — 저장 트랜잭션이 12시간 제한을 다시 확인하는 자리다.
   *
   * <p>같은 사용자의 저장 둘이 동시에 와도 하나가 커밋할 때까지 다른 하나가 여기서 기다렸다가 <b>올라간 변경 횟수·시각</b>을 본다. 그래서 둘 다 제한을 통과하는
   * 일이 없다.
   *
   * <p>부모 {@code users}를 함께 읽지 않는다({@code join fetch} 없음) — 조인째 잠그면 {@code users} 행까지 잠긴다. 어드민 서버는
   * {@code users} → {@code user_profiles} 순으로 잠그므로, 이쪽이 둘을 다른 순서로 잡으면 서로 기다리는 교착이 생길 수 있다. 활성 검사는
   * 잠금 뒤 지연 로딩으로 부모를 읽는다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from UserProfile p where p.user.id = :userId")
  Optional<UserProfile> findByUserIdForUpdate(@Param("userId") Long userId);

  /** 닉네임 코드 발급의 충돌 확인 — {@code UNIQUE (nickname, nickname_code)}(FR-20). */
  boolean existsByNicknameAndNicknameCode(String nickname, Long nicknameCode);
}
