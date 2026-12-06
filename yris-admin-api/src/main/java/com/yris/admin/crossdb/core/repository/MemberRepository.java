package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.User;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 회원 관리(FDH-296)의 {@code yris_core} 회원 읽기 — 목록·검색, 회원 상태, 상세 칸.
 *
 * <p>전부 <strong>필요한 칸만 고르는 프로젝션</strong>이다. {@code User}를 통째로 읽으면 이름처럼 상세에 보이지 않는 칸까지 메모리에
 * 올라온다(SD-3 · {@code InquiryRepository.InquiryRow} 선례).
 *
 * <p>검색 조건 셋은 서로 배타다 — 부르는 쪽이 하나만 채우고 나머지는 {@code null}로 둔다. 셋 다 {@code null}이면 활성 회원 전부다. 인덱스는 없다
 * — 표를 훑는다(LD-2).
 */
public interface MemberRepository extends JpaRepository<User, Long> {

  /**
   * 목록·검색·건수가 공유하는 조인과 조건. 한쪽만 고치면 «45명이라면서 3페이지가 비었다»가 된다.
   *
   * <p>시스템 계정({@code kind = 'SYSTEM'})은 회원이 아니라 여기서 뺀다(ARCH-FDH-336 LD-6) — 목록과 회원 수가 같은 조건이어야 수가
   * 맞는다.
   */
  String ROW_FROM_WHERE =
      """
        from User u
        join UserProfile p on p.userId = u.id
       where u.deletedAt is null
         and u.kind = 'MEMBER'
         and (:nicknamePattern is null or lower(p.nickname) like :nicknamePattern escape '\\')
         and (:email is null or exists (
               select 1 from UserEmail e
                where e.userId = u.id and e.replacedAt is null and lower(e.email) = :email))
         and (:uid is null or u.uid = :uid)
      """;

  /**
   * 목록 한 페이지 — 가입 시각 내림차순, 같으면 내부 id 내림차순(ARCH-FDH-294 §5).
   *
   * <p>이메일은 {@code EXISTS}로 거른다 — 조인하면 자격 증명이 여럿인 회원이 행 수만큼 겹친다.
   *
   * @param nicknamePattern 소문자로 바꾸고 와일드카드를 이스케이프한 {@code %…%} 패턴
   * @param email 소문자로 바꾼 정확 일치 값
   * @param uid 정식 표기로 확인한 회원 식별번호
   */
  @Query(
      value =
          "select u.uid as uid, p.nickname as nickname, p.nicknameCode as nicknameCode,"
              + " u.createdAt as joinedAt"
              + ROW_FROM_WHERE
              + " order by u.createdAt desc, u.id desc",
      countQuery = "select count(u)" + ROW_FROM_WHERE)
  Page<MemberRow> findRows(
      @Param("nicknamePattern") String nicknamePattern,
      @Param("email") String email,
      @Param("uid") UUID uid,
      Pageable pageable);

  /** {@link #findRows}와 같은 조건의 건수 — 오프셋이 JDBC 범위를 넘는 페이지는 행 없이 건수만 낸다. */
  @Query("select count(u)" + ROW_FROM_WHERE)
  long countRows(
      @Param("nicknamePattern") String nicknamePattern,
      @Param("email") String email,
      @Param("uid") UUID uid);

  /**
   * 계정 상태 — 탈퇴 여부·종류와 무관하게 그 {@code uid}의 행 하나. 상세의 없음·탈퇴 판정, 봇 추가·실행의 계정 읽기, 봇 감사 대상 번호가 쓴다.
   *
   * <p>시스템 계정도 돌려준다 — 판정은 부르는 쪽이 {@code kind}로 한다(ARCH-FDH-336 LD-6).
   */
  @Query(
      "select u.id as id, u.deletedAt as deletedAt, u.kind as kind from User u where u.uid = :uid")
  Optional<MemberStateRow> findStateByUid(@Param("uid") UUID uid);

  /**
   * 회원 상태를 <strong>잠그고</strong> 읽는다 — 닉네임 변경의 첫 잠금(LD-3, 순서는 {@code users} → {@code
   * user_profiles}).
   *
   * <p>네이티브인 이유: {@code User}가 {@code @Immutable}이라 엔티티 잠금을 걸지 않는다. 탈퇴 저장이 커밋 전이면 그 커밋을 기다렸다가 새 값으로
   * 판정한다.
   */
  @Query(
      value =
          "SELECT id AS id, deleted_at AS deleted_at, kind AS kind FROM users"
              + " WHERE uid = :uid FOR UPDATE",
      nativeQuery = true)
  Optional<MemberStateRow> lockStateByUid(@Param("uid") UUID uid);

  /** 상세의 계정 칸 — 탈퇴 표시까지 함께 읽어 열람 기록 뒤의 탈퇴를 가른다(LD-8). */
  @Query(
      "select u.uid as uid, u.createdAt as joinedAt, u.deletedAt as deletedAt"
          + " from User u where u.id = :userId")
  Optional<MemberAccountRow> findAccount(@Param("userId") Long userId);

  /** 현재 이메일 행 — 정확히 하나가 불변식이고 판정은 부르는 쪽이 한다. */
  @Query(
      "select e.email as email, e.verified as verified from UserEmail e"
          + " where e.userId = :userId and e.replacedAt is null")
  List<CurrentEmailRow> findCurrentEmails(@Param("userId") Long userId);

  /**
   * uid 목록의 계정·닉네임 — 같이보기 시계 봇 목록·상세가 봇 계정을 보이는 재료다(SPEC-FDH-307-admin-be §3.7).
   *
   * <p>탈퇴 표시가 있는 계정도 돌려준다(판정은 부르는 쪽). 프로필이 없는 계정은 닉네임 칸이 비어 온다 — 그래서 바깥 조인이다. 열람 기록을 남기지 않는 조회다(회원
   * 상세와 다르다).
   */
  @Query(
      """
      select u.uid as uid, p.nickname as nickname, p.nicknameCode as nicknameCode,
             u.createdAt as joinedAt, u.deletedAt as deletedAt
        from User u left join UserProfile p on p.userId = u.id
       where u.uid in :uids
      """)
  List<MemberProfileRow> findProfiles(@Param("uids") Collection<UUID> uids);

  /** 목록 한 줄 — 보이는 칸 넷의 재료. */
  interface MemberRow {
    UUID getUid();

    String getNickname();

    Long getNicknameCode();

    Instant getJoinedAt();
  }

  /** 계정·닉네임 한 줄 — {@link #findProfiles}의 재료. */
  interface MemberProfileRow {
    UUID getUid();

    String getNickname();

    Long getNicknameCode();

    Instant getJoinedAt();

    Instant getDeletedAt();
  }

  /** 계정 상태 — 내부 id·탈퇴 시각·계정 종류. */
  interface MemberStateRow {
    Long getId();

    Instant getDeletedAt();

    /** {@code MEMBER}·{@code SYSTEM}. */
    String getKind();
  }

  /** 상세의 계정 칸. */
  interface MemberAccountRow {
    UUID getUid();

    Instant getJoinedAt();

    Instant getDeletedAt();
  }

  /** 현재 이메일 한 행. */
  interface CurrentEmailRow {
    String getEmail();

    boolean getVerified();
  }
}
