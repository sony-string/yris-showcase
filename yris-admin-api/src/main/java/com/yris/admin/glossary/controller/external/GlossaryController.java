package com.yris.admin.glossary.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.glossary.dto.api.external.request.GlossaryCorrectionRequest;
import com.yris.admin.glossary.dto.api.external.request.GlossaryWithdrawRequest;
import com.yris.admin.glossary.dto.api.external.request.ManualTermRegisterRequest;
import com.yris.admin.glossary.dto.api.external.request.ManualTermWithdrawRequest;
import com.yris.admin.glossary.dto.api.external.response.GlossaryListResponse;
import com.yris.admin.glossary.dto.api.external.response.ManualTermListResponse;
import com.yris.admin.glossary.dto.interdomain.command.CancelGlossaryCorrectionCommand;
import com.yris.admin.glossary.dto.interdomain.command.CorrectGlossaryDisplayCommand;
import com.yris.admin.glossary.dto.interdomain.command.RegisterManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawGlossaryEntryCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.result.GlossaryListResult;
import com.yris.admin.glossary.dto.interdomain.result.ManualTermListResult;
import com.yris.admin.glossary.service.GlossaryService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「글로서리 — 표기 검수」 탭의 HTTP 경계 — 조회 2종과 쓰기 5종.
 *
 * <p>자원을 둘로 나눈다 — 등재({@code glossaries})와 수기 사전({@code manual-terms}). 행 축이 다르고(작품×엔티티 vs 작품×정규화
 * 표면) 지목 키도 달라 한 컬렉션에 섞이지 않는다. {@code anime} 단수는 불가산 명사 예외다.
 *
 * <p>등재의 지목 키는 <strong>경로 세그먼트</strong>가 나른다. 실값이 콜론을 품는데 콜론은 경로 세그먼트가 허용하는 문자이고, 화면이 인코딩한 값을
 * {@code @PathVariable}이 디코딩해 가공 없이 넘긴다. 수기 사전의 지목 키(원 표면)는 공백·구두점이 실려 경로에 맞지 않으므로 본문으로 받는다.
 *
 * <p>수행자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채울 수 있다. 세션이 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>검증을 컨트롤러가 하지 않는다 — 애노테이션 검증에 맡기면 프레임워크가 만든 4xx가 되어 오류 카탈로그의 {@code detail}이 응답에 나오지 않는다. 화면이 그
 * 문면으로 어느 항목이 걸렸는지 그리므로 검증은 service가 진다.
 *
 * <p>쓰기 5종의 성공 응답이 빈 바디인 것은 화면이 성공 시 그 작품의 조회 2종을 무효화해 다시 읽기 때문이다. 사람이 읽을 안내 문구도 담지 않는다 — 반영 시점과 반영
 * 실행 자리의 문면은 화면이 그린다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}")
public class GlossaryController {

  private final GlossaryService glossaryService;

  public GlossaryController(GlossaryService glossaryService) {
    this.glossaryService = glossaryService;
  }

  /** 등재 목록 — 전량에 행별 소화 대기와 적재한 후 값까지. 쪽 나누기·필터 파라미터가 없다. */
  @GetMapping("/glossaries")
  public GlossaryListResponse glossaries(@PathVariable long animeId) {
    GlossaryListResult result = glossaryService.glossaries(animeId);
    return new GlossaryListResponse(
        result.items().stream().map(GlossaryController::toEntry).toList());
  }

