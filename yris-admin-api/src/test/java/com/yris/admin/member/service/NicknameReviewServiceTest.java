package com.yris.admin.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.crossdb.core.entity.NicknameReviewStatus;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository.NicknameReviewRow;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.command.ConfirmNicknameReviewCommand;
import com.yris.admin.member.dto.interdomain.query.NicknameReviewPageQuery;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewPageResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 목록 파라미터·확인 본문 검사 — 기본값·검사 순서·«DB 를 읽지 않음», 그리고 int 를 넘는 오프셋.
 *
 * <p>읽기·쓰기 경계는 실물이고 그 아래 저장소·트랜잭션 매니저만 목이다({@code MemberServiceTest}와 같은 이유) — 그래야 «DB 0회»를 저장소와
 * 매니저에 아무 호출도 없는 것으로 확인할 수 있다.
 */
class NicknameReviewServiceTest {

  private static final String UID = "01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07";

  private final MemberRepository memberRepository = mock(MemberRepository.class);
  private final UserProfileRepository userProfileRepository = mock(UserProfileRepository.class);
  private final NicknameAiReviewRepository nicknameAiReviewRepository =
      mock(NicknameAiReviewRepository.class);
  private final AuditLogWriter auditLogWriter = mock(AuditLogWriter.class);
  private final PlatformTransactionManager adminTransactionManager =
      mock(PlatformTransactionManager.class);
  private final PlatformTransactionManager coreTransactionManager =
      mock(PlatformTransactionManager.class);

  private NicknameReviewService service;

  @BeforeEach
  void setUp() {
    NicknameReviewWriter writer =
        new NicknameReviewWriter(
            memberRepository,
            userProfileRepository,
            nicknameAiReviewRepository,
            auditLogWriter,
            new SimpleMeterRegistry(),
            Clock.fixed(Instant.parse("2026-10-20T01:00:00Z"), ZoneOffset.UTC),
            adminTransactionManager,
            coreTransactionManager);
    service =
        new NicknameReviewService(new NicknameReviewReader(nicknameAiReviewRepository), writer);
    given(nicknameAiReviewRepository.findRows(anyCollection(), any()))
        .willReturn(new PageImpl<NicknameReviewRow>(List.of()));
  }

  @Nested
  @DisplayName("목록 파라미터")
  class ListParameters {

    @Test
    @DisplayName("기본값 — status 없음·빈 값이면 미확인만, page 1, size 20(회원 목록과 같다)")
    void defaultsToUnreviewedFirstPage() {
      for (String status : new String[] {null, "", "   "}) {
        NicknameReviewPageResult result =
            service.page(new NicknameReviewPageQuery(status, null, ""));

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(20);
      }
      then(nicknameAiReviewRepository)
          .should(times(3))
          .findRows(List.of(NicknameReviewStatus.UNREVIEWED), PageRequest.of(0, 20));
    }

    @Test
    @DisplayName("거르기 셋 — UNREVIEWED · REVIEWED · ALL(앞뒤 공백 허용)이 각각의 상태 목록으로 간다")
    void mapsStatusFilters() {
      service.page(new NicknameReviewPageQuery("UNREVIEWED", "2", "50"));
      service.page(new NicknameReviewPageQuery("REVIEWED", "1", "100"));
      service.page(new NicknameReviewPageQuery(" ALL ", null, null));

      then(nicknameAiReviewRepository)
          .should()
          .findRows(List.of(NicknameReviewStatus.UNREVIEWED), PageRequest.of(1, 50));
      then(nicknameAiReviewRepository)
          .should()
          .findRows(List.of(NicknameReviewStatus.REVIEWED), PageRequest.of(0, 100));
      then(nicknameAiReviewRepository)
          .should()
          .findRows(
              List.of(NicknameReviewStatus.UNREVIEWED, NicknameReviewStatus.REVIEWED),
              PageRequest.of(0, 20));
    }

