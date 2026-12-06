package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.UserProfile;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.user_profiles} 접근 — 상세 읽기, 변경의 잠금·겹침 확인·조건부 UPDATE(FDH-296).
 *
 * <p>쓰기는 {@link #changeNickname} 한 문장뿐이다. 닉네임·코드·{@code updated_at} 밖의 칸은 엔티티에 매핑조차 없다(ARCH-FDH-294
 * §4).
 */
public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {

  /** 상세 칸 — 계정당 한 행이 불변식이고, 판정은 부르는 쪽이 한다. */
  List<UserProfile> findAllByUserId(Long userId);

  /**
   * 프로필 행을 잠그고 읽는다 — 닉네임 변경의 둘째 잠금(LD-3, {@code InquiryRepository.findByIdForUpdate} 선례).
   *
   * <p>회원 본인 저장이 커밋 전이면 그 커밋을 기다렸다가 새 값을 본다. 그래서 «연 뒤 바뀜»이 잠금 아래에서 판정된다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from UserProfile p where p.userId = :userId")
  Optional<UserProfile> findByUserIdForUpdate(@Param("userId") Long userId);

  /** 코드 발급의 겹침 확인 — {@code UNIQUE (nickname, nickname_code)}와 같은 조합을 본다. */
  boolean existsByNicknameAndNicknameCode(String nickname, Long nicknameCode);

  /**
   * 닉네임·코드를 바꾼다 — 화면이 본 닉네임·코드가 지금 값과 같을 때만(SD-8).
   *
   * @return 바뀐 행 수. 1이 아니면 그 사이 값이 바뀐 것이다
   */
  @Modifying
  @Query(
      """
      update UserProfile p
         set p.nickname = :nickname, p.nicknameCode = :nicknameCode, p.updatedAt = :updatedAt
       where p.userId = :userId
         and p.nickname = :expectedNickname
         and p.nicknameCode = :expectedNicknameCode
      """)
  int changeNickname(
      @Param("userId") Long userId,
      @Param("expectedNickname") String expectedNickname,
      @Param("expectedNicknameCode") Long expectedNicknameCode,
      @Param("nickname") String nickname,
      @Param("nicknameCode") Long nicknameCode,
      @Param("updatedAt") Instant updatedAt);
}
