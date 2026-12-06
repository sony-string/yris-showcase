package com.yris.cowatch.block.controller.external;

import com.yris.cowatch.block.dto.api.external.request.BlockUserRequest;
import com.yris.cowatch.block.dto.api.external.response.BlockedUserProfilesResponse;
import com.yris.cowatch.block.dto.api.external.response.BlockedUsersResponse;
import com.yris.cowatch.block.dto.interdomain.command.BlockUserCommand;
import com.yris.cowatch.block.dto.interdomain.command.UnblockUserCommand;
import com.yris.cowatch.block.dto.interdomain.query.BlockedUsersQuery;
import com.yris.cowatch.block.service.BlockService;
import com.yris.cowatch.common.security.AuthenticatedUser;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사용자 차단 — 내 차단 목록 조회 · 차단 · 해제. 차단 관계는 방과 무관하다. 차단 때 받는 방 ID는 비회원 대상의 목록 이름(그 방의 비회원 이름)을 풀기 위한
 * 것뿐이다.
 *
 * <p>경로에 {@code me}를 두지 않는다 — 토큰이 사용자를 정한다.
 *
 * <p>네 경로 모두 회원 전용이다 — 비회원 토큰은 403 {@code member-required}다. 비회원도 차단 대상은 될 수 있다(회원이 비회원 번호를 차단).
 */
@RestController
public class BlockedUserController {

  private final BlockService blockService;

  public BlockedUserController(BlockService blockService) {
    this.blockService = blockService;
  }

  /**
   * 내 차단 목록 전부. 익스텐션은 사이드 패널을 열 때 한 번 받는다 — 브라우저가 이전 목록을 재사용하지 않게 캐시를 막는다.
   *
   * @param userId 로그인 사용자
   */
  @GetMapping("/v1/blocked-users")
  public ResponseEntity<BlockedUsersResponse> list(
      @AuthenticatedUser(guestAllowed = false) UUID userId) {
    var result = blockService.list(new BlockedUsersQuery(userId));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new BlockedUsersResponse(result.userIds()));
  }

  /**
   * 닉네임 · 식별 코드를 붙인 내 차단 목록 전부, 나중에 차단한 사람이 앞이다. 웹 프로필 화면이 들어올 때마다 받는다 — 브라우저가 이전 목록을 재사용하지 않게 캐시를
   * 막는다.
   *
   * @param userId 로그인 사용자
   */
  @GetMapping("/v1/blocked-users/profiles")
  public ResponseEntity<BlockedUserProfilesResponse> listProfiles(
      @AuthenticatedUser(guestAllowed = false) UUID userId) {
    var items =
        blockService.listProfiles(new BlockedUsersQuery(userId)).profiles().stream()
            .map(
                p ->
                    new BlockedUserProfilesResponse.Item(
                        p.userId(), p.nickname(), p.nicknameCode()))
            .toList();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new BlockedUserProfilesResponse(items));
  }

  /**
   * 차단한다. 멱등 — 이미 차단한 대상도 200이다. 응답 본문은 없다.
   *
   * @param userId 로그인 사용자
   * @param targetId 차단할 대상 — UUID가 아니면 400 {@code invalid-request}(공통 예외 처리)
   * @param request 선택 본문 — 차단한 방. 없어도 된다
   */
  @PutMapping("/v1/blocked-users/{userId}")
  public void block(
      @AuthenticatedUser(guestAllowed = false) UUID userId,
      @PathVariable("userId") UUID targetId,
      @RequestBody(required = false) BlockUserRequest request) {
    blockService.block(
        new BlockUserCommand(userId, targetId, request == null ? null : request.roomId()));
  }

  /**
   * 차단을 해제한다. 멱등 — 차단한 적 없는 대상도 200이다. 요청 본문은 읽지 않고 응답 본문은 없다.
   *
   * @param userId 로그인 사용자
   * @param targetId 해제할 대상 — UUID가 아니면 400 {@code invalid-request}(공통 예외 처리)
   */
  @DeleteMapping("/v1/blocked-users/{userId}")
  public void unblock(
      @AuthenticatedUser(guestAllowed = false) UUID userId, @PathVariable("userId") UUID targetId) {
    blockService.unblock(new UnblockUserCommand(userId, targetId));
  }
}
