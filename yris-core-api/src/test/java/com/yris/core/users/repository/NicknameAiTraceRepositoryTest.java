package com.yris.core.users.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.testsupport.PostgresDataJpaTest;
import com.yris.core.users.entity.NicknameAiTrace;
import com.yris.core.users.entity.User;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 닉네임 AI 판정의 기록 ID 장부({@code nickname_ai_trace}) — 넣기, 탈퇴 회원 행 고르기, 묶음 지우기, V28 제약을 실제 표에서 본다. */
@PostgresDataJpaTest
class NicknameAiTraceRepositoryTest {

  private static final Instant JUDGED_AT = Instant.parse("2026-10-22T00:00:00Z");

  @Autowired private NicknameAiTraceRepository traceRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private long activeUserId;
  private long deletedUserId;

  @BeforeEach
  void setUp() {
    activeUserId = persistUser();
    deletedUserId = persistUser();
    // 네이티브 문장은 영속성 컨텍스트를 거치지 않는다 — 참조할 계정 행이 DB에 먼저 있어야 한다.
    entityManager.flush();
    jdbcTemplate.update("UPDATE users SET deleted_at = now() WHERE id = ?", deletedUserId);
  }

  @Test
  @DisplayName("넣은 행을 엔티티로 읽으면 기록 ID·회원 번호·판정 시각이 그대로다")
  void insertsRow() {
    String traceId = traceId(1);

    traceRepository.insert(traceId, activeUserId, JUDGED_AT);
    entityManager.clear();

    assertThat(entityManager.find(NicknameAiTrace.class, traceId))
        .extracting(
            NicknameAiTrace::getTraceId, NicknameAiTrace::getUserId, NicknameAiTrace::getCreatedAt)
        .containsExactly(traceId, activeUserId, JUDGED_AT);
  }

  @Test
  @DisplayName("탈퇴 회원의 행만 판정 시각·기록 ID 순으로 상한까지 고르고, 활성 회원의 행은 고르지 않는다")
  void picksDeletedMembersOldestFirst() {
    traceRepository.insert(traceId(3), deletedUserId, JUDGED_AT);
    traceRepository.insert(traceId(2), deletedUserId, JUDGED_AT);
    traceRepository.insert(traceId(1), deletedUserId, JUDGED_AT.plus(Duration.ofMinutes(1)));
    traceRepository.insert(traceId(4), activeUserId, JUDGED_AT.minus(Duration.ofMinutes(1)));

    assertThat(traceRepository.findTraceIdsOfDeletedUsers(2))
        .containsExactly(traceId(2), traceId(3));
    assertThat(traceRepository.findTraceIdsOfDeletedUsers(50))
        .containsExactly(traceId(2), traceId(3), traceId(1));
  }

  @Test
  @DisplayName("묶음으로 지우면 그 ID의 행만 사라지고, 없는 ID는 건너뛴다")
  void deletesOnlyGivenIds() {
    traceRepository.insert(traceId(1), deletedUserId, JUDGED_AT);
    traceRepository.insert(traceId(2), deletedUserId, JUDGED_AT);

    int deleted = traceRepository.deleteByTraceIds(List.of(traceId(1), traceId(9)));

    assertThat(deleted).isEqualTo(1);
    assertThat(traceRepository.findTraceIdsOfDeletedUsers(50)).containsExactly(traceId(2));
  }

  @Test
  @DisplayName("V28 — 대문자가 섞인 기록 ID는 표가 받지 않는다")
  void rejectsUppercaseTraceId() {
    assertThatThrownBy(
            () -> traceRepository.insert(traceId(1).toUpperCase(), activeUserId, JUDGED_AT))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ck_nickname_ai_trace_id");
  }

  @Test
  @DisplayName("V28 — 없는 회원 번호는 표가 받지 않는다")
  void rejectsUnknownUser() {
    assertThatThrownBy(() -> traceRepository.insert(traceId(1), Long.MAX_VALUE, JUDGED_AT))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("fk_nickname_ai_trace_user");
  }

  private long persistUser() {
    return entityManager.persist(User.register(UUID.randomUUID(), "이름", null, JUDGED_AT)).getId();
  }

  /** 구분되는 소문자 16진 32자리 — 끝 자리만 다르다. 「a」로 채워 대문자로 바꾸면 달라지게 한다. */
  private static String traceId(int suffix) {
    return "a".repeat(31) + Integer.toHexString(suffix);
  }
}
