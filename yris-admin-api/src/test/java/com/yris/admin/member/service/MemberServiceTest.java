package com.yris.admin.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.audit.service.AuditLogQueryService;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.crossdb.core.repository.CredentialRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.command.ChangeMemberNicknameCommand;
import com.yris.admin.member.dto.interdomain.query.MemberDetailQuery;
import com.yris.admin.member.dto.interdomain.query.MemberSearchQuery;
import com.yris.admin.member.dto.interdomain.result.MemberPageResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 본문 검사 — 검사 순서와 «DB를 읽지 않음»(SPEC-FDH-294-admin-be §3.1·§3.3, 케이스 12·13·31~34·36~38·51·53·71).
 *
 * <p>읽기·쓰기 경계는 실물이고 그 아래 저장소·트랜잭션 매니저만 목이다. 그래야 «DB 0회»를 저장소와 매니저에 아무 호출도 없는 것으로 확인할 수 있다 — 서비스 아래를
 * 통째로 목으로 가리면 검사가 경계 안쪽으로 새어도 이 테스트는 모른다.
 */
class MemberServiceTest {

  private static final String UID = "01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07";

  private final MemberRepository memberRepository = mock(MemberRepository.class);
  private final UserProfileRepository userProfileRepository = mock(UserProfileRepository.class);
  private final CredentialRepository credentialRepository = mock(CredentialRepository.class);
  private final NicknameAiReviewRepository nicknameAiReviewRepository =
      mock(NicknameAiReviewRepository.class);
  private final AuditLogWriter auditLogWriter = mock(AuditLogWriter.class);
  private final AuditLogQueryService auditLogQueryService = mock(AuditLogQueryService.class);
  private final PlatformTransactionManager adminTransactionManager =
      mock(PlatformTransactionManager.class);
  private final PlatformTransactionManager coreTransactionManager =
      mock(PlatformTransactionManager.class);

  private MemberService service;

  @BeforeEach
  void setUp() {
    MemberReader reader =
        new MemberReader(memberRepository, userProfileRepository, credentialRepository);
    MemberNicknameWriter writer =
        new MemberNicknameWriter(
            memberRepository,
            userProfileRepository,
            nicknameAiReviewRepository,
            auditLogWriter,
            new NicknameRules(),
            new SimpleMeterRegistry(),
            Clock.fixed(Instant.parse("2026-10-20T01:00:00Z"), ZoneOffset.UTC),
            adminTransactionManager,
            coreTransactionManager);
    service =
        new MemberService(reader, writer, auditLogWriter, auditLogQueryService, new ObjectMapper());
  }

  @Nested
  @DisplayName("검색 본문")
  class SearchBody {

    @Test
    @DisplayName(
        "케이스 12 — by name · page 0·-1 · size 0·101 · q 321자는 각각 400 invalid-request, 저장소 0회")
    void rejectsOutOfRangeBody() {
      String q321 = "가".repeat(321);
      assertInvalid(() -> service.search(new MemberSearchQuery("name", null, null, null)), "by");
      assertInvalid(() -> service.search(new MemberSearchQuery(null, null, 0, null)), "page");
      assertInvalid(() -> service.search(new MemberSearchQuery(null, null, -1, null)), "page");
      assertInvalid(() -> service.search(new MemberSearchQuery(null, null, null, 0)), "size");
      assertInvalid(() -> service.search(new MemberSearchQuery(null, null, null, 101)), "size");
      assertInvalid(() -> service.search(new MemberSearchQuery(null, q321, null, null)), "q");

      verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("검사 순서는 by → q → page → size 이고 처음 하나만 낸다")
    void reportsFirstViolationOnly() {
      assertInvalid(
          () -> service.search(new MemberSearchQuery("phone", "가".repeat(321), 0, 101)), "by");
      assertInvalid(
          () -> service.search(new MemberSearchQuery(null, "가".repeat(321), 0, 101)), "q");
      assertInvalid(() -> service.search(new MemberSearchQuery(null, null, 0, 101)), "page");
    }

    @Test
    @DisplayName("케이스 13 — size 100 · q 320자 · 앞뒤 공백 + q 320자는 통과한다")
    void acceptsUpperBounds() {
      given(memberRepository.findRows(any(), any(), any(), any())).willReturn(emptyPage());

      assertThat(service.search(new MemberSearchQuery(null, null, null, 100)).size())
          .isEqualTo(100);
      assertThat(service.search(new MemberSearchQuery(null, "a".repeat(320), null, null)))
          .isNotNull();
      assertThat(
              service.search(
                  new MemberSearchQuery(null, "  " + "a".repeat(320) + "  ", null, null)))
          .isNotNull();
    }

    @Test
    @DisplayName("빈 본문은 nickname · 1페이지 · 20건, 앞뒤 공백 by 는 지우고 받는다")
    void appliesDefaults() {
      given(memberRepository.findRows(any(), any(), any(), any())).willReturn(emptyPage());

      MemberPageResult result = service.search(new MemberSearchQuery(null, null, null, null));
      MemberPageResult trimmed =
          service.search(new MemberSearchQuery(" email ", "x@y.z", null, null));

      assertThat(result.page()).isEqualTo(1);
      assertThat(result.size()).isEqualTo(20);
      assertThat(trimmed.items()).isEmpty();
      then(memberRepository).should().findRows(eq(null), eq("x@y.z"), eq(null), any());
    }

    @Test
    @DisplayName("오프셋이 int 범위를 넘는 페이지는 행 없이 건수만 낸다")
    void countsOnlyBeyondJdbcOffset() {
      given(memberRepository.countRows(null, null, null)).willReturn(45L);

      MemberPageResult result =
          service.search(new MemberSearchQuery(null, null, Integer.MAX_VALUE, 100));

      assertThat(result.items()).isEmpty();
      assertThat(result.totalCount()).isEqualTo(45);
      then(memberRepository).should(never()).findRows(any(), any(), any(), any());
    }

    @Test
    @DisplayName("케이스 71 — by phone · size 101 의 detail 에는 칸 이름만 있고 검색어가 없다")
    void keepsQueryOutOfDetail() {
      String q = "yris.user@gmail.com";

      assertThatThrownBy(() -> service.search(new MemberSearchQuery("phone", q, null, null)))
          .hasMessageContaining("by")
          .hasMessageNotContaining("yris.user");
      assertThatThrownBy(() -> service.search(new MemberSearchQuery(null, q, null, 101)))
          .hasMessageContaining("size")
          .hasMessageNotContaining("yris.user");
    }

    @Test
    @DisplayName("케이스 71 — 서비스 입력과 검사를 마친 조건의 toString 에 검색어가 없다")
    void keepsQueryOutOfToString() {
      MemberSearchQuery query = new MemberSearchQuery("email", "yris.user@gmail.com", 1, 20);

      assertThat(query.toString()).doesNotContain("yris.user");
      assertThat(MemberRequestValidator.search(query).toString()).doesNotContain("yris.user");
      assertThat(
              MemberRequestValidator.search(new MemberSearchQuery("nickname", "yris.user", 1, 20))
                  .toString())
          .doesNotContain("yris.user");
    }
  }

