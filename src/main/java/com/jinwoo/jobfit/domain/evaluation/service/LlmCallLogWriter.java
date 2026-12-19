package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import com.jinwoo.jobfit.domain.evaluation.repository.LlmCallLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * LLM 호출 기록을 바깥 트랜잭션과 분리해 저장한다.
 * 바깥이 readOnly 트랜잭션(평가 조회)이거나 롤백되더라도 기록은 남아야 하므로 REQUIRES_NEW로 연다.
 * 대가로 바깥 트랜잭션이 연결을 잡은 채 연결 하나를 더 쓴다(동시 요청이 많으면 연결 풀 고갈 가능성, k6 단계에서 확인).
 */
@Component
@RequiredArgsConstructor
public class LlmCallLogWriter {

    private final LlmCallLogRepository llmCallLogRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(LlmCallLog log) {
        llmCallLogRepository.save(log);
    }
}
