package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.User;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 봇 시스템 계정({@code users.kind = 'SYSTEM'}) 읽기·쓰기(SPEC-FDH-336-admin-be §5.1 · ARCH-FDH-336 §4).
 *
 * <p>쓰기가 네이티브인 이유: {@code User}가 {@code @Immutable}이고 생성 전략도 {@code created_at}·{@code kind} 쓰기 매핑도
 * 없다 — 엔티티는 회원·문의 쪽 읽기 전용 그대로 두고 쓰기 문장 셋만 여기 둔다({@code PolicyRepository.insertIfAbsent} 선례). 넣지 않는
 * 칸은 NULL 또는 DB 기본값이다({@code users.profile_image_url}, 프로필의 생년월일·국가·성별·사진, 닉네임 변경 횟수 칸).
 *
 * <p>두 INSERT 는 부르는 쪽의 {@code coreTransactionManager} 트랜잭션 하나에 묶인다(LD-4). UNIQUE 위반·NUL 거절은 문장 실행에서
 * 나고 트랜잭션 전체가 되돌아간다.
 */
public interface SystemAccountRepository extends JpaRepository<User, Long> {

  /** 계정 행 — 새 {@code users.id}를 돌려받는다. {@code name}은 만들 때 닉네임이다(LD-2). */
  @Query(
      value =
          """
          INSERT INTO users (uid, name, kind, created_at, updated_at)
          VALUES (:uid, :nickname, 'SYSTEM', :now, :now)
          RETURNING id
          """,
      nativeQuery = true)
  Long insertUser(
      @Param("uid") UUID uid, @Param("nickname") String nickname, @Param("now") Instant now);

  /** 프로필 행 — 닉네임·코드·두 시각만. */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO user_profiles (user_id, nickname, nickname_code, created_at, updated_at)
          VALUES (:userId, :nickname, :code, :now, :now)
          """,
      nativeQuery = true)
  int insertProfile(
      @Param("userId") Long userId,
      @Param("nickname") String nickname,
      @Param("code") Long code,
      @Param("now") Instant now);

  /**
   * 지우기 — 지우지 않은 시스템 계정일 때만(SD-3). 회원 행과 이미 지운 행은 건드리지 않는다.
   *
   * @return 바뀐 행 수 — 0 이면 없음·회원·이미 지움
   */
  @Modifying
  @Query(
      value =
          """
          UPDATE users SET deleted_at = :now, updated_at = :now
           WHERE uid = :uid AND kind = 'SYSTEM' AND deleted_at IS NULL
          """,
      nativeQuery = true)
  int markDeleted(@Param("uid") UUID uid, @Param("now") Instant now);

  /** 지우지 않은 시스템 계정 전부 — 만든 시각 내림차순, 같으면 내부 id 내림차순. 페이지 없음. */
  @Query(
      """
      select u.uid as uid, p.nickname as nickname, p.nicknameCode as nicknameCode,
             u.createdAt as createdAt
        from User u join UserProfile p on p.userId = u.id
       where u.kind = 'SYSTEM' and u.deletedAt is null
       order by u.createdAt desc, u.id desc
      """)
  List<SystemAccountRow> findActive();

  /** 감사 재료 — 지운 뒤 같은 트랜잭션에서 읽는 내부 id·닉네임·코드. */
  @Query(
      """
      select u.id as id, p.nickname as nickname, p.nicknameCode as nicknameCode
        from User u join UserProfile p on p.userId = u.id
       where u.uid = :uid
      """)
  Optional<SystemAccountAuditRow> findAuditRow(@Param("uid") UUID uid);

  /** 목록 한 줄. */
  interface SystemAccountRow {
    UUID getUid();

    String getNickname();

    Long getNicknameCode();

    Instant getCreatedAt();
  }

  /** 감사 재료 한 줄. */
  interface SystemAccountAuditRow {
    Long getId();

    String getNickname();

    Long getNicknameCode();
  }
}
