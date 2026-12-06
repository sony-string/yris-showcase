package com.yris.admin.member.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.dto.interdomain.query.AuditLogPageQuery;
import com.yris.admin.audit.dto.interdomain.result.AuditLogPageResult;
import com.yris.admin.audit.service.AuditLogQueryService;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.member.dto.interdomain.command.ChangeMemberNicknameCommand;
import com.yris.admin.member.dto.interdomain.query.MemberDetailQuery;
import com.yris.admin.member.dto.interdomain.query.MemberSearchQuery;
import com.yris.admin.member.dto.interdomain.result.MemberDetailResult;
import com.yris.admin.member.dto.interdomain.result.MemberNicknameChangeResult;
import com.yris.admin.member.dto.interdomain.result.MemberPageResult;
import com.yris.admin.member.exception.MemberException;
import com.yris.admin.member.service.MemberReader.MemberDetail;
import com.yris.admin.member.service.MemberReader.MemberState;
import com.yris.admin.member.service.MemberRequestValidator.SearchCriteria;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 어드민 회원 관리 — 목록·검색, 상세(열람 기록), 닉네임 변경(FDH-296).
 *
 * <p><strong>트랜잭션이 없다.</strong> 상세는 core 읽기 → admin 기록 커밋 → core 읽기 → admin 읽기로 경계 넷을 차례로 밟고(SPEC
 * §5.3), 변경은 두 DB 경계를 겹쳐 여는 {@link MemberNicknameWriter}가 진다. 여기서 경계를 열면 그 순서가 한 경계 안으로 접혀 «기록 없이
 * 보이지 않음»이 깨진다.
 */
@Service
public class MemberService {

  /** 상세에 싣는 변경 기록 상한 — 최근 순. */
  static final int NICKNAME_CHANGES_LIMIT = 100;

  private final MemberReader memberReader;
  private final MemberNicknameWriter memberNicknameWriter;
  private final AuditLogWriter auditLogWriter;
  private final AuditLogQueryService auditLogQueryService;
  private final ObjectMapper objectMapper;

  public MemberService(
      MemberReader memberReader,
      MemberNicknameWriter memberNicknameWriter,
      AuditLogWriter auditLogWriter,
      AuditLogQueryService auditLogQueryService,
      ObjectMapper objectMapper) {
    this.memberReader = memberReader;
    this.memberNicknameWriter = memberNicknameWriter;
    this.auditLogWriter = auditLogWriter;
    this.auditLogQueryService = auditLogQueryService;
    this.objectMapper = objectMapper;
  }

  /**
   * 목록·검색 한 페이지 — 읽기만 하고 기록하지 않는다.
   *
   * @throws MemberException 본문 위반이면 DB를 읽지 않고 {@code invalid-request}
   */
  public MemberPageResult search(MemberSearchQuery query) {
    SearchCriteria criteria = MemberRequestValidator.search(query);
    if (criteria.matchesNothing()) {
      return new MemberPageResult(List.of(), criteria.page(), criteria.size(), 0);
    }
    return memberReader.page(criteria);
  }

  /**
   * 상세 — 회원 상태를 보고, 열람 기록을 커밋한 뒤에 상세 칸을 읽는다(LD-8).
   *
   * <p>기록이 실패하면 예외가 그대로 나가 상세 칸을 읽지 않는다(503). 기록 뒤 읽기가 실패해도 기록 행은 남는다 — 그 대가로 «기록 없이 보이지 않음»을 얻는다.
   *
   * @throws MemberException 정식 표기가 아니거나 없는 회원·시스템 계정이면 {@code member-not-found}, 탈퇴했으면 {@code
   *     member-withdrawn} — 둘 다 기록하지 않는다
   */
  public MemberDetailResult detail(MemberDetailQuery query) {
    UUID uid =
        MemberRequestValidator.canonicalUid(query.uid()).orElseThrow(MemberException::notFound);
    MemberState state = memberReader.findState(uid).orElseThrow(MemberException::notFound);
    if (state.system()) {
      // 시스템 계정은 회원이 아니다 — 지움 여부와 관계없이 「회원 없음」이고 열람 기록을 남기지 않는다(ARCH-FDH-336 LD-6, SD-6).
      throw MemberException.notFound();
    }
    if (state.withdrawn()) {
      throw MemberException.withdrawn();
    }

    auditLogWriter.write(
        new RecordAuditCommand(
            query.actorName(),
            MemberAuditActions.ACTION_VIEW,
            MemberAuditActions.TARGET_TYPE,
            state.userId(),
            uid.toString(),
            Map.of()));

    MemberDetail detail = memberReader.detail(state.userId());
    AuditLogPageResult changes =
        auditLogQueryService.page(
            new AuditLogPageQuery(
                MemberAuditActions.TARGET_TYPE,
                state.userId(),
                MemberAuditActions.ACTION_NICKNAME_CHANGE,
                1,
                NICKNAME_CHANGES_LIMIT));
    return new MemberDetailResult(
        detail.uid(),
        detail.nickname(),
        detail.nicknameCode(),
        detail.joinedAt(),
        detail.provider(),
        detail.email(),
        detail.emailVerified(),
        changes.entries().stream().map(this::toNicknameChange).toList());
  }

  /**
   * 닉네임 변경 — 검사는 여기서 정한 순서로, 잠금·비교·발급·쓰기·기록은 기록기에서.
   *
   * @throws MemberException 본문 위반 400, 형식 위반 400, 없음·탈퇴 404, 기대값과 다르면 409
   */
  public MemberNicknameChangeResult changeNickname(ChangeMemberNicknameCommand command) {
    return memberNicknameWriter.change(MemberRequestValidator.nicknameChange(command));
  }

  /** 변경 행의 {@code detail}을 푼다 — §3.5 모양이 아니면 500으로 드러낸다(기록 id 만 싣는다). */
  private MemberDetailResult.NicknameChange toNicknameChange(AuditLogPageResult.Entry entry) {
    JsonNode detail = entry.detailJson() == null ? null : objectMapper.readTree(entry.detailJson());
    if (detail == null
        || !isFromTo(detail.get("nickname"))
        || !isFromTo(detail.get("nicknameCode"))
        || !isText(detail.get("reason"))) {
      throw new IllegalStateException(
          "닉네임 변경 기록의 detail 모양이 다릅니다 — auditLogId=%d".formatted(entry.id()));
    }
    return new MemberDetailResult.NicknameChange(
        entry.actorName(),
        entry.createdAt(),
        detail.get("nickname").get("from").asString(),
        detail.get("nicknameCode").get("from").asString(),
        detail.get("nickname").get("to").asString(),
        detail.get("nicknameCode").get("to").asString(),
        detail.get("reason").asString());
  }

  private static boolean isFromTo(JsonNode node) {
    return node != null && node.isObject() && isText(node.get("from")) && isText(node.get("to"));
  }

  private static boolean isText(JsonNode node) {
    return node != null && node.isString();
  }
}