  @Nested
  @DisplayName("변경 본문")
  class ChangeBody {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    @DisplayName("케이스 31 — 사유 빈칸·공백·null 은 400 invalid-request, core·admin 0회")
    void rejectsBlankReason(String reason) {
      assertInvalid(() -> service.changeNickname(command("아리스", reason)), "reason");
      assertNoDatabase();
    }

    @Test
    @DisplayName("케이스 32 — 사유 200자·이모지 100개·앞뒤 공백 + 200자는 통과, 201자·이모지 101개는 400")
    void boundsReasonByJavaLength() {
      assertThat(validReason("가".repeat(200))).isEqualTo("가".repeat(200));
      assertThat(validReason("😀".repeat(100))).hasSize(200);
      assertThat(validReason("  " + "가".repeat(200) + "  ")).isEqualTo("가".repeat(200));
      assertInvalid(() -> service.changeNickname(command("아리스", "가".repeat(201))), "reason");
      assertInvalid(() -> service.changeNickname(command("아리스", "😀".repeat(101))), "reason");
      assertNoDatabase();
    }

    @Test
    @DisplayName("케이스 33 — 새 닉네임이 지금과 같으면 400 invalid-request, DB 0회")
    void rejectsSameNickname() {
      assertInvalid(() -> service.changeNickname(command("길동01012345678", "전화번호 포함")), "nickname");
      assertNoDatabase();
    }

    @Test
    @DisplayName(
        "케이스 34 — nickname null · expectedNickname 없음·공백 · expectedNicknameCode 50731·5073a1·null")
    void rejectsBodyFieldViolations() {
      assertInvalid(
          () -> service.changeNickname(command(UID, null, "사유", "길동01012345678", "507311")),
          "nickname");
      assertInvalid(
          () -> service.changeNickname(command(UID, "아리스", "사유", null, "507311")),
          "expectedNickname");
      assertInvalid(
          () -> service.changeNickname(command(UID, "아리스", "사유", " ", "507311")),
          "expectedNickname");
      assertInvalid(
          () -> service.changeNickname(command(UID, "아리스", "사유", "길동01012345678", "50731")),
          "expectedNicknameCode");
      assertInvalid(
          () -> service.changeNickname(command(UID, "아리스", "사유", "길동01012345678", "5073a1")),
          "expectedNicknameCode");
      assertInvalid(
          () -> service.changeNickname(command(UID, "아리스", "사유", "길동01012345678", null)),
          "expectedNicknameCode");
      assertNoDatabase();
    }

