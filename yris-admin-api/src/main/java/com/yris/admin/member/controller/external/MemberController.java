package com.yris.admin.member.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.member.dto.api.external.request.MemberNicknameChangeRequest;
import com.yris.admin.member.dto.api.external.request.MemberSearchRequest;
import com.yris.admin.member.dto.api.external.response.MemberDetailResponse;
import com.yris.admin.member.dto.api.external.response.MemberNicknameChangeResponse;
import com.yris.admin.member.dto.api.external.response.MemberRowResponse;
import com.yris.admin.member.dto.interdomain.command.ChangeMemberNicknameCommand;
import com.yris.admin.member.dto.interdomain.query.MemberDetailQuery;
import com.yris.admin.member.dto.interdomain.query.MemberSearchQuery;
import com.yris.admin.member.dto.interdomain.result.MemberDetailResult;
import com.yris.admin.member.dto.interdomain.result.MemberNicknameChangeResult;
import com.yris.admin.member.dto.interdomain.result.MemberPageResult;
import com.yris.admin.member.service.MemberService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 어드민 회원 관리의 HTTP 경계 — 목록·검색, 상세, 닉네임 변경(ARCH-FDH-294 §5).
 *
 * <p><strong>두 POST는 JSON 본문만 받는다</strong>({@code AuthController} 선례 · ARCH-FDH-133 §6 D-3). 폼 전송은
 * 다른 사이트에서도 보낼 수 있어, 받는 타입을 좁히는 것이 그 경로를 닫는 수단이다. 다른 타입은 415 {@code invalid-request}다.
 *
 * <p>경로 {@code uid}와 본문 칸을 문자열 그대로 service로 넘긴다 — 검사 순서(본문 → 같은 이름 → 형식 → {@code uid} 표기)가 계약이라
 * 프레임워크 바인딩이 먼저 끊으면 그 순서가 깨진다. 행위자는 본문이 아니라 세션에서 온다.
 */
@RestController
@RequestMapping("/v1/members")
public class MemberController {

  private final MemberService memberService;

  public MemberController(MemberService memberService) {
    this.memberService = memberService;
  }

  /** 목록·검색 — 검색어를 본문에만 받는다(LD-7). 읽기만 하고 기록하지 않는다. */
  @PostMapping(path = "/search", consumes = MediaType.APPLICATION_JSON_VALUE)
  public PageResponse<MemberRowResponse> search(@RequestBody MemberSearchRequest request) {
    MemberPageResult result =
        memberService.search(
            new MemberSearchQuery(request.by(), request.q(), request.page(), request.size()));
    return new PageResponse<>(
        result.items().stream()
            .map(
                item ->
                    new MemberRowResponse(
                        item.uid(), item.nickname(), item.nicknameCode(), item.joinedAt()))
            .toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  /** 상세 — 부를 때마다 열람 기록 1행을 남긴다(LD-8). */
  @GetMapping("/{uid}")
  public MemberDetailResponse detail(
      @PathVariable String uid, @AuthenticatedAdmin String actorName) {
    MemberDetailResult result = memberService.detail(new MemberDetailQuery(uid, actorName));
    return new MemberDetailResponse(
        result.uid(),
        result.nickname(),
        result.nicknameCode(),
        result.joinedAt(),
        result.provider(),
        result.email(),
        result.emailVerified(),
        result.nicknameChanges().stream()
            .map(
                change ->
                    new MemberDetailResponse.NicknameChange(
                        change.actorName(),
                        change.changedAt(),
                        change.beforeNickname(),
                        change.beforeNicknameCode(),
                        change.afterNickname(),
                        change.afterNicknameCode(),
                        change.reason()))
            .toList());
  }

  /** 닉네임 변경 — 멱등이 아니다. 같은 요청의 두 번째는 409 {@code member-nickname-changed}다. */
  @PostMapping(path = "/{uid}/nickname-changes", consumes = MediaType.APPLICATION_JSON_VALUE)
  public MemberNicknameChangeResponse changeNickname(
      @PathVariable String uid,
      @RequestBody MemberNicknameChangeRequest request,
      @AuthenticatedAdmin String actorName) {
    MemberNicknameChangeResult result =
        memberService.changeNickname(
            new ChangeMemberNicknameCommand(
                uid,
                request.nickname(),
                request.reason(),
                request.expectedNickname(),
                request.expectedNicknameCode(),
                actorName));
    return new MemberNicknameChangeResponse(result.nickname(), result.nicknameCode());
  }
}
