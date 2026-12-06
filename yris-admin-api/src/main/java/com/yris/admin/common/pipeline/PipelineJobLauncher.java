package com.yris.admin.common.pipeline;

/**
 * 파이프라인 잡을 태우는 창구.
 *
 * <p>구현이 실행 기반(ECS)을 알고, 부르는 쪽은 «접수됐는가»만 안다. 접수와 완료는 다른 사실이다 — 이 호출이 성공해도 잡은 그때부터 비동기로 돌기 시작하므로 응답에
 * 실을 잡 식별자가 아직 없다.
 */
public interface PipelineJobLauncher {

  /**
   * 잡 하나를 발주한다.
   *
   * @throws PipelineJobLaunchException 접수되지 않았을 때. 접수 실패면 잡 자체가 만들어지지 않으므로 같은 발주를 사람이 다시 태우는 것이
   *     안전하다
   */
  void launch(PipelineJobLaunch launch);
}
