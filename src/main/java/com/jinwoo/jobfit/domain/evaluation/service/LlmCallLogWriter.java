package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import com.jinwoo.jobfit.domain.evaluation.repository.LlmCallLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * LLM 호출 기록을 저장한다. 언제 부를지는 LlmCallLogRecorder가 정한다(HTTP 요청이면 요청이 끝난 뒤 한 번).
 * REQUIRES_NEW는 바깥 트랜잭션이 있더라도(readOnly 등) 거기에 합류하지 않고 기록을 따로 커밋하기 위한 것이다.
 * 바깥 트랜잭션 안에서 부르면 커넥션을 하나 더 쓰므로, 평가 도중에는 부르지 않는다.
 */
@Component
@RequiredArgsConstructor
public class LlmCallLogWriter {

    private final LlmCallLogRepository llmCallLogRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void writeAll(List<LlmCallLog> logs) {
        llmCallLogRepository.saveAll(logs);
    }
}
