package com.yris.admin.cowatchbot.service;

import com.yris.admin.crossdb.core.repository.SystemAccountRepository;
import com.yris.admin.crossdb.core.repository.SystemAccountRepository.SystemAccountAuditRow;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.service.NicknameRules;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 봇 시스템 계정 행 — {@code yris_core}의 {@code users}·{@code user_profiles}(SPEC-FDH-336-admin-be §5 ·
 * ARCH-FDH-336 LD-4).
 *
 * <p>쓰기는 {@code coreTransactionManager} 트랜잭션 하나다 — 쓰는 DB 가 {@code yris_core} 하나뿐이다. 감사는 이 트랜잭션이 커밋된
 * 뒤 부르는 쪽이 트랜잭션 밖에서 남긴다({@code cross-database.md} §4-4 순서 규약 ②).
 */
@Service
public class BotAccountStore {

  private final SystemAccountRepository repository;
  private final UserProfileRepository userProfileRepository;
  private final NicknameRules nicknameRules;
  private final UuidV7 uuidV7;

  public BotAccountStore(
      SystemAccountRepository repository,
      UserProfileRepository userProfileRepository,
      NicknameRules nicknameRules,
      UuidV7 uuidV7) {
    this.repository = repository;
    this.userProfileRepository = userProfileRepository;
    this.nicknameRules = nicknameRules;
    this.uuidV7 = uuidV7;
  }

  /**
   * 만들기 — 코드 발급(겹침 조회 5회까지) → uid → {@code users} → {@code user_profiles}. 둘 중 하나가 실패하면 둘 다 되돌아간다.
   *
   * <p>uid 겹침 사전 조회는 두지 않는다 — 겹치면 {@code uk_users_uid} 위반이다. (닉네임, 코드)를 동시에 같은 값으로 뽑으면 겹침 조회를 둘 다
   * 지나 뒤쪽이 UNIQUE 위반이다(ARCH-FDH-336 §8).
   *
   * @param now 마이크로초로 자른 만든 시각 — 두 표와 응답이 같은 값이다
   * @throws IllegalStateException 코드 발급이 5회 모두 겹침(500, decisions.md D-76)
   */
  @Transactional(transactionManager = "coreTransactionManager")
  public Account create(String nickname, Instant now) {
    long code =
        nicknameRules.issueCode(nickname, userProfileRepository::existsByNicknameAndNicknameCode);
    UUID uid = uuidV7.next(now);
    Long userId = repository.insertUser(uid, nickname, now);
    repository.insertProfile(userId, nickname, code, now);
    return new Account(userId, uid, nickname, code, now);
  }

  /**
   * 지우기 — 지우지 않은 시스템 계정이면 {@code deleted_at}·{@code updated_at}을 채우고 같은 트랜잭션에서 감사 재료를 읽는다.
   *
   * @return 없음·회원·이미 지움이면 비어 있다
   */
  @Transactional(transactionManager = "coreTransactionManager")
  public Optional<Account> delete(UUID uid, Instant now) {
    if (repository.markDeleted(uid, now) == 0) {
      return Optional.empty();
    }
    SystemAccountAuditRow row =
        repository
            .findAuditRow(uid)
            .orElseThrow(
                () -> new IllegalStateException("지운 시스템 계정의 프로필 행이 없습니다 — uid=%s".formatted(uid)));
    return Optional.of(
        new Account(row.getId(), uid, row.getNickname(), row.getNicknameCode(), now));
  }

  /** 지우지 않은 시스템 계정 전부 — 만든 시각 최신순, 같으면 내부 id 큰 순. 내부 id 는 싣지 않는다. */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public List<Account> listActive() {
    return repository.findActive().stream()
        .map(
            row ->
                new Account(
                    null,
                    row.getUid(),
                    row.getNickname(),
                    row.getNicknameCode(),
                    row.getCreatedAt()))
        .toList();
  }

  /**
   * 시스템 계정 한 줄.
   *
   * @param userId {@code users.id} — 감사 {@code target_id}. 목록에서는 null
   * @param at 만들기·목록은 만든 시각, 지우기는 지운 시각
   */
  public record Account(Long userId, UUID uid, String nickname, long nicknameCode, Instant at) {}
}