    @Test
    @DisplayName("케이스 36 — 경로 uid 가 abc 면 404 member-not-found, DB 0회")
    void rejectsMalformedPathUid() {
      assertThatThrownBy(
              () -> service.changeNickname(command("abc", "아리스", "사유", "길동01012345678", "507311")))
          .isInstanceOf(YrisException.class)
          .extracting(e -> ((YrisException) e).getErrorCode())
          .isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
      assertNoDatabase();
    }

    @ParameterizedTest
    @ValueSource(
        strings = {"아리스 왕자", "1108", "", "ㅇㅏ리스", "아리스!", "가나다라마바사아자차카타파하가나다라마바사", "아리스 ", "ＡＲＩＳ"})
    @DisplayName("케이스 37 — 형식 위반은 400 nickname-invalid-format, DB 0회")
    void rejectsFormatViolations(String nickname) {
      assertThatThrownBy(() -> service.changeNickname(command(nickname, "전화번호 포함")))
          .isInstanceOf(YrisException.class)
          .extracting(e -> ((YrisException) e).getErrorCode())
          .isEqualTo(ErrorCode.NICKNAME_INVALID_FORMAT);
      assertNoDatabase();
    }

    @ParameterizedTest
    @ValueSource(strings = {"가나다라마바사아자차카타파하가나다라마바", "A1", "a", "가1"})
    @DisplayName("케이스 38 — 한글 20자 · A1 · a · 가1 은 형식을 통과한다")
    void acceptsFormatBoundaries(String nickname) {
      assertThat(NicknameRules.matchesFormat(nickname)).isTrue();
      assertThat(
              MemberRequestValidator.nicknameChange(
                      command(UID, nickname, "사유", "길동01012345678", "507311"))
                  .nickname())
          .isEqualTo(nickname);
    }

    @Test
    @DisplayName("케이스 51 — 사유 빈칸과 경로 abc 가 겹치면 본문 위반(400 invalid-request)이 먼저다")
    void bodyViolationBeatsMalformedUid() {
      assertInvalid(
          () -> service.changeNickname(command("abc", "아리스", "", "길동01012345678", "507311")),
          "reason");
      assertNoDatabase();
    }

    @Test
    @DisplayName("케이스 53 — 형식 위반과 경로 abc 가 겹치면 형식 위반(400)이 먼저다")
    void formatViolationBeatsMalformedUid() {
      assertThatThrownBy(
              () ->
                  service.changeNickname(
                      command("abc", "아리스 왕자", "전화번호 포함", "길동01012345678", "507311")))
          .isInstanceOf(YrisException.class)
          .extracting(e -> ((YrisException) e).getErrorCode())
          .isEqualTo(ErrorCode.NICKNAME_INVALID_FORMAT);
      assertNoDatabase();
    }

    @Test
    @DisplayName("변경 입력 record 의 toString 에 닉네임·사유 값이 없다")
    void keepsNicknameAndReasonOutOfToString() {
      ChangeMemberNicknameCommand command = command("아리스", "전화번호 포함");

      assertThat(command.toString()).doesNotContain("아리스").doesNotContain("전화번호");
      assertThat(MemberRequestValidator.nicknameChange(command).toString())
          .doesNotContain("아리스")
          .doesNotContain("전화번호")
          .doesNotContain(UID);
    }

    private String validReason(String reason) {
      return MemberRequestValidator.nicknameChange(command("아리스", reason)).reason();
    }
  }

  @Test
  @DisplayName("상세 — 정식 표기가 아닌 uid 는 저장소를 읽지 않고 404 member-not-found 다")
  void detailRejectsMalformedUidWithoutDatabase() {
    assertThatThrownBy(() -> service.detail(new MemberDetailQuery("01999a4e", "admin-example")))
        .isInstanceOf(YrisException.class)
        .extracting(e -> ((YrisException) e).getErrorCode())
        .isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
    verifyNoInteractions(memberRepository, auditLogWriter);
  }

  private static ChangeMemberNicknameCommand command(String nickname, String reason) {
    return command(UID, nickname, reason, "길동01012345678", "507311");
  }

  private static ChangeMemberNicknameCommand command(
      String uid, String nickname, String reason, String expectedNickname, String expectedCode) {
    return new ChangeMemberNicknameCommand(
        uid, nickname, reason, expectedNickname, expectedCode, "admin-example");
  }

  private static void assertInvalid(Runnable call, String field) {
    assertThatThrownBy(call::run)
        .isInstanceOf(YrisException.class)
        .hasMessage("%s is invalid".formatted(field))
        .extracting(e -> ((YrisException) e).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }

  /** core·admin 저장소와 두 트랜잭션 매니저에 아무 호출도 없다. */
  private void assertNoDatabase() {
    verifyNoInteractions(
        memberRepository,
        userProfileRepository,
        credentialRepository,
        nicknameAiReviewRepository,
        auditLogWriter,
        auditLogQueryService,
        adminTransactionManager,
        coreTransactionManager);
  }

  private static Page<MemberRepository.MemberRow> emptyPage() {
    return new PageImpl<>(List.of());
  }
}
