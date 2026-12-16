package com.jinwoo.jobfit.domain.evaluation.controller;

import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementExtractionService;
import com.jinwoo.jobfit.global.exception.GlobalExceptionHandler;
import com.jinwoo.jobfit.global.policy.EditPolicy;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 재추출 중 타임아웃이 나도 LlmResponseException 핸들러를 타 502로 응답하는지 확인한다.
 * LlmTimeoutException 전용 핸들러(504)는 두지 않는다. 즉석 평가는 타임아웃을 정규식 fallback + 200(fallbackReason=TIMEOUT)으로
 * 처리해 이 경로를 타지 않으므로, 실패를 상태 코드로 돌려주는 재추출은 기존 502로 충분하다고 판단했다.
 */
class JobRequirementExtractionControllerErrorTest {

    @Test
    void reExtract_llmTimeout_respondsBadGateway() throws Exception {
        JobRequirementExtractionService service = Mockito.mock(JobRequirementExtractionService.class);
        Mockito.when(service.reExtract(1L))
                .thenThrow(new LlmTimeoutException("OpenAI 호출 시간을 초과했습니다(connect/read 타임아웃)", null));
        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new JobRequirementExtractionController(service, new EditPolicy(true)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(post("/api/jobs/1/re-extract"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502));
    }
}
