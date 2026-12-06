"""호출 로그·Langfuse 배선·run trace_id·관측 마커/경보 집계.

이 슬라이스가 소유하는 분: run-level trace_id 발급·전파와 관측 3종 세트 중
③ 집계 경보 채널·상태 마커 헬퍼(observability 배선분). 호출 로그·Langfuse 반출 미들웨어의
마스킹(NFR-5)은 `llm/` 관측 미들웨어 소관이라 여기서는 자리만 참조한다.
"""