    @ParameterizedTest
    @ValueSource(strings = {"unreviewed", "all", "PENDING", "UNREVIEWED,REVIEWED"})
    @DisplayName("status 어휘 밖이면 400 invalid-query, DB 0회")
    void rejectsUnknownStatus(String status) {
      assertInvalidQuery(
          () -> service.page(new NicknameReviewPageQuery(status, null, null)), "status");
      assertNoDatabase();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "1.5", "99999999999"})
    @DisplayName("page 가 1 미만이거나 정수가 아니면 400 invalid-query, DB 0회")
    void rejectsBadPage(String page) {
      assertInvalidQuery(() -> service.page(new NicknameReviewPageQuery(null, page, null)), "page");
      assertNoDatabase();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "x"})
    @DisplayName("size 가 1~100 밖이거나 정수가 아니면 400 invalid-query, DB 0회")
    void rejectsBadSize(String size) {
      assertInvalidQuery(() -> service.page(new NicknameReviewPageQuery(null, null, size)), "size");
      assertNoDatabase();
    }

    @Test
    @DisplayName("검사 순서 — status → page → size, 처음 걸린 하나만 낸다")
    void reportsFirstViolationOnly() {
      assertInvalidQuery(() -> service.page(new NicknameReviewPageQuery("x", "0", "0")), "status");
      assertInvalidQuery(() -> service.page(new NicknameReviewPageQuery("ALL", "0", "0")), "page");
      assertNoDatabase();
    }

    @Test
    @DisplayName("int 를 넘는 오프셋 — 행을 읽지 않고 건수만 센다")
    void countsOnlyBeyondIntOffset() {
      given(nicknameAiReviewRepository.countRows(List.of(NicknameReviewStatus.UNREVIEWED)))
          .willReturn(45L);

      NicknameReviewPageResult result =
          service.page(new NicknameReviewPageQuery(null, "2147483647", "100"));

      assertThat(result.items()).isEmpty();
      assertThat(result.totalCount()).isEqualTo(45);
      then(nicknameAiReviewRepository).should(never()).findRows(anyCollection(), any());
    }
  }

  @Nested
  @DisplayName("확인 본문")
  class ConfirmBody {

    @Test
    @DisplayName("judgedNickname 이 없거나 빈칸이면 400 invalid-request, DB 0회")
    void rejectsBlankJudgedNickname() {
      for (String judged : new String[] {null, "", "   "}) {
        assertThatThrownBy(() -> service.confirm(command(UID, judged)))
            .as("judgedNickname %s", judged)
            .isInstanceOf(YrisException.class)
            .hasMessage("judgedNickname is invalid")
            .extracting(e -> ((YrisException) e).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_REQUEST);
      }
      assertNoDatabase();
    }

    @Test
    @DisplayName("경로 uid 가 소문자 정식 표기가 아니면(대문자 포함) 404 nickname-review-not-found, DB 0회")
    void rejectsMalformedUid() {
      for (String uid : new String[] {"abc", "01999a4e", "", UID.toUpperCase(Locale.ROOT)}) {
        assertThatThrownBy(() -> service.confirm(command(uid, "아리스")))
            .isInstanceOf(YrisException.class)
            .extracting(e -> ((YrisException) e).getErrorCode())
            .isEqualTo(ErrorCode.NICKNAME_REVIEW_NOT_FOUND);
      }
      assertNoDatabase();
    }

    @Test
    @DisplayName("검사 순서 — 본문 빈칸과 경로 abc 가 겹치면 본문 위반(400)이 먼저다")
    void bodyViolationBeatsMalformedUid() {
      assertThatThrownBy(() -> service.confirm(command("abc", " ")))
          .isInstanceOf(YrisException.class)
          .extracting(e -> ((YrisException) e).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertNoDatabase();
    }

    @Test
    @DisplayName("입력 record 의 toString 에 점수 닉네임 값이 없다")
    void keepsNicknameOutOfToString() {
      ConfirmNicknameReviewCommand command = command(UID, "아리스");

      assertThat(command.toString()).doesNotContain("아리스");
      assertThat(NicknameReviewRequestValidator.confirm(command).toString())
          .doesNotContain("아리스")
          .doesNotContain(UID);
    }
  }

  private static ConfirmNicknameReviewCommand command(String uid, String judgedNickname) {
    return new ConfirmNicknameReviewCommand(uid, judgedNickname, "admin-example");
  }

  private static void assertInvalidQuery(Runnable call, String field) {
    assertThatThrownBy(call::run)
        .isInstanceOf(YrisException.class)
        .hasMessage("%s is invalid".formatted(field))
        .extracting(e -> ((YrisException) e).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_QUERY);
  }

  /** core·admin 저장소와 두 트랜잭션 매니저에 아무 호출도 없다. */
  private void assertNoDatabase() {
    then(nicknameAiReviewRepository).should(never()).findRows(anyCollection(), any());
    then(nicknameAiReviewRepository).should(never()).countRows(anyCollection());
    verifyNoInteractions(
        memberRepository,
        userProfileRepository,
        auditLogWriter,
        adminTransactionManager,
        coreTransactionManager);
  }
}
