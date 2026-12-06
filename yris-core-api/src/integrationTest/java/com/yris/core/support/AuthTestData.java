package com.yris.core.support;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 계정·프로필·정책 테스트 데이터 — 운영과 같은 경로(SQL 수동 등록)로 심는다(SPEC §5 초기 데이터).
 *
 * <p>엔티티·서비스를 거치지 않는 것은 의도다: 검증 대상이 그 코드라 같은 코드로 준비하면 서로의 버그를 가린다.
 */
public final class AuthTestData {

  public static final String PRIVACY_POLICY = "privacy-policy";
  public static final String TERMS = "terms";

  /** 픽스처 계정의 생년월일 — 프로필은 활성 계정의 불변식이라 계정과 함께 심는다(ARCH §4). */
  public static final LocalDate BIRTH_DATE = LocalDate.parse("2001-04-16");

  /** SQL로 심는 계정의 표시 이름 — 가입 플로를 태우면 서버가 낱말 풀에서 다른 이름을 뽑는다. */
  public static final String SEEDED_NICKNAME = "픽스처";

  private static final Instant EPOCH = Instant.parse("2026-01-01T00:00:00Z");

  private final JdbcTemplate jdbc;

  public AuthTestData(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * FK 역순으로 지운다 — 통합 테스트는 실 PostgreSQL이라 참조 무결성이 실제로 걸린다.
   *
   * <p>작품 축({@code anime}·{@code season}·{@code episode})과 그 제목 번역은 <b>건드리지 않는다</b>. 소유가
   * 큐레이션(FDH-99) 쪽이고, 정리 주체는 그 축을 심는 {@link ReadingHistoryTestData#clean()}이다 — 읽음 이력 두 축이 {@code
   * episode}를 참조하므로 순서상으로도 여기(두 축 삭제)가 먼저다. 인증만 보는 케이스에는 작품 축 잔여 행이 관측되지 않는다(어떤 인증 경로도 그 테이블을 읽지
   * 않는다).
   */
  public void clean() {
    // 읽음 이력 두 축(FDH-104)이 users·episode를 참조하므로 계정·작품 축보다 먼저 지운다.
    jdbc.execute("delete from guide_progress");
    jdbc.execute("delete from guide_recent_view");
    jdbc.execute("delete from user_policy_consent");
    jdbc.execute("delete from policy_document");
    jdbc.execute("delete from policy_version");
    jdbc.execute("delete from policy");
    jdbc.execute("delete from user_email");
    jdbc.execute("delete from credential");
    jdbc.execute("delete from user_profiles");
    // 판정 기록 ID 장부는 users 를 연쇄 없이 참조한다(탈퇴는 soft delete) — 계정보다 먼저 지운다.
    jdbc.execute("delete from nickname_ai_trace");
    jdbc.execute("delete from users");
  }

  /** 1차 필수 정책 2종의 v1을 발행 상태로 심는다. */
  public void seedRequiredPolicies() {
    version(policy(PRIVACY_POLICY), 1, EPOCH);
    version(policy(TERMS), 1, EPOCH);
  }

  public long policy(String slug) {
    jdbc.update("insert into policy (slug, created_at) values (?, ?)", slug, utc(EPOCH));
    return policyId(slug);
  }

  public long policyId(String slug) {
    return jdbc.queryForObject("select id from policy where slug = ?", Long.class, slug);
  }

  public long version(long policyId, int version, Instant publishedAt) {
    jdbc.update(
        "insert into policy_version (policy_id, version, published_at) values (?, ?, ?)",
        policyId,
        version,
        utc(publishedAt));
    return jdbc.queryForObject(
        "select id from policy_version where policy_id = ? and version = ?",
        Long.class,
        policyId,
        version);
  }

  /** 정책을 개정한다 — 발행 시각을 과거로 두어 곧바로 최신이 되게 한다. */
  public long revise(String slug, int version) {
    return version(policyId(slug), version, Instant.now().minusSeconds(1));
  }

  public long versionId(String slug, int version) {
    return jdbc.queryForObject(
        """
        select pv.id from policy_version pv join policy p on p.id = pv.policy_id
         where p.slug = ? and pv.version = ?
        """,
        Long.class,
        slug,
        version);
  }

  /**
   * 활성 계정 한 벌 — {@code users} + {@code user_profiles}를 함께 심는다.
   *
   * <p>프로필을 함께 만드는 것은 편의가 아니라 <b>불변식</b>이다: 활성 계정은 생성 시점에 프로필 행을 갖는다(ARCH §4 · §6 D-11). 계정만 심으면
   * 운영에서 존재할 수 없는 상태를 테스트가 만들어 낸다.
   */
  public long user(String name) {
    long userId =
        jdbc.queryForObject(
            "insert into users (uid, name, created_at, updated_at) values (?, ?, ?, ?) returning id",
            Long.class,
            UUID.randomUUID(),
            name,
            utc(EPOCH),
            utc(EPOCH));
    profile(userId, BIRTH_DATE);
    return userId;
  }

  /**
   * 프로필 행 — 이름과 식별 코드를 반드시 채운다(DB가 NOT NULL로 막는다).
   *
   * <p>코드는 계정 내부 id에서 뽑는다. 난수로 뽑으면 같은 이름을 쓰는 픽스처 계정 둘이 드물게 같은 조합이 되어 유니크 제약에 걸리고, 그 실패는 며칠에 한 번만
   * 재현된다.
   */
  public void profile(long userId, LocalDate birthDate) {
    jdbc.update(
        """
        insert into user_profiles
            (user_id, birth_date, nickname, nickname_code, gender, country_code,
             created_at, updated_at)
        values (?, ?, ?, ?, 'OTHER', 'KR', ?, ?)
        """,
        userId,
        birthDate,
        SEEDED_NICKNAME,
        userId % 1_000_000,
        utc(EPOCH),
        utc(EPOCH));
  }

  /** 자체 시각·상태 컬럼이 없다 — 수명은 부모 {@code users}가 정한다(§6 D-1). */
  public long credential(long userId, String providerUserId) {
    return jdbc.queryForObject(
        """
        insert into credential (user_id, provider, provider_user_id) values (?, 'GOOGLE', ?)
        returning id
        """,
        Long.class,
        userId,
        providerUserId);
  }

  /** 현재 이메일 행 — 인증됐으면 인증 시각을 함께 채운다(CHECK 제약). */
  public long email(long userId, long credentialId, String email, boolean verified) {
    return jdbc.queryForObject(
        """
        insert into user_email
            (user_id, credential_id, email, verified, verified_at, created_at, updated_at)
        values (?, ?, ?, ?, ?, ?, ?)
        returning id
        """,
        Long.class,
        userId,
        credentialId,
        email,
        verified,
        verified ? utc(EPOCH) : null,
        utc(EPOCH),
        utc(EPOCH));
  }

  /** 동의 당시 표시 언어는 기록하지 않는다(ARCH §4 ⑦ — 2026-07-25 개정). */
  public void consent(long userId, long policyVersionId) {
    jdbc.update(
        """
        insert into user_policy_consent (user_id, policy_version_id, agreed_at)
        values (?, ?, ?)
        """,
        userId,
        policyVersionId,
        utc(EPOCH));
  }

  /** 필수 정책 최신 버전 전부에 동의한 활성 계정을 만든다 — 콜백 ⓐ의 전제다. 이메일은 스텁 기본값과 다른 인증된 주소다. */
  public long activeMember(String providerUserId) {
    return activeMember(providerUserId, providerUserId + "@yris.live", true);
  }

  /** 이메일 행의 주소·인증 여부를 정해 활성 계정을 만든다 — 로그인 동기화 케이스의 출발점이다. */
  public long activeMember(String providerUserId, String email, boolean verified) {
    long userId = user("기존회원");
    email(userId, credential(userId, providerUserId), email, verified);
    consent(userId, versionId(PRIVACY_POLICY, 1));
    consent(userId, versionId(TERMS, 1));
    return userId;
  }

  /**
   * 시스템 계정 한 벌 — 어드민 서버가 쓰는 모양 그대로 심는다(ARCH-FDH-336 §4 · SPEC-FDH-336-core-be §4 공통 준비).
   *
   * <p>{@code users}는 {@code kind}가 {@code SYSTEM}이고 {@code name}은 닉네임이다(LD-2). 프로필은 닉네임·식별 코드만 채우고
   * 생년월일·성별·국가는 비운다(LD-1). 이메일·자격 증명·동의 행은 없다(SD-1) — 이 계정은 OAuth 로그인·동의 판정에 닿지 않는다.
   */
  public long systemAccount(String nickname) {
    long userId =
        jdbc.queryForObject(
            """
            insert into users (uid, name, kind, created_at, updated_at)
            values (?, ?, 'SYSTEM', ?, ?) returning id
            """,
            Long.class,
            UUID.randomUUID(),
            nickname,
            utc(EPOCH),
            utc(EPOCH));
    jdbc.update(
        """
        insert into user_profiles (user_id, nickname, nickname_code, created_at, updated_at)
        values (?, ?, ?, ?, ?)
        """,
        userId,
        nickname,
        userId % 1_000_000,
        utc(EPOCH),
        utc(EPOCH));
    return userId;
  }

  /** 시스템 계정 지우기 — 어드민 서버와 같은 조건부 UPDATE다({@code kind = 'SYSTEM'}·활성일 때만, SD-3). */
  public void deleteSystemAccount(long userId) {
    OffsetDateTime now = utc(Instant.now());
    jdbc.update(
        """
        update users set deleted_at = ?, updated_at = ?
         where id = ? and kind = 'SYSTEM' and deleted_at is null
        """,
        now,
        now,
        userId);
  }

  /** 탈퇴 — 세팅하는 것은 {@code users.deleted_at} 하나다(§6 D-1). 자식 행은 그대로 남는다. */
  public void withdraw(long userId) {
    jdbc.update("update users set deleted_at = ? where id = ?", utc(Instant.now()), userId);
  }

  public int countUsers() {
    return jdbc.queryForObject("select count(*) from users", Integer.class);
  }

  public int countCredentials() {
    return jdbc.queryForObject("select count(*) from credential", Integer.class);
  }

  /** 활성 판정은 부모 조인이다 — credential에는 상태 컬럼이 없다(§6 D-1). */
  public int countActiveCredentials() {
    return jdbc.queryForObject(
        """
        select count(*) from credential c
          join users u on u.id = c.user_id
         where u.deleted_at is null
        """,
        Integer.class);
  }

  public List<Map<String, Object>> consentsOf(long userId) {
    return jdbc.queryForList(
        """
        select p.slug as slug, pv.version as version
          from user_policy_consent c
          join policy_version pv on pv.id = c.policy_version_id
          join policy p on p.id = pv.policy_id
         where c.user_id = ?
         order by p.slug, pv.version
        """,
        userId);
  }

  public Map<String, Object> userRow(long userId) {
    return jdbc.queryForMap("select * from users where id = ?", userId);
  }

  public Map<String, Object> profileRow(long userId) {
    List<Map<String, Object>> rows =
        jdbc.queryForList("select * from user_profiles where user_id = ?", userId);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /** 계정의 닉네임 AI 점수 행 — 없으면 {@code null}. 표의 키는 프로필 행 번호라 프로필을 거쳐 찾는다. */
  public Map<String, Object> nicknameAiReviewRow(long userId) {
    List<Map<String, Object>> rows =
        jdbc.queryForList(
            """
            select r.* from nickname_ai_review r
              join user_profiles p on p.id = r.user_profile_id
             where p.user_id = ?
            """,
            userId);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /**
   * 계정의 닉네임 AI 점수 행을 미확인으로 심는다 — 점수는 낮은 값 셋, 질문별 기준값 셋 다 0.7.
   *
   * <p>AI 판정이 꺼진 컨텍스트에서 «앞서 판정받은 닉네임의 행»을 만들 때 쓴다. 판정이 꺼져 있으면 저장 경로가 이 행을 만들 길이 없다.
   */
  public void nicknameAiReview(long userId, String nickname) {
    jdbc.update(
        """
        insert into nickname_ai_review
            (user_profile_id, nickname, inappropriate, political, impersonation,
             inappropriate_threshold, political_threshold, impersonation_threshold,
             judged_at, status)
        select p.id, ?, 0.0100, 0.0200, 0.0300, 0.700, 0.700, 0.700, ?, 'UNREVIEWED'
          from user_profiles p
         where p.user_id = ?
        """,
        nickname,
        utc(EPOCH),
        userId);
  }

  /** 어드민 서버의 「문제없음 확인」을 흉내 낸다 — 검토 칸 셋을 함께 채운다(V27 CHECK). */
  public void confirmNicknameAiReview(long userId) {
    jdbc.update(
        """
        update nickname_ai_review
           set status = 'REVIEWED', reviewed_at = now(), reviewed_by = 'admin@example.com',
               reviewed_via = 'CONFIRM'
         where user_profile_id = (select id from user_profiles where user_id = ?)
        """,
        userId);
  }

  /** 계정의 판정 기록 ID 행 전부 — 만든 순서. */
  public List<Map<String, Object>> nicknameAiTraceRows(long userId) {
    return jdbc.queryForList(
        "select * from nickname_ai_trace where user_id = ? order by created_at, trace_id", userId);
  }

  /** 판정 기록 ID 행을 하나 심는다. */
  public void nicknameAiTrace(String traceId, long userId, Instant createdAt) {
    jdbc.update(
        "insert into nickname_ai_trace (trace_id, user_id, created_at) values (?, ?, ?)",
        traceId,
        userId,
        utc(createdAt));
  }

  /** 계정의 이메일 행 전부 — id 오름차순이라 옛 행이 앞, 새 행이 뒤다. */
  public List<Map<String, Object>> emailRows(long userId) {
    return jdbc.queryForList("select * from user_email where user_id = ? order by id", userId);
  }

  /** 계정의 현재 이메일 행 — 없으면 {@code null}. */
  public Map<String, Object> currentEmailRow(long userId) {
    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "select * from user_email where user_id = ? and replaced_at is null", userId);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  public int countEmailRows() {
    return jdbc.queryForObject("select count(*) from user_email", Integer.class);
  }

  public Map<String, Object> credentialRow(long userId) {
    return jdbc.queryForMap("select * from credential where user_id = ?", userId);
  }

  /** 토큰 {@code sub} 검증용 — 내부 id가 아니라 이 값이 토큰에 실려야 한다(§6 D-10). */
  public UUID uidOf(long userId) {
    return jdbc.queryForObject("select uid from users where id = ?", UUID.class, userId);
  }

  public Long activeUserIdOf(String providerUserId) {
    List<Long> ids =
        jdbc.queryForList(
            """
            select c.user_id from credential c
              join users u on u.id = c.user_id
             where c.provider_user_id = ? and u.deleted_at is null
            """,
            Long.class,
            providerUserId);
    return ids.isEmpty() ? null : ids.getFirst();
  }

  /** 동의 이력 INSERT를 강제로 실패시킨다 — 케이스 12(가입 트랜잭션 원자성)의 유일한 수단이다. */
  public void breakConsentInsert() {
    jdbc.execute("alter table user_policy_consent add constraint tmp_force_failure check (false)");
  }

  public void repairConsentInsert() {
    jdbc.execute("alter table user_policy_consent drop constraint if exists tmp_force_failure");
  }

  /** PostgreSQL JDBC 드라이버는 Instant를 직접 바인딩하지 못한다 — timestamptz로 바꿔 넘긴다. */
  private OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
