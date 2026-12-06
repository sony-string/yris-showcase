package com.yris.admin.member.service;

import com.yris.admin.crossdb.core.entity.Credential;
import com.yris.admin.crossdb.core.entity.UserProfile;
import com.yris.admin.crossdb.core.repository.CredentialRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository.CurrentEmailRow;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberAccountRow;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberProfileRow;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberRow;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.result.MemberPageResult;
import com.yris.admin.member.dto.interdomain.result.MemberProfileResult;
import com.yris.admin.member.exception.MemberException;
import com.yris.admin.member.service.MemberRequestValidator.SearchCriteria;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 관리의 {@code yris_core} 읽기 — 목록·회원 상태·상세 칸. 전부 읽기 전용 core 트랜잭션이다(SPEC §5.3).
 *
 * <p>상세를 «회원 상태»와 «상세 칸» 두 경계로 나눈 것은 그 사이에 열람 기록 커밋이 들어가기 때문이다(LD-8) — 기록이 실패하면 이메일 같은 상세 칸은 읽지도
 * 않는다.
 */
@Service
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class MemberReader {

  private final MemberRepository memberRepository;
  private final UserProfileRepository userProfileRepository;
  private final CredentialRepository credentialRepository;

  public MemberReader(
      MemberRepository memberRepository,
      UserProfileRepository userProfileRepository,
      CredentialRepository credentialRepository) {
    this.memberRepository = memberRepository;
    this.userProfileRepository = userProfileRepository;
    this.credentialRepository = credentialRepository;
  }

  /**
   * 목록 한 페이지 — 범위 밖 페이지는 빈 목록과 실제 전체 건수다.
   *
   * <p>오프셋이 JDBC가 받는 범위({@code int})를 넘는 페이지는 행을 읽지 않고 건수만 센다. 그런 페이지에 행이 있을 수 없고, 그대로 넘기면 데이터 접근
   * 층이 범위 초과로 실패해 «DB가 지금 없다»(503)로 잘못 보인다.
   */
  public MemberPageResult page(SearchCriteria criteria) {
    long offset = (long) (criteria.page() - 1) * criteria.size();
    if (offset > Integer.MAX_VALUE) {
      long total =
          memberRepository.countRows(criteria.nicknamePattern(), criteria.email(), criteria.uid());
      return new MemberPageResult(List.of(), criteria.page(), criteria.size(), total);
    }
    Page<MemberRow> found =
        memberRepository.findRows(
            criteria.nicknamePattern(),
            criteria.email(),
            criteria.uid(),
            PageRequest.of(criteria.page() - 1, criteria.size()));
    return new MemberPageResult(
        found.getContent().stream().map(MemberReader::toItem).toList(),
        criteria.page(),
        criteria.size(),
        found.getTotalElements());
  }

  /**
   * 계정 상태 — 탈퇴 여부·종류와 무관하게 그 {@code uid}의 행. 없으면 비어 있다.
   *
   * <p>시스템 계정도 돌려준다 — 회원 화면은 {@link MemberState#system()}이면 「회원 없음」으로 닫고, 봇 추가·실행은 그 값으로 계정을
   * 고른다(ARCH-FDH-336 LD-6).
   */
  public Optional<MemberState> findState(UUID uid) {
    return memberRepository
        .findStateByUid(uid)
        .map(
            row ->
                new MemberState(
                    row.getId(), row.getDeletedAt() != null, MemberState.isSystem(row.getKind())));
  }

  /**
   * uid 목록의 계정·닉네임 — 같이보기 시계 봇 화면이 봇 계정을 보이는 데 쓴다(SPEC-FDH-307-admin-be §3.7).
   *
   * <p><strong>열람 기록을 남기지 않는다</strong> — 봇 계정은 운영팀 소유라 회원 열람 기록 규칙(D-77)과 별개다(SD-11). 탈퇴한 계정은
   * 닉네임·코드를 비워 돌려주고, 없는 uid 는 결과에 없다.
   */
  public List<MemberProfileResult> findProfiles(Collection<UUID> uids) {
    if (uids.isEmpty()) {
      return List.of();
    }
    return memberRepository.findProfiles(uids).stream().map(MemberReader::toProfile).toList();
  }

  private static MemberProfileResult toProfile(MemberProfileRow row) {
    boolean withdrawn = row.getDeletedAt() != null;
    boolean named = !withdrawn && row.getNickname() != null && row.getNicknameCode() != null;
    return new MemberProfileResult(
        row.getUid(),
        named ? row.getNickname() : null,
        named ? NicknameRules.format(row.getNicknameCode()) : null,
        row.getJoinedAt(),
        withdrawn);
  }

  /**
   * 상세 칸 — 열람 기록이 커밋된 뒤에 부른다(LD-8).
   *
   * <p>활성 회원의 프로필·자격 증명·현재 이메일 행은 각각 정확히 하나가 불변식이다. 아니면 500으로 드러낸다 — 아무 행이나 골라 보이면 깨진 불변식이 조용히
   * 묻힌다(core {@code UserProfileService} 선례). 메시지에는 내부 id 와 행 수만 싣는다.
   *
   * @throws MemberException 기록 뒤 상세를 읽기 전에 탈퇴했으면 {@code member-withdrawn}
   */
  public MemberDetail detail(long userId) {
    MemberAccountRow account =
        memberRepository
            .findAccount(userId)
            .orElseThrow(
                () ->
                    new IllegalStateException("열람 기록 뒤 회원 행이 없습니다 — userId=%d".formatted(userId)));
    if (account.getDeletedAt() != null) {
      throw MemberException.withdrawn();
    }
    UserProfile profile = exactlyOne(userProfileRepository.findAllByUserId(userId), "프로필", userId);
    Credential credential =
        exactlyOne(credentialRepository.findAllByUserId(userId), "자격 증명", userId);
    CurrentEmailRow email =
        exactlyOne(memberRepository.findCurrentEmails(userId), "현재 이메일", userId);
    return new MemberDetail(
        account.getUid().toString(),
        profile.getNickname(),
        NicknameRules.format(profile.getNicknameCode()),
        account.getJoinedAt(),
        credential.getProvider(),
        email.getEmail(),
        email.getVerified());
  }

  private static MemberPageResult.Item toItem(MemberRow row) {
    return new MemberPageResult.Item(
        row.getUid().toString(),
        row.getNickname(),
        NicknameRules.format(row.getNicknameCode()),
        row.getJoinedAt());
  }

  private static <T> T exactlyOne(List<T> rows, String what, long userId) {
    if (rows.size() != 1) {
      throw new IllegalStateException(
          "활성 회원의 %s 행이 %d개입니다 — userId=%d".formatted(what, rows.size(), userId));
    }
    return rows.getFirst();
  }

  /**
   * 계정 상태.
   *
   * @param userId 내부 id — 기록의 {@code target_id}가 되고 응답에는 나가지 않는다
   * @param withdrawn 탈퇴(시스템 계정은 지움) 표시가 있는가
   * @param system 시스템 계정({@code kind = 'SYSTEM'})인가
   */
  public record MemberState(long userId, boolean withdrawn, boolean system) {

    /** 계정 종류 값이 시스템 계정인가 — 이 판정의 유일한 자리다. */
    public static boolean isSystem(String kind) {
      return "SYSTEM".equals(kind);
    }
  }

  /** 상세 칸 — 변경 기록은 {@code yris_admin}에서 따로 읽는다. */
  public record MemberDetail(
      String uid,
      String nickname,
      String nicknameCode,
      Instant joinedAt,
      String provider,
      String email,
      boolean emailVerified) {

    @Override
    public String toString() {
      return "MemberDetail[provider=%s, emailVerified=%s]".formatted(provider, emailVerified);
    }
  }
}