  /** 표기 교정 — 명령 적재라 <strong>즉시 반영이 아니다</strong>. */
  @PostMapping(
      path = "/glossaries/{entityId}/corrections",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public void correct(
      @PathVariable long animeId,
      @PathVariable String entityId,
      @RequestBody GlossaryCorrectionRequest request,
      @AuthenticatedAdmin String actorName) {
    glossaryService.correct(
        new CorrectGlossaryDisplayCommand(animeId, entityId, request.displayKo(), actorName));
  }

  /**
   * 교정 명령 회수 — 그 등재의 미소화 명령 <strong>전량</strong>을 취소한다.
   *
   * <p>바디를 받지 않는다. 대상은 경로가 지목하고 회수에는 사유 입력이 없다 — 그 행에서 「대기를 푼다」는 한 가지 뜻뿐이다.
   */
  @DeleteMapping("/glossaries/{entityId}/corrections")
  public void cancelCorrection(
      @PathVariable long animeId,
      @PathVariable String entityId,
      @AuthenticatedAdmin String actorName) {
    glossaryService.cancelCorrection(
        new CancelGlossaryCorrectionCommand(animeId, entityId, actorName));
  }

  /** 등재 철회 — 사유 필수. 행은 목록에 남고 철회자·시각·사유가 붙는다. */
  @PostMapping(
      path = "/glossaries/{entityId}/withdraw",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public void withdrawEntry(
      @PathVariable long animeId,
      @PathVariable String entityId,
      @RequestBody GlossaryWithdrawRequest request,
      @AuthenticatedAdmin String actorName) {
    glossaryService.withdrawEntry(
        new WithdrawGlossaryEntryCommand(animeId, entityId, request.reason(), actorName));
  }

  /** 수기 사전 목록 — 전량이다. 철회분도 실린다. */
  @GetMapping("/manual-terms")
  public ManualTermListResponse manualTerms(@PathVariable long animeId) {
    ManualTermListResult result = glossaryService.manualTerms(animeId);
    return new ManualTermListResponse(
        result.items().stream().map(GlossaryController::toManualTerm).toList());
  }

  /**
   * 수기 사전 등재·교정 — <strong>즉시 반영</strong>이다.
   *
   * <p>{@code PUT}인 것은 계약이 정규화 표면 기준 upsert라 신규 등재와 교정이 같은 호출이기 때문이다. 같은 요청을 다시 보내도 결과가 같다.
   */
  @PutMapping(path = "/manual-terms", consumes = MediaType.APPLICATION_JSON_VALUE)
  public void registerManualTerm(
      @PathVariable long animeId,
      @RequestBody ManualTermRegisterRequest request,
      @AuthenticatedAdmin String actorName) {
    glossaryService.registerManualTerm(
        new RegisterManualTermCommand(
            animeId, request.surfaceEn(), request.displayKo(), actorName));
  }

  /** 수기 사전 철회 — 사유는 선택이다. 지목 키가 본문에 있어 경로에 동사 세그먼트만 남는다. */
  @PostMapping(path = "/manual-terms/withdraw", consumes = MediaType.APPLICATION_JSON_VALUE)
  public void withdrawManualTerm(
      @PathVariable long animeId,
      @RequestBody ManualTermWithdrawRequest request,
      @AuthenticatedAdmin String actorName) {
    glossaryService.withdrawManualTerm(
        new WithdrawManualTermCommand(animeId, request.surfaceEn(), request.reason(), actorName));
  }

  private static GlossaryListResponse.Entry toEntry(GlossaryListResult.Entry entry) {
    return new GlossaryListResponse.Entry(
        entry.entityId(),
        entry.animeId(),
        entry.surfaceEn(),
        entry.displayKo(),
        entry.person(),
        entry.provenance(),
        entry.matchStage(),
        entry.exposureCount(),
        entry.firstAppearanceOrdinal(),
        entry.canonConflict(),
        entry.needsReview(),
        entry.withdrawn(),
        entry.withdrawnAt(),
        entry.withdrawnBy(),
        entry.withdrawReason(),
        entry.supersededDisplayKo(),
        entry.correctionPending(),
        entry.pendingDisplayKo());
  }

  private static ManualTermListResponse.ManualTerm toManualTerm(
      ManualTermListResult.ManualTerm term) {
    return new ManualTermListResponse.ManualTerm(
        term.animeId(),
        term.surfaceEn(),
        term.surfaceKey(),
        term.displayKo(),
        term.actorName(),
        term.createdAt(),
        term.updatedAt(),
        term.withdrawn(),
        term.withdrawnAt(),
        term.withdrawnBy(),
        term.withdrawReason());
  }
}
