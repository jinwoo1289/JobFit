package com.jinwoo.jobfit.domain.evaluation.config;

import com.jinwoo.jobfit.domain.evaluation.service.LlmCallLogRecorder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 요청 동안 LLM 호출 기록을 버퍼에 모으고, 요청이 끝난 뒤 한 번에 저장한다.
 * 필터는 DispatcherServlet 바깥이라 이 시점에는 서비스 트랜잭션과 open-in-view의 EntityManager가 모두 닫혀,
 * 저장이 평가가 쥔 커넥션 위에 커넥션을 더 얹지 않는다. 예외로 끝난 요청도 finally에서 저장한다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@RequiredArgsConstructor
public class LlmCallLogFlushFilter extends OncePerRequestFilter {

    private final LlmCallLogRecorder llmCallLogRecorder;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        llmCallLogRecorder.startBuffering();
        try {
            filterChain.doFilter(request, response);
        } finally {
            llmCallLogRecorder.flush();
        }
    }
}
